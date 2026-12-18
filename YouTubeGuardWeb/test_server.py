import http.cookiejar
import json
import socket
import tempfile
import threading
import unittest
import urllib.error
import urllib.request
from pathlib import Path

import server


class HttpHelper:
    def __init__(self, base_url: str) -> None:
        self.base_url = base_url
        self.cj = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.cj))

    def request(
        self,
        method: str,
        path: str,
        body: dict | None = None,
        bearer: str | None = None,
    ) -> tuple[int, dict]:
        data = None if body is None else json.dumps(body).encode("utf-8")
        headers = {"Accept": "application/json"}
        if data is not None:
            headers["Content-Type"] = "application/json"
        if bearer:
            headers["Authorization"] = f"Bearer {bearer}"
        req = urllib.request.Request(self.base_url + path, data=data, headers=headers, method=method)
        try:
            with self.opener.open(req, timeout=5) as resp:
                raw = resp.read().decode("utf-8")
                return resp.status, json.loads(raw) if raw else {}
        except urllib.error.HTTPError as e:
            try:
                raw = e.read().decode("utf-8")
                return e.code, json.loads(raw) if raw else {}
            finally:
                e.close()

    def get_text(self, path: str) -> tuple[int, str]:
        req = urllib.request.Request(self.base_url + path, method="GET")
        with self.opener.open(req, timeout=5) as resp:
            return resp.status, resp.read().decode("utf-8")


