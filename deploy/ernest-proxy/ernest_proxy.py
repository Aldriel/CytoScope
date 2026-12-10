#!/usr/bin/env python3
"""Forwards Ask Ernest from CytoScope. The token stays on this server."""

from __future__ import annotations

import urllib.error
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

TOKEN_FILE = "/etc/cytoscope/ernest.token"
UPSTREAM = {
    "/explain": "http://10.118.0.4:8780/v1/explain",
    "/blocks": "http://10.118.0.4:8780/v1/blocks",
    "/blocks/current": "http://10.118.0.4:8780/v1/blocks/current",
}
MAX_BODY = 64 * 1024


def token() -> str:
    return open(TOKEN_FILE, encoding="utf-8").read().strip()


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def do_POST(self) -> None:  # noqa: N802
        upstream = UPSTREAM.get(self.path.split("?", 1)[0])
        if upstream is None:
            self._send(404, b'{"error":"not_found"}', "application/json")
            return
        length = int(self.headers.get("Content-Length", "0") or "0")
        if length <= 0 or length > MAX_BODY:
            self._send(413, b'{"error":"too_large"}', "application/json")
            return
        body = self.rfile.read(length)
        request = urllib.request.Request(
            upstream,
            data=body,
            method="POST",
            headers={
                "Content-Type": "application/json",
                "Authorization": "Bearer " + token(),
            },
        )
        try:
            with urllib.request.urlopen(request, timeout=120) as response:
                payload = response.read()
                kind = response.headers.get("Content-Type", "application/json")
                self._send(response.status, payload, kind)
        except urllib.error.HTTPError as exc:
            payload = exc.read()
            kind = exc.headers.get("Content-Type", "application/json")
            self._send(exc.code, payload, kind)

    def log_message(self, fmt: str, *args) -> None:
        return

    def _send(self, status: int, payload: bytes, kind: str) -> None:
        self.send_response(status)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)


def main() -> None:
    ThreadingHTTPServer(("127.0.0.1", 8791), Handler).serve_forever()


if __name__ == "__main__":
    main()
