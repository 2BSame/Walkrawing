r"""국립국악원 '국악 디지털 음원'(단음)에서 풍악에 쓸 음원을 받아 music/tools/gugak/<악기>/ 에 푼다.

출처: 국립국악원 국악 디지털 음원 https://www.gugak.go.kr/digitaleum/front/monotone/list.do
이용 조건: 공공누리 제1유형(출처표시) — 출처를 밝히면 상업적 이용·변경 가능.
다운로드 양식 값(사용자가 정함, 2026-11-22): 사용목적 상업용 · 음악 제작, 기관명 개인.

  .venv\Scripts\python.exe music\tools\fetch_gugak.py [악기키 ...]
"""
import io
import json
import os
import sys
import urllib.parse
import urllib.request
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))               # music/tools
DEST = os.path.join(HERE, "gugak")                               # 받은 음원(저장소에는 안 올림, 약 1.8GB)
MANIFEST = os.path.join(HERE, "gugak_manifest.json")             # 받을 목록(저장소에 올림)
URL = "https://www.gugak.go.kr/digitaleum/cmmn/file/monotone/downloads.do"
FORM = {"usePurposeGb": "상업용", "usePurpose": "음악 제작", "usePurposeDtl": "", "companyName": "개인"}


def fetch(key, files):
    data = urllib.parse.urlencode(dict(FORM, arrId=",".join(f["id"] for f in files), id="")).encode()
    req = urllib.request.Request(URL, data=data, headers={
        "Content-Type": "application/x-www-form-urlencoded",
        "Referer": "https://www.gugak.go.kr/digitaleum/front/monotone/list.do",
        "User-Agent": "Mozilla/5.0"})
    with urllib.request.urlopen(req, timeout=300) as r:
        body = r.read()
    if body[:2] != b"PK":
        raise RuntimeError(f"{key}: zip이 아님 ({len(body)}바이트) {body[:120]!r}")
    out = os.path.join(DEST, key)
    os.makedirs(out, exist_ok=True)
    n = 0
    with zipfile.ZipFile(io.BytesIO(body)) as z:
        for info in z.infolist():
            name = os.path.basename(info.filename.replace("\\", "/"))
            try:                                   # 한글 파일 이름이 cp437로 깨져 있으면 되살린다
                name = name.encode("cp437").decode("cp949")
            except (UnicodeEncodeError, UnicodeDecodeError):
                pass
            if not name.lower().endswith((".wav", ".mp3")) or info.is_dir():
                continue
            with open(os.path.join(out, name), "wb") as f:
                f.write(z.read(info))
            n += 1
    return len(body), n


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    os.makedirs(DEST, exist_ok=True)
    man = json.load(open(MANIFEST, encoding="utf-8"))
    keys = sys.argv[1:] or [m["key"] for m in man["instruments"]]
    total = 0
    for m in man["instruments"]:
        if m["key"] not in keys:
            continue
        size, n = fetch(m["key"], m["files"])
        total += size
        print(f"[받음] {m['name']}({m['key']}): {len(m['files'])}개 요청 → {n}개 풀림, {size / 1e6:.1f}MB", flush=True)
    print(f"[합계] {total / 1e6:.1f}MB")


if __name__ == "__main__":
    main()
