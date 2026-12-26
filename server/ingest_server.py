#!/usr/bin/env python3
import datetime
import gzip
import hmac
import json
import os
import re
import secrets
import ssl
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import zlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

KEY = os.environ.get("CL_KEY", "")
CERT = os.environ.get("CL_CERT", "/etc/containerlogger/server.crt")
PRIVKEY = os.environ.get("CL_PRIVKEY", "/etc/containerlogger/server.key")
DIR = os.environ.get("CL_DIR", "/var/lib/containerlogger/incoming")
PORT = int(os.environ.get("CL_PORT", "8443"))
KEEP = int(os.environ.get("CL_KEEP", "5"))
COLLECTIVE = os.environ.get("CL_COLLECTIVE", "/var/lib/containerlogger/merged/collective.json")
SPOTS_DIR = os.environ.get("CL_SPOTS_DIR", "/var/lib/containerlogger/incoming_spots")
SPOTS_OUT = os.environ.get("CL_SPOTS_OUT", "/var/lib/containerlogger/merged/container_spots.json")
LATEST = os.environ.get("CL_LATEST", "/var/lib/containerlogger/latest.json")
HASJOINED = os.environ.get("CL_HASJOINED", "https://sessionserver.mojang.com/session/minecraft/hasJoined")
BANNED = os.environ.get("CL_BANNED", "/etc/containerlogger/banned.txt")
ACCOUNTS_LOG = os.environ.get("CL_ACCOUNTS_LOG", "/var/lib/containerlogger/accounts.log")
ALLOW_LEGACY = os.environ.get("CL_ALLOW_LEGACY", "") == "1"

MAX_COMPRESSED = 20 * 1024 * 1024
MAX_RAW = 120 * 1024 * 1024
MIN_INTERVAL = 30
PER_IP_PER_HOUR = 40
KINDS = {"meta", "raid", "search", "item", "icon"}
KEY_RE = re.compile(r"^key/[a-z0-9_/]{1,60}$")
FORMAT = 5
IGN_RE = re.compile(r"^[A-Za-z0-9_]{1,16}$")

SPOT_MAX_COMPRESSED = 2 * 1024 * 1024
SPOT_MAX_RAW = 8 * 1024 * 1024
SPOT_PER_INSTALL_PER_HOUR = 20
SPOT_PER_IP_PER_HOUR = 60
INSTALL_RE = re.compile(r"^[0-9a-f-]{32,36}$")
RAID_RE = re.compile(r"^[0-9a-f-]{32,36}$")
MAP_RE = re.compile(r"^[a-z0-9]{1,24}$")

_lock = threading.Lock()
_spot_hits = {}
_last_ign = {}
_ip_hits = {}
_get_hits = {}
GET_PER_IP_PER_HOUR = 120

SESSION_TTL = 12 * 3600
CHALLENGE_TTL = 120
AUTH_PER_IP_PER_HOUR = 30
AUTH_MAX_BODY = 1024
UUID_RE = re.compile(r"^[0-9a-f]{32}$")
_challenges = {}
_sessions = {}
_auth_hits = {}
_banned = {"mtime": None, "ids": set()}


def server_id():
    n = int.from_bytes(os.urandom(20), "big", signed=True)
    return format(n, "x") if n >= 0 else "-" + format(-n, "x")


def prune(now):
    for sid in [k for k, v in _challenges.items() if now - v[1] > CHALLENGE_TTL]:
        del _challenges[sid]
    for tok in [k for k, v in _sessions.items() if v[2] < now]:
        del _sessions[tok]


def auth_rate_ok(ip):
    now = time.time()
    with _lock:
        hits = [t for t in _auth_hits.get(ip, []) if now - t < 3600]
        if len(hits) >= AUTH_PER_IP_PER_HOUR:
            _auth_hits[ip] = hits
            return False
        hits.append(now)
        _auth_hits[ip] = hits
    return True


