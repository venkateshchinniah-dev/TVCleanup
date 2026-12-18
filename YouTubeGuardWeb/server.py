#!/usr/bin/env python3
"""
YouTube Guard WebApp Server (Vercel serverless, Docker, and local hosts).

Zero external dependencies (Python 3 standard library only):
- Serves mobile-friendly parent approval WebApp on HTTP (default port 8765)
- Responds to LAN UDP discovery probes (default port 8766)
- Persists paired TVs, sessions, password hash, and approval history to JSON
"""

from __future__ import annotations

import hashlib
import hmac
import json
import os
import secrets
import socket
import threading
import time
import urllib.error
import urllib.request
from http import cookies
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any
from urllib.parse import parse_qs, urlparse

APP_DIR = Path(__file__).resolve().parent
STATIC_DIR = APP_DIR / "static"
IS_VERCEL = bool(os.environ.get("VERCEL"))

DEFAULT_PORT = int(os.environ.get("YTG_PORT", "8765"))
DEFAULT_DISCOVERY_PORT = int(os.environ.get("YTG_DISCOVERY_PORT", "8766"))
DEFAULT_DATA_DIR = Path(
    os.environ.get("YTG_DATA_DIR")
    or ("/tmp/youtube-guard-data" if IS_VERCEL else str(APP_DIR / "data"))
)
DEFAULT_SERVER_NAME = (
    os.environ.get("YTG_SERVER_NAME")
    or "YouTube Guard WebApp"
)
DEFAULT_REDIS_KEY = os.environ.get("YTG_STATE_KEY", "ytg:state:v1")
SESSION_DAYS = max(1, int(os.environ.get("YTG_SESSION_DAYS", "30")))

DISCOVERY_MAGIC = b"YTG_DISCOVER_V1"
PAIR_TTL_SEC = 600
MAX_HISTORY = 100
MAX_PENDING_PAIRS = 20
LOGIN_WINDOW_SEC = 300
LOGIN_MAX_FAILS = 8
PBKDF2_ITERS = 100_000


def _now() -> int:
    return int(time.time())


def _hash_token(token: str) -> str:
    return hashlib.sha256(token.encode("utf-8")).hexdigest()


def _hash_password(password: str, salt_hex: str | None = None) -> tuple[str, str]:
    if salt_hex is None:
        salt_hex = secrets.token_hex(16)
    dk = hashlib.pbkdf2_hmac(
        "sha256",
        password.encode("utf-8"),
        bytes.fromhex(salt_hex),
        PBKDF2_ITERS,
    )
    return salt_hex, dk.hex()


def _verify_password(password: str, salt_hex: str, expected_hex: str) -> bool:
    if not password or not salt_hex or not expected_hex:
        return False
    _, actual_hex = _hash_password(password, salt_hex)
    return hmac.compare_digest(actual_hex, expected_hex)


def _resolve_redis_config() -> tuple[str | None, str | None]:
    url = os.environ.get("KV_REST_API_URL") or os.environ.get("UPSTASH_REDIS_REST_URL")
    token = os.environ.get("KV_REST_API_TOKEN") or os.environ.get("UPSTASH_REDIS_REST_TOKEN")
    if url and token:
        return url.rstrip("/"), token.strip()
    return None, None


class RedisRestBackend:
    """Minimal zero-dependency Upstash / Vercel KV REST client."""

    def __init__(self, url: str, token: str, timeout: float = 5.0) -> None:
        self.url = url.rstrip("/")
        self.token = token
        self.timeout = timeout

    def _command(self, args: list[str]) -> Any:
        body = json.dumps(args).encode("utf-8")
        req = urllib.request.Request(
            self.url,
            data=body,
            headers={
                "Authorization": f"Bearer {self.token}",
                "Content-Type": "application/json",
            },
            method="POST",
        )
        with urllib.request.urlopen(req, timeout=self.timeout) as resp:
            payload = json.loads(resp.read().decode("utf-8"))
        if isinstance(payload, dict) and payload.get("error"):
            raise RuntimeError(f"Redis error: {payload['error']}")
        return payload.get("result") if isinstance(payload, dict) else None

    def get(self, key: str) -> str | None:
        result = self._command(["GET", key])
        return result if isinstance(result, str) else None

    def set(self, key: str, value: str) -> None:
        self._command(["SET", key, value])


