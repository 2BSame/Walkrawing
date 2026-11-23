"""새 장르 예시곡 만들기(들어 보는 실험대). 작곡 코드는 music/walkmusic/newgenres/ 에 있다.

  ..\\.venv\\Scripts\\python.exe lab.py                       # 최근 실제 기록 날, 장르 5개, 두 가지 구성 모두
  ..\\.venv\\Scripts\\python.exe lab.py --form fixed --steps-per-part 300 --bars-per-part 8
  ..\\.venv\\Scripts\\python.exe lab.py --genres citypop,pungak --form time

구성
  time  : 하루를 시간으로 나눠 4마디씩, 에너지로 편곡 단계(인트로·본론·절정·쉬어가기·아웃트로)
  fixed : 벌스 → 프리코러스 → 코러스 를 돌며 파트마다 늘 N마디 = 걸음 X개
결과: output/<날짜>/<구성>/<장르>.mp3 · .mid, output/<날짜>/설명.md
"""
import argparse
import json
import os
import sys
from concurrent.futures import ProcessPoolExecutor

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(os.path.dirname(HERE), "music"))   # 새 장르 코드는 music/walkmusic/newgenres 에 있다

from walkmusic.newgenres import styles as G, theory as T, walk as W  # noqa: E402
from walkmusic.newgenres.song import SR, Song, render  # noqa: E402

FORM_KO = {"time": "시간 흐름 구성", "fixed": "파트 고정 구성"}


def job(genre, form, recs, opt, out_dir, tag="", extra=None):
    walk_cad, run_cad = W.cadences(recs)
    bpm = G.bpm_for(genre, walk_cad, run_cad)
    if form == "time":
        phr = W.plan_time(recs, max(3, int(round(opt["seconds"] / (16 * 60 / bpm)))))
    else:
        phr = W.plan_fixed(recs, opt["steps_per_part"], opt["bars_per_part"])
    total = W.total_steps(recs)
    tonic, mode = total % 12, G.PROGS[genre]["mode"]
    seed = total * 31 + G.GENRES.index(genre) * 7 + (0 if form == "time" else 1000)
    song = Song(genre, bpm, tonic, mode, seed, G.JITTER_MS[genre])
    song.opts = dict(opt, day_steps=total, **(extra or {}))
    bars = G.bar_chords(phr, genre, tonic)
    G.BUILDERS[genre](song, phr, bars, np.random.default_rng(seed + 1))
    os.makedirs(out_dir, exist_ok=True)
    mid = os.path.join(out_dir, f"{G.GENRES.index(genre) + 1}_{G.GENRE_KO[genre].replace(' ', '_')}{tag}.mid")
    mp3, info = render(song, mid, G.MIX[genre])
    rms_db = []
    if info:
        mix = info.pop("mix")
        for i in range(len(phr)):
            x = mix[int(song.sec(i * 16) * SR):int(song.sec((i + 1) * 16) * SR)]
            rms_db.append(round(20 * np.log10(max(float(np.sqrt(np.mean(x ** 2))), 1e-6)), 1) if len(x) else None)
    keep = ("role", "level", "letter", "var", "energy", "cadence", "run", "stop", "steps", "seconds", "clock", "rec",
            "part", "part_label", "half", "step_from", "step_to", "part_steps")
    return dict(genre=genre, genre_ko=G.GENRE_KO[genre], form=form, bpm=bpm, key=T.key_name(tonic, mode),
                tempo=song.tempo_note or f"{bpm} BPM", tag=tag,
                note=" · ".join(x for x in (f"시작: {song.intro_note}" if getattr(song, "intro_note", None) else "",
                                            f"독주: {song.solo_note}" if getattr(song, "solo_note", None) else "",
                                            "구간: " + " / ".join(song.sections) if getattr(song, "sections", None) else "",
                                            getattr(song, "sound_note", None) or "") if x),
                bars=len(bars), mid=mid, mp3=mp3, **info, rms_db=rms_db,
                chords=[" ".join(c["name"] for c in b) for b in bars],
                phrases=[{k: (round(v, 3) if isinstance(v, float) else v) for k, v in p.items() if k in keep} for p in phr])


