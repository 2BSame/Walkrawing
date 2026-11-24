"""보관함 정리: 곡 삭제 · 앨범 삭제 · 나만의 보관함(모음집) · 앱 설정. server.py가 불러 쓴다(표준 라이브러리만).

library/
  <앨범 id>/album.json, *.mp3, *.mid, cover_*.jpg     만든 앨범(make_album.py가 만든다)
  _mine/<모음집 id>/mine.json, <곡 id>.mp3, <곡 id>.jpg   나만의 보관함의 모음집. 곡 파일을 복사해 두므로
                                                       원래 앨범을 지워도 남는다
  _checks/                                             걸음 기록 점검 결과(server.py)
  settings.json                                        앱 설정
"""
import json
import os
import re
import shutil
import threading
import time
import uuid
from datetime import datetime

HERE = os.path.dirname(os.path.abspath(__file__))
LIBRARY = os.path.join(HERE, "library")
MINE = os.path.join(LIBRARY, "_mine")
SETTINGS = os.path.join(LIBRARY, "settings.json")
DEFAULT_MINE = "내 모음집"
DEFAULT_SETTINGS = {"demo": False, "workers": 3}
FINISHED = ("done", "partial", "failed")
_lock = threading.RLock()
_ID = re.compile(r"^[0-9A-Za-z_-]{1,80}$")


def _now():
    return datetime.now().strftime("%Y-%m-%d %H:%M:%S")


def _read(path):
    with open(path, encoding="utf-8") as f:
        return json.load(f)


def _write(path, obj):
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(obj, f, ensure_ascii=False, indent=1)
    os.replace(tmp, path)


def _check_id(x):
    if not _ID.match(str(x or "")):
        raise ValueError("잘못된 이름입니다")
    return str(x)


def _album_dir(aid):
    d = os.path.join(LIBRARY, _check_id(aid))
    if aid.startswith("_") or not os.path.isfile(os.path.join(d, "album.json")):
        raise FileNotFoundError("앨범이 없습니다")
    return d


# ---------------------------------------------------------------- 설정
def load_settings():
    try:
        s = _read(SETTINGS)
    except (OSError, ValueError):
        s = {}
    return dict(DEFAULT_SETTINGS, **{k: v for k, v in s.items() if k in DEFAULT_SETTINGS})


def save_settings(changes):
    with _lock:
        s = load_settings()
        if "demo" in changes:
            s["demo"] = bool(changes["demo"])
        if "workers" in changes:
            s["workers"] = max(1, min(4, int(changes["workers"])))
        os.makedirs(LIBRARY, exist_ok=True)
        _write(SETTINGS, s)
    return s


# ---------------------------------------------------------------- 앨범의 곡 지우기 · 앨범 지우기
def _remove_track_files(adir, t):
    """곡 하나의 파일(mp3, mid, 같은 이름의 다른 소리 파일)을 지운다."""
    stems = {os.path.splitext(n)[0] for n in (t.get("file"), t.get("midi")) if n}
    for name in os.listdir(adir):
        if os.path.splitext(name)[0] in stems:
            os.remove(os.path.join(adir, name))


def delete_track(aid, order):
    """앨범에서 곡 하나를 지운다. 곡을 만드는 중인 앨범은 지우지 않는다(make_album.py가 album.json을 다시 쓰기 때문)."""
    adir = _album_dir(aid)
    p = os.path.join(adir, "album.json")
    with _lock:
        album = _read(p)
        if album.get("status") not in FINISHED:
            raise ValueError("곡을 만드는 중에는 지울 수 없습니다. 다 만들어진 뒤에 지우세요")
        t = next((t for t in album.get("tracks", []) if t["order"] == int(order)), None)
        if not t:
            raise FileNotFoundError("곡이 없습니다")
        _remove_track_files(adir, t)
        album["tracks"] = [x for x in album["tracks"] if x["order"] != t["order"]]
        album["total"] = album["done"] = len(album["tracks"])
        album["edited"] = _now()
        _write(p, album)
    return album


def delete_album(aid):
    adir = _album_dir(aid)
    with _lock:
        album = _read(os.path.join(adir, "album.json"))
        if album.get("status") not in FINISHED:
            raise ValueError("곡을 만드는 중인 앨범은 지울 수 없습니다. 다 만들어진 뒤에 지우세요")
        shutil.rmtree(adir)
    return {"deleted": aid}


# ---------------------------------------------------------------- 나만의 보관함(모음집)
def _mine_dir(cid):
    d = os.path.join(MINE, _check_id(cid))
    if not os.path.isfile(os.path.join(d, "mine.json")):
        raise FileNotFoundError("모음집이 없습니다")
    return d


