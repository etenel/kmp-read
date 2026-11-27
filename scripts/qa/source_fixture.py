"""Local, deterministic website for Android/iOS source integration tests (no external requests)."""
import json
import sys
from pathlib import Path
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlsplit

PORT = 18091
ORIGIN = f"http://127.0.0.1:{PORT}"


def source(name, path, script, **extra):
    return dict(bookSourceName=name, bookSourceUrl=ORIGIN + path, exploreUrl="@js:" + script,
                ruleExplore=dict(bookList="a", name="text", bookUrl="href"), **extra)


SOURCES = [
    source("000 QA Resource", "/resource", "[{title:'QA Resource OK',url:java.webViewGetSource(null,baseUrl,'','.*/captured.json')}];"),
    source("000 QA Navigation", "/navigation", "[{title:'QA Navigation OK',url:java.webViewGetOverrideUrl(null,baseUrl,'','.*/book/7')}];"),
    source("000 QA Cookie", "/cookie", "java.webView(null,baseUrl,'document.body.innerHTML');[{title:'QA Cookie '+cookie.getKey(baseUrl,'web'),url:'/book/7'}];"),
    source("000 QA DNS", "/dns", "var text=java.ajax('http://unresolved.test:18091/transport,{\"resolveIp\":\"127.0.0.1\"}');[{title:'QA DNS '+text,url:'/book/7'}];"),
    source("000 QA Proxy", "/proxy", "[{title:'QA Proxy '+java.ajax('http://unresolved.test/transport'),url:'/book/7'}];", header=json.dumps({"proxy": ORIGIN})),
]


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        path = urlsplit(self.path).path
        payload = {
            "/sources": json.dumps(SOURCES),
            "/resource": "<script>setTimeout(function(){fetch('/captured.json')},50)</script>",
            "/navigation": "<script>setTimeout(function(){location.href='/book/7'},50)</script>",
            "/cookie": "<script>document.cookie='web=ok; path=/';</script><p>Cookie saved</p>",
            "/transport": "OK",
        }.get(path, '<a href="/book/7">QA Novel</a>')
        data = payload.encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json; charset=utf-8" if path == "/sources" else "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)


if __name__ == "__main__":
    if "--problem-sources" in sys.argv:
        SOURCES = json.loads((Path(__file__).resolve().parents[2] / "docs/verification/fixtures/problem-sources.json").read_text())
        for definition in SOURCES:
            definition["bookSourceName"] = "000 QA Sanqi" if "三七" in definition["bookSourceName"] else "000 QA SevenPoint"
            definition["bookSourceUrl"] += "#qa-problem-investigation"
    print(f"Source fixture: {ORIGIN}/sources", flush=True)
    ThreadingHTTPServer(("127.0.0.1", PORT), Handler).serve_forever()
