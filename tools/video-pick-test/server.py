"""Static file server with byte ranges (like a video CDN). /norange/... serves without range support."""
import io, os, re, sys
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
ROOT = sys.argv[2]
class H(SimpleHTTPRequestHandler):
    def __init__(self, *a, **k): super().__init__(*a, directory=ROOT, **k)
    def log_message(self, *a): pass
    def send_head(self):
        norange = self.path.startswith('/norange/')
        if norange: self.path = self.path[len('/norange'):]
        path = self.translate_path(self.path)
        rng = self.headers.get('Range')
        if norange or not rng or not os.path.isfile(path): return super().send_head()
        size = os.path.getsize(path); m = re.match(r'bytes=(\d*)-(\d*)', rng)
        a = int(m.group(1) or 0); b = min(int(m.group(2)) if m.group(2) else size - 1, size - 1)
        with open(path, 'rb') as f: f.seek(a); data = f.read(b - a + 1)
        self.send_response(206); self.send_header('Content-Type', self.guess_type(path)); self.send_header('Accept-Ranges', 'bytes')
        self.send_header('Content-Range', f'bytes {a}-{b}/{size}'); self.send_header('Content-Length', str(len(data))); self.end_headers()
        return io.BytesIO(data)
ThreadingHTTPServer(('127.0.0.1', int(sys.argv[1])), H).serve_forever()