def list_mine():
    """모음집 목록(새로 만든 것이 앞). 하나도 없으면 '내 모음집'을 만들어 둔다."""
    with _lock:
        out = []
        if os.path.isdir(MINE):
            for name in os.listdir(MINE):
                p = os.path.join(MINE, name, "mine.json")
                if os.path.isfile(p):
                    try:
                        out.append(_read(p))
                    except ValueError:
                        pass
        if not out:
            out.append(create_mine(DEFAULT_MINE))
    out.sort(key=lambda c: c.get("created", ""), reverse=True)
    return out


def create_mine(name):
    name = (name or "").strip()[:40] or DEFAULT_MINE
    with _lock:
        cid = "m" + time.strftime("%Y%m%d%H%M%S") + uuid.uuid4().hex[:4]
        d = os.path.join(MINE, cid)
        os.makedirs(d, exist_ok=True)
        c = {"id": cid, "name": name, "created": _now(), "songs": []}
        _write(os.path.join(d, "mine.json"), c)
    return c


def get_mine(cid):
    return _read(os.path.join(_mine_dir(cid), "mine.json"))


def rename_mine(cid, name):
    name = (name or "").strip()[:40]
    if not name:
        raise ValueError("이름을 적어 주세요")
    with _lock:
        p = os.path.join(_mine_dir(cid), "mine.json")
        c = _read(p)
        c["name"] = name
        _write(p, c)
    return c


def delete_mine(cid):
    with _lock:
        shutil.rmtree(_mine_dir(cid))
    return {"deleted": cid}


def add_song(cid, aid, order, move=False):
    """앨범의 곡 하나를 모음집에 넣는다. 곡 파일과 표지를 모음집 폴더로 복사하고,
    move면 원래 앨범에서는 지운다(= 옮기기). 곡 정보에는 원래 앨범의 걸음 데이터도 같이 남긴다(표지 뒷면용)."""
    adir = _album_dir(aid)
    with _lock:
        d = _mine_dir(cid)
        album = _read(os.path.join(adir, "album.json"))
        t = next((t for t in album.get("tracks", []) if t["order"] == int(order)), None)
        if not t or t.get("status") != "done" or not t.get("file"):
            raise ValueError("다 만들어진 곡만 담을 수 있습니다")
        if move and album.get("status") not in FINISHED:
            raise ValueError("곡을 만드는 중에는 옮길 수 없습니다. 다 만들어진 뒤에 옮기거나, 앨범에도 남기기를 고르세요")
        sid = "s" + time.strftime("%Y%m%d%H%M%S") + uuid.uuid4().hex[:4]
        shutil.copy2(os.path.join(adir, t["file"]), os.path.join(d, sid + ".mp3"))
        cover = None
        if album.get("cover") and os.path.isfile(os.path.join(adir, album["cover"])):
            cover = sid + os.path.splitext(album["cover"])[1]
            shutil.copy2(os.path.join(adir, album["cover"]), os.path.join(d, cover))
        keep = ("title", "what", "slot", "genre", "form", "key", "bpm", "bpm_peak", "seconds", "progression", "chords")
        song = {k: t.get(k) for k in keep}
        song.update(sid=sid, file=sid + ".mp3", cover=cover, added=_now(),
                    album={"id": aid, "title": album.get("title"), "scope": album.get("scope"), "genre": album.get("genre"),
                           "demo": album.get("demo"), "created": album.get("created"), "detail": album.get("detail")})
        p = os.path.join(d, "mine.json")
        c = _read(p)
        c["songs"].append(song)
        _write(p, c)
        if move:
            delete_track(aid, t["order"])
    return c


def remove_song(cid, sid):
    with _lock:
        d = _mine_dir(cid)
        p = os.path.join(d, "mine.json")
        c = _read(p)
        s = next((s for s in c["songs"] if s["sid"] == sid), None)
        if not s:
            raise FileNotFoundError("곡이 없습니다")
        for name in (s.get("file"), s.get("cover")):
            if name and os.path.isfile(os.path.join(d, name)):
                os.remove(os.path.join(d, name))
        c["songs"] = [x for x in c["songs"] if x["sid"] != sid]
        _write(p, c)
    return c


# ---------------------------------------------------------------- 저장 공간
def storage_info():
    total = 0
    albums = tracks = 0
    for dp, _, fs in os.walk(LIBRARY):
        for f in fs:
            total += os.path.getsize(os.path.join(dp, f))
            if f == "album.json" and not os.path.basename(dp).startswith("_"):
                albums += 1
                try:
                    tracks += len(_read(os.path.join(dp, f)).get("tracks", []))
                except ValueError:
                    pass
    mine = list_mine() if os.path.isdir(MINE) else []
    return {"bytes": total, "albums": albums, "tracks": tracks,
            "mine": len(mine), "mine_songs": sum(len(c["songs"]) for c in mine)}
