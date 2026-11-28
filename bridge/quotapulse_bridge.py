#!/usr/bin/env python3
"""
QuotaPulse Lightweight PC Bridge (zero external dependencies, Python 3.9+)

Collects 5-hour and weekly quota limits for:
  - Codex (reads ~/.codex/auth.json -> chatgpt.com/backend-api/wham/usage)
  - Claude Code (reads CLAUDE_SESSION_KEY or ~/.claude/.credentials.json / macOS Keychain)
  - Antigravity / agy (reads local Antigravity language_server RetrieveUserQuotaSummary)

Or proxies an existing CodexBar (`codexbar serve` / `codexbar dashboard`) instance.

Usage:
  python3 bridge/quotapulse_bridge.py --port 8765
  python3 bridge/quotapulse_bridge.py --port 8765 --token my-secret-token
  python3 bridge/quotapulse_bridge.py --port 8765 --codexbar-url http://127.0.0.1:8080
"""

from __future__ import annotations

import argparse
import datetime as dt
import http.server
import json
import os
import platform
import re
import secrets
import socket
import ssl
import subprocess
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple


CODEX_OAUTH_CLIENT_ID = "app_EMoamEEZ73f0CkXaXp7hrann"


def iso_now() -> str:
    return dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def http_json(
    url: str,
    method: str = "GET",
    headers: Optional[Dict[str, str]] = None,
    body: Optional[bytes] = None,
    timeout: float = 10.0,
    insecure_localhost: bool = False,
) -> Tuple[int, Any]:
    req = urllib.request.Request(url, data=body, headers=headers or {}, method=method)
    ctx = None
    if insecure_localhost and url.startswith("https://127.0.0.1"):
        ctx = ssl.create_default_context()
        ctx.check_hostname = False
        ctx.verify_mode = ssl.CERT_NONE
    try:
        with urllib.request.urlopen(req, timeout=timeout, context=ctx) as resp:
            raw = resp.read().decode("utf-8", errors="replace")
            return resp.status, json.loads(raw) if raw.strip() else {}
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", errors="replace") if e.fp else ""
        try:
            parsed = json.loads(raw)
        except Exception:
            parsed = {"raw": raw[:300]}
        return e.code, parsed
    except Exception as e:
        return 0, {"error": str(e)}


# ---------------------------------------------------------------------------
# Codex Collector
# ---------------------------------------------------------------------------

def collect_codex() -> Dict[str, Any]:
    auth_path = Path(os.environ.get("CODEX_HOME", Path.home() / ".codex")) / "auth.json"
    if not auth_path.exists():
        return {"id": "codex", "status": "NOT_CONFIGURED", "error": f"{auth_path} not found"}

    try:
        auth_data = json.loads(auth_path.read_text(encoding="utf-8"))
    except Exception as e:
        return {"id": "codex", "status": "ERROR", "error": f"Failed to read auth.json: {e}"}

    tokens = auth_data.get("tokens") or {}
    access_token = tokens.get("access_token") or auth_data.get("access_token")
    refresh_token = tokens.get("refresh_token") or auth_data.get("refresh_token")
    account_id = tokens.get("account_id")

    if not access_token:
        return {"id": "codex", "status": "UNAUTHENTICATED", "error": "No access_token in ~/.codex/auth.json"}

    def query(tok: str) -> Tuple[int, Any]:
        hdrs = {
            "Authorization": f"Bearer {tok}",
            "Accept": "application/json",
            "User-Agent": "QuotaPulseBridge/1.0",
        }
        if account_id:
            hdrs["ChatGPT-Account-Id"] = account_id
        return http_json("https://chatgpt.com/backend-api/wham/usage", headers=hdrs)

    code, data = query(access_token)
    if code == 401 and refresh_token:
        form = urllib.parse.urlencode(
            {
                "grant_type": "refresh_token",
                "client_id": CODEX_OAUTH_CLIENT_ID,
                "refresh_token": refresh_token,
            }
        ).encode("utf-8")
        rcode, rdata = http_json(
            "https://auth.openai.com/oauth/token",
            method="POST",
            headers={"Content-Type": "application/x-www-form-urlencoded"},
            body=form,
        )
        if rcode == 200 and isinstance(rdata, dict) and rdata.get("access_token"):
            access_token = rdata["access_token"]
            code, data = query(access_token)

    if code != 200 or not isinstance(data, dict):
        return {
            "id": "codex",
            "status": "UNAUTHENTICATED" if code in (401, 403) else "ERROR",
            "error": f"Codex usage HTTP {code}",
        }

    return normalize_codex_wham(data)