def is_banned(uuid):
    try:
        mtime = os.stat(BANNED).st_mtime_ns
    except OSError:
        return False
    with _lock:
        if _banned["mtime"] != mtime:
            ids = set()
            with open(BANNED, encoding="utf-8", errors="replace") as fh:
                for line in fh:
                    v = line.split("#", 1)[0].strip().replace("-", "").lower()
                    if v:
                        ids.add(v)
            _banned["mtime"], _banned["ids"] = mtime, ids
        return uuid in _banned["ids"]


def has_joined(name, sid):
    url = HASJOINED + "?" + urllib.parse.urlencode({"username": name, "serverId": sid})
    with urllib.request.urlopen(url, timeout=10) as res:
        if res.status != 200:
            return None
        o = json.loads(res.read(65536).decode("utf-8", "replace"))
    uuid, real = str(o.get("id", "")).replace("-", "").lower(), o.get("name")
    if not UUID_RE.match(uuid) or not isinstance(real, str) or not IGN_RE.match(real):
        return None
    return uuid, real


def session_of(headers):
    auth = headers.get("Authorization", "")
    if not auth.startswith("Bearer "):
        return None
    tok = auth[7:].strip()
    now = time.time()
    with _lock:
        s = _sessions.get(tok)
        if not s or s[2] < now:
            return None
    if is_banned(s[0]):
        return None
    return s


def note_account(uuid, name, what):
    try:
        with _lock, open(ACCOUNTS_LOG, "a", encoding="utf-8") as fh:
            fh.write("%s %s %s %s\n" % (time.strftime("%F %T"), uuid, name, what))
    except OSError:
        pass


def rate_ok(ip, who):
    now = time.time()
    with _lock:
        if now - _last_ign.get(who.lower(), 0) < MIN_INTERVAL:
            return False
        hits = [t for t in _ip_hits.get(ip, []) if now - t < 3600]
        if len(hits) >= PER_IP_PER_HOUR:
            _ip_hits[ip] = hits
            return False
        hits.append(now)
        _ip_hits[ip] = hits
        _last_ign[who.lower()] = now
    return True


def validate(raw):
    searches = 0
    first = True
    for line in raw.decode("utf-8", "replace").split("\n"):
        if not line.strip():
            continue
        try:
            o = json.loads(line)
        except ValueError:
            return "bad"
        if not isinstance(o, dict):
            return "bad"
        if first:
            first = False
            if o.get("k") != "meta" or o.get("v") != FORMAT:
                return "old"
            continue
        if o.get("k") not in KINDS:
            return "bad"
        if o["k"] == "search":
            if not isinstance(o.get("r"), str) or not MAP_RE.match(str(o.get("m", ""))) or not isinstance(o.get("i"), list):
                return "bad"
            searches += 1
    return "ok" if searches > 0 else "bad"


def num(v):
    return isinstance(v, (int, float)) and not isinstance(v, bool) and abs(v) < 100000


def spot_ok(ip, install):
    now = time.time()
    with _lock:
        for k, lim in (("i:" + install, SPOT_PER_INSTALL_PER_HOUR), ("p:" + ip, SPOT_PER_IP_PER_HOUR)):
            hits = [t for t in _spot_hits.get(k, []) if now - t < 3600]
            if len(hits) >= lim:
                _spot_hits[k] = hits
                return False
            hits.append(now)
            _spot_hits[k] = hits
    return True