class GuardStateStore:
    """Thread-safe JSON-backed state store (local file or Upstash/Vercel KV REST)."""

    def __init__(
        self,
        data_dir: Path,
        server_name: str = DEFAULT_SERVER_NAME,
        redis_url: str | None = None,
        redis_token: str | None = None,
        redis_key: str = DEFAULT_REDIS_KEY,
    ) -> None:
        if redis_url is None and redis_token is None:
            redis_url, redis_token = _resolve_redis_config()
        self._redis = RedisRestBackend(redis_url, redis_token) if (redis_url and redis_token) else None
        self.redis_key = redis_key
        if self._redis is not None:
            self.storage_mode = "redis"
        elif IS_VERCEL and not os.environ.get("YTG_DATA_DIR"):
            self.storage_mode = "ephemeral_tmp"
        else:
            self.storage_mode = "file"

        self.data_dir = Path(data_dir)
        if self._redis is None:
            self.data_dir.mkdir(parents=True, exist_ok=True)
        self.state_file = self.data_dir / "state.json"
        self.server_name = server_name
        self.lock = threading.Lock()
        self.login_failures: dict[str, list[int]] = {}
        self.state: dict[str, Any] = self._load()

    def _default_state(self) -> dict[str, Any]:
        return {
            "password_salt": "",
            "password_hash": "",
            "sessions": {},
            "tvs": {},
            "pending_pairs": {},
            "history": [],
        }

    def _parse_state_text(self, text: str | None) -> dict[str, Any]:
        if not text:
            return self._default_state()
        raw = json.loads(text)
        base = self._default_state()
        if isinstance(raw, dict):
            for k in base:
                if k in raw and type(raw[k]) is type(base[k]):
                    base[k] = raw[k]
        return base

    def _load(self) -> dict[str, Any]:
        try:
            if self._redis is not None:
                return self._parse_state_text(self._redis.get(self.redis_key))
            if not self.state_file.exists():
                return self._default_state()
            return self._parse_state_text(self.state_file.read_text(encoding="utf-8"))
        except Exception:
            return self._default_state()

    def _sync_from_remote_locked(self) -> None:
        if self._redis is not None:
            self.state = self._load()

    def _save_locked(self) -> None:
        encoded = json.dumps(self.state, indent=2)
        if self._redis is not None:
            self._redis.set(self.redis_key, encoded)
            return
        self.data_dir.mkdir(parents=True, exist_ok=True)
        tmp = self.state_file.with_suffix(".json.tmp")
        tmp.write_text(encoded, encoding="utf-8")
        os.replace(tmp, self.state_file)

    def _add_history_locked(self, device_id: str, device_name: str, event: str, detail: str = "") -> None:
        self.state["history"].insert(0, {
            "ts": _now(),
            "device_id": device_id,
            "device_name": device_name,
            "event": event,
            "detail": detail,
        })
        del self.state["history"][MAX_HISTORY:]

    def ensure_env_password(self, env_password: str | None, force: bool = False) -> None:
        if not env_password:
            return
        with self.lock:
            self._sync_from_remote_locked()
            if self.state["password_hash"] and not force:
                return
            salt, digest = _hash_password(env_password)
            self.state["password_salt"] = salt
            self.state["password_hash"] = digest
            if force:
                self.state["sessions"] = {}
            self._save_locked()

    def needs_setup(self) -> bool:
        with self.lock:
            self._sync_from_remote_locked()
            return not bool(self.state["password_hash"])

    def setup_password(self, password: str) -> tuple[bool, str, str]:
        if len(password) < 4:
            return False, "Password must be at least 4 characters", ""
        with self.lock:
            self._sync_from_remote_locked()
            if self.state["password_hash"]:
                return False, "Password is already configured", ""
            salt, digest = _hash_password(password)
            self.state["password_salt"] = salt
            self.state["password_hash"] = digest
            session_token = self._create_session_locked()
            self._save_locked()
            return True, "", session_token

    def check_rate_limit(self, client_ip: str) -> bool:
        now = _now()
        with self.lock:
            attempts = [t for t in self.login_failures.get(client_ip, []) if now - t < LOGIN_WINDOW_SEC]
            self.login_failures[client_ip] = attempts
            return len(attempts) < LOGIN_MAX_FAILS

    def record_login_failure(self, client_ip: str) -> None:
        now = _now()
        with self.lock:
            attempts = [t for t in self.login_failures.get(client_ip, []) if now - t < LOGIN_WINDOW_SEC]
            attempts.append(now)
            self.login_failures[client_ip] = attempts

    def login(self, password: str, client_ip: str) -> tuple[int, str, str]:
        if not self.check_rate_limit(client_ip):
            return 429, "Too many failed attempts. Wait 5 minutes.", ""
        with self.lock:
            self._sync_from_remote_locked()
            if not self.state["password_hash"]:
                return 400, "Initial password setup required", ""
            if not _verify_password(password, self.state["password_salt"], self.state["password_hash"]):
                pass
            else:
                self.login_failures.pop(client_ip, None)
                token = self._create_session_locked()
                self._save_locked()
                return 200, "", token
        self.record_login_failure(client_ip)
        return 401, "Incorrect password", ""

    def _create_session_locked(self) -> str:
        raw_token = secrets.token_urlsafe(32)
        exp = _now() + SESSION_DAYS * 86400
        self._prune_sessions_locked()
        self.state["sessions"][_hash_token(raw_token)] = {"expires_at": exp, "created_at": _now()}
        return raw_token

    def _prune_sessions_locked(self) -> None:
        now = _now()
        expired = [k for k, v in self.state["sessions"].items() if v.get("expires_at", 0) <= now]
        for k in expired:
            del self.state["sessions"][k]

    def is_authenticated(self, session_token: str | None) -> bool:
        if not session_token:
            return False
        h = _hash_token(session_token)
        with self.lock:
            self._sync_from_remote_locked()
            self._prune_sessions_locked()
            sess = self.state["sessions"].get(h)
            return bool(sess and sess.get("expires_at", 0) > _now())

    def logout(self, session_token: str | None) -> None:
        if not session_token:
            return
        h = _hash_token(session_token)
        with self.lock:
            self._sync_from_remote_locked()
            if h in self.state["sessions"]:
                del self.state["sessions"][h]
                self._save_locked()

    def change_password(self, current_pw: str, new_pw: str) -> tuple[bool, str]:
        if len(new_pw) < 4:
            return False, "New password must be at least 4 characters"
        with self.lock:
            self._sync_from_remote_locked()
            if not _verify_password(current_pw, self.state["password_salt"], self.state["password_hash"]):
                return False, "Current password is incorrect"
            salt, digest = _hash_password(new_pw)
            self.state["password_salt"] = salt
            self.state["password_hash"] = digest
            self._save_locked()
            return True, ""

    # --- TV Pairing ---

    def _prune_pairs_locked(self) -> None:
        now = _now()
        expired = [
            dev_id for dev_id, p in self.state["pending_pairs"].items()
            if now - p.get("created_at", 0) > PAIR_TTL_SEC
        ]
        for dev_id in expired:
            del self.state["pending_pairs"][dev_id]

    def request_pairing(self, device_id: str, device_name: str, pair_code: str) -> dict[str, Any]:
        device_id = (device_id or "").strip()[:64]
        device_name = (device_name or "Android TV").strip()[:80] or "Android TV"
        pair_code = (pair_code or "").strip()[:12]
        if not device_id or not pair_code:
            raise ValueError("device_id and pair_code are required")

        with self.lock:
            self._sync_from_remote_locked()
            self._prune_pairs_locked()
            if device_id not in self.state["pending_pairs"] and len(self.state["pending_pairs"]) >= MAX_PENDING_PAIRS:
                oldest = min(
                    self.state["pending_pairs"].items(),
                    key=lambda kv: kv[1].get("created_at", 0),
                )[0]
                del self.state["pending_pairs"][oldest]

            self.state["pending_pairs"][device_id] = {
                "device_id": device_id,
                "device_name": device_name,
                "pair_code": pair_code,
                "status": "pending",
                "created_at": _now(),
                "pickup_token": "",
            }
            self._save_locked()
        return {"status": "pending", "server_name": self.server_name}

    def get_pair_status(self, device_id: str, pair_code: str) -> dict[str, Any]:
        with self.lock:
            self._sync_from_remote_locked()
            self._prune_pairs_locked()
            p = self.state["pending_pairs"].get(device_id)
            if not p or not hmac.compare_digest(p.get("pair_code", ""), pair_code or ""):
                return {"status": "expired"}
            status = p.get("status", "pending")
            if status == "paired":
                return {
                    "status": "paired",
                    "device_token": p.get("pickup_token", ""),
                    "server_name": self.server_name,
                }
            return {"status": status}

    def approve_pairing(self, device_id: str, pair_code: str | None = None, custom_name: str | None = None) -> tuple[bool, str]:
        with self.lock:
            self._sync_from_remote_locked()
            self._prune_pairs_locked()
            p = self.state["pending_pairs"].get(device_id)
            if not p:
                return False, "Pairing request expired or not found"
            if pair_code and not hmac.compare_digest(p.get("pair_code", ""), pair_code.strip()):
                return False, "Pair code does not match"

            raw_token = secrets.token_hex(32)
            name = (custom_name or "").strip()[:80] or p.get("device_name", "Android TV")
            existing = self.state["tvs"].get(device_id, {})
            self.state["tvs"][device_id] = {
                "device_id": device_id,
                "device_name": name,
                "token_hash": _hash_token(raw_token),
                "paired_at": _now(),
                "last_seen": existing.get("last_seen", 0),
                "enabled": existing.get("enabled", True),
                "locked": existing.get("locked", False),
                "prompt_visible": False,
                "watched_ms": existing.get("watched_ms", 0),
                "limit_minutes": existing.get("limit_minutes", 30),
                "default_limit_minutes": existing.get("default_limit_minutes", 30),
                "remaining_ms": existing.get("remaining_ms", 1_800_000),
                "foreground_pkg": "",
                "pending_commands": [],
            }
            p["status"] = "paired"
            p["pickup_token"] = raw_token
            self._add_history_locked(device_id, name, "paired", "TV paired with WebApp")
            self._save_locked()
            return True, ""

    def reject_pairing(self, device_id: str) -> bool:
        with self.lock:
            self._sync_from_remote_locked()
            p = self.state["pending_pairs"].get(device_id)
            if not p:
                return False
            p["status"] = "rejected"
            p["pickup_token"] = ""
            self._save_locked()
            return True

    # --- TV Sync & Remote Commands ---

    def _auth_tv_locked(self, bearer_token: str) -> dict[str, Any] | None:
        if not bearer_token:
            return None
        incoming_hash = _hash_token(bearer_token)
        for tv in self.state["tvs"].values():
            if hmac.compare_digest(tv.get("token_hash", ""), incoming_hash):
                return tv
        return None

    def sync_tv(self, bearer_token: str, payload: dict[str, Any]) -> tuple[int, dict[str, Any]]:
        with self.lock:
            self._sync_from_remote_locked()
            tv = self._auth_tv_locked(bearer_token)
            if tv is None:
                return 401, {"ok": False, "error": "Unauthorized or unpaired device"}

            device_id = tv["device_id"]
            # Once TV uses its token, scrub any pickup token from pending_pairs
            pending_pair = self.state["pending_pairs"].get(device_id)
            if pending_pair and pending_pair.get("status") == "paired":
                del self.state["pending_pairs"][device_id]

            ack_ids = set(payload.get("ack_ids") or [])
            if ack_ids:
                tv["pending_commands"] = [
                    cmd for cmd in tv.get("pending_commands", [])
                    if cmd.get("id") not in ack_ids
                ]

            prev_locked = bool(tv.get("locked", False))
            prev_prompt = bool(tv.get("prompt_visible", False))

            tv["last_seen"] = _now()
            tv["enabled"] = bool(payload.get("enabled", True))
            tv["locked"] = bool(payload.get("locked", False))
            tv["prompt_visible"] = bool(payload.get("prompt_visible", False))
            tv["watched_ms"] = max(0, int(payload.get("watched_ms", 0)))
            tv["limit_minutes"] = max(1, int(payload.get("limit_minutes", 30)))
            tv["default_limit_minutes"] = max(1, int(payload.get("default_limit_minutes", tv["limit_minutes"])))
            tv["remaining_ms"] = max(0, int(payload.get("remaining_ms", 0)))
            tv["foreground_pkg"] = str(payload.get("foreground_pkg") or "")[:120]

            if (not prev_locked and tv["locked"]) or (not prev_prompt and tv["prompt_visible"] and tv["locked"]):
                self._add_history_locked(
                    device_id,
                    tv["device_name"],
                    "lock_requested",
                    "YouTube limit reached — waiting for approval",
                )
            elif prev_locked and not tv["locked"] and not ack_ids:
                self._add_history_locked(
                    device_id,
                    tv["device_name"],
                    "unlocked_on_tv",
                    "Unlocked with TV PIN",
                )

            cmds = list(tv.get("pending_commands", []))
            self._save_locked()
            return 200, {"ok": True, "commands": cmds}

    def queue_command(
        self,
        device_id: str,
        action: str,
        minutes: int = 0,
        enabled: bool = True,
    ) -> tuple[bool, str, dict[str, Any] | None]:
        allowed = {"approve", "deny", "lock_now", "set_limit", "set_enabled"}
        if action not in allowed:
            return False, "Unsupported command action", None

        with self.lock:
            self._sync_from_remote_locked()
            tv = self.state["tvs"].get(device_id)
            if not tv:
                return False, "TV not found", None

            cmd_id = "cmd_" + secrets.token_hex(8)
            cmd: dict[str, Any] = {
                "id": cmd_id,
                "action": action,
                "minutes": int(minutes) if minutes else 0,
                "enabled": bool(enabled),
                "by": "Parent",
                "created_at": _now(),
            }
            # Replace older queued command of the same mutually exclusive type to keep queue clean
            if action in {"approve", "deny", "lock_now"}:
                tv["pending_commands"] = [
                    c for c in tv.get("pending_commands", [])
                    if c.get("action") not in {"approve", "deny", "lock_now"}
                ]
            tv.setdefault("pending_commands", []).append(cmd)

            detail = ""
            if action == "approve":
                mins = cmd["minutes"] or tv.get("default_limit_minutes", 30)
                cmd["minutes"] = mins
                detail = f"Approved +{mins} min from WebApp"
            elif action == "deny":
                detail = "Denied & closed YouTube from WebApp"
            elif action == "lock_now":
                detail = "Locked YouTube from WebApp"
            elif action == "set_limit":
                detail = f"Default limit set to {cmd['minutes']} min"
            elif action == "set_enabled":
                detail = "Protection resumed" if enabled else "Protection paused"

            self._add_history_locked(device_id, tv["device_name"], action, detail)
            self._save_locked()
            return True, "", cmd

    def rename_tv(self, device_id: str, new_name: str) -> tuple[bool, str]:
        clean = (new_name or "").strip()[:80]
        if not clean:
            return False, "TV name cannot be empty"
        with self.lock:
            self._sync_from_remote_locked()
            tv = self.state["tvs"].get(device_id)
            if not tv:
                return False, "TV not found"
            tv["device_name"] = clean
            self._save_locked()
            return True, ""

    def unpair_tv(self, device_id: str) -> bool:
        with self.lock:
            self._sync_from_remote_locked()
            tv = self.state["tvs"].pop(device_id, None)
            if not tv:
                return False
            self._add_history_locked(device_id, tv.get("device_name", device_id), "unpaired", "Removed from WebApp")
            self._save_locked()
            return True

    def get_dashboard_snapshot(self) -> dict[str, Any]:
        with self.lock:
            self._sync_from_remote_locked()
            self._prune_pairs_locked()
            now = _now()
            tv_list = []
            for tv in self.state["tvs"].values():
                last_seen = int(tv.get("last_seen", 0))
                tv_list.append({
                    "device_id": tv["device_id"],
                    "device_name": tv.get("device_name", "Android TV"),
                    "paired_at": tv.get("paired_at", 0),
                    "last_seen": last_seen,
                    "online": (now - last_seen) <= 45 if last_seen > 0 else False,
                    "enabled": bool(tv.get("enabled", True)),
                    "locked": bool(tv.get("locked", False)),
                    "prompt_visible": bool(tv.get("prompt_visible", False)),
                    "watched_ms": int(tv.get("watched_ms", 0)),
                    "limit_minutes": int(tv.get("limit_minutes", 30)),
                    "default_limit_minutes": int(tv.get("default_limit_minutes", 30)),
                    "remaining_ms": int(tv.get("remaining_ms", 0)),
                    "foreground_pkg": tv.get("foreground_pkg", ""),
                    "pending_commands": [
                        {"id": c["id"], "action": c["action"], "minutes": c.get("minutes", 0)}
                        for c in tv.get("pending_commands", [])
                    ],
                })
            tv_list.sort(
                key=lambda t: (
                    "mi 43 inch" not in t["device_name"].lower().replace("-", " "),
                    not t["online"],
                    not t["prompt_visible"],
                    not t["locked"],
                    -t["last_seen"],
                    t["device_name"].lower(),
                )
            )

            pending_pairs = [
                {
                    "device_id": p["device_id"],
                    "device_name": p["device_name"],
                    "pair_code": p["pair_code"],
                    "created_at": p["created_at"],
                }
                for p in self.state["pending_pairs"].values()
                if p.get("status") == "pending"
            ]
            pending_pairs.sort(key=lambda p: -p["created_at"])

            return {
                "server_name": self.server_name,
                "now": now,
                "tvs": tv_list,
                "pending_pairs": pending_pairs,
                "history": list(self.state["history"][:30]),
            }