def normalize_codex_wham(data: Dict[str, Any]) -> Dict[str, Any]:
    rate_limit = data.get("rate_limit") or {}
    windows: List[Dict[str, Any]] = []
    now_sec = int(time.time())

    for slot in ("primary_window", "secondary_window"):
        w = rate_limit.get(slot)
        if not isinstance(w, dict) or w.get("used_percent") is None:
            continue
        dur = w.get("limit_window_seconds")
        if isinstance(dur, (int, float)) and dur <= 25200:
            kind, wid, label = "FIVE_HOUR", "codex_5h", "5시간"
        elif isinstance(dur, (int, float)) and 400000 <= dur <= 800000:
            kind, wid, label = "WEEKLY", "codex_weekly", "주간"
        else:
            kind = "FIVE_HOUR" if slot == "primary_window" else "WEEKLY"
            wid = f"codex_{slot}"
            label = "5시간" if kind == "FIVE_HOUR" else "주간"

        reset_at = w.get("reset_at")
        if not reset_at and isinstance(w.get("reset_after_seconds"), (int, float)):
            reset_at = now_sec + int(w["reset_after_seconds"])

        windows.append(
            {
                "id": wid,
                "label": label,
                "kind": kind,
                "usedPercent": max(0.0, min(100.0, float(w["used_percent"]))),
                "resetsAt": int(reset_at) * 1000 if reset_at else None,
            }
        )

    plan = data.get("plan_type")
    return {
        "id": "codex",
        "status": "OK" if windows else "ERROR",
        "plan": plan.capitalize() if isinstance(plan, str) else None,
        "account": data.get("email"),
        "source": "pc-bridge",
        "windows": windows,
        "updatedAt": iso_now(),
    }


# ---------------------------------------------------------------------------
# Claude Collector
# ---------------------------------------------------------------------------

def _read_claude_oauth_token() -> Optional[str]:
    env_tok = os.environ.get("CLAUDE_OAUTH_TOKEN")
    if env_tok:
        return env_tok.strip()

    creds_file = Path.home() / ".claude" / ".credentials.json"
    if creds_file.exists():
        try:
            d = json.loads(creds_file.read_text(encoding="utf-8"))
            tok = (d.get("claudeAiOauth") or {}).get("accessToken")
            if tok:
                return tok
        except Exception:
            pass

    if platform.system() == "Darwin":
        try:
            out = subprocess.check_output(
                ["security", "find-generic-password", "-s", "Claude Code-credentials", "-w"],
                stderr=subprocess.DEVNULL,
                timeout=3,
            ).decode("utf-8", errors="ignore")
            d = json.loads(out)
            tok = (d.get("claudeAiOauth") or {}).get("accessToken")
            if tok:
                return tok
        except Exception:
            pass

    return None


def collect_claude() -> Dict[str, Any]:
    session_key = os.environ.get("CLAUDE_SESSION_KEY", "").strip()
    if session_key:
        res = _collect_claude_web(session_key)
        if res.get("status") == "OK":
            return res

    oauth_token = _read_claude_oauth_token()
    if oauth_token:
        code, data = http_json(
            "https://api.anthropic.com/api/oauth/usage",
            headers={
                "Authorization": f"Bearer {oauth_token}",
                "anthropic-beta": "oauth-2025-04-20",
                "Accept": "application/json",
                "User-Agent": "claude-code/2.1.0",
            },
        )
        if code == 200 and isinstance(data, dict):
            return normalize_claude_usage(data, source="pc-bridge-oauth")
        return {
            "id": "claude",
            "status": "UNAUTHENTICATED" if code in (401, 403) else "ERROR",
            "error": f"Claude OAuth HTTP {code}",
        }

    return {
        "id": "claude",
        "status": "NOT_CONFIGURED",
        "error": "Set CLAUDE_SESSION_KEY or log in to Claude Code CLI",
    }


def _collect_claude_web(session_key: str) -> Dict[str, Any]:
    cookie = session_key if "sessionKey=" in session_key else f"sessionKey={session_key}"
    hdrs = {
        "Cookie": cookie,
        "Accept": "application/json",
        "Referer": "https://claude.ai/settings/usage",
        "User-Agent": "Mozilla/5.0",
    }
    code, orgs = http_json("https://claude.ai/api/organizations", headers=hdrs)
    if code != 200 or not isinstance(orgs, list) or not orgs:
        return {"id": "claude", "status": "ERROR", "error": f"Claude orgs HTTP {code}"}
    org_id = orgs[0].get("uuid") or orgs[0].get("id")
    if not org_id:
        return {"id": "claude", "status": "ERROR", "error": "Missing Claude org UUID"}
    ucode, udata = http_json(f"https://claude.ai/api/organizations/{org_id}/usage", headers=hdrs)
    if ucode != 200 or not isinstance(udata, dict):
        return {"id": "claude", "status": "ERROR", "error": f"Claude usage HTTP {ucode}"}
    return normalize_claude_usage(udata, source="pc-bridge-web")