def validate_spots(o):
    if not isinstance(o, dict) or o.get("v") != 1:
        return None
    if not RAID_RE.match(str(o.get("raid", ""))) or not MAP_RE.match(str(o.get("map", ""))):
        return None
    trail, fur, blk, carts, srch = (o.get("trail"), o.get("furniture"), o.get("blocks"), o.get("carts"), o.get("searches"))
    if not all(isinstance(x, list) for x in (trail, fur, blk, carts, srch)):
        return None
    if len(trail) > 5000 or len(fur) > 2000 or len(blk) > 5000 or len(carts) > 400 or len(srch) > 600:
        return None
    for p in trail:
        if not (isinstance(p, list) and len(p) == 2 and all(num(c) for c in p)):
            return None
    for f in fur:
        if not (isinstance(f, list) and len(f) in (6, 9) and all(num(c) for c in f[:3]) and isinstance(f[3], str)
                and len(f[3]) < 80 and num(f[4]) and num(f[5]) and all(num(c) for c in f[6:])):
            return None
    for b in blk:
        if not (isinstance(b, list) and len(b) == 4 and all(num(c) for c in b[:3]) and isinstance(b[3], str) and len(b[3]) < 60):
            return None
    for c in carts:
        if not (isinstance(c, list) and len(c) == 3 and all(num(v) for v in c)):
            return None
    for q in srch:
        if not (isinstance(q, dict) and num(q.get("x")) and num(q.get("y")) and num(q.get("z"))
                and isinstance(q.get("name"), str) and len(q["name"]) <= 80 and q.get("kind") in ("block", "entity")):
            return None
    out = {"v": 1, "raid": o["raid"], "map": o["map"], "trail": trail, "furniture": fur, "blocks": blk, "carts": carts, "searches": srch}
    t = o.get("t")
    if isinstance(t, (int, float)) and not isinstance(t, bool) and 1.6e9 < t <= time.time() + 600:
        out["t"] = int(t)
    fr = o.get("frame")
    if isinstance(fr, dict) and all(num(fr.get(k)) for k in ("cx", "cz", "width")) and 64 <= fr["width"] <= 8192:
        out["frame"] = {"cx": fr["cx"], "cz": fr["cz"], "width": fr["width"], "n": fr.get("n") if num(fr.get("n")) else 0}
    doors = o.get("doors")
    if isinstance(doors, list):
        ok = [d for d in doors[:100] if isinstance(d, dict) and isinstance(d.get("key"), str) and KEY_RE.match(d["key"])
              and all(num(d.get(k)) for k in ("x", "y", "z")) and d.get("how") in ("locked", "unlocked")]
        if ok:
            out["doors"] = [{"key": d["key"], "x": d["x"], "y": d["y"], "z": d["z"], "how": d["how"]} for d in ok]
    return out


def store_spots(install, o):
    d = os.path.join(SPOTS_DIR, o["map"])
    with _lock:
        os.makedirs(d, exist_ok=True)
        name = "%s_%s.json" % (install, o["raid"])
        tmp = os.path.join(d, ".tmp_" + name)
        with open(tmp, "w") as fh:
            json.dump(o, fh, separators=(",", ":"))
        os.replace(tmp, os.path.join(d, name))
    return name


def store(ign, raw):
    pat = re.compile(r"^" + re.escape(ign) + r"_(\d{4,})_\d{4}-\d{2}-\d{2}\.jsonl$", re.I)
    with _lock:
        os.makedirs(DIR, exist_ok=True)
        existing = []
        for f in os.listdir(DIR):
            m = pat.match(f)
            if m:
                existing.append((int(m.group(1)), f))
        existing.sort()
        n = existing[-1][0] + 1 if existing else 1
        name = "%s_%04d_%s.jsonl" % (ign, n, datetime.date.today().isoformat())
        tmp = os.path.join(DIR, ".tmp_" + name)
        with open(tmp, "wb") as fh:
            fh.write(raw)
        os.replace(tmp, os.path.join(DIR, name))
        for _, old in existing[: max(0, len(existing) + 1 - KEEP)]:
            try:
                os.remove(os.path.join(DIR, old))
            except OSError:
                pass
    return name