def _fmt_sec(s):
    return f"{int(s // 60)}:{int(s % 60):02d}"


def write_doc(path, date, recs, results, opt):
    walk_cad, run_cad = W.cadences(recs)
    L = [f"# 새 장르 예시곡 — {date}", "",
         f"걸음 기록 {len(recs)}개 · 걸음 {W.total_steps(recs):,} · 걷기 케이던스 {walk_cad:.0f}"
         + (f" · 달리기 케이던스 {run_cad:.0f}" if run_cad else "") + " (걸음/분)", "",
         "| 기록 | 시작 | 길이 | 걸음 | 평균 케이던스 |", "| --- | --- | --- | --- | --- |"]
    for i, r in enumerate(recs):
        d = r["day"]
        L.append(f"| {i + 1} | {r['start'][11:16]} | {_fmt_sec(d['duration_sec'])} | {d['steps']:,} | {d['mean_cadence']:.0f} |")
    for form in ("time", "fixed"):
        rs = [r for r in results if r["form"] == form]
        if not rs:
            continue
        L += ["", f"## {FORM_KO[form]}", ""]
        if form == "time":
            L += ["하루를 시간으로 4마디씩 나눈다. 기록마다 받는 몫은 기록 길이의 제곱근에 비례한다(짧은 달리기도 묻히지 않게).",
                  "편곡 단계(0~4)는 그 구간의 에너지 순위로 정하고, 곡 뒤로 갈수록 조금씩 올라간다. 뛴 구간은 절정, 멈춘 곳은 쉬어가기."]
        else:
            L += [f"**파트 하나 = {opt['bars_per_part']}마디 = 걸음 {opt['steps_per_part']}개.** "
                  f"벌스 → 프리코러스 → 코러스 순서로 돌고, 걸음 {opt['steps_per_part']}개를 다 걸으면 다음 파트로 넘어간다.",
                  "멈춰 있던 시간은 걸음이 없으니 곡에서 자리를 차지하지 않는다. 마지막 파트만 남은 걸음으로 채운다.",
                  "벌스는 편곡 단계 1~2, 프리코러스 2~3(뒤 4마디에서 한 단계 올림), 코러스 3~4(에너지가 높거나 뛴 곳이면 4)."]
        L += ["", "| 곡 | 템포 | 조 | 마디 | 길이 | 파일 |", "| --- | --- | --- | --- | --- | --- |"]
        for r in rs:
            f = os.path.relpath(r["mp3"] or r["mid"], os.path.dirname(path)).replace("\\", "/")
            L.append(f"| {r['genre_ko']} | {r['tempo']} | {r['key']} | {r['bars']} | {_fmt_sec(r.get('seconds', 0))} | [{os.path.basename(f)}]({f.replace(' ', '%20')}) |")
        notes = [f"- {r['genre_ko']}: {r['note']}" for r in rs if r.get("note")]
        if notes:
            L += [""] + notes
        r0 = rs[0]
        if form == "time":
            L += ["", f"구간표({r0['genre_ko']} 기준, 프레이즈 수는 템포에 따라 장르마다 다르다)", "",
                  "| 마디 | 시각 | 역할 | 단계 | 에너지 | 케이던스 | 소리 크기(dB) |", "| --- | --- | --- | --- | --- | --- | --- |"]
            for i, p in enumerate(r0["phrases"]):
                cad = f"{p['cadence']:.0f}" if p["cadence"] else "-"
                L.append(f"| {i * 4 + 1}–{i * 4 + 4} | {p['clock']} | {W.ROLE_KO[p['role']]} | {p['level']} | {p['energy']:.2f} | {cad} | {r0['rms_db'][i] if r0['rms_db'] else '-'} |")
        else:
            L += ["", "파트표(장르 모두 같다. 마디 = 파트마다 고정)", "",
                  "| 파트 | 마디 | 걸음 구간 | 시각 | 편곡 단계(앞·뒤 4마디) | 케이던스 |", "| --- | --- | --- | --- | --- | --- |"]
            parts = {}
            for p in r0["phrases"]:
                parts.setdefault(p["part"], []).append(p)
            bpp = opt["bars_per_part"]
            for k, ps in parts.items():
                cads = [p["cadence"] for p in ps if p["cadence"]]
                cad = f"{np.mean(cads):.0f}" if cads else "-"
                L.append(f"| {k + 1}. {W.PART_KO[ps[0]['part_label']]} | {k * bpp + 1}–{(k + 1) * bpp} | "
                         f"{ps[0]['step_from'] + 1:,}–{ps[-1]['step_to']:,} ({ps[0]['part_steps']}걸음) | {ps[0]['clock']} | "
                         f"{' · '.join(str(p['level']) for p in ps)} | {cad} |")
        L += ["", "코드(4마디마다 한 줄, 첫 곡 기준)", "", "```"]
        ch = r0["chords"]
        L += ["  ".join(f"{c:<10}" for c in ch[i:i + 4]).rstrip() for i in range(0, len(ch), 4)]
        L += ["```"]
    L += ["", "## 장르별 규칙", "",
          "| 장르 | 템포 | 걸음과 이어지는 곳 |", "| --- | --- | --- |",
          "| 앰비언트 피아노 | 걷기 케이던스 × 0.6 (62–76) | 드럼 없음. 걸음 빠르기 = 아르페지오 촘촘함, 에너지 = 현악·첼레스타가 더해짐 |",
          "| 밤 시티팝 | 걷기 케이던스(110–120) | 참고곡(Misty Memory Night Version) 화면 녹화를 분석해 짠 누디스코·프렌치 하우스 구성: 도입 → 저음·고음을 깎은 필터 그루브 → 필터가 열리며 본 구간(거의 i m9 한 화음, 2마디째 베이스가 한 음 위, 4마디째 iv·v) ↔ 그루브(단계 2) / 브레이크다운(단계 0~1, 킥·베이스 없이 화음이 움직이고 다음 본 구간 앞에서 하이햇이 점점). 4/4 킥, 8분 뒷박 하이햇, 16분 뒷박 살짝 스윙, 보컬 찹, 절정에 톱니파 리드. **도시 소음**: 실제 케이던스의 발소리, 구핸드폰 버튼으로 그날 걸음 수·그때 시각을 누름, 멈춘 곳의 수다·횡단보도 신호, 지나가는 차·본 구간 앞 '빵빵'(빗소리 없음) |",
          "| 보사노바 | 걷기 케이던스 × 1.1 (118–134) | 나일론 기타 보사 리듬이 늘 깔리고, 단계에 따라 베이스 → 림샷 → 하이햇/라이드·현악. 셰이커 없음 |",
          "| 드럼앤베이스 | 달린 케이던스(168–176), 없으면 174 | 뛴 구간 = 풀 브레이크비트, 걸은 구간 = 하프타임, 쉬는 곳 = 패드·합창 |",
          "| 풍악 | 걷기 케이던스 × 0.85 (평소 84–104), 고조는 더 빠르게(96–118), 풀이는 15% 느리게, 점4분음표 박 | 사물놀이(꽹과리·징·장구·북, 직접 합성) + 가야금·거문고·피리·태평소·해금. 장구 평소 = 덩 끼 끼 쿵 따 쿵, 고조(단계 3 이상·뛴 곳) = 쿵 따 쿵 쿵 따 쿵, 전환 직전 장단은 덩을 작게 시작해 크게. 북 = 쿵 따 쿵 따. 시작은 다 같이 / 가야금 먼저(3초 안에 쌓임) / 장구만 먼저 중 무작위. 고조가 풀리면 가야금·거문고·해금·태평소 중 하나가 독주 |",
          "", "공통: 4마디 격자, 드럼 필인 없음, 멜로디 높낮이 = 그 구간 걸음 세기 곡선, 조 = 하루 걸음 수 % 12."]
    open(path, "w", encoding="utf-8").write("\n".join(L) + "\n")


