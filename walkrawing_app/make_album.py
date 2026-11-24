"""앨범 하나(하루·주간·월간)의 곡을 만든다. 서버가 따로 띄워서 돌리고, 진행 상황을 album.json에 적는다.

  하루 앨범: 01 그날 전체(그날 기록을 시간 순으로 이어 붙임) + 기록이 여럿이면 기록마다 한 곡
  주간 앨범: 01 주간 테마(월~일 = 곡의 흐름) + 걸은 요일마다 한 곡     (period_music과 같은 방식)
  월간 앨범: 01 월간 테마(1주차~ = 곡의 흐름) + 주차마다 한 곡
곡 만들기는 music(작곡 엔진)과 period_music(기간 묶기)을 그대로 쓴다.

장르: pop · lofi · jazz 하나를 고르면 모든 곡이 그 장르다.
      random 이면 곡마다 셋 중 하나를 랜덤으로 고르되 pop은 최소 2곡이다(곡이 2개 이하면 모두 pop).

  python make_album.py --album-dir library/<id> --scope week --target 2026-W47 --genre random [--genre-seed 42] [--demo]
"""
import argparse
import json
import os
import random
import sys
import traceback
from concurrent.futures import ProcessPoolExecutor, as_completed
from datetime import date, datetime

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
PERIOD = os.path.join(ROOT, "period_music")
sys.path.insert(0, PERIOD)

from periodmusic import collect, periods as P, works  # noqa: E402

SOURCES = [os.path.join(ROOT, "music", "data")]
DEMO = os.path.join(PERIOD, "demo_data")
MONTHS = "1월 2월 3월 4월 5월 6월 7월 8월 9월 10월 11월 12월".split()
GENRES = ("pop", "lofi", "jazz")                          # 원래 장르
NEW_GENRES = ("ambient", "citypop", "bossa", "dnb", "pungak")   # 새 장르(music/walkmusic/newgenres)
MIN_POP = 2                                               # 랜덤일 때 pop 최소 곡 수(사용자 규칙)
# 장르마다 컨셉(느낌 묶음). 랜덤은 앨범 안에서 컨셉이 최대한 겹치지 않게 고른다(2026-11-23 사용자 지시).
CONCEPT = {"pop": "팝", "citypop": "팝", "lofi": "잔잔", "ambient": "잔잔",
           "jazz": "재즈", "bossa": "재즈", "dnb": "전자", "pungak": "국악"}


def random_genres(n, rng):
    """곡 n개의 장르를 랜덤으로 고른다(8장르 전부 후보).

    1. pop을 MIN_POP곡 넣는다(곡이 그보다 적으면 모두 pop).
    2. 나머지는 덜 나온 장르 중에서, 그 컨셉이 가장 덜 나온 것을 랜덤으로 고른다.
       (같은 장르는 다른 장르가 다 한 번씩 나온 뒤에야 다시 나오고, 같은 컨셉 두 번째는 빈 컨셉이 없을 때만)
    3. 순서를 섞되, 바로 옆 곡끼리 컨셉이 같은 경우가 가장 적은 순서를 고른다.
    """
    out = ["pop"] * min(MIN_POP, n)
    pool = [g for g in GENRES + NEW_GENRES if g != "pop"]
    while len(out) < n:
        gcount = {g: out.count(g) for g in pool}
        ccount = {c: sum(CONCEPT[g] == c for g in out) for c in set(CONCEPT.values())}
        cand = [g for g in pool if gcount[g] == min(gcount.values())]
        low = min(ccount[CONCEPT[g]] for g in cand)
        out.append(rng.choice([g for g in cand if ccount[CONCEPT[g]] == low]))
    best_order, best_bad = None, None
    for _ in range(200):
        order = out[:]
        rng.shuffle(order)
        bad = sum(CONCEPT[a] == CONCEPT[b] for a, b in zip(order, order[1:]))
        if best_bad is None or bad < best_bad:
            best_order, best_bad = order, bad
        if bad == 0:
            break
    return best_order


