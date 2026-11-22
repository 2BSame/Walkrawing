"""날짜·주·월로 묶고, 묶음 하나를 작곡 엔진(music/walkmusic.compose)의 입력으로 바꾼다.

작곡 엔진은 하루 기록을 "구간 표(seg_df) + 걸음(steps) + 하루 요약(day)"으로 받는다.
여기서는 같은 모양을 기간 단위로 만든다.
  하루(day)    = 그날 모든 기록의 구간을 시간 순으로 이어 붙인 것
  주(week)     = 월~일 7일. 하루 하나가 구간 하나(기록이 없는 날은 "멈춤" 구간 = 쉬어 가는 부분)
  월(month)    = 1~7일, 8~14일 ... 7일씩 묶은 "주차". 주차 하나가 구간 하나
  주차(chunk)  = 월간 작품의 한 트랙. 그 주차의 날짜 하나가 구간 하나
그래서 곡의 시간 흐름이 기간의 흐름(월요일 → 일요일, 1주차 → 5주차)이 되고, 걸음이 많은 날·주에
마디가 더 많이 가며, 그날·그 주의 에너지와 분당 걸음이 편곡 단계와 템포를 정한다.
"""
import zlib
from collections import Counter
from datetime import date, datetime, timedelta

import numpy as np
import pandas as pd

from .music_link import CONFIG

WEEKDAYS = "월화수목금토일"
AMP_PER_ROW = 160          # 묶음의 구간 하나에 넣을 걸음 세기 표본 수


def clip01(x):
    return float(np.clip(x, 0.0, 1.0))


def mood_of(energy, variability, curviness, stop_ratio, start_hour):
    """music/walkmusic/summary.py의 하루 성격 점수와 같은 식(그 코드는 고치지 않으므로 여기 같은 식을 둔다)."""
    if start_hour is None:
        daytime, night = 0.5, 0.5
    else:
        daytime = 1.0 if 9 <= start_hour < 17 else 0.3
        night = 1.0 if (start_hour >= 19 or start_hour < 5) else 0.2
    e, v, c, sr = energy, variability, curviness, stop_ratio
    mood = {"bright": clip01(0.6 * e + 0.4 * daytime), "calm": clip01(0.5 * (1 - e) + 0.5 * sr * 3),
            "sad": clip01(0.5 * night + 0.5 * (1 - e)), "dreamy": clip01(0.6 * c + 0.4 * (1 - v)),
            "tense": clip01(0.5 * v + 0.5 * e)}
    return {k: round(val, 3) for k, val in mood.items()}


def summarize(rows, curviness, start_hours, weighted_stop=True, cfg=CONFIG):
    """구간 행들로 작곡 엔진이 쓰는 요약(day dict)을 만든다. 하루 요약(build_summaries)과 같은 열."""
    steps = int(sum(r["steps"] for r in rows))
    dur = float(sum(r["duration"] for r in rows))
    act = [r for r in rows if r["steps"] > 0 and r.get("cadence")]
    cad = (sum(r["cadence"] * r["steps"] for r in act) / max(sum(r["steps"] for r in act), 1)) if act else 100.0
    en = [float(r["energy"]) for r in rows] or [0.0]
    var_raw = float(np.std(en)) if len(en) > 1 else 0.0
    if weighted_stop and dur > 0:
        stop = sum(r["stop_ratio"] * r["duration"] for r in rows) / dur
    else:
        stop = float(np.mean([r["stop_ratio"] for r in rows])) if rows else 1.0
    curv = float(np.mean(curviness)) if curviness else 0.0
    hours = [h for h in start_hours if h is not None]
    sh = Counter(hours).most_common(1)[0][0] if hours else None
    day = {"duration_sec": round(dur, 1), "steps": steps, "mean_cadence": round(cad, 1),
           "energy": round(float(np.mean(en)), 3),
           "variability": round(clip01(var_raw / cfg["variability_norm"]), 3), "variability_raw": round(var_raw, 3),
           "curviness": round(clip01(curv), 3), "curviness_deg_per_m": None,
           "stop_ratio": round(float(stop), 3), "total_dist_m": round(float(sum(r["dist_m"] for r in rows)), 1),
           "start_hour": sh}
    day["mood"] = mood_of(day["energy"], day["variability"], day["curviness"], day["stop_ratio"], sh)
    return day


def _sample(a, n):
    a = list(a)
    if len(a) <= n:
        return a
    idx = np.linspace(0, len(a) - 1, n).round().astype(int)
    return [a[i] for i in idx]


def unit_seed(unit):
    d = unit["day"]
    return zlib.crc32(f"{unit['id']}|{d['steps']}|{d['mean_cadence']}|{d['total_dist_m']}".encode("utf-8"))


# ---------------------------------------------------------------------------
# 하루
# ---------------------------------------------------------------------------
def day_unit(d, recs, cfg=CONFIG):
    """그날 기록들(recs)로 하루 묶음. 기록이 없거나 걸음이 없으면 빈 하루(멈춤)."""
    rows, amps, curv, hours, labels = [], [], [], [], []
    for r in recs:
        labels.append(r["label"])
        hours.append(r.get("start_hour"))
        if not r.get("day"):
            continue
        curv.append(r["day"]["curviness"])
        for s, a in zip(r["segments"], r["amps"]):
            row = dict(s)
            row["seg"] = len(rows)
            row["cadence"] = row.get("cadence")
            rows.append(row)
            amps.append(a)
    if not rows:                                          # 걷지 않은 날: 작곡 엔진이 읽을 수 있게 멈춤 구간 하나
        rows = [{"seg": 0, "kind": "stop", "start": 0.0, "end": 60.0, "duration": 0.0, "steps": 0, "cadence": None,
                 "amp": 0.0, "energy": 0.0, "dist_m": 0.0, "stop_ratio": 1.0, "stride": cfg["default_stride_m"]}]
        amps = [[]]
    day = summarize(rows, curv, hours, weighted_stop=True, cfg=cfg)
    wd = WEEKDAYS[d.weekday()]
    return {"id": f"day_{d.isoformat()}", "kind": "day", "date": d.isoformat(), "dates": [d.isoformat()],
            "title": f"{d.month}/{d.day}({wd})", "rows": rows, "amps": amps, "day": day,
            "recordings": labels, "starts": [r["start"][11:16] for r in recs], "walked": day["steps"] >= 10}