def make_handler(store: GuardStateStore):
    index_bytes = (STATIC_DIR / "index.html").read_bytes()

    class RequestHandler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def log_message(self, fmt: str, *args: Any) -> None:
            # Keep server logs clean; only print concise warnings/startup
            return

        def _client_ip(self) -> str:
            forwarded = self.headers.get("X-Forwarded-For", "").split(",")[0].strip()
            return forwarded or self.client_address[0]

        def _read_json(self) -> dict[str, Any]:
            length = int(self.headers.get("Content-Length", "0") or "0")
            if length <= 0:
                return {}
            if length > 65_536:
                raise ValueError("Payload too large")
            raw = self.rfile.read(length)
            data = json.loads(raw.decode("utf-8"))
            if not isinstance(data, dict):
                raise ValueError("JSON object expected")
            return data

        def _session_cookie(self) -> str | None:
            raw = self.headers.get("Cookie", "")
            if not raw:
                return None
            jar = cookies.SimpleCookie()
            jar.load(raw)
            morsel = jar.get("ytg_session")
            return morsel.value if morsel else None

        def _bearer_token(self) -> str:
            auth = self.headers.get("Authorization", "")
            if auth.lower().startswith("bearer "):
                return auth[7:].strip()
            return ""

        def _send_json(self, code: int, data: Any, extra_headers: dict[str, str] | None = None) -> None:
            body = json.dumps(data).encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Cache-Control", "no-store")
            if extra_headers:
                for k, v in extra_headers.items():
                    self.send_header(k, v)
            self.end_headers()
            self.wfile.write(body)

        def _send_html(self, body: bytes) -> None:
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(body)

        def _is_https(self) -> bool:
            proto = self.headers.get("X-Forwarded-Proto", "").split(",")[0].strip().lower()
            return proto == "https" or IS_VERCEL

        def _session_cookie_header(self, token: str, max_age: int) -> str:
            secure = "; Secure" if self._is_https() else ""
            return f"ytg_session={token}; Path=/; HttpOnly; SameSite=Lax; Max-Age={max_age}{secure}"

        def _require_auth(self) -> bool:
            if store.is_authenticated(self._session_cookie()):
                return True
            self._send_json(401, {"ok": False, "error": "Authentication required"})
            return False

        def do_GET(self) -> None:
            parsed = urlparse(self.path)
            path = parsed.path

            if path in {"/", "/index.html", "/api/index"}:
                self._send_html(index_bytes)
                return

            if path == "/api/health":
                self._send_json(200, {
                    "ok": True,
                    "service": "youtube-guard-web",
                    "storage_mode": store.storage_mode,
                    "persistent": store.storage_mode != "ephemeral_tmp",
                })
                return

            if path == "/api/auth/status":
                self._send_json(200, {
                    "authenticated": store.is_authenticated(self._session_cookie()),
                    "needs_setup": store.needs_setup(),
                    "server_name": store.server_name,
                    "storage_mode": store.storage_mode,
                    "persistent": store.storage_mode != "ephemeral_tmp",
                })
                return

            if path == "/api/tv/pair/status":
                qs = parse_qs(parsed.query)
                dev_id = (qs.get("device_id") or [""])[0]
                code = (qs.get("pair_code") or [""])[0]
                self._send_json(200, store.get_pair_status(dev_id, code))
                return

            if path == "/api/state":
                if not self._require_auth():
                    return
                self._send_json(200, store.get_dashboard_snapshot())
                return

            self._send_json(404, {"ok": False, "error": "Not found"})

        def do_POST(self) -> None:
            parsed = urlparse(self.path)
            path = parsed.path

            try:
                body = self._read_json()
            except ValueError as e:
                self._send_json(400, {"ok": False, "error": str(e)})
                return
            except Exception:
                self._send_json(400, {"ok": False, "error": "Invalid JSON body"})
                return

            if path == "/api/auth/setup":
                ok, err, token = store.setup_password(str(body.get("password", "")))
                if not ok:
                    self._send_json(400, {"ok": False, "error": err})
                    return
                cookie_hdr = self._session_cookie_header(token, SESSION_DAYS * 86400)
                self._send_json(200, {"ok": True}, {"Set-Cookie": cookie_hdr})
                return

            if path == "/api/auth/login":
                code, err, token = store.login(str(body.get("password", "")), self._client_ip())
                if code != 200:
                    self._send_json(code, {"ok": False, "error": err})
                    return
                cookie_hdr = self._session_cookie_header(token, SESSION_DAYS * 86400)
                self._send_json(200, {"ok": True}, {"Set-Cookie": cookie_hdr})
                return

            if path == "/api/auth/logout":
                store.logout(self._session_cookie())
                cookie_hdr = self._session_cookie_header("", 0)
                self._send_json(200, {"ok": True}, {"Set-Cookie": cookie_hdr})
                return

            if path == "/api/auth/change-password":
                if not self._require_auth():
                    return
                ok, err = store.change_password(
                    str(body.get("current_password", "")),
                    str(body.get("new_password", "")),
                )
                if not ok:
                    self._send_json(400, {"ok": False, "error": err})
                    return
                self._send_json(200, {"ok": True})
                return

            if path == "/api/tv/pair":
                try:
                    res = store.request_pairing(
                        str(body.get("device_id", "")),
                        str(body.get("device_name", "")),
                        str(body.get("pair_code", "")),
                    )
                    self._send_json(200, res)
                except ValueError as e:
                    self._send_json(400, {"ok": False, "error": str(e)})
                return

            if path == "/api/tv/sync":
                code, res = store.sync_tv(self._bearer_token(), body)
                self._send_json(code, res)
                return

            if path == "/api/pairs/approve":
                if not self._require_auth():
                    return
                ok, err = store.approve_pairing(
                    str(body.get("device_id", "")),
                    body.get("pair_code"),
                    body.get("custom_name"),
                )
                if not ok:
                    self._send_json(400, {"ok": False, "error": err})
                    return
                self._send_json(200, {"ok": True})
                return

            if path == "/api/pairs/reject":
                if not self._require_auth():
                    return
                ok = store.reject_pairing(str(body.get("device_id", "")))
                self._send_json(200 if ok else 404, {"ok": ok})
                return

            if path == "/api/tv/command":
                if not self._require_auth():
                    return
                ok, err, cmd = store.queue_command(
                    str(body.get("device_id", "")),
                    str(body.get("action", "")),
                    int(body.get("minutes", 0) or 0),
                    bool(body.get("enabled", True)),
                )
                if not ok:
                    self._send_json(400, {"ok": False, "error": err})
                    return
                self._send_json(200, {"ok": True, "command": cmd})
                return

            if path == "/api/tv/rename":
                if not self._require_auth():
                    return
                ok, err = store.rename_tv(str(body.get("device_id", "")), str(body.get("name", "")))
                if not ok:
                    self._send_json(400, {"ok": False, "error": err})
                    return
                self._send_json(200, {"ok": True})
                return

            if path == "/api/tv/unpair":
                if not self._require_auth():
                    return
                ok = store.unpair_tv(str(body.get("device_id", "")))
                self._send_json(200 if ok else 404, {"ok": ok})
                return

            self._send_json(404, {"ok": False, "error": "Not found"})

    return RequestHandler