class Handler(BaseHTTPRequestHandler):
    timeout = 20

    def setup(self):
        self.request.settimeout(self.timeout)
        self.request.do_handshake()
        super().setup()

    server_version = "cl-ingest"
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        pass

    def reply(self, code, body=b"", headers=None):
        self.send_response(code)
        for k, v in (headers or {}).items():
            self.send_header(k, v)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Connection", "close")
        self.end_headers()
        self.wfile.write(body)
        self.close_connection = True

    def read_json(self):
        length = int(self.headers.get("Content-Length", "0"))
        if length <= 0 or length > AUTH_MAX_BODY:
            return None
        try:
            o = json.loads(self.rfile.read(length).decode("utf-8", "replace"))
        except ValueError:
            return None
        return o if isinstance(o, dict) else None

    def auth_start(self):
        if not hmac.compare_digest(self.headers.get("X-Key", ""), KEY):
            return self.reply(403)
        o = self.read_json()
        name = o.get("name") if o else None
        if not isinstance(name, str) or not IGN_RE.match(name):
            return self.reply(400)
        if not auth_rate_ok(self.client_address[0]):
            return self.reply(429)
        sid = server_id()
        now = time.time()
        with _lock:
            prune(now)
            _challenges[sid] = (name.lower(), now)
        self.reply(200, json.dumps({"serverId": sid}).encode(), {"Content-Type": "application/json"})

    def auth_finish(self):
        if not hmac.compare_digest(self.headers.get("X-Key", ""), KEY):
            return self.reply(403)
        o = self.read_json()
        name, sid = (o.get("name"), o.get("serverId")) if o else (None, None)
        if not isinstance(name, str) or not isinstance(sid, str):
            return self.reply(400)
        now = time.time()
        with _lock:
            c = _challenges.pop(sid, None)
        if not c or c[0] != name.lower() or now - c[1] > CHALLENGE_TTL:
            return self.reply(401)
        try:
            who = has_joined(name, sid)
        except (urllib.error.URLError, OSError, ValueError) as e:
            print("session check failed:", e, flush=True)
            return self.reply(503)
        if not who:
            return self.reply(401)
        uuid, real = who
        if is_banned(uuid):
            return self.reply(403)
        tok = secrets.token_hex(32)
        with _lock:
            prune(now)
            _sessions[tok] = (uuid, real, now + SESSION_TTL)
        note_account(uuid, real, "session")
        self.reply(200, json.dumps({"token": tok, "name": real, "expiresIn": SESSION_TTL}).encode(),
                   {"Content-Type": "application/json"})

    def caller(self, legacy_header, legacy_re):
        s = session_of(self.headers)
        if s:
            return s[0], s[1]
        if ALLOW_LEGACY:
            v = self.headers.get(legacy_header, "")
            if legacy_re.match(v):
                return None, v
        return None

    def do_POST(self):
        try:
            if self.path == "/auth/start":
                return self.auth_start()
            if self.path == "/auth/finish":
                return self.auth_finish()
            if self.path == "/spots":
                return self.post_spots()
            if self.path != "/upload":
                return self.reply(404)
            if not hmac.compare_digest(self.headers.get("X-Key", ""), KEY):
                return self.reply(403)
            who = self.caller("X-IGN", IGN_RE)
            if not who:
                return self.reply(401)
            uuid, ign = who
            length = int(self.headers.get("Content-Length", "0"))
            if length <= 0 or length > MAX_COMPRESSED:
                return self.reply(413)
            if not rate_ok(self.client_address[0], uuid or ign):
                return self.reply(429)
            data = self.rfile.read(length)
            d = zlib.decompressobj(16 + zlib.MAX_WBITS)
            raw = d.decompress(data, MAX_RAW + 1)
            if len(raw) > MAX_RAW or d.unconsumed_tail:
                return self.reply(413)
            v = validate(raw)
            if v == "old":
                return self.reply(426)
            if v != "ok":
                return self.reply(400)
            name = store(ign, raw)
            if uuid:
                note_account(uuid, ign, name)
            print("%s stored %s (%d KB)%s" % (time.strftime("%F %T"), name, len(raw) // 1024, "" if uuid else " [legacy]"), flush=True)
            self.reply(200, json.dumps({"ok": True, "file": name}).encode())
        except zlib.error:
            self.reply(400)
        except Exception as e:
            print("error:", e, flush=True)
            self.reply(500)

    def post_spots(self):
        try:
            if not hmac.compare_digest(self.headers.get("X-Key", ""), KEY):
                return self.reply(403)
            who = self.caller("X-Install", INSTALL_RE)
            if not who:
                return self.reply(401)
            install = who[0] or who[1]
            length = int(self.headers.get("Content-Length", "0"))
            if length <= 0 or length > SPOT_MAX_COMPRESSED:
                return self.reply(413)
            if not spot_ok(self.client_address[0], install):
                return self.reply(429)
            data = self.rfile.read(length)
            d = zlib.decompressobj(16 + zlib.MAX_WBITS)
            raw = d.decompress(data, SPOT_MAX_RAW + 1)
            if len(raw) > SPOT_MAX_RAW or d.unconsumed_tail:
                return self.reply(413)
            o = validate_spots(json.loads(raw.decode("utf-8", "replace")))
            if o is None:
                return self.reply(400)
            name = store_spots(install, o)
            print("%s stored spots %s/%s (%d KB)%s" % (time.strftime("%F %T"), o["map"], name, len(raw) // 1024, "" if who[0] else " [legacy]"), flush=True)
            self.reply(200, json.dumps({"ok": True}).encode())
        except (zlib.error, ValueError):
            self.reply(400)
        except Exception as e:
            print("error:", e, flush=True)
            self.reply(500)

    def do_GET(self):
        try:
            files = {"/collective.json": COLLECTIVE, "/spots.json": SPOTS_OUT, "/latest.json": LATEST}
            if self.path not in files:
                return self.reply(404)
            served = files[self.path]
            if not hmac.compare_digest(self.headers.get("X-Key", ""), KEY):
                return self.reply(403)
            now = time.time()
            with _lock:
                hits = [t for t in _get_hits.get(self.client_address[0], []) if now - t < 3600]
                if len(hits) >= GET_PER_IP_PER_HOUR:
                    _get_hits[self.client_address[0]] = hits
                    return self.reply(429)
                hits.append(now)
                _get_hits[self.client_address[0]] = hits
            try:
                st = os.stat(served)
            except OSError:
                return self.reply(404)
            etag = '"%d-%d"' % (st.st_mtime_ns, st.st_size)
            if self.headers.get("If-None-Match") == etag:
                return self.reply(304, b"", {"ETag": etag})
            with open(served, "rb") as fh:
                body = fh.read()
            hdr = {"ETag": etag, "Content-Type": "application/json"}
            if "gzip" in self.headers.get("Accept-Encoding", ""):
                body = gzip.compress(body)
                hdr["Content-Encoding"] = "gzip"
            self.reply(200, body, hdr)
        except Exception as e:
            print("error:", e, flush=True)
            self.reply(500)


class Server(ThreadingHTTPServer):
    def handle_error(self, request, client_address):
        print(time.strftime("%Y-%m-%d %H:%M:%S"), "connection from", client_address[0], "dropped:",
              sys.exc_info()[1].__class__.__name__, flush=True)


def main():
    if not KEY or len(KEY) < 16:
        raise SystemExit("Set CL_KEY to a long random secret (>=16 chars)")
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.minimum_version = ssl.TLSVersion.TLSv1_2
    ctx.load_cert_chain(CERT, PRIVKEY)
    ThreadingHTTPServer.request_queue_size = 64
    srv = Server(("0.0.0.0", PORT), Handler)
    srv.daemon_threads = True
    srv.socket = ctx.wrap_socket(srv.socket, server_side=True, do_handshake_on_connect=False)
    print("listening on", PORT, "(legacy key-only uploads allowed)" if ALLOW_LEGACY else "", flush=True)
    srv.serve_forever()


if __name__ == "__main__":
    main()
