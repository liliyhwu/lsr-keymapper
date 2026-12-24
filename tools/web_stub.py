#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""本地假板子：给网页 LSR.html 做端到端测试用。接口按 web.c 的真实行为回。

用法：python3 tools/web_stub.py 8765
"""
import http.server, json, pathlib, sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
WEB = ROOT / "touch-side/web"
TMP = pathlib.Path("/tmp/webtest")
LOG = pathlib.Path("/tmp/webtest/requests.log")


def info():
    return {
        "ssid": "LSR-1A2B", "pair": 1, "pairs": 4, "ids": "303A:8123", "maker": 1, "iface": 1,
        "revision": 0, "manufacturer": "LSR", "interface": "Keymapper", "bcd": "0x0100",
        "rename": 1, "product": "LSR 键鼠映射", "fresh": 0, "sn": "LSR0001", "ios": 0,
        "dummy": [0.5, 0.5], "format": 1, "drops": 0, "aboots": 0, "appgaps": 0, "longest": 0,
        "crc": 0, "aerr": 0, "up": 600,
    }


class H(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *a):
        pass

    def _send(self, body=b"", ctype="text/plain; charset=utf-8", code=200, extra=None):
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        for k, v in (extra or {}).items():
            self.send_header(k, v)
        self.end_headers()
        if body:
            self.wfile.write(body)

    def _js(self, obj):
        self._send(json.dumps(obj).encode(), "application/json")

    def do_GET(self):
        p = self.path.split("?")[0]
        LOG.open("a").write("GET " + self.path + "\n")
        if p in ("/", "/LSR.html", "/CHY.html"):
            return self._send((WEB / "LSR.html").read_bytes(), "text/html; charset=utf-8")
        if p == "/profile.js":
            return self._send((WEB / "profile.js").read_bytes(), "application/javascript; charset=utf-8")
        if p == "/hand.js":
            return self._send((WEB / "hand.js").read_bytes(), "application/javascript; charset=utf-8")
        if p == "/api/info":
            return self._js(info())
        if p == "/api/profile":
            return self._send((TMP / "p1").read_bytes(), "application/octet-stream", extra={"X-Rev": "1"})
        if p == "/api/hand":
            return self._send((TMP / "h1").read_bytes(), "application/octet-stream")
        if p == "/api/poll":
            return self._js({"f": 23, "a": 0, "r": 1, "w": 1, "s": 0, "k": [], "t": [], "h": 0, "c": [0, 0.5, 0.5]})
        return self._send(b"not found", code=404)

    def do_POST(self):
        p = self.path.split("?")[0]
        n = int(self.headers.get("Content-Length") or 0)
        body = self.rfile.read(n)
        LOG.open("a").write("POST %s %d bytes\n" % (p, len(body)))
        if p == "/api/profile":
            (TMP / "posted_profile.bin").write_bytes(body)
            return self._js({"r": 2, "result": 1})
        if p == "/api/hand":
            (TMP / "posted_hand.bin").write_bytes(body)
            return self._js({"r": 2, "result": 1})
        if p == "/api/dummy":
            return self._js({"ok": True})
        if p in ("/api/wifi", "/api/wifi/off", "/api/output"):
            return self._js({"ok": True})
        return self._send(b"not found", code=404)


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8765
    LOG.write_text("")
    srv = http.server.ThreadingHTTPServer(("127.0.0.1", port), H)
    print("http://127.0.0.1:%d/LSR.html" % port, flush=True)
    srv.serve_forever()