class DiscoveryResponder(threading.Thread):
    """Replies to LAN UDP YTG_DISCOVER_V1 probes so the TV finds the local WebApp automatically."""

    def __init__(self, udp_port: int, http_port: int, server_name: str) -> None:
        super().__init__(daemon=True)
        self.udp_port = udp_port
        self.http_port = http_port
        self.server_name = server_name
        self._stop = threading.Event()
        self._ready = threading.Event()
        self.sock: socket.socket | None = None

    def start(self) -> None:
        super().start()
        self._ready.wait(timeout=2.0)

    def run(self) -> None:
        try:
            self.sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            self.sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            self.sock.bind(("0.0.0.0", self.udp_port))
            self.sock.settimeout(1.0)
        except OSError as exc:
            print(f"[discovery] UDP port {self.udp_port} unavailable ({exc}); manual IP entry still works.", flush=True)
            return
        finally:
            self._ready.set()

        payload = json.dumps({
            "service": "youtube-guard-web",
            "version": 1,
            "port": self.http_port,
            "name": self.server_name,
        }).encode("utf-8")

        while not self._stop.is_set():
            try:
                data, addr = self.sock.recvfrom(512)
                if data.strip() == DISCOVERY_MAGIC:
                    self.sock.sendto(payload, addr)
            except socket.timeout:
                continue
            except OSError:
                break

    def stop(self) -> None:
        self._stop.set()
        if self.sock:
            try:
                self.sock.close()
            except OSError:
                pass


