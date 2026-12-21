"""
A local stand-in for MEGA, to test DDM's MEGA downloader without the internet.

It encrypts files exactly like MEGA's upload does (AES-128-CTR content, CBC-MAC integrity code,
AES-CBC "MEGA{...}" attributes, folder node keys wrapped with AES-ECB), answers the API commands DDM
uses (a=g for files / files in folders, a=f to list a folder) and serves ranged downloads at
<address>/<first>-<last>. Control endpoints let the test expire addresses, drop connections,
switch on the transfer quota (HTTP 509) and read statistics.

Usage: python3 server.py <port> <workdir>   (writes keys/links to <workdir>/links.json)
"""
import base64, json, os, struct, sys, threading, time, secrets
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes

PORT = int(sys.argv[1])
WORK = sys.argv[2]


def b64(b):
    return base64.urlsafe_b64encode(b).rstrip(b"=").decode()


def ecb_enc(key, data):
    e = Cipher(algorithms.AES(key), modes.ECB()).encryptor()
    return e.update(data) + e.finalize()


def cbc_enc(key, iv, data):
    e = Cipher(algorithms.AES(key), modes.CBC(iv)).encryptor()
    return e.update(data) + e.finalize()


def ctr(key, nonce, data):
    e = Cipher(algorithms.AES(key), modes.CTR(nonce + b"\0" * 8)).encryptor()
    return e.update(data) + e.finalize()


def chunks(size):
    # MEGA chunk layout (as in MEGA's SDK / mega.py): 128K, 256K ... 1M, then 1M.
    out, start, ln = [], 0, 0x20000
    while start + ln < size:
        out.append((start, ln))
        start += ln
        if ln < 0x100000:
            ln += 0x20000
    if size - start > 0:
        out.append((start, size - start))
    return out


