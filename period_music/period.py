"""주간·월간 걸음 작품 실행 파일.

예)
  ..\\.venv\\Scripts\\python.exe period.py --list
  ..\\.venv\\Scripts\\python.exe period.py --week latest
  ..\\.venv\\Scripts\\python.exe period.py --month 2026-11 --genre all
  ..\\.venv\\Scripts\\python.exe period.py --make-demo            (시험용 가짜 한 달 기록 만들기)
  ..\\.venv\\Scripts\\python.exe period.py --demo --month 2026-11  (가짜 기록으로 월간 작품)
"""
import argparse
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

from periodmusic import collect, demo, periods as P, works  # noqa: E402
from periodmusic.music_link import MUSIC_DIR, wm  # noqa: E402

GENRES = ["pop", "lofi", "jazz"] + list(wm.NEW_GENRES)   # 새 장르: ambient, citypop, bossa, dnb, pungak

DEMO_DIR = os.path.join(HERE, "demo_data")


def main():
    for s in (sys.stdout, sys.stderr):
        try:
            s.reconfigure(encoding="utf-8")
        except Exception:
            pass
    ap = argparse.ArgumentParser(description="여러 날의 걸음 기록 -> 주간·월간 작품(곡 모음)")
    ap.add_argument("--data", action="append", help="기록 폴더(여러 번 가능). 기본: music/data")
    ap.add_argument("--demo", action="store_true", help="시험용 가짜 기록(demo_data/)을 데이터로 씀")
    ap.add_argument("--make-demo", action="store_true", help="시험용 가짜 한 달 기록을 demo_data/에 만듦")
    ap.add_argument("--demo-month", default="2026-11", help="--make-demo로 만들 달(YYYY-MM)")
    ap.add_argument("--list", action="store_true", help="기록이 있는 날·주·월 보기")
    ap.add_argument("--week", help="주간 작품: ISO 주(예: 2026-W47) 또는 latest")
    ap.add_argument("--month", help="월간 작품: YYYY-MM 또는 latest")
    ap.add_argument("--genre", default="pop", choices=GENRES + ["all"],
                    help="장르(기본 pop): pop, lofi, jazz, ambient, citypop, bossa, dnb, pungak, all")
    ap.add_argument("--theme-only", action="store_true", help="테마곡만(요일·주차 트랙 없이)")
    ap.add_argument("--audio", default="mp3", choices=["mp3", "none"], help="none이면 MIDI만")
    ap.add_argument("--workers", type=int, default=4, help="동시에 만들 곡 수")
    ap.add_argument("--out", default=os.path.join(HERE, "output"), help="결과 폴더")
    a = ap.parse_args()

    if a.make_demo:
        y, m = map(int, a.demo_month.split("-"))
        demo.make_month(DEMO_DIR, y, m)
        if not (a.week or a.month or a.list):
            return
    folders = a.data or ([DEMO_DIR] if a.demo else [os.path.join(MUSIC_DIR, "data")])
    cache = os.path.join(HERE, "cache")
    records = collect.load_all(folders, cache)
    source = ", ".join(os.path.relpath(f, HERE) for f in folders) + (" (시험용 가짜 기록)" if a.demo else "")
    days, weeks, months = P.available(records)
    print(f"[기록] {len(records)}개, 걸은 날 {len(days)}일, 주 {len(weeks)}개, 달 {len(months)}개 ({source})")
    if a.list or not (a.week or a.month):
        by = P.by_date(records)
        for d in days:
            rs = by[d]
            print(f"  {d} ({P.WEEKDAYS[d.weekday()]}) {P.iso_week_id(d)}: "
                  + ", ".join(f"{r['start'][11:16]} {r['steps']}걸음" for r in rs))
        print("  주:", ", ".join(weeks) or "-")
        print("  달:", ", ".join(months) or "-")
        if not (a.week or a.month):
            return
    genres = GENRES if a.genre == "all" else [a.genre]
    targets = []
    if a.week:
        wid = P.resolve(a.week, weeks)
        targets.append(("week", wid, P.week_unit(wid, records)))
    if a.month:
        mid = P.resolve(a.month, months)
        targets.append(("month", mid, P.month_unit(mid, records)))
    for kind, pid, unit in targets:
        out_dir = os.path.join(a.out, ("demo_" if a.demo else "") + f"{kind}_{pid}")
        os.makedirs(out_dir, exist_ok=True)
        d = unit["day"]
        print(f"\n===== {'주간' if kind == 'week' else '월간'} 작품 {unit['title']} -> {out_dir}")
        print(f"[기간] 걸음 {d['steps']:,}, 걸은 시간 {d['duration_sec'] / 60:.0f}분, 분당 걸음 {d['mean_cadence']}, "
              f"에너지 {d['energy']}, 변동성 {d['variability']}, 성격 {d['mood']}")
        if not unit["walked"]:
            print("[건너뜀] 이 기간에는 걸은 기록이 없다")
            continue
        works.chart(kind, unit, os.path.join(out_dir, "걸음그래프.png"))
        jobs = works.assign_pop(works.plan_jobs(kind, unit, genres, out_dir, with_tracks=not a.theme_only),
                                P.unit_seed(unit))     # pop 곡끼리 반주·후렴·B메로가 겹치지 않게
        results = works.run_jobs(jobs, audio=a.audio != "none", workers=a.workers)
        works.write_docs(kind, unit, results, out_dir, source)
        for r in sorted(results, key=lambda r: (r["genre"], r["no"])):
            s = r["song"]
            print(f"  {r['name']}: {s['key']}, {s['bpm']}→{s['bpm_peak']} BPM, {s['song_length_sec']}초, "
                  f"진행 {s['progression']}, 마디 {s['bars_per_segment']}")
        print(f"[완료] {out_dir} 에 작품.md, 재생목록.m3u, 걸음그래프.png, summary.json, 곡 {len(results)}개")


if __name__ == "__main__":
    main()