def normalize_claude_usage(data: Dict[str, Any], source: str) -> Dict[str, Any]:
    windows: List[Dict[str, Any]] = []

    def add_bucket(key: str, wid: str, label: str, kind: str) -> None:
        bucket = data.get(key)
        if not isinstance(bucket, dict):
            return
        pct = bucket.get("utilization")
        if pct is None:
            pct = bucket.get("used_percentage")
        if pct is None:
            return
        windows.append(
            {
                "id": wid,
                "label": label,
                "kind": kind,
                "usedPercent": max(0.0, min(100.0, float(pct))),
                "resetsAt": bucket.get("resets_at"),
            }
        )

    add_bucket("five_hour", "claude_5h", "5시간", "FIVE_HOUR")
    add_bucket("seven_day", "claude_weekly", "주간", "WEEKLY")
    return {
        "id": "claude",
        "status": "OK" if windows else "ERROR",
        "source": source,
        "windows": windows,
        "updatedAt": iso_now(),
    }


# ---------------------------------------------------------------------------
# Antigravity (agy) Local Language Server Collector
# ---------------------------------------------------------------------------

def _discover_antigravity_servers() -> List[Tuple[int, str, Optional[int]]]:
    """Find running Antigravity / agy language_server PIDs and optional CSRF tokens."""
    if platform.system() == "Windows":
        return []
    try:
        out = subprocess.check_output(["ps", "-ax", "-o", "pid=,command="], timeout=3).decode(
            "utf-8", errors="ignore"
        )
    except Exception:
        return []

    found: List[Tuple[int, str, Optional[int]]] = []
    for line in out.splitlines():
        lower = line.lower()
        if "language_server" not in lower:
            continue
        if "antigravity" not in lower and "agy" not in lower:
            continue
        parts = line.strip().split(None, 1)
        if len(parts) < 2 or not parts[0].isdigit():
            continue
        pid = int(parts[0])
        cmd = parts[1]
        csrf_match = re.search(r"--csrf_token[=\s]+(\S+)", cmd)
        csrf = csrf_match.group(1) if csrf_match else ""
        ext_port_match = re.search(r"--extension_server_port[=\s]+(\d+)", cmd)
        ext_port = int(ext_port_match.group(1)) if ext_port_match else None
        found.append((pid, csrf, ext_port))
    return found


def _listening_ports_for_pid(pid: int) -> List[int]:
    ports: List[int] = []
    try:
        out = subprocess.check_output(
            ["lsof", "-nP", "-iTCP", "-sTCP:LISTEN", "-a", "-p", str(pid)],
            stderr=subprocess.DEVNULL,
            timeout=3,
        ).decode("utf-8", errors="ignore")
        for m in re.finditer(r":(\d+)\s+\(LISTEN\)", out):
            p = int(m.group(1))
            if p not in ports:
                ports.append(p)
    except Exception:
        pass
    return ports


