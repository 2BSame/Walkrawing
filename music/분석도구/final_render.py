"""최종 출력: 모든 기록 x 장르 x pop 구성 + 시작 방식을 한 번씩 렌더해 output/최종_<날짜>/에 모으고 목록을 만든다. 마지막에 베스트 곡(10:11)의 DAW용 파일도 만든다."""
import os, sys, json, shutil, subprocess
from concurrent.futures import ThreadPoolExecutor

sys.stdout.reconfigure(encoding="utf-8")
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PY = sys.executable
DATE = "2026-11-21"
OUT = os.path.join(ROOT, "output", f"최종_{DATE}")
WORK = os.path.join(OUT, "_작업")
RECS = [("1011", "548-2-2026-11-17_01-11-30", "10:11 (15분 걷기, 베스트)"),
        ("0956", "_-2026-11-17_00-56-00", "09:56 (15분 걷기)"),
        ("1547", "_-2026-11-17_06-47-15", "15:47 (1.7분 달리기)")]
FORM_KO = {"basic": "기본", "sabi": "サビ시작형", "jpop": "J-pop정석", "rock": "록"}
INTRO_KO = {"normal": "화음→하이햇", "sabi": "전원한번에", "drums": "드럼카운트인", "guitar": "기타먼저", "piano": "피아노먼저", "bass": "베이스먼저", "synth": "신스패드먼저"}

jobs = []
for tag, rec, _ in RECS:
    jobs.append(dict(tag=tag, rec=rec, genre="lofi"))
    jobs.append(dict(tag=tag, rec=rec, genre="jazz"))
    for f in ("basic", "sabi", "jpop", "rock"):
        jobs.append(dict(tag=tag, rec=rec, genre="pop", form=f))
for it in ("normal", "sabi", "drums", "guitar", "piano"):
    jobs.append(dict(tag="1011", rec=RECS[0][1], genre="pop", intro=it, seed=466422, extra=True))
for i, j in enumerate(jobs, 1):
    j["no"] = i
    j["work"] = os.path.join(WORK, f"{i:02d}")


def run(j):
    cmd = [PY, os.path.join(ROOT, "walk_music.py"), "--dir", os.path.join(ROOT, "data", j["rec"] + ".zip"),
           "--genre", j["genre"], "--out", j["work"]]
    if j.get("form"):
        cmd += ["--form", j["form"]]
    if j.get("intro"):
        cmd += ["--intro", j["intro"]]
    if j.get("seed") is not None:
        cmd += ["--intro-seed", str(j["seed"])]
    env = dict(os.environ, PYTHONIOENCODING="utf-8")
    r = subprocess.run(cmd, cwd=ROOT, capture_output=True, text=True, encoding="utf-8", errors="replace", env=env)
    open(os.path.join(WORK, f"{j['no']:02d}.log"), "w", encoding="utf-8").write(r.stdout + r.stderr)
    j["ok"] = r.returncode == 0 and os.path.isfile(os.path.join(j["work"], "song.mp3"))
    print(f"[{j['no']:02d}] {j['tag']} {j['genre']} {j.get('form', '')} {j.get('intro', '')} -> {'OK' if j['ok'] else 'FAIL'}",
          flush=True)
    return j


os.makedirs(WORK, exist_ok=True)
with ThreadPoolExecutor(max_workers=4) as ex:
    done = list(ex.map(run, jobs))

rows, m3u = [], ["#EXTM3U"]
for j in done:
    if not j["ok"]:
        rows.append(f"| {j['no']:02d} | (실패) | {j['tag']} | {j['genre']} | | | | | | |")
        continue
    s = json.load(open(os.path.join(j["work"], "summary.json"), encoding="utf-8"))["song"]
    parts = [f"최종_{j['no']:02d}", j["tag"], j["genre"]]
    if j["genre"] == "pop":
        parts.append(FORM_KO.get(s.get("form"), s.get("form") or ""))
        parts.append(INTRO_KO.get(s.get("intro"), s.get("intro") or ""))
    name = "_".join(parts) + ".mp3"
    shutil.copy(os.path.join(j["work"], "song.mp3"), os.path.join(OUT, name))
    m3u.append(os.path.join(OUT, name))
    ir = s.get("intro_random") or {}
    rec_ko = next(r[2] for r in RECS if r[0] == j["tag"])
    start = f"{ir.get('name')} (시드 {ir.get('seed')})" if ir else "-"
    form = (s.get("form_name") or "-").split("(")[0]
    intro = INTRO_KO.get(s.get("intro"), "-") if j["genre"] == "pop" else "-"
    why = (s.get("intro_why") or "").replace("|", "/") if j["genre"] == "pop" else ""
    rows.append(f"| {j['no']:02d} | {name} | {rec_ko} | {j['genre']} | {form} | {intro} | {start} | "
                f"{s['bpm']}→{s['bpm_peak']} | {s['key']} | {int(s['song_length_sec'] // 60)}:{int(s['song_length_sec'] % 60):02d} |"
                + (f" {why}" if why else ""))

md = [f"# 최종 곡 ({DATE})", "",
      "모든 기록 x 장르 x pop 곡 구성을 한 번씩, 그리고 10:11 기록으로 pop 시작 방식 5가지를 한 번씩 만든 최종 곡 목록이다(코드를 역할별 모듈로 나눈 뒤 최종 코드로 만듦).",
      "01~18번: 기록마다 lofi, jazz, pop 4가지 구성(pop 시작 방식은 자동 규칙). 19~23번: 10:11 기록 pop(자동 구성) + 시작 방식 5가지(같은 시작 시드 466422).",
      "pop 시작 진행은 랜덤이라, 같은 곡을 다시 만들려면 표의 시드를 `--intro-seed`로 넣는다.", "",
      "| 번호 | 파일 | 기록 | 장르 | 구성 | 시작 방식 | 시작 진행 | 템포(BPM) | 조 | 길이 | 시작 방식 이유 |",
      "| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |"] + rows
open(os.path.join(OUT, "최종_목록.md"), "w", encoding="utf-8").write("\n".join(md) + "\n")
open(os.path.join(OUT, "최종_전체.m3u"), "w", encoding="utf-8-sig").write("\r\n".join(m3u) + "\r\n")
print(f"완료: {sum(1 for j in done if j['ok'])}/{len(done)}곡 -> {OUT}")

# 베스트 곡(10:11, pop 자동 구성, 시작 시드 466422)의 DAW용 파일(트랙별 MIDI·스템·마커·README)
daw_out = os.path.join(OUT, "DAW_1011_pop")
r = subprocess.run([PY, os.path.join(ROOT, "walk_music.py"), "--dir", os.path.join(ROOT, "data", RECS[0][1] + ".zip"),
                    "--genre", "pop", "--intro-seed", "466422", "--daw", "--out", daw_out],
                   cwd=ROOT, capture_output=True, text=True, encoding="utf-8", errors="replace",
                   env=dict(os.environ, PYTHONIOENCODING="utf-8"))
print("DAW:", "OK" if os.path.isfile(os.path.join(daw_out, "daw", "README.txt")) else "FAIL " + r.stderr[-300:], "->", daw_out)
