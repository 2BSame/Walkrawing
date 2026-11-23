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
  /api/recordings         걸음 기록 목록(+점검 판정) / 기록 zip 올리기(POST, ?name=) → music/data에 넣고 점검
  /api/recordings/<이름>/check  걸음 기록 앱의 점검 도구(walk_recorder/tools/check_session.py) 결과
"""
import argparse
import base64
import io
import json
import mimetypes
import os
import re
import shutil
import socket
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


# ---------------------------------------------------------------- 걸음 기록(측정) — walk_recorder 앱 기록 받기
# 측정은 폰의 걸음 기록 앱(walk_recorder)이 한다. 여기서는 그 앱이 내보낸 zip(= Sensor Logger 형식)을 받아
# music/data에 넣고, walk_recorder/tools/check_session.py로 점검한 결과를 같이 보여 준다.
RECORDINGS = SOURCES["real"]
CHECKS = os.path.join(LIBRARY, "_checks")                 # 점검 결과(저장소에 안 올림: library/는 .gitignore)
CHECKER = os.path.join(ROOT, "walk_recorder", "tools", "check_session.py")
ACC_FILES = ("TotalAcceleration.csv", "Accelerometer.csv")
CHECK_V = 2                                               # 판정 방식을 바꾸면 올린다(예전 점검 결과를 다시 만든다)
_server_opts = {"lan": False, "port": 5190}


def _is_recorder_app(path):
    """걸음 기록 앱(walk_recorder) 기록인가: 그 앱만 Events.csv를 쓴다."""
    import zipfile
    if os.path.isdir(path):
        return any(f == "Events.csv" for _, _, fs in os.walk(path) for f in fs)
    try:
        return any(os.path.basename(f) == "Events.csv" for f in zipfile.ZipFile(path).namelist())
    except (OSError, zipfile.BadZipFile):
        return False


def run_check(name):
    """기록 하나를 점검한다(약 1초). 결과는 CHECKS/<이름>.json에 두고, 파일이 그대로면 다시 쓰지 않는다."""
    path = safe_join(RECORDINGS, name)
    out = os.path.join(CHECKS, name + ".json")
    st = os.stat(path)
    try:
        cur = json.load(open(out, encoding="utf-8"))
        if cur.get("mtime") == st.st_mtime and cur.get("size") == st.st_size and cur.get("v") == CHECK_V:
            return cur
    except (OSError, ValueError):
        pass
    try:
        p = subprocess.run([sys.executable, CHECKER, path], cwd=ROOT, capture_output=True, timeout=300,
                           env=dict(os.environ, PYTHONIOENCODING="utf-8"),
                           creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
        text = (p.stdout or b"").decode("utf-8", "replace") + (p.stderr or b"").decode("utf-8", "replace")
    except subprocess.TimeoutExpired:
        text = "[판정] 점검이 5분 안에 끝나지 않았습니다"
    verdict = next((ln[4:].strip() for ln in text.splitlines()[::-1] if ln.startswith("[판정]")), "점검 결과 없음")
    if not _is_recorder_app(path):
        # Sensor Logger 기록: 점검 도구의 [형식]은 걸음 기록 앱 형식(Events.csv 등) 기준이라 늘 실패로 나온다.
        # 곡 만들기에 필요한 것은 [음악 호환]뿐이라 그것으로 판정한다.
        ok = "[음악 호환] music/walkmusic으로 불러옴" in text
        verdict = ("통과(Sensor Logger" + (" · 주의 있음" if "[경고]" in text else "") + ")") if ok else "실패(음악 프로그램이 못 읽음)"
    res = {"v": CHECK_V, "name": name, "mtime": st.st_mtime, "size": st.st_size, "verdict": verdict, "text": text.strip()}
    os.makedirs(CHECKS, exist_ok=True)
    write_json(out, res)
    return res


def recording_list():
    """music/data의 실제 기록(가짜 기록 제외) + 점검 판정(이미 점검한 것만)."""
    out = []
    for r in load_records(False):
        if r["source"] != "real":
            continue
        name = os.path.basename(r["path"].rstrip("/\\"))
        chk = None
        try:
            chk = json.load(open(os.path.join(CHECKS, name + ".json"), encoding="utf-8"))
            chk = chk if chk.get("v") == CHECK_V else None
        except (OSError, ValueError):
            pass
        d = r.get("day") or {}
        app = "걸음 기록 앱" if _is_recorder_app(r["path"]) else "Sensor Logger"
        out.append({"name": name, "label": r["label"], "start": r["start"], "date": r["date"], "steps": r["steps"],
                    "minutes": round((d.get("duration_sec") or 0) / 60, 1), "km": round((d.get("total_dist_m") or 0) / 1000, 2),
                    "app": app, "zip": name.lower().endswith(".zip"), "verdict": chk and chk["verdict"]})
    out.sort(key=lambda x: x["start"], reverse=True)
    return out


def save_recording(name, data):
    """올린 zip을 확인하고 music/data에 넣은 뒤 점검한다."""
    import zipfile
    name = os.path.basename(name or "")
    if not re.fullmatch(r"[^\\/:*?\"<>|]{1,120}\.zip", name, re.I):
        raise ValueError("기록 zip 파일만 올릴 수 있습니다")
    try:
        files = zipfile.ZipFile(io.BytesIO(data)).namelist()
    except zipfile.BadZipFile:
        raise ValueError(f"{name}: zip 파일이 아닙니다")
    if not any(os.path.basename(f) in ACC_FILES for f in files):
        raise ValueError(f"{name}: 걸음 기록이 아닙니다(TotalAcceleration.csv나 Accelerometer.csv가 없음)")
    dest = safe_join(RECORDINGS, name)
    if os.path.exists(dest):
        if open(dest, "rb").read() == data:
            return {"name": name, "status": "same", "check": run_check(name)}
        raise ValueError(f"{name}: 같은 이름의 다른 기록이 이미 있습니다")
    tmp = dest + ".part"
    with open(tmp, "wb") as f:
        f.write(data)
    os.replace(tmp, dest)
    return {"name": name, "status": "saved", "check": run_check(name)}


def lan_info():
    """폰에서 열 주소(같은 와이파이). --lan으로 띄웠을 때만 폰에서 열린다."""
    ips = []
    try:
        ips = [ip for ip in socket.gethostbyname_ex(socket.gethostname())[2] if not ip.startswith("127.")]
    except OSError:
        pass
    return {"lan": _server_opts["lan"], "urls": [f"http://{ip}:{_server_opts['port']}/" for ip in ips]}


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
            if path == "/api/recordings":
                return self._json({"recordings": recording_list(), "lan": lan_info()})
            m = re.match(r"^/api/recordings/([^/]+)/check$", path)
            if m:
                return self._json(run_check(m.group(1)))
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
        u = urlparse(self.path)
        path = unquote(u.path)
        try:
            if path == "/api/albums":
                return self._json(new_album(self._body()))
            if path == "/api/recordings":                 # 본문 = zip 그대로, ?name=파일이름.zip
                n = int(self.headers.get("Content-Length") or 0)
                if n > 500 * 1024 * 1024:
                    raise ValueError("기록 파일이 너무 큽니다(500MB 넘음)")
                return self._json(save_recording(parse_qs(u.query).get("name", [""])[0], self.rfile.read(n)))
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
    _server_opts.update(lan=a.lan, port=a.port)
    host = "0.0.0.0" if a.lan else "127.0.0.1"
    if a.lan:
        print("폰에서 열기(같은 와이파이): " + ", ".join(lan_info()["urls"]))
    print(f"Walkrawing 앱: http://127.0.0.1:{a.port}/  (끄려면 Ctrl+C)")
    ThreadingHTTPServer((host, a.port), Handler).serve_forever()


if __name__ == "__main__":
    main()