def main():
    for s in (sys.stdout, sys.stderr):
        try:
            s.reconfigure(encoding="utf-8")
        except Exception:
            pass
    ap = argparse.ArgumentParser(description="새 장르 예시곡")
    ap.add_argument("--date", help="YYYY-MM-DD (기본: 기록이 있는 가장 최근 날)")
    ap.add_argument("--demo", action="store_true", help="시험용 가짜 한 달 기록도 쓴다")
    ap.add_argument("--genres", default="all", help="ambient,citypop,bossa,dnb,pungak 또는 all")
    ap.add_argument("--form", default="both", choices=["time", "fixed", "both"])
    ap.add_argument("--steps-per-part", type=int, default=400, help="fixed: 파트 하나에 쓰는 걸음 수")
    ap.add_argument("--bars-per-part", type=int, default=8, help="fixed: 파트 하나의 마디 수(4의 배수)")
    ap.add_argument("--seconds", type=float, default=125, help="time: 곡 길이 목표(초)")
    ap.add_argument("--pungak-intro", default="random", choices=["random", "together", "gayageum", "janggu"],
                    help="풍악 시작: 무작위 / 다 같이 / 가야금 먼저(3초 안에 쌓임) / 장구만 먼저")
    ap.add_argument("--pungak-demos", action="store_true",
                    help="풍악 시작 3가지 × 독주(해금·태평소·거문고) 예시를 pungak_options/ 에 따로 만든다")
    ap.add_argument("--workers", type=int, default=3)
    ap.add_argument("--out", default=os.path.join(HERE, "output"))
    ap.add_argument("--list", action="store_true", help="기록이 있는 날 보기")
    a = ap.parse_args()
    ds = W.dates(a.demo)
    if a.list:
        for d, n in ds.items():
            print(d, f"{n:,}걸음")
        return
    date = a.date or (list(ds)[-1] if ds else None)
    recs = W.load_day(date, a.demo) if date else []
    if not recs:
        sys.exit(f"{date}: 걸음 기록이 없습니다. --list 로 날짜를 보세요.")
    genres = G.GENRES if a.genres == "all" else [g.strip() for g in a.genres.split(",")]
    forms = ["time", "fixed"] if a.form == "both" else [a.form]
    opt = dict(seconds=a.seconds, steps_per_part=a.steps_per_part, bars_per_part=a.bars_per_part, pungak_intro=a.pungak_intro)
    print(f"[날짜] {date}: 기록 {len(recs)}개, {W.total_steps(recs):,}걸음 → 장르 {len(genres)}개 × 구성 {len(forms)}개")
    base = os.path.join(a.out, date)
    results = []
    with ProcessPoolExecutor(max_workers=max(1, a.workers)) as ex:
        futs = [ex.submit(job, g, f, recs, opt, os.path.join(base, f)) for f in forms for g in genres]
        for fu in futs:
            r = fu.result()
            results.append(r)
            print(f"[곡] {FORM_KO[r['form']]} · {r['genre_ko']}: {r['bpm']} BPM, {r['key']}, {r['bars']}마디, "
                  f"{r.get('seconds', '?')}초, 단계 {''.join(str(p['level']) for p in r['phrases'])}"
                  + (f" | {r['note']}" if r.get("note") else ""), flush=True)
        if a.pungak_demos:                                          # 풍악 선택지 들어 보기용
            demos = [("together", "haegeum", "_시작-다같이_독주-해금"), ("gayageum", "taepyeongso", "_시작-가야금_독주-태평소"),
                     ("janggu", "geomungo", "_시작-장구_독주-거문고")]
            futs = [ex.submit(job, "pungak", "time", recs, opt, os.path.join(base, "pungak_options"), tag,
                              dict(pungak_intro=intro, pungak_solos=[solo])) for intro, solo, tag in demos]
            for fu in futs:
                r = fu.result()
                print(f"[풍악 예시] {os.path.basename(r['mp3'])}: {r['note']}", flush=True)
    write_doc(os.path.join(base, "설명.md"), date, recs, results, opt)
    json.dump([{k: v for k, v in r.items() if k != "chords"} for r in results],
              open(os.path.join(base, "summary.json"), "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    print(f"[완료] {base}")


if __name__ == "__main__":
    main()