def assign_genres(jobs, rng):
    """곡 순서대로 랜덤 장르를 붙이고, 파일 이름 끝의 장르(…_pop)와 mid 경로도 맞춘다."""
    jobs = sorted(jobs, key=lambda j: j["order"])
    for j, g in zip(jobs, random_genres(len(jobs), rng)):
        old = "_" + j["genre"]
        if not j["name"].endswith(old):
            raise RuntimeError(f"곡 이름에 장르가 없습니다: {j['name']}")
        j["name"] = j["name"][: -len(old)] + "_" + g
        j["mid"] = os.path.join(os.path.dirname(j["mid"]), j["name"] + ".mid")
        j["genre"] = g


def save(adir, album):
    p = os.path.join(adir, "album.json")
    try:                                                   # 그사이 서버가 표지를 저장했으면 그 값을 살린다
        cur = json.load(open(p, encoding="utf-8"))
        for k in ("cover", "cover_sel"):
            if cur.get(k):
                album[k] = cur[k]
        if cur.get("cover"):
            album["title"] = cur.get("title", album["title"])
    except (OSError, ValueError):
        pass
    tmp = p + ".tmp"
    json.dump(album, open(tmp, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    os.replace(tmp, p)


def slot_info(u):
    """상세 보기용: 하위 묶음(날·주차) 또는 구간의 걸음·빠르기."""
    if u.get("children"):
        return [{"label": c["title"], "steps": c["day"]["steps"], "cadence": c["day"]["mean_cadence"] if c["walked"] else None,
                 "energy": c["day"]["energy"] if c["walked"] else 0, "walked": c["walked"]} for c in u["children"]]
    return [{"label": f"구간 {i + 1}", "steps": r["steps"], "cadence": r["cadence"], "energy": r["energy"],
             "walked": r["kind"] != "stop"} for i, r in enumerate(u["rows"])]


def plan(scope, target, genre, adir, recs):
    """(앨범 제목, 상세, 작업 목록)."""
    if scope == "day":
        d = date.fromisoformat(target)
        mine = [r for r in recs if r["date"] == target]
        unit = P.day_unit(d, mine)
        seed = P.unit_seed(unit)
        title = f"{d.month}월 {d.day}일, 하루 걸음"
        jobs = [dict(no=1, name=f"01_하루_{target}_{genre}", unit=unit, seed=seed, genre=genre, sec=150.0,
                     what="그날 전체", title=f"{d.month}월 {d.day}일 하루", slot=None)]
        if len(mine) > 1:
            for i, r in enumerate(mine):
                u = P.day_unit(d, [r])
                jobs.append(dict(no=i + 2, name=f"{i + 2:02d}_{r['start'][11:16].replace(':', '')}_{genre}", unit=u,
                                 seed=seed, genre=genre, sec=120.0, what="기록 하나",
                                 title=f"{r['start'][11:16]} 걸음", slot=None))
    elif scope == "week":
        unit = P.week_unit(target, recs)
        ds = P.week_dates(target)
        title = f"{ds[0].month}월 {ds[0].day}일 – {ds[-1].month}월 {ds[-1].day}일, 한 주 걸음"
        jobs = works.plan_jobs("week", unit, [genre], adir)
        for j in jobs:
            if j["no"] == 0:
                j.update(title="주간 테마", slot=None)
            else:
                c = unit["children"][j["no"] - 1]
                j.update(title=f"{P.WEEKDAYS[j['no'] - 1]}요일 {c['title'].split('(')[0]}", slot=j["no"] - 1)
    else:
        unit = P.month_unit(target, recs)
        y, m = map(int, target.split("-"))
        title = f"{y}년 {m}월, 한 달 걸음"
        jobs = works.plan_jobs("month", unit, [genre], adir)
        for j in jobs:
            if j["no"] == 0:
                j.update(title="월간 테마", slot=None)
            else:
                c = unit["children"][j["no"] - 1]
                j.update(title=c["title"], slot=j["no"] - 1)
    for k, j in enumerate(sorted(jobs, key=lambda j: j["no"])):
        j["order"] = k + 1
        j["mid"] = os.path.join(adir, j["name"] + ".mid")
    d = unit["day"]
    leaf = [x for c in unit.get("children", []) for x in (c.get("children") or [c])]   # 주간·월간의 날짜들
    detail = {"steps": d["steps"], "minutes": round(d["duration_sec"] / 60), "distance_km": round(d["total_dist_m"] / 1000, 2),
              "cadence": d["mean_cadence"], "energy": d["energy"], "variability": d["variability"], "mood": d["mood"],
              "walked_days": sum(1 for x in leaf if x["walked"]) if scope != "day" else None,
              "total_days": len(leaf) if scope != "day" else None,
              "recordings": len(unit.get("recordings", [])) if scope == "day" else sum(len(x.get("recordings", [])) for x in leaf),
              "slots": slot_info(unit), "slot_kind": {"day": "구간", "week": "요일", "month": "주차"}[scope]}
    return title, detail, jobs


def main():
    for s in (sys.stdout, sys.stderr):
        try:
            s.reconfigure(encoding="utf-8")
        except Exception:
            pass
    ap = argparse.ArgumentParser()
    ap.add_argument("--album-dir", required=True)
    ap.add_argument("--scope", required=True, choices=["day", "week", "month"])
    ap.add_argument("--target", required=True)
    ap.add_argument("--genre", default="random", choices=("random",) + GENRES + NEW_GENRES)
    ap.add_argument("--genre-seed", type=int, default=None, help="랜덤 장르를 다시 똑같이 뽑을 때")
    ap.add_argument("--demo", action="store_true")
    ap.add_argument("--workers", type=int, default=3)
    a = ap.parse_args()
    adir = os.path.abspath(a.album_dir)
    album = json.load(open(os.path.join(adir, "album.json"), encoding="utf-8"))
    try:
        recs = collect.load_all(SOURCES + ([DEMO] if a.demo else []), os.path.join(PERIOD, "cache"))
        title, detail, jobs = plan(a.scope, a.target, "pop" if a.genre == "random" else a.genre, adir, recs)
        if not jobs or detail["steps"] < 10:
            raise RuntimeError("이 기간에는 걸은 기록이 없습니다")
        if a.genre == "random":
            seed = a.genre_seed if a.genre_seed is not None else random.SystemRandom().randrange(1 << 30)
            assign_genres(jobs, random.Random(seed))
            album["genre_seed"] = seed
        works.assign_pop(jobs, album.get("genre_seed") or sum(map(ord, a.target)))   # pop 곡끼리 반주·후렴이 겹치지 않게
        album.update(title=title, detail=detail, status="making", total=len(jobs), done=0,
                     started=datetime.now().strftime("%Y-%m-%d %H:%M:%S"),
                     tracks=[{"order": j["order"], "title": j["title"], "what": j["what"], "slot": j["slot"],
                              "genre": j["genre"], "status": "waiting"} for j in sorted(jobs, key=lambda j: j["order"])])
        save(adir, album)
        print(f"[앨범] {title}: 곡 {len(jobs)}개 · 장르 {' '.join(t['genre'] for t in album['tracks'])}", flush=True)
        with ProcessPoolExecutor(max_workers=max(1, a.workers)) as ex:
            futs = {ex.submit(works.run_job, j, True): j for j in jobs}
            for f in as_completed(futs):
                j = futs[f]
                t = next(t for t in album["tracks"] if t["order"] == j["order"])
                try:
                    r = f.result()
                    s = r["song"]
                    t.update(status="done", file=os.path.basename(r["mp3"]) if r["mp3"] else None,
                             midi=os.path.basename(r["mid"]), seconds=s["song_length_sec"], key=s["key"],
                             bpm=s["bpm"], bpm_peak=s["bpm_peak"], progression=s["progression"],
                             form=s.get("form_name") or r["style"], genre=r["genre"], chords=s["chords"][:8],
                             comp=s.get("comp_name"), chorus_prog=s.get("chorus_prog"), pre_prog=s.get("pre_prog"))
                except Exception as e:                    # noqa: BLE001
                    t.update(status="failed", error=str(e))
                    traceback.print_exc()
                album["done"] = sum(1 for t in album["tracks"] if t["status"] in ("done", "failed"))
                save(adir, album)
                print(f"[곡] {j['title']} {t['status']} ({album['done']}/{album['total']})", flush=True)
        album["status"] = "done" if all(t["status"] == "done" for t in album["tracks"]) else "partial"
        album["finished"] = datetime.now().strftime("%Y-%m-%d %H:%M:%S")
    except Exception as e:                                # noqa: BLE001
        traceback.print_exc()
        album.update(status="failed", error=str(e))
    save(adir, album)
    print(f"[완료] {album['status']}", flush=True)


if __name__ == "__main__":
    main()