class YouTubeGuardWebTests(unittest.TestCase):
    def setUp(self) -> None:
        self.tmpdir = tempfile.TemporaryDirectory()
        self.data_dir = Path(self.tmpdir.name)
        self.httpd, self.discovery, self.store = server.create_server(
            host="127.0.0.1",
            port=0,
            discovery_port=0,
            data_dir=self.data_dir,
            server_name="Test WebApp",
        )
        self.thread = threading.Thread(target=self.httpd.serve_forever, daemon=True)
        self.thread.start()
        port = self.httpd.server_address[1]
        self.base_url = f"http://127.0.0.1:{port}"
        self.client = HttpHelper(self.base_url)

    def tearDown(self) -> None:
        if self.discovery:
            self.discovery.stop()
        self.httpd.shutdown()
        self.httpd.server_close()
        self.tmpdir.cleanup()

    def test_serves_html_and_health(self) -> None:
        code, html = self.client.get_text("/")
        self.assertEqual(code, 200)
        self.assertIn("YouTube Guard", html)
        code, health = self.client.request("GET", "/api/health")
        self.assertEqual(code, 200)
        self.assertTrue(health["ok"])

    def test_first_run_setup_login_and_auth_gate(self) -> None:
        code, st = self.client.request("GET", "/api/auth/status")
        self.assertEqual(code, 200)
        self.assertFalse(st["authenticated"])
        self.assertTrue(st["needs_setup"])

        # Protected endpoints require auth
        code, _ = self.client.request("GET", "/api/state")
        self.assertEqual(code, 401)

        # Too-short password rejected
        code, err = self.client.request("POST", "/api/auth/setup", {"password": "12"})
        self.assertEqual(code, 400)
        self.assertFalse(err["ok"])

        # Setup succeeds and authenticates cookie
        code, res = self.client.request("POST", "/api/auth/setup", {"password": "parent-pass"})
        self.assertEqual(code, 200)
        self.assertTrue(res["ok"])

        code, st2 = self.client.request("GET", "/api/auth/status")
        self.assertEqual(code, 200)
        self.assertTrue(st2["authenticated"])
        self.assertFalse(st2["needs_setup"])

        # Second setup attempt rejected
        code, _ = self.client.request("POST", "/api/auth/setup", {"password": "other"})
        self.assertEqual(code, 400)

        # Logout & login with wrong vs right password
        code, _ = self.client.request("POST", "/api/auth/logout", {})
        self.assertEqual(code, 200)
        code, _ = self.client.request("GET", "/api/state")
        self.assertEqual(code, 401)

        code, _ = self.client.request("POST", "/api/auth/login", {"password": "wrong"})
        self.assertEqual(code, 401)

        code, _ = self.client.request("POST", "/api/auth/login", {"password": "parent-pass"})
        self.assertEqual(code, 200)

        # Change password
        code, _ = self.client.request("POST", "/api/auth/change-password", {
            "current_password": "wrong",
            "new_password": "new-pass",
        })
        self.assertEqual(code, 400)
        code, _ = self.client.request("POST", "/api/auth/change-password", {
            "current_password": "parent-pass",
            "new_password": "new-pass",
        })
        self.assertEqual(code, 200)

    def test_login_rate_limiting(self) -> None:
        self.store.ensure_env_password("good-pass")
        for _ in range(server.LOGIN_MAX_FAILS):
            code, _ = self.client.request("POST", "/api/auth/login", {"password": "bad"})
            self.assertEqual(code, 401)
        code, _ = self.client.request("POST", "/api/auth/login", {"password": "good-pass"})
        self.assertEqual(code, 429)

    def test_full_pairing_and_approval_flow(self) -> None:
        code, _ = self.client.request("POST", "/api/auth/setup", {"password": "secret"})
        self.assertEqual(code, 200)

        tv = HttpHelper(self.base_url)
        # 1. TV requests pairing
        code, res = tv.request("POST", "/api/tv/pair", {
            "device_id": "tv_abc123",
            "device_name": "Living Room MiTV",
            "pair_code": "482910",
        })
        self.assertEqual(code, 200)
        self.assertEqual(res["status"], "pending")

        # 2. TV polls while pending
        code, st = tv.request("GET", "/api/tv/pair/status?device_id=tv_abc123&pair_code=482910")
        self.assertEqual(code, 200)
        self.assertEqual(st["status"], "pending")

        # 3. Parent sees pending pair in WebApp and approves
        code, dash = self.client.request("GET", "/api/state")
        self.assertEqual(code, 200)
        self.assertEqual(len(dash["pending_pairs"]), 1)
        self.assertEqual(dash["pending_pairs"][0]["pair_code"], "482910")

        code, _ = self.client.request("POST", "/api/pairs/approve", {
            "device_id": "tv_abc123",
            "pair_code": "482910",
            "custom_name": "Family Room TV",
        })
        self.assertEqual(code, 200)

        # 4. TV receives token
        code, st = tv.request("GET", "/api/tv/pair/status?device_id=tv_abc123&pair_code=482910")
        self.assertEqual(code, 200)
        self.assertEqual(st["status"], "paired")
        token = st["device_token"]
        self.assertTrue(len(token) >= 32)

        # 5. Unauthorized sync fails
        code, _ = tv.request("POST", "/api/tv/sync", {"locked": True}, bearer="bad-token")
        self.assertEqual(code, 401)

        # 6. TV syncs locked=True, prompt_visible=True (30 min limit reached)
        code, sync_res = tv.request("POST", "/api/tv/sync", {
            "device_id": "tv_abc123",
            "device_name": "Living Room MiTV",
            "enabled": True,
            "locked": True,
            "prompt_visible": True,
            "watched_ms": 1_800_000,
            "limit_minutes": 30,
            "default_limit_minutes": 30,
            "remaining_ms": 0,
            "foreground_pkg": "com.google.android.youtube.tv",
        }, bearer=token)
        self.assertEqual(code, 200)
        self.assertEqual(sync_res["commands"], [])

        # Pickup token scrubbed from pending_pairs
        code, st_after = tv.request("GET", "/api/tv/pair/status?device_id=tv_abc123&pair_code=482910")
        self.assertEqual(st_after["status"], "expired")

        # 7. Parent approves +15 minutes in WebApp
        code, cmd_res = self.client.request("POST", "/api/tv/command", {
            "device_id": "tv_abc123",
            "action": "approve",
            "minutes": 15,
        })
        self.assertEqual(code, 200)
        cmd_id = cmd_res["command"]["id"]

        # 8. TV polls sync -> gets approve command
        code, sync_res = tv.request("POST", "/api/tv/sync", {
            "enabled": True,
            "locked": True,
            "prompt_visible": True,
            "watched_ms": 1_800_000,
            "limit_minutes": 30,
            "remaining_ms": 0,
        }, bearer=token)
        self.assertEqual(code, 200)
        self.assertEqual(len(sync_res["commands"]), 1)
        self.assertEqual(sync_res["commands"][0]["action"], "approve")
        self.assertEqual(sync_res["commands"][0]["minutes"], 15)

        # 9. TV acks command and reports unlocked
        code, sync_res2 = tv.request("POST", "/api/tv/sync", {
            "enabled": True,
            "locked": False,
            "prompt_visible": False,
            "watched_ms": 0,
            "limit_minutes": 15,
            "remaining_ms": 900_000,
            "ack_ids": [cmd_id],
        }, bearer=token)
        self.assertEqual(code, 200)
        self.assertEqual(sync_res2["commands"], [])

        # 10. Parent sends set_limit, set_enabled, lock_now, and rename
        code, _ = self.client.request("POST", "/api/tv/command", {
            "device_id": "tv_abc123",
            "action": "set_limit",
            "minutes": 45,
        })
        self.assertEqual(code, 200)
        code, _ = self.client.request("POST", "/api/tv/command", {
            "device_id": "tv_abc123",
            "action": "set_enabled",
            "enabled": False,
        })
        self.assertEqual(code, 200)
        code, _ = self.client.request("POST", "/api/tv/rename", {
            "device_id": "tv_abc123",
            "name": "Kids Room TV",
        })
        self.assertEqual(code, 200)

        code, sync_res3 = tv.request("POST", "/api/tv/sync", {
            "enabled": True,
            "locked": False,
        }, bearer=token)
        self.assertEqual(code, 200)
        self.assertEqual([c["action"] for c in sync_res3["commands"]], ["set_limit", "set_enabled"])

        # WebApp state reflects updated name & history
        code, dash = self.client.request("GET", "/api/state")
        self.assertEqual(code, 200)
        self.assertEqual(dash["tvs"][0]["device_name"], "Kids Room TV")
        self.assertTrue(any(h["event"] == "approve" for h in dash["history"]))

        # 11. Unpair revokes token immediately
        code, _ = self.client.request("POST", "/api/tv/unpair", {"device_id": "tv_abc123"})
        self.assertEqual(code, 200)
        code, _ = tv.request("POST", "/api/tv/sync", {"locked": False}, bearer=token)
        self.assertEqual(code, 401)

    def test_reject_pairing(self) -> None:
        self.client.request("POST", "/api/auth/setup", {"password": "secret"})
        tv = HttpHelper(self.base_url)
        tv.request("POST", "/api/tv/pair", {
            "device_id": "tv_bad",
            "device_name": "Unknown TV",
            "pair_code": "111222",
        })
        code, _ = self.client.request("POST", "/api/pairs/reject", {"device_id": "tv_bad"})
        self.assertEqual(code, 200)
        code, st = tv.request("GET", "/api/tv/pair/status?device_id=tv_bad&pair_code=111222")
        self.assertEqual(code, 200)
        self.assertEqual(st["status"], "rejected")

    def test_udp_discovery(self) -> None:
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        sock.bind(("127.0.0.1", 0))
        udp_port = sock.getsockname()[1]
        sock.close()

        responder = server.DiscoveryResponder(udp_port, 8765, "Home WebApp")
        responder.start()
        try:
            probe = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            probe.settimeout(2.0)
            probe.sendto(server.DISCOVERY_MAGIC, ("127.0.0.1", udp_port))
            data, _ = probe.recvfrom(1024)
            probe.close()
            obj = json.loads(data.decode("utf-8"))
            self.assertEqual(obj["service"], "youtube-guard-web")
            self.assertEqual(obj["port"], 8765)
            self.assertEqual(obj["name"], "Home WebApp")
        finally:
            responder.stop()

    def test_persistence_across_restart(self) -> None:
        self.store.ensure_env_password("boot-pass")
        reloaded = server.GuardStateStore(self.data_dir, "Test WebApp")
        self.assertFalse(reloaded.needs_setup())
        code, _, _ = reloaded.login("boot-pass", "127.0.0.1")
        self.assertEqual(code, 200)

    def test_redis_rest_backend_syncs_across_instances(self) -> None:
        from http.server import BaseHTTPRequestHandler, HTTPServer

        kv_data: dict[str, str] = {}

        class MockRedisHandler(BaseHTTPRequestHandler):
            def log_message(self, fmt, *args):
                return

            def do_POST(self):
                if self.headers.get("Authorization") != "Bearer test-token":
                    self.send_response(401)
                    self.end_headers()
                    return
                length = int(self.headers.get("Content-Length", "0"))
                cmd = json.loads(self.rfile.read(length).decode("utf-8"))
                op = cmd[0]
                if op == "GET":
                    res = kv_data.get(cmd[1])
                elif op == "SET":
                    kv_data[cmd[1]] = cmd[2]
                    res = "OK"
                else:
                    res = None
                body = json.dumps({"result": res}).encode("utf-8")
                self.send_response(200)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)

        redis_srv = HTTPServer(("127.0.0.1", 0), MockRedisHandler)
        t = threading.Thread(target=redis_srv.serve_forever, daemon=True)
        t.start()
        try:
            url = f"http://127.0.0.1:{redis_srv.server_address[1]}"
            s1 = server.GuardStateStore(self.data_dir, "Cloud", redis_url=url, redis_token="test-token")
            s2 = server.GuardStateStore(self.data_dir, "Cloud", redis_url=url, redis_token="test-token")
            self.assertEqual(s1.storage_mode, "redis")
            ok, err, _ = s1.setup_password("cloud-pass")
            self.assertTrue(ok, err)

            # Second instance sees password and pairing updates via Redis
            self.assertFalse(s2.needs_setup())
            s1.request_pairing("tv_cloud", "Cloud TV", "654321")
            ok, err = s2.approve_pairing("tv_cloud", "654321")
            self.assertTrue(ok, err)
            st = s1.get_pair_status("tv_cloud", "654321")
            self.assertEqual(st["status"], "paired")
        finally:
            redis_srv.shutdown()
            redis_srv.server_close()

    def test_tv_list_sorted_online_first(self) -> None:
        now = server._now()
        with self.store.lock:
            self.store.state["tvs"] = {
                "tv_mi_43_offline": {
                    "device_id": "tv_mi_43_offline",
                    "device_name": "Mi 43 Inch TV",
                    "token_hash": "h0",
                    "paired_at": now - 500,
                    "last_seen": 0,
                    "enabled": True,
                    "locked": False,
                    "prompt_visible": False,
                },
                "tv_offline_locked": {
                    "device_id": "tv_offline_locked",
                    "device_name": "Alpha Offline Locked",
                    "token_hash": "h1",
                    "paired_at": now - 500,
                    "last_seen": now - 120,
                    "enabled": True,
                    "locked": True,
                    "prompt_visible": True,
                },
                "tv_online_idle": {
                    "device_id": "tv_online_idle",
                    "device_name": "Zeta Online Idle",
                    "token_hash": "h2",
                    "paired_at": now - 500,
                    "last_seen": now - 5,
                    "enabled": True,
                    "locked": False,
                    "prompt_visible": False,
                },
                "tv_online_prompt": {
                    "device_id": "tv_online_prompt",
                    "device_name": "Beta Online Prompt",
                    "token_hash": "h3",
                    "paired_at": now - 500,
                    "last_seen": now - 10,
                    "enabled": True,
                    "locked": True,
                    "prompt_visible": True,
                },
                "tv_offline_older": {
                    "device_id": "tv_offline_older",
                    "device_name": "Always Offline",
                    "token_hash": "h4",
                    "paired_at": now - 500,
                    "last_seen": 0,
                    "enabled": True,
                    "locked": False,
                    "prompt_visible": False,
                },
            }

        snap = self.store.get_dashboard_snapshot()
        self.assertEqual(
            [t["device_id"] for t in snap["tvs"]],
            [
                "tv_mi_43_offline",
                "tv_online_prompt",
                "tv_online_idle",
                "tv_offline_locked",
                "tv_offline_older",
            ],
        )


if __name__ == "__main__":
    unittest.main()
