"""커버 스튜디오 개발용 서버: 캐시를 끄고 Walkrawing 폴더를 http로 연다.

index.html 은 더블클릭(file://)으로도 열리므로 이 서버는 없어도 된다. 코드를 고치면서 볼 때,
또는 같은 와이파이의 폰에서 열어 볼 때 쓴다.

    ..\\.venv\\Scripts\\python.exe tools\\dev_server.py            -> http://127.0.0.1:5180/cover_studio/
    ..\\.venv\\Scripts\\python.exe tools\\dev_server.py --lan      -> 같은 와이파이의 폰에서 http://<PC IP>:5180/cover_studio/
"""
import argparse
import functools
import http.server
import os

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))


class NoCacheHandler(http.server.SimpleHTTPRequestHandler):
    def end_headers(self):
        self.send_header("Cache-Control", "no-store")
        super().end_headers()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=5180)
    ap.add_argument("--lan", action="store_true", help="같은 네트워크의 다른 기기에서도 열 수 있게")
    a = ap.parse_args()
    host = "0.0.0.0" if a.lan else "127.0.0.1"
    handler = functools.partial(NoCacheHandler, directory=ROOT)
    with http.server.ThreadingHTTPServer((host, a.port), handler) as srv:
        print(f"http://127.0.0.1:{a.port}/cover_studio/  (끝내려면 Ctrl+C)")
        srv.serve_forever()


if __name__ == "__main__":
    main()
