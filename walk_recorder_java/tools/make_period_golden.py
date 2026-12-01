"""Period.kt 비교용 기준값: period_music/periodmusic/periods.py 의 주·월 묶음 → app/src/test/resources/golden/period.json
가짜 기록(시드 고정)을 넣어 파이썬이 만든 구간 표·요약·시드·작품 이름을 저장한다(music 폴더의 walkmusic은 불러오지 않고 CONFIG만 대신 둔다)."""
import json, os, sys, types
import numpy as np
HERE = os.path.dirname(os.path.abspath(__file__))
PM = os.path.join(HERE, "..", "..", "period_music")
# music_link 대신 CONFIG만 있는 가짜 모듈
cfg = {"variability_norm": 0.25, "default_stride_m": 0.7}
pkg = types.ModuleType("periodmusic"); pkg.__path__ = [os.path.join(PM, "periodmusic")]
sys.modules["periodmusic"] = pkg
ml = types.ModuleType("periodmusic.music_link"); ml.CONFIG = cfg; ml.wm = None
sys.modules["periodmusic.music_link"] = ml
from periodmusic import periods as P  # noqa
import importlib.util
spec = importlib.util.spec_from_file_location("periodmusic.works", os.path.join(PM, "periodmusic", "works.py"))

rng = np.random.default_rng(11)
def fake_record(day, hh, mm, walk=True):
    start = f"{day}T{hh:02d}:{mm:02d}:00".replace("T", " ")
    if not walk:
        return {"label": f"r_{day}_{hh}", "start": start, "date": day, "start_hour": hh, "day": None, "segments": [], "amps": []}
    nseg = int(rng.integers(2, 6)); segs = []; amps = []; t = 0.0
    for k in range(nseg):
        stop = bool(rng.random() < 0.2); dur = round(float(rng.uniform(20, 90)), 1)
        steps = 0 if stop else int(dur * rng.uniform(1.4, 2.1))
        seg = {"seg": k, "kind": "stop" if stop else "walk", "start": round(t, 2), "end": round(t + dur, 2), "duration": dur,
               "steps": steps, "cadence": None if stop else round(float(rng.uniform(85, 125)), 1),
               "amp": round(float(rng.uniform(0.5, 3)), 3), "energy": 0.0 if stop else round(float(rng.uniform(0.1, 0.9)), 3),
               "dist_m": round(steps * 0.7, 1), "stop_ratio": 1.0 if stop else round(float(rng.uniform(0, 0.3)), 3),
               "stride": round(float(rng.uniform(0.6, 0.8)), 2)}
        t += dur; segs.append(seg); amps.append([round(float(x), 4) for x in rng.uniform(0.3, 4, min(80, max(steps, 1)))])
    sd = P.summarize(segs, [round(float(rng.uniform(0, 1)), 3)], [hh], True)
    day_d = dict(sd); day_d["curviness"] = round(float(rng.uniform(0, 1)), 3)
    return {"label": f"r_{day}_{hh}", "start": start, "date": day, "start_hour": hh, "day": day_d, "segments": segs, "amps": amps}

recs = []
for d in range(1, 31):
    day = f"2026-11-{d:02d}"
    if d % 5 == 0: continue                      # 걷지 않은 날
    recs.append(fake_record(day, int(rng.integers(6, 22)), 10))
    if d % 3 == 0: recs.append(fake_record(day, 19, 30))
    if d % 7 == 0: recs.append(fake_record(day, 8, 0, walk=False))
recs.sort(key=lambda r: r["start"])

def dump(u):
    return {"id": u["id"], "title": u["title"], "walked": u["walked"], "dates": u["dates"], "rows": u["rows"],
            "amps": u["amps"], "day": u["day"], "seed": P.unit_seed(u), "children": [dump(c) for c in u.get("children", [])]}
week = P.week_unit("2026-W47", recs); month = P.month_unit("2026-11", recs)
days, weeks, months = P.available(recs)
out = {"records": recs, "available": {"days": [d.isoformat() for d in days], "weeks": weeks, "months": months},
       "week": dump(week), "month": dump(month)}
p = os.path.join(HERE, "..", "app", "src", "test", "resources", "golden", "period.json")
json.dump(out, open(p, "w"), ensure_ascii=False, default=float)
print("ok", len(recs), weeks, week["day"]["steps"], P.unit_seed(week))
