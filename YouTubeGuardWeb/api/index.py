"""Vercel Python serverless entrypoint for YouTube Guard WebApp."""

from __future__ import annotations

import os
import sys
from pathlib import Path

ROOT_DIR = Path(__file__).resolve().parent.parent
if str(ROOT_DIR) not in sys.path:
    sys.path.insert(0, str(ROOT_DIR))

import server  # noqa: E402

_store = server.GuardStateStore(
    data_dir=server.DEFAULT_DATA_DIR,
    server_name=server.DEFAULT_SERVER_NAME,
)
_store.ensure_env_password(
    os.environ.get("YTG_PASSWORD"),
    force=os.environ.get("YTG_FORCE_PASSWORD", "").lower() in {"1", "true", "yes"},
)

_BaseHandler = server.make_handler(_store)


class handler(_BaseHandler):
    """Vercel serverless BaseHTTPRequestHandler wrapper."""