def create_server(
    host: str = "0.0.0.0",
    port: int = DEFAULT_PORT,
    discovery_port: int = DEFAULT_DISCOVERY_PORT,
    data_dir: Path = DEFAULT_DATA_DIR,
    server_name: str = DEFAULT_SERVER_NAME,
    env_password: str | None = None,
    force_password: bool = False,
) -> tuple[ThreadingHTTPServer, DiscoveryResponder | None, GuardStateStore]:
    store = GuardStateStore(data_dir=data_dir, server_name=server_name)
    store.ensure_env_password(env_password, force=force_password)
    httpd = ThreadingHTTPServer((host, port), make_handler(store))
    actual_port = httpd.server_address[1]

    discovery: DiscoveryResponder | None = None
    if discovery_port > 0:
        discovery = DiscoveryResponder(discovery_port, actual_port, server_name)
        discovery.start()
    return httpd, discovery, store


def main() -> None:
    host = os.environ.get("YTG_HOST", "0.0.0.0")
    port = int(os.environ.get("YTG_PORT", str(DEFAULT_PORT)))
    discovery_port = int(os.environ.get("YTG_DISCOVERY_PORT", str(DEFAULT_DISCOVERY_PORT)))
    data_dir = Path(os.environ.get("YTG_DATA_DIR", str(DEFAULT_DATA_DIR)))
    server_name = os.environ.get("YTG_SERVER_NAME", DEFAULT_SERVER_NAME)
    env_pw = os.environ.get("YTG_PASSWORD")
    force_pw = os.environ.get("YTG_FORCE_PASSWORD", "").lower() in {"1", "true", "yes"}

    httpd, discovery, _ = create_server(
        host=host,
        port=port,
        discovery_port=discovery_port,
        data_dir=data_dir,
        server_name=server_name,
        env_password=env_pw,
        force_password=force_pw,
    )
    print(f"YouTube Guard WebApp listening on http://{host}:{port} (data: {data_dir})", flush=True)
    try:
        httpd.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        if discovery:
            discovery.stop()
        httpd.server_close()


if __name__ == "__main__":
    main()