def as_row(unit, i, cfg=CONFIG):
    """하루·주차 묶음 하나를 상위 묶음(주·월)의 구간 하나로."""
    d = unit["day"]
    walk = d["steps"] >= 10
    amp_all = [x for a in unit["amps"] for x in a]
    st = [(r["stride"], r["steps"]) for r in unit["rows"] if r["steps"] > 0 and r.get("stride")]
    stride = sum(s * n for s, n in st) / max(sum(n for _, n in st), 1) if st else cfg["default_stride_m"]
    row = {"seg": i, "kind": "walk" if walk else "stop", "start": float(i), "end": float(i + 1),
           "duration": d["duration_sec"], "steps": d["steps"], "cadence": d["mean_cadence"] if walk else None,
           "amp": round(float(np.mean(amp_all)), 3) if amp_all else 0.0, "energy": d["energy"] if walk else 0.0,
           "dist_m": d["total_dist_m"], "stop_ratio": d["stop_ratio"] if walk else 1.0, "stride": round(stride, 2)}
    return row, _sample(amp_all, AMP_PER_ROW)


def group_unit(uid, kind, title, children, cfg=CONFIG):
    """하위 묶음(날 또는 주차)들을 구간으로 하는 상위 묶음."""
    rows, amps = [], []
    for i, c in enumerate(children):
        r, a = as_row(c, i, cfg)
        rows.append(r)
        amps.append(a)
    curv = [c["day"]["curviness"] for c in children if c["day"]["steps"] >= 10]
    hours = [c["day"]["start_hour"] for c in children if c["day"]["steps"] >= 10]
    day = summarize(rows, curv, hours, weighted_stop=False, cfg=cfg)
    dates = [x for c in children for x in c["dates"]]
    return {"id": uid, "kind": kind, "title": title, "dates": dates, "rows": rows, "amps": amps, "day": day,
            "children": children, "walked": day["steps"] >= 10}


def composer_input(unit):
    """작곡 엔진 입력: (구간 표, 걸음 표, 요약)."""
    seg_df = pd.DataFrame(unit["rows"])
    seg_df["cadence"] = seg_df["cadence"].astype(object).where(seg_df["cadence"].notna(), None)
    st = [(i, a) for i, amps in enumerate(unit["amps"]) for a in amps]
    steps = pd.DataFrame({"seg": [i for i, _ in st], "amp": [a for _, a in st]})
    steps["t"] = np.arange(len(steps), dtype=float)
    steps["stride"] = steps["seg"].map(seg_df["stride"]).astype(float) if len(steps) else []
    return seg_df, steps, unit["day"]


# ---------------------------------------------------------------------------
# 기간 묶기
# ---------------------------------------------------------------------------
def by_date(records):
    out = {}
    for r in records:
        out.setdefault(date.fromisoformat(r["date"]), []).append(r)
    return out


def iso_week_id(d):
    y, w, _ = d.isocalendar()
    return f"{y}-W{w:02d}"


def week_dates(week_id):
    y, w = week_id.split("-W")
    monday = date.fromisocalendar(int(y), int(w), 1)
    return [monday + timedelta(days=i) for i in range(7)]


def week_unit(week_id, records, cfg=CONFIG):
    """ISO 주(월~일). 하루 하나 = 구간 하나."""
    days = by_date(records)
    ds = week_dates(week_id)
    children = [day_unit(d, days.get(d, []), cfg) for d in ds]
    title = f"{week_id} ({ds[0].month}/{ds[0].day}~{ds[-1].month}/{ds[-1].day})"
    return group_unit(f"week_{week_id}", "week", title, children, cfg)


def month_chunks(month_id):
    """그달을 1~7일, 8~14일, ... 7일씩 나눈 주차(마지막 주차는 남은 날)."""
    y, m = map(int, month_id.split("-"))
    first = date(y, m, 1)
    nxt = date(y + (m == 12), m % 12 + 1, 1)
    days = [first + timedelta(days=i) for i in range((nxt - first).days)]
    return [days[i:i + 7] for i in range(0, len(days), 7)]


def chunk_unit(month_id, n, ds, records, cfg=CONFIG):
    days = by_date(records)
    children = [day_unit(d, days.get(d, []), cfg) for d in ds]
    title = f"{n}주차 ({ds[0].month}/{ds[0].day}~{ds[-1].month}/{ds[-1].day})"
    return group_unit(f"chunk_{month_id}_{n}", "chunk", title, children, cfg)


def month_unit(month_id, records, cfg=CONFIG):
    chunks = [chunk_unit(month_id, n + 1, ds, records, cfg) for n, ds in enumerate(month_chunks(month_id))]
    return group_unit(f"month_{month_id}", "month", f"{month_id} 한 달", chunks, cfg)


def available(records):
    """기록이 있는 날·주·월 목록."""
    days = sorted(by_date(records))
    weeks = sorted({iso_week_id(d) for d in days})
    months = sorted({f"{d.year}-{d.month:02d}" for d in days})
    return days, weeks, months


def resolve(spec, options):
    """'latest' 또는 정확한 이름."""
    if spec in (None, "", "latest"):
        return options[-1] if options else None
    return spec
