#!/usr/bin/env python3
"""Logs the Widevine license traffic between the demo app and the Eluvio license server (/ks/wv).

The app sends license requests to http://localhost:<port>/<host>/ks/wv/... (see README.md, "Logging license
traffic"); this forwards each one unchanged to https://<host>/ks/wv/... and returns the server's answer. Each
request and response is appended to the log, decoded with `protoc --decode_raw`: Widevine messages are protobuf,
and the parts that matter here (request type, license type, license id, policy) are not encrypted.

Usage: ./wv-license-log.py [--port 8099] [--log wv-license.log]
Needs: python3, curl, protoc (brew install protobuf), and `adb reverse tcp:8099 tcp:8099` for the phone.
"""
import argparse
import datetime
import http.server
import re
import subprocess

# Only forward to Eluvio fabric hosts, so the proxy can't be used to reach anything else.
ALLOWED_HOST = re.compile(r"^[A-Za-z0-9.-]+\.contentfabric\.io$")


def decode(body):
    if len(body) < 4:
        return f"(short body: {body.hex()})"
    r = subprocess.run(["protoc", "--decode_raw"], input=body, capture_output=True)
    if r.returncode != 0:
        return "(not protobuf)"
    return r.stdout.decode(errors="replace")


def redact(path):
    return re.sub(r"authorization=[^&]*", "authorization=REDACTED", path)


class Handler(http.server.BaseHTTPRequestHandler):
    log_file = "wv-license.log"

    def log(self, text):
        with open(self.log_file, "a") as f:
            f.write(text + "\n")

    def reply(self, status, body):
        self.send_response(status)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_POST(self):
        body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
        host, _, rest = self.path.lstrip("/").partition("/")
        if not ALLOWED_HOST.match(host) or not rest.startswith("ks/wv"):
            self.reply(400, b"expected /<host>.contentfabric.io/ks/wv/...")
            return
        url = f"https://{host}/{rest}"
        now = datetime.datetime.now().strftime("%H:%M:%S")
        self.log(f"\n===== {now} POST {redact(url)} ({len(body)} bytes)\n--- request\n{decode(body)}")
        self.log(f"--- request hex\n{body.hex()}")

        r = subprocess.run(
            ["curl", "-s", "-X", "POST", "--max-time", "30",
             "-H", "Content-Type: " + self.headers.get("Content-Type", "application/octet-stream"),
             "--data-binary", "@-", "-w", "\n%{http_code}", url],
            input=body, capture_output=True)
        resp, _, code = r.stdout.rpartition(b"\n")
        status = int(code) if code.isdigit() and int(code) > 0 else 502

        if status == 200:
            self.log(f"--- response {status} ({len(resp)} bytes)\n{decode(resp)}")
        else:
            self.log(f"--- response {status}\n{resp.decode(errors='replace')[:500]}")
        print(f"{now} {status} {len(body)}-byte request, {len(resp)}-byte response")
        self.reply(status, resp)

    def log_message(self, *args):
        pass


def main():
    p = argparse.ArgumentParser(description="Log Widevine license traffic from the demo app.")
    p.add_argument("--port", type=int, default=8099)
    p.add_argument("--log", default="wv-license.log", help="file to append decoded traffic to")
    args = p.parse_args()
    Handler.log_file = args.log
    print(f"listening on 127.0.0.1:{args.port}, logging to {args.log}")
    http.server.ThreadingHTTPServer(("127.0.0.1", args.port), Handler).serve_forever()


if __name__ == "__main__":
    main()