def words(b):
    return list(struct.unpack(">%dI" % (len(b) // 4), b))


def pack(w):
    return struct.pack(">%dI" % len(w), *w)


def encrypt_file(plain):
    """Returns (ciphertext, 32-byte file key) the way MEGA's uploader builds them."""
    k = secrets.token_bytes(16)
    nonce = secrets.token_bytes(8)
    enc = ctr(k, nonce, plain)
    mac = b"\0" * 16
    for start, ln in chunks(len(plain)):
        c = plain[start:start + ln]
        if len(c) % 16:
            c += b"\0" * (16 - len(c) % 16)
        chunk_mac = cbc_enc(k, nonce + nonce, c)[-16:]
        mac = ecb_enc(k, bytes(a ^ b for a, b in zip(mac, chunk_mac)))
    m = words(mac)
    meta = [m[0] ^ m[1], m[2] ^ m[3]]
    kw, nw = words(k), words(nonce)
    key = pack([kw[0] ^ nw[0], kw[1] ^ nw[1], kw[2] ^ meta[0], kw[3] ^ meta[1], nw[0], nw[1], meta[0], meta[1]])
    return enc, key


def aes_key(key):
    return bytes(key[i] ^ key[i + 16] for i in range(16)) if len(key) == 32 else key


def enc_attrs(name, key):
    data = ("MEGA" + json.dumps({"n": name})).encode()
    data += b"\0" * (16 - len(data) % 16) if len(data) % 16 else b""
    return b64(cbc_enc(aes_key(key), b"\0" * 16, data))


# ---------- content ----------
random = lambda n: os.urandom(n)
FILES = {}  # handle -> dict(name, plain, enc, key)


def add_file(handle, name, plain):
    enc, key = encrypt_file(plain)
    FILES[handle] = dict(name=name, plain=plain, enc=enc, key=key)
    with open(os.path.join(WORK, "plain_" + handle), "wb") as f:
        f.write(plain)
    return key


links = {}
big = add_file("BigFile1", "Holiday video 4K.mp4", random(24 * 1024 * 1024 + 12345))
links["big"] = f"https://mega.nz/file/BigFile1#{b64(big)}"
links["big_old"] = f"https://mega.nz/#!BigFile1!{b64(big)}"
for n in (1, 15, 16, 17, 131072, 131073, 1048576 * 3 + 7):
    h = ("S%07d" % n)[:8]
    k = add_file(h, f"small {n}.bin", random(n))
    links[f"small_{n}"] = f"https://mega.nz/file/{h}#{b64(k)}"
links["wrongkey"] = f"https://mega.nz/file/BigFile1#{b64(secrets.token_bytes(32))}"
links["missing"] = f"https://mega.nz/file/Gone0000#{b64(secrets.token_bytes(32))}"
links["nokey"] = "https://mega.nz/file/BigFile1"

# Shared folder: Album/ {cover.jpg, Disc 1/{track1.flac, track2.flac}}
FOLDER = "Fold1234"
fkey = secrets.token_bytes(16)
NODES = []
root_key = secrets.token_bytes(16)
sub_key = secrets.token_bytes(16)
NODES.append(dict(h="RootNode", p="OwnerXyz", t=1, a=enc_attrs("Album", root_key), k="RootNode:" + b64(ecb_enc(fkey, root_key))))
NODES.append(dict(h="SubNode1", p="RootNode", t=1, a=enc_attrs("Disc 1", sub_key), k="RootNode:" + b64(ecb_enc(fkey, sub_key))))
FOLDER_FILES = {}
for h, parent, name, size in (("FileCvr1", "RootNode", "cover.jpg", 300_000), ("FileTrk1", "SubNode1", "track1.flac", 5_000_000), ("FileTrk2", "SubNode1", "track2.flac", 2_500_001)):
    k = add_file(h, name, random(size))
    FOLDER_FILES[h] = k
    NODES.append(dict(h=h, p=parent, t=0, s=size, a=enc_attrs(name, k), k="OwnerXyz:" + b64(ecb_enc(fkey, k))))
links["folder"] = f"https://mega.nz/folder/{FOLDER}#{b64(fkey)}"
links["folder_old"] = f"https://mega.nz/#F!{FOLDER}!{b64(fkey)}"
links["folder_file"] = f"https://mega.nz/folder/{FOLDER}#{b64(fkey)}/file/FileTrk2"
links["folder_sub"] = f"https://mega.nz/folder/{FOLDER}#{b64(fkey)}/folder/SubNode1"
links["folder_wrongkey"] = f"https://mega.nz/folder/{FOLDER}#{b64(secrets.token_bytes(16))}"

with open(os.path.join(WORK, "links.json"), "w") as f:
    json.dump(links, f, indent=1)

# ---------- behaviour switches ----------
lock = threading.Lock()
TOKENS = {}  # token -> handle
state = dict(drop=0, quota=False, busy=0, api_calls=0, dl_requests=0, expired=0, served=0, ranges=[], rate=3_000_000)


def new_token(handle):
    t = secrets.token_hex(8)
    TOKENS[t] = handle
    return t


class H(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *a):
        pass

    def send(self, code, body=b"", ctype="application/json"):
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_POST(self):
        from urllib.parse import urlparse, parse_qs
        u = urlparse(self.path)
        q = parse_qs(u.query)
        body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
        if u.path != "/cs":
            return self.send(404)
        with lock:
            state["api_calls"] += 1
            if state["busy"] > 0:
                state["busy"] -= 1
                return self.send(200, b"-3")
        cmd = json.loads(body)[0]
        folder = q.get("n", [None])[0]
        base = f"http://127.0.0.1:{PORT}/dl"
        if cmd.get("a") == "g":
            if folder:
                h = cmd.get("n")
                if folder != FOLDER or h not in FOLDER_FILES:
                    return self.send(200, b"[-9]")
                f = FILES[h]
                return self.send(200, json.dumps([{"s": len(f["plain"]), "at": "ignored", "g": f"{base}/{new_token(h)}"}]).encode())
            h = cmd.get("p")
            if h not in FILES or h in FOLDER_FILES:
                return self.send(200, b"[-9]")
            f = FILES[h]
            if state["quota"]:
                return self.send(200, json.dumps([{"s": len(f["plain"]), "at": enc_attrs(f["name"], f["key"]), "tl": 3600}]).encode())
            return self.send(200, json.dumps([{"s": len(f["plain"]), "at": enc_attrs(f["name"], f["key"]), "msd": 1, "g": f"{base}/{new_token(h)}"}]).encode())
        if cmd.get("a") == "f":
            if folder != FOLDER:
                return self.send(200, b"[-9]")
            return self.send(200, json.dumps([{"f": NODES, "ok": [], "s": [], "noc": 1}]).encode())
        return self.send(200, b"[-2]")

    def do_GET(self):
        p = self.path
        if p.startswith("/ctl/"):
            from urllib.parse import urlparse, parse_qs
            u = urlparse(p)
            q = {k: v[0] for k, v in parse_qs(u.query).items()}
            with lock:
                if u.path == "/ctl/expire":
                    TOKENS.clear()
                elif u.path == "/ctl/drop":
                    state["drop"] = int(q["n"])
                elif u.path == "/ctl/quota":
                    state["quota"] = q["on"] == "1"
                elif u.path == "/ctl/busy":
                    state["busy"] = int(q["n"])
                elif u.path == "/ctl/rate":
                    state["rate"] = int(q["v"])
                elif u.path == "/ctl/reset":
                    state.update(api_calls=0, dl_requests=0, expired=0, served=0, ranges=[])
                out = {k: v for k, v in state.items() if k != "ranges"}
                out["ranges"] = len(state["ranges"])
            return self.send(200, json.dumps(out).encode())
        if not p.startswith("/dl/"):
            return self.send(404)
        _, _, token, rng = p.split("/", 3)
        with lock:
            state["dl_requests"] += 1
            if state["quota"]:
                return self.send(509, b"Bandwidth Limit Exceeded", "text/plain")
            h = TOKENS.get(token)
            if h is None:
                state["expired"] += 1
                return self.send(403, b"", "text/plain")
            drop = state["drop"] > 0
            if drop:
                state["drop"] -= 1
            rate = state["rate"]
        a, b = rng.split("-")
        a, b = int(a), int(b)
        enc = FILES[h]["enc"]
        if a > b or b >= len(enc):
            return self.send(416, b"", "text/plain")
        with lock:
            state["ranges"].append((a, b))
        data = enc[a:b + 1]
        self.send_response(200)
        self.send_header("Content-Type", "application/octet-stream")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        sent, step = 0, 32768
        t0 = time.time()
        try:
            while sent < len(data):
                if drop and sent >= min(len(data) // 2, 400_000):
                    self.connection.shutdown(2)
                    return
                # Like the real servers: an expired address or a used-up quota also ends running transfers.
                with lock:
                    cut = token not in TOKENS or state["quota"]
                if cut:
                    self.connection.shutdown(2)
                    return
                self.wfile.write(data[sent:sent + step])
                sent += step
                with lock:
                    state["served"] += min(step, len(data) - sent + step)
                if rate > 0:
                    ahead = sent / rate - (time.time() - t0)
                    if ahead > 0:
                        time.sleep(ahead)
        except (BrokenPipeError, ConnectionResetError, OSError):
            pass


ThreadingHTTPServer.daemon_threads = True
print("ready", flush=True)
ThreadingHTTPServer(("127.0.0.1", PORT), H).serve_forever()
