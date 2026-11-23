"""Walkrawing 앱 서버(파이썬 표준 라이브러리만 씀, 설치할 것 없음).

  ..\\.venv\\Scripts\\python.exe server.py        -> http://127.0.0.1:5190/ 이 열린다

하는 일
  /                       새 화면(web/): 곡 만들기 · 표지 편집 · 보관함 · 플레이어
  /cover_studio/...       앨범표지 앱(cover_studio 폴더 그대로, 같은 주소에서 열어 화면 안에 품는다)
  /files/<real|demo>/...  걸음 기록 zip(표지 앱이 받아 가서 분석)
  /library/<앨범>/...      만든 곡·표지(mp3는 구간 요청을 받아 재생 위치 옮기기가 된다)
  /api/sources            기록이 있는 날·주·달 목록
  /api/albums             만든 앨범 목록 / 새 앨범 만들기(곡 제작은 make_album.py가 따로 돈다)
  /api/albums/<id>        앨범 하나 / 표지 저장(POST .../cover) / 지우기(DELETE)
"""
import argparse
import base64
import json
import mimetypes
import os
import re
import shutil
import subprocess
import sys
import threading
import time
from datetime import datetime
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, unquote, urlparse

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
WEB = os.path.join(HERE, "web")
LIBRARY = os.path.join(HERE, "library")
COVER = os.path.join(ROOT, "cover_studio")
PERIOD = os.path.join(ROOT, "period_music")
SOURCES = {"real": os.path.join(ROOT, "music", "data"), "demo": os.path.join(PERIOD, "demo_data")}
sys.path.insert(0, PERIOD)

from periodmusic import collect, periods as P  # noqa: E402

mimetypes.add_type("text/javascript", ".js")
mimetypes.add_type("audio/mpeg", ".mp3")
mimetypes.add_type("audio/midi", ".mid")
_lock = threading.Lock()
_sources_cache = {}


def load_records(demo):
    folders = [SOURCES["real"]] + ([SOURCES["demo"]] if demo else [])
    recs = collect.load_all(folders, os.path.join(PERIOD, "cache"), say=lambda *_: None)
    for r in recs:
        src = "demo" if os.path.dirname(r["path"]).startswith(SOURCES["demo"]) else "real"
        name = os.path.basename(r["path"])
        r["file_url"] = f"/files/{src}/{name}" if name.lower().endswith(".zip") else None
        r["source"] = src
    return recs


def sources(demo):
    """만들 수 있는 하루·주·달 목록과 요약."""
    key = demo
    with _lock:
        recs = load_records(demo)
        sig = tuple((r["path"], r["mtime"]) for r in recs)
        if key in _sources_cache and _sources_cache[key][0] == sig:
            return _sources_cache[key][1]
    days, weeks, months = P.available(recs)
    by = P.by_date(recs)
    walked = lambda u: [c for c in u["children"] if c["walked"]]
    out = {"recordings": [{k: r[k] for k in ("label", "start", "date", "steps", "file_url", "source")} for r in recs],
           "day": [], "week": [], "month": []}
    for d in reversed(days):
        u = P.day_unit(d, by[d])
        out["day"].append({"id": d.isoformat(), "title": f"{d.month}월 {d.day}일 ({P.WEEKDAYS[d.weekday()]})",
                           "sub": f"기록 {len(by[d])}개 · {', '.join(u['starts'])}", "steps": u["day"]["steps"],
                           "minutes": round(u["day"]["duration_sec"] / 60), "demo": all(r["source"] == "demo" for r in by[d])})
    for w in reversed(weeks):
        u = P.week_unit(w, recs)
        ds = P.week_dates(w)
        out["week"].append({"id": w, "title": f"{ds[0].month}월 {ds[0].day}일 – {ds[-1].month}월 {ds[-1].day}일",
                            "sub": f"{w} · 걸은 날 {len(walked(u))}/7", "steps": u["day"]["steps"],
                            "minutes": round(u["day"]["duration_sec"] / 60), "anchor": ds[0].isoformat()})
    for m in reversed(months):
        u = P.month_unit(m, recs)
        days_walked = sum(len(walked(c)) for c in u["children"])
        y, mo = m.split("-")
        out["month"].append({"id": m, "title": f"{int(y)}년 {int(mo)}월", "sub": f"걸은 날 {days_walked}일",
                             "steps": u["day"]["steps"], "minutes": round(u["day"]["duration_sec"] / 60), "anchor": m})
    with _lock:
        _sources_cache[key] = (sig, out)
    return out


