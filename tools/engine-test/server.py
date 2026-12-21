"""Test server: serves one file with Range / If-Range support.
Each request says which "network" it came over (X-Net: wifi | mobile). Each network has its own
total bandwidth (shared by its connections), so using both should be faster than one.
Control endpoints: /reset, /stats, /config?mobile_mode=ok|drop|refuse&etag=...&drop_after=N
"""
import json, os, sys, threading, time
from http.server import ThreadingHTTPServer, BaseHTTPRequestHandler
from urllib.parse import urlparse, parse_qs

PATH = sys.argv[1]
PORT = int(sys.argv[2])
DATA = open(PATH, 'rb').read()
SIZE = len(DATA)
lock = threading.Lock()
state = {"etag": '"v1"', "mobile_mode": "ok", "drop_after": 0}
stats = {"wifi": 0, "mobile": 0, "requests": 0, "bad_range": 0}
# bytes per second per network, shared across that network's connections
RATE = {"wifi": 6 * 1024 * 1024, "mobile": 5 * 1024 * 1024}
buckets = {k: [0.0, time.time()] for k in RATE}


def take(net, n):
    while True:
        with lock:
            tok, last = buckets[net]
            now = time.time()
            tok = min(RATE[net] * 0.25, tok + (now - last) * RATE[net])
            if tok >= n:
                buckets[net] = [tok - n, now]
                return
            buckets[net] = [tok, now]
            wait = (n - tok) / RATE[net]
        time.sleep(min(wait, 0.05))


class H(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *a):
        pass

    def send_json(self, obj):
        b = json.dumps(obj).encode()
        self.send_response(200)
        self.send_header("Content-Length", str(len(b)))
        self.send_header("Content-Type", "application/json")
        self.end_headers()
        self.wfile.write(b)

    def do_GET(self):
        u = urlparse(self.path)
        if u.path == "/reset":
            with lock:
                for k in stats: stats[k] = 0
                state.update({"etag": '"v1"', "mobile_mode": "ok", "drop_after": 0})
            return self.send_json({"ok": True})
        if u.path == "/stats":
            with lock:
                return self.send_json(dict(stats))
        if u.path == "/config":
            q = parse_qs(u.query)
            with lock:
                for k in ("mobile_mode", "etag"):
                    if k in q: state[k] = q[k][0]
                if "drop_after" in q: state["drop_after"] = int(q["drop_after"][0])
            return self.send_json(state)
        net = self.headers.get("X-Net", "wifi")
        with lock:
            stats["requests"] += 1
            mode = state["mobile_mode"]
            etag = state["etag"]
        if net == "mobile" and mode == "refuse":
            self.send_response(403); self.send_header("Content-Length", "0"); self.end_headers(); return
        rng = self.headers.get("Range")
        if_range = self.headers.get("If-Range")
        start, end = 0, SIZE - 1
        partial = False
        if rng and rng.startswith("bytes=") and (if_range is None or if_range == etag):
            a, b = rng[6:].split("-")
            start = int(a)
            end = int(b) if b else SIZE - 1
            end = min(end, SIZE - 1)
            partial = True
        if partial and start >= SIZE:
            self.send_response(416); self.send_header("Content-Length", "0"); self.end_headers(); return
        length = end - start + 1
        self.send_response(206 if partial else 200)
        self.send_header("ETag", etag)
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Type", "application/octet-stream")
        self.send_header("Content-Length", str(length))
        if partial:
            self.send_header("Content-Range", f"bytes {start}-{end}/{SIZE}")
        self.end_headers()
        pos = start
        try:
            while pos <= end:
                n = min(32 * 1024, end - pos + 1)
                take(net, n)
                with lock:
                    if net == "mobile" and state["mobile_mode"] == "drop" and stats["mobile"] >= state["drop_after"]:
                        raise ConnectionResetError("mobile dropped")
                self.wfile.write(DATA[pos:pos + n])
                with lock:
                    stats[net] += n
                pos += n
        except (BrokenPipeError, ConnectionResetError):
            self.close_connection = True


ThreadingHTTPServer.daemon_threads = True
ThreadingHTTPServer(("127.0.0.1", PORT), H).serve_forever()