def normalize_antigravity_summary(payload: Dict[str, Any]) -> Dict[str, Any]:
    """Normalize Antigravity RetrieveUserQuotaSummary or GetUserStatus into split Gemini + Claude/GPT windows."""
    windows: List[Dict[str, Any]] = []
    groups = payload.get("groups") or []

    for g_idx, g in enumerate(groups):
        if not isinstance(g, dict):
            continue
        raw_gname = str(g.get("displayName") or g.get("id") or "Gemini")
        group = "Claude/GPT" if any(k in raw_gname.lower() for k in ("claude", "gpt", "openai")) else "Gemini"
        for b_idx, b in enumerate(g.get("buckets") or []):
            if not isinstance(b, dict):
                continue
            rem_obj = b.get("remaining") if isinstance(b.get("remaining"), dict) else b
            frac = rem_obj.get("remainingFraction")
            if frac is None:
                continue
            used_pct = max(0.0, min(100.0, (1.0 - float(frac)) * 100.0))
            bid = str(b.get("bucketId") or f"b_{g_idx}_{b_idx}")
            bname = str(b.get("displayName") or bid)
            combined = f"{bid} {bname}".lower()
            kind = "WEEKLY" if ("week" in combined or "7d" in combined) else "FIVE_HOUR"
            label = f"{group} {'5h' if kind == 'FIVE_HOUR' else '주간'}"
            windows.append(
                {
                    "id": bid,
                    "label": label,
                    "group": group,
                    "kind": kind,
                    "usedPercent": round(used_pct, 2),
                    "resetsAt": b.get("resetTime") or b.get("resetsAt"),
                    "resetText": b.get("description"),
                }
            )

    # Legacy GetUserStatus fallback (cascadeModelConfigData)
    if not windows:
        configs = (
            (payload.get("userStatus") or {})
            .get("cascadeModelConfigData", {})
            .get("clientModelConfigs", [])
        )
        group_min: Dict[str, Tuple[float, Optional[str]]] = {}
        for cfg in configs:
            if not isinstance(cfg, dict):
                continue
            label = str(cfg.get("label") or cfg.get("modelOrAlias", {}).get("model", ""))
            if any(skip in label.lower() for skip in ("lite", "autocomplete", "image")):
                continue
            qinfo = cfg.get("quotaInfo") or {}
            frac = qinfo.get("remainingFraction")
            if frac is None:
                continue
            group = "Claude/GPT" if any(k in label.lower() for k in ("claude", "gpt")) else "Gemini"
            frac_f = max(0.0, min(1.0, float(frac)))
            prev = group_min.get(group)
            if prev is None or frac_f < prev[0]:
                group_min[group] = (frac_f, qinfo.get("resetTime"))
        for group, (frac_f, reset_t) in group_min.items():
            windows.append(
                {
                    "id": f"agy_{group.lower().replace('/', '_')}_5h",
                    "label": f"{group} 5h",
                    "group": group,
                    "kind": "FIVE_HOUR",
                    "usedPercent": round((1.0 - frac_f) * 100.0, 2),
                    "resetsAt": reset_t,
                }
            )

    return {
        "id": "antigravity",
        "status": "OK" if windows else "ERROR",
        "source": "agy-local",
        "windows": windows,
        "updatedAt": iso_now(),
    }


def collect_antigravity() -> Dict[str, Any]:
    servers = _discover_antigravity_servers()
    if not servers:
        return {
            "id": "antigravity",
            "status": "NOT_CONFIGURED",
            "error": "Antigravity (agy) local server not running",
        }

    req_body = json.dumps(
        {
            "metadata": {
                "ideName": "antigravity",
                "extensionName": "antigravity",
                "locale": "en",
                "ideVersion": "unknown",
            }
        }
    ).encode("utf-8")

    for pid, csrf, ext_port in servers:
        ports = _listening_ports_for_pid(pid)
        if ext_port and ext_port not in ports:
            ports.append(ext_port)
        headers = {
            "Content-Type": "application/json",
            "Connect-Protocol-Version": "1",
        }
        if csrf:
            headers["X-Codeium-Csrf-Token"] = csrf

        for port in ports:
            for scheme in ("https", "http"):
                for rpc in ("RetrieveUserQuotaSummary", "GetUserStatus"):
                    url = f"{scheme}://127.0.0.1:{port}/exa.language_server_pb.LanguageServerService/{rpc}"
                    code, data = http_json(
                        url,
                        method="POST",
                        headers=headers,
                        body=req_body,
                        timeout=3.0,
                        insecure_localhost=True,
                    )
                    if code == 200 and isinstance(data, dict):
                        normalized = normalize_antigravity_summary(data)
                        if normalized["status"] == "OK":
                            return normalized

    return {
        "id": "antigravity",
        "status": "ERROR",
        "error": "Could not read quota from local Antigravity server",
    }


# ---------------------------------------------------------------------------
# Bridge Server & Caching
# ---------------------------------------------------------------------------