def album_list():
    out = []
    if not os.path.isdir(LIBRARY):
        return out
    for name in os.listdir(LIBRARY):
        p = os.path.join(LIBRARY, name, "album.json")
        if os.path.isfile(p):
            try:
                out.append(json.load(open(p, encoding="utf-8")))
            except ValueError:
                pass                                      # 쓰는 중이면 다음 조회 때
    out.sort(key=lambda a: a.get("created", ""), reverse=True)
    return out


def write_json(path, obj):
    tmp = path + ".tmp"
    json.dump(obj, open(tmp, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    os.replace(tmp, path)


def new_album(req):
    scope, target, genre, demo = req["scope"], req["target"], req.get("genre", "random"), bool(req.get("demo"))
    if scope not in ("day", "week", "month") or genre not in ("random", "pop", "lofi", "jazz",
                                                               "ambient", "citypop", "bossa", "dnb", "pungak"):
        raise ValueError("scope/genre가 맞지 않습니다")
    aid = datetime.now().strftime("%Y%m%d-%H%M%S") + f"-{scope}-{re.sub(r'[^0-9A-Za-z-]', '', target)}-{genre}"
    adir = os.path.join(LIBRARY, aid)
    os.makedirs(adir, exist_ok=True)
    album = {"id": aid, "scope": scope, "target": target, "genre": genre, "demo": demo, "status": "queued",
             "created": datetime.now().strftime("%Y-%m-%d %H:%M:%S"), "title": req.get("title") or target,
             "tracks": [], "done": 0, "total": 0, "cover": None}
    write_json(os.path.join(adir, "album.json"), album)
    log = open(os.path.join(adir, "make.log"), "w", encoding="utf-8")
    cmd = [sys.executable, os.path.join(HERE, "make_album.py"), "--album-dir", adir, "--scope", scope,
           "--target", target, "--genre", genre] + (["--demo"] if demo else [])
    subprocess.Popen(cmd, cwd=HERE, stdout=log, stderr=subprocess.STDOUT,
                     env=dict(os.environ, PYTHONIOENCODING="utf-8"),
                     creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
    return album


def save_cover(aid, body):
    adir = safe_join(LIBRARY, aid)
    p = os.path.join(adir, "album.json")
    m = re.match(r"data:image/(png|jpeg);base64,(.*)", body["image"], re.S)
    if not m:
        raise ValueError("이미지 형식이 아닙니다")
    ext = "jpg" if m.group(1) == "jpeg" else "png"
    name = f"cover_{int(time.time())}.{ext}"
    open(os.path.join(adir, name), "wb").write(base64.b64decode(m.group(2)))
    with _lock:
        album = json.load(open(p, encoding="utf-8"))
        old = album.get("cover")
        album["cover"] = name
        album["cover_sel"] = body.get("sel")
        if body.get("title"):
            album["title"] = body["title"]
        write_json(p, album)
    if old and old != name and os.path.isfile(os.path.join(adir, old)):
        os.remove(os.path.join(adir, old))
    return album


def safe_join(base, *parts):
    p = os.path.abspath(os.path.join(base, *parts))
    if not (p == os.path.abspath(base) or p.startswith(os.path.abspath(base) + os.sep)):
        raise PermissionError("허용되지 않은 경로")
    return p


class Handler(BaseHTTPRequestHandler):
    server_version = "Walkrawing/0.1"

    def log_message(self, fmt, *args):
        pass

    def _json(self, obj, code=200):
        data = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(data)

    def _file(self, path):
        if not os.path.isfile(path):
            return self.send_error(404)
        size = os.path.getsize(path)
        ctype = mimetypes.guess_type(path)[0] or "application/octet-stream"
        rng = self.headers.get("Range")
        start, end = 0, size - 1
        if rng:
            m = re.match(r"bytes=(\d*)-(\d*)", rng)
            if m:
                if m.group(1):
                    start = int(m.group(1))
                    end = int(m.group(2)) if m.group(2) else size - 1
                else:
                    start = max(0, size - int(m.group(2)))
            end = min(end, size - 1)
            self.send_response(206)
            self.send_header("Content-Range", f"bytes {start}-{end}/{size}")
        else:
            self.send_response(200)
        self.send_header("Content-Type", ctype)
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Length", str(end - start + 1))
        self.send_header("Cache-Control", "no-cache")
        self.end_headers()
        with open(path, "rb") as f:
            f.seek(start)
            left = end - start + 1
            while left > 0:
                chunk = f.read(min(1 << 16, left))
                if not chunk:
                    break
                try:
                    self.wfile.write(chunk)
                except (ConnectionResetError, BrokenPipeError):
                    return
                left -= len(chunk)

    def _body(self):
        n = int(self.headers.get("Content-Length") or 0)
        return json.loads(self.rfile.read(n).decode("utf-8")) if n else {}

    def do_GET(self):
        u = urlparse(self.path)
        path, q = unquote(u.path), parse_qs(u.query)
        try:
            if path in ("/", "/index.html"):
                return self._file(os.path.join(WEB, "index.html"))
            if path.startswith("/web/"):
                return self._file(safe_join(WEB, path[5:]))
            if path.startswith("/cover_studio/"):
                rel = path[len("/cover_studio/"):] or "index.html"
                return self._file(safe_join(COVER, rel))
            if path.startswith("/files/"):
                src, name = path[7:].split("/", 1)
                return self._file(safe_join(SOURCES[src], name))
            if path.startswith("/library/"):
                return self._file(safe_join(LIBRARY, path[9:]))
            if path == "/api/sources":
                return self._json(sources(q.get("demo", ["0"])[0] == "1"))
            if path == "/api/albums":
                return self._json(album_list())
            m = re.match(r"^/api/albums/([^/]+)$", path)
            if m:
                return self._json(json.load(open(safe_join(LIBRARY, m.group(1), "album.json"), encoding="utf-8")))
            return self.send_error(404)
        except (PermissionError, KeyError):
            return self.send_error(403)
        except FileNotFoundError:
            return self.send_error(404)
        except Exception as e:                            # noqa: BLE001
            return self._json({"error": str(e)}, 500)

    def do_POST(self):
        path = unquote(urlparse(self.path).path)
        try:
            if path == "/api/albums":
                return self._json(new_album(self._body()))
            m = re.match(r"^/api/albums/([^/]+)/cover$", path)
            if m:
                return self._json(save_cover(m.group(1), self._body()))
            return self.send_error(404)
        except (ValueError, KeyError) as e:
            return self._json({"error": str(e)}, 400)
        except Exception as e:                            # noqa: BLE001
            return self._json({"error": str(e)}, 500)

    def do_DELETE(self):
        m = re.match(r"^/api/albums/([^/]+)$", unquote(urlparse(self.path).path))
        if not m:
            return self.send_error(404)
        adir = safe_join(LIBRARY, m.group(1))
        if os.path.isdir(adir):
            shutil.rmtree(adir, ignore_errors=True)
        return self._json({"deleted": m.group(1)})


def main():
    for s in (sys.stdout, sys.stderr):
        try:
            s.reconfigure(encoding="utf-8")
        except Exception:
            pass
    ap = argparse.ArgumentParser(description="Walkrawing 앱 서버")
    ap.add_argument("--port", type=int, default=5190)
    ap.add_argument("--lan", action="store_true", help="같은 와이파이의 폰에서도 열리게(0.0.0.0)")
    a = ap.parse_args()
    os.makedirs(LIBRARY, exist_ok=True)
    host = "0.0.0.0" if a.lan else "127.0.0.1"
    print(f"Walkrawing 앱: http://127.0.0.1:{a.port}/  (끄려면 Ctrl+C)")
    ThreadingHTTPServer((host, a.port), Handler).serve_forever()


if __name__ == "__main__":
    main()
