from http.server import BaseHTTPRequestHandler, HTTPServer
from urllib.parse import parse_qs

class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        length = int(self.headers.get("Content-Length", "0"))
        data = parse_qs(self.rfile.read(length).decode("utf-8"))
        valid = (
            data.get("secret") == ["roomly-ci-turnstile-secret"]
            and data.get("response") == ["valid-turnstile-token"]
        )
        body = b'{"success":true}' if valid else b'{"success":false}'
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

HTTPServer(("127.0.0.1", 2526), Handler).serve_forever()
