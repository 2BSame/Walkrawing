"""앱에 든 기본 데이터(walk_recorder/starter/walkrawing_starter.zip) 만들기.

기록 내보내기(Backup.kt)와 같은 zip 모양이다: walkrawing_backup.json + sessions/<기록>/ + files/offline/<앨범>/ + files/videos/<영상>.
앱은 처음 열 때 이 zip을 한 번 가져온다(Starter.kt). 실제 걸음 기록(GPS)이 들어 있어 git에는 올리지 않는다.

사용:
  python make_starter.py <풀어 둔 백업 폴더> --sessions walk_2026-11-25_10-34-30 ... [--album phone_…] [--video 20261206_123]
  - 백업 폴더 = 설정 > 기록 내보내기로 받은 zip을 푼 곳(sessions/, files/ 가 있음)
  - --album: files/offline 안의 앨범 폴더 이름, --video: files/videos 안의 영상 이름(.mp4·.json 둘 다 넣음)
"""
import argparse, json, os, zipfile
from datetime import datetime

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "..", "starter", "walkrawing_starter.zip")
STORED = {".mp3", ".mp4", ".zip", ".png", ".jpg", ".jpeg", ".ogg"}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("backup")
    ap.add_argument("--sessions", nargs="+", required=True)
    ap.add_argument("--album", nargs="*", default=[])
    ap.add_argument("--video", nargs="*", default=[])
    a = ap.parse_args()
    files = []                                              # (원본, zip 안 이름)
    for s in a.sessions:
        d = os.path.join(a.backup, "sessions", s)
        for f in sorted(os.listdir(d)):
            files.append((os.path.join(d, f), f"sessions/{s}/{f}"))
    for al in a.album:
        d = os.path.join(a.backup, "files", "offline", al)
        for f in sorted(os.listdir(d)):
            files.append((os.path.join(d, f), f"files/offline/{al}/{f}"))
    for v in a.video:
        for ext in (".mp4", ".json"):
            p = os.path.join(a.backup, "files", "videos", v + ext)
            if os.path.isfile(p):
                files.append((p, f"files/videos/{v}{ext}"))
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    total = sum(os.path.getsize(p) for p, _ in files)
    with zipfile.ZipFile(OUT, "w") as z:
        z.writestr("walkrawing_backup.json", json.dumps({
            "format": 1, "app": "Walkrawing", "app_version": "starter", "created": datetime.now().replace(microsecond=0).isoformat(),
            "sessions": len(a.sessions), "albums": len(a.album), "mine": 0, "videos": len(a.video), "bytes": total}, ensure_ascii=False, indent=1))
        for p, name in files:
            stored = os.path.splitext(p)[1].lower() in STORED
            z.write(p, name, compress_type=zipfile.ZIP_STORED if stored else zipfile.ZIP_DEFLATED, compresslevel=None if stored else 9)
    print(f"{OUT}: 기록 {len(a.sessions)} · 앨범 {len(a.album)} · 영상 {len(a.video)}, 원본 {total / 1e6:.1f}MB → zip {os.path.getsize(OUT) / 1e6:.1f}MB")


if __name__ == "__main__":
    main()