class QuotaCache:
    def __init__(self, ttl_seconds: int = 60, codexbar_url: Optional[str] = None, codexbar_token: str = ""):
        self.ttl = max(10, ttl_seconds)
        self.codexbar_url = codexbar_url.rstrip("/") if codexbar_url else None
        self.codexbar_token = codexbar_token
        self._lock = threading.Lock()
        self._cached: Optional[Dict[str, Any]] = None
        self._cached_at: float = 0.0

    def get_snapshot(self, force: bool = False) -> Dict[str, Any]:
        with self._lock:
            if not force and self._cached is not None and (time.time() - self._cached_at) < self.ttl:
                return self._cached

        if self.codexbar_url:
            snap = self._fetch_from_codexbar()
        else:
            snap = {
                "schemaVersion": 1,
                "generatedAt": iso_now(),
                "providers": [
                    collect_codex(),
                    collect_claude(),
                    collect_antigravity(),
                ],
            }

        with self._lock:
            self._cached = snap
            self._cached_at = time.time()
        return snap

    def _fetch_from_codexbar(self) -> Dict[str, Any]:
        hdrs = {"Accept": "application/json"}
        if self.codexbar_token:
            hdrs["Authorization"] = f"Bearer {self.codexbar_token}"
        for path in ("/dashboard/v1/snapshot", "/usage"):
            code, data = http_json(f"{self.codexbar_url}{path}", headers=hdrs, timeout=15.0)
            if code == 200:
                if isinstance(data, list):
                    return {"schemaVersion": 1, "generatedAt": iso_now(), "providers": data}
                if isinstance(data, dict):
                    return data
        return {
            "schemaVersion": 1,
            "generatedAt": iso_now(),
            "providers": [],
            "error": f"Failed to fetch from CodexBar at {self.codexbar_url}",
        }


def make_handler(cache: QuotaCache, bearer_token: str):
    class BridgeHandler(http.server.BaseHTTPRequestHandler):
        def _send_json(self, code: int, payload: Any) -> None:
            body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Cache-Control", "no-store")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def _authorized(self) -> bool:
            if not bearer_token:
                return True
            auth = self.headers.get("Authorization", "")
            return secrets.compare_digest(auth, f"Bearer {bearer_token}")

        def do_GET(self) -> None:
            parsed = urllib.parse.urlparse(self.path)
            if parsed.path == "/health":
                self._send_json(200, {"status": "ok", "service": "quotapulse-bridge", "version": "1.0.0"})
                return

            if parsed.path in ("/api/v1/quota", "/dashboard/v1/snapshot"):
                if not self._authorized():
                    self._send_json(401, {"error": "Unauthorized"})
                    return
                qs = urllib.parse.parse_qs(parsed.query)
                force = qs.get("refresh", ["0"])[0] in ("1", "true")
                self._send_json(200, cache.get_snapshot(force=force))
                return

            self._send_json(404, {"error": "Not found"})

        def log_message(self, format: str, *args: Any) -> None:
            print(f"[{iso_now()}] {self.address_string()} - {format % args}")

    return BridgeHandler


def detect_local_ip() -> str:
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("8.8.8.8", 80))
        ip = s.getsockname()[0]
        s.close()
        return ip
    except Exception:
        return "127.0.0.1"


def main() -> None:
    parser = argparse.ArgumentParser(description="QuotaPulse lightweight PC bridge for Android widget")
    parser.add_argument("--host", default="0.0.0.0", help="Bind host (default: 0.0.0.0)")
    parser.add_argument("--port", type=int, default=8765, help="Bind port (default: 8765)")
    parser.add_argument("--token", default="", help="Static Bearer token (auto-generated if omitted)")
    parser.add_argument("--no-auth", action="store_true", help="Disable Bearer token check (trusted LAN/Tailscale only)")
    parser.add_argument("--ttl", type=int, default=60, help="Cache TTL in seconds (default: 60)")
    parser.add_argument("--codexbar-url", default="", help="Optional CodexBar serve URL (e.g. http://127.0.0.1:8080)")
    parser.add_argument("--codexbar-token", default="", help="Optional CodexBar dashboard Bearer token")
    args = parser.parse_args()

    token = "" if args.no_auth else (args.token or secrets.token_urlsafe(24))
    cache = QuotaCache(
        ttl_seconds=args.ttl,
        codexbar_url=args.codexbar_url or None,
        codexbar_token=args.codexbar_token,
    )
    handler = make_handler(cache, token)
    server = http.server.ThreadingHTTPServer((args.host, args.port), handler)

    local_ip = detect_local_ip()
    print("=" * 60)
    print("  QuotaPulse PC Bridge is running!")
    print(f"  LAN URL : http://{local_ip}:{args.port}")
    print(f"  Endpoint: http://{local_ip}:{args.port}/api/v1/quota")
    if token:
        print(f"  Bearer Token: {token}")
    else:
        print("  Auth: DISABLED (--no-auth)")
    if args.codexbar_url:
        print(f"  Upstream: CodexBar ({args.codexbar_url})")
    else:
        print("  Mode: Local collectors (Codex + Claude + Antigravity)")
    print("=" * 60)

    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nShutting down QuotaPulse Bridge...")
        server.server_close()


if __name__ == "__main__":
    main()
