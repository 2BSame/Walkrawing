"""걸음 기록(하루) → 4마디 프레이즈 목록.

나누는 방법 두 가지
  time  : 하루를 시간으로 나눠 4마디씩. 기록마다 받는 몫은 기록 길이의 제곱근에 비례(짧은 달리기도 묻히지 않게).
          구간 에너지·빠르기 순위로 편곡 단계(0~4)를 정하고, 멈춘 곳·긴 공백 뒤는 쉬어가기.
  fixed : 파트(벌스 → 프리코러스 → 코러스 → 벌스 …)를 늘 같은 마디 수(기본 8마디)로 고정하고,
          파트 하나 = 걸음 X개(기본 400걸음). 걸음 X개를 다 걸으면 다음 파트로 넘어간다.
          멈춰 있던 시간은 걸음이 없으니 곡에서 자리를 차지하지 않는다. 마지막 파트만 남은 걸음.

데이터는 period_music이 만들어 둔 분석 캐시(period_music/cache/*.json)를 읽는다. 없으면 period_music으로 분석한다.
"""
import glob
import json
import math
import os
import sys
from datetime import datetime

import numpy as np

PKG = os.path.dirname(os.path.abspath(__file__))                  # music/walkmusic/newgenres
MUSIC = os.path.dirname(os.path.dirname(PKG))                      # music
ROOT = os.path.dirname(MUSIC)                                      # 저장소 맨 위
PERIOD = os.path.join(ROOT, "period_music")
CACHE = os.path.join(PERIOD, "cache")
SOURCES = [os.path.join(ROOT, "music", "data")]
DEMO = os.path.join(PERIOD, "demo_data")
RUN_CAD = 145            # 이 케이던스(걸음/분) 이상이면 '뛴 것'
GAP_BREAK_SEC = 600      # 기록 사이가 10분 넘게 비면 새 외출(쉬어가기)

ROLE_KO = {"intro": "인트로", "outro": "아웃트로", "break": "쉬어가기", "peak": "절정", "main": "본론",
           "verse": "벌스", "pre": "프리코러스", "chorus": "코러스"}
PART_KO = {"V": "벌스", "P": "프리코러스", "C": "코러스"}


def _skip(path, demo):
    p = path.replace("\\", "/").lower()
    if "/sample" in p or os.path.basename(p).startswith("sample"):
        return True
    return os.path.basename(p).startswith("demo_") and not demo


def load_day(date, demo=False):
    """그날의 기록 목록(시간 순). 각 기록 = day 요약 + segments + amps(구간별 걸음 세기)."""
    recs = []
    for f in sorted(glob.glob(os.path.join(CACHE, "*.json"))):
        if os.path.basename(f) == "sample.json":
            continue
        try:
            x = json.load(open(f, encoding="utf-8"))
        except (OSError, ValueError):
            continue
        if x.get("date") == date and not _skip(x.get("path", f), demo) and x.get("segments"):
            recs.append(x)
    if not recs:                                             # 캐시가 없으면 period_music으로 분석
        sys.path.insert(0, PERIOD)
        from periodmusic import collect
        allr = collect.load_all(SOURCES + ([DEMO] if demo else []), CACHE, say=lambda *a: None)
        recs = [r for r in allr if r["date"] == date and not _skip(r.get("path", ""), demo)]
    return sorted(recs, key=lambda r: r["start"])


def dates(demo=False):
    out = {}
    for f in glob.glob(os.path.join(CACHE, "*.json")):
        try:
            x = json.load(open(f, encoding="utf-8"))
        except (OSError, ValueError):
            continue
        if os.path.basename(f) != "sample.json" and not _skip(x.get("path", f), demo):
            out.setdefault(x["date"], 0)
            out[x["date"]] += int(x["day"]["steps"])
    return dict(sorted(out.items()))


def cadences(recs):
    """(걷기 케이던스, 달리기 케이던스 또는 None): 구간 길이로 가중한 값."""
    w = r = wr = rr = 0.0
    for rec in recs:
        for s in rec["segments"]:
            c = s.get("cadence")
            if s["kind"] == "stop" or not c:
                continue
            if c >= RUN_CAD:
                r += c * s["duration"]
                rr += s["duration"]
            else:
                w += c * s["duration"]
                wr += s["duration"]
    return (w / wr if wr else 110.0), (r / rr if rr else None)


def total_steps(recs):
    return int(sum(r["day"]["steps"] for r in recs))


# ----------------------------------------------------------------------------
def _amp_at(rec, t):
    segs = rec["segments"]
    i = next((k for k, s in enumerate(segs) if s["start"] <= t < s["end"]), len(segs) - 1)
    s = segs[i]
    amps = rec.get("amps") or []
    a = amps[i] if i < len(amps) and amps[i] else [s["amp"]]
    f = (t - s["start"]) / max(s["duration"], 1e-6)
    return float(a[min(len(a) - 1, max(0, int(f * len(a))))])


def _features(recs, pieces, n_pts=16):
    """pieces = [(기록 번호, 시작 초, 끝 초)] → 에너지·케이던스·멈춤·달리기 비율·걸음 수·걸음 세기 16점."""
    tot = e = cad = cad_w = stop = run = steps = 0.0
    for ri, t0, t1 in pieces:
        for s in recs[ri]["segments"]:
            o = min(t1, s["end"]) - max(t0, s["start"])
            if o <= 0:
                continue
            tot += o
            e += s["energy"] * o
            steps += s["steps"] * o / max(s["duration"], 1e-6)
            if s["kind"] == "stop":
                stop += o
            elif s.get("cadence"):
                cad += s["cadence"] * o
                cad_w += o
                if s["cadence"] >= RUN_CAD:
                    run += o
    length = sum(t1 - t0 for _, t0, t1 in pieces)
    pts = []
    for k in range(n_pts):
        u = (k + 0.5) / n_pts * length
        for ri, t0, t1 in pieces:
            if u <= t1 - t0:
                pts.append(_amp_at(recs[ri], t0 + u))
                break
            u -= t1 - t0
        else:
            pts.append(_amp_at(recs[pieces[-1][0]], pieces[-1][2] - 1e-3) if pieces else 0.0)
    tot = max(tot, 1e-6)
    return dict(energy=e / tot, cadence=(cad / cad_w) if cad_w else None, stop=stop / tot, run=run / tot,
                steps=steps, seconds=length, amp_pts=pts, rec=pieces[0][0] if pieces else 0,
                clock=_clock(recs, pieces[0]) if pieces else "")


def _clock(recs, piece):
    ri, t0, _ = piece
    st = datetime.fromisoformat(recs[ri]["start"])
    sec = st.hour * 3600 + st.minute * 60 + st.second + t0
    return f"{int(sec // 3600) % 24:02d}:{int(sec % 3600 // 60):02d}"


def _gap_before(recs, ri):
    if ri == 0:
        return 0.0
    a = datetime.fromisoformat(recs[ri - 1]["start"]).timestamp() + recs[ri - 1]["day"]["duration_sec"]
    return datetime.fromisoformat(recs[ri]["start"]).timestamp() - a


def plan_time(recs, n):
    """하루를 시간으로 n개의 4마디 프레이즈로 나눈다."""
    w = np.sqrt([max(r["day"]["duration_sec"], 1.0) for r in recs])
    share = w / w.sum() * n
    k = np.maximum(1, np.floor(share)).astype(int)
    while k.sum() < n:
        k[int(np.argmax(share - k))] += 1
    while k.sum() > n:
        k[int(np.argmax(k))] -= 1
    phr = []
    for ri, (r, kk) in enumerate(zip(recs, k)):
        dur = r["day"]["duration_sec"]
        for j in range(int(kk)):
            f = _features(recs, [(ri, dur * j / kk, dur * (j + 1) / kk)])
            f.update(new_outing=(j == 0 and _gap_before(recs, ri) > GAP_BREAK_SEC))
            phr.append(f)
    _finish(phr, "time")
    return phr


def _timeline(recs):
    out, k = [], 0.0
    for ri, r in enumerate(recs):
        for si, s in enumerate(r["segments"]):
            out.append((ri, si, k, k + s["steps"]))
            k += s["steps"]
    return out, k


def _pieces_by_steps(recs, tl, k0, k1):
    pieces = []
    for ri, si, a, b in tl:
        lo, hi = max(a, k0), min(b, k1)
        if hi <= lo or b <= a:
            continue
        s = recs[ri]["segments"][si]
        pieces.append((ri, s["start"] + (lo - a) / (b - a) * s["duration"], s["start"] + (hi - a) / (b - a) * s["duration"]))
    merged = []
    for p in pieces:
        if merged and merged[-1][0] == p[0] and abs(merged[-1][2] - p[1]) < 1e-6:
            merged[-1] = (p[0], merged[-1][1], p[2])
        else:
            merged.append(p)
    return merged


def plan_fixed(recs, steps_per_part=400, bars_per_part=8, order=("V", "P", "C")):
    """파트 하나 = bars_per_part 마디 = 걸음 steps_per_part 개. 파트는 order 순서로 돈다."""
    if bars_per_part % 4:
        raise ValueError("파트 마디 수는 4의 배수여야 합니다")
    tl, total = _timeline(recs)
    n_parts = max(1, math.ceil(total / steps_per_part))
    per = bars_per_part // 4
    phr = []
    for k in range(n_parts):
        k0, k1 = k * steps_per_part, min(total, (k + 1) * steps_per_part)
        label = order[k % len(order)]
        for h in range(per):
            a, b = k0 + (k1 - k0) * h / per, k0 + (k1 - k0) * (h + 1) / per
            f = _features(recs, _pieces_by_steps(recs, tl, a, b))
            f.update(part=k, part_label=label, half=h, per=per, step_from=int(round(a)), step_to=int(round(b)),
                     part_steps=int(round(k1 - k0)))
            phr.append(f)
    _finish(phr, "fixed")
    return phr


def _finish(phr, mode):
    n = len(phr)
    walk = [p["cadence"] for p in phr if p["cadence"] and p["run"] < 0.5]
    base = float(np.median(walk)) if walk else 110.0
    allamp = np.concatenate([p["amp_pts"] for p in phr])
    glo, ghi = np.percentile(allamp, [5, 95])
    for i, p in enumerate(phr):
        a = np.array(p["amp_pts"], float)
        g = np.clip((a - glo) / max(ghi - glo, 1e-6), 0, 1)
        loc = (a - a.min()) / max(np.ptp(a), 1e-6)
        c = 0.5 * g + 0.5 * loc
        c = np.convolve(np.pad(c, 1, mode="edge"), [0.25, 0.5, 0.25], mode="valid")
        p["contour"] = [round(float(v), 3) for v in c]
        p["cad_rel"] = (p["cadence"] or base) / base
        p["pos"] = i / max(1, n - 1)
    score = np.array([p["energy"] + 0.3 * p["pos"] + 0.6 * p["run"] for p in phr])
    rank = score.argsort().argsort() / max(1, n - 1)
    seen = {}
    prev_role = None
    for i, p in enumerate(phr):
        r = rank[i]
        if mode == "time":
            lv = 1 + int(round(r * 3))
            if i == 0:
                role, lv = "intro", 1
            elif i == n - 1 and n > 2 and p["run"] <= 0.3:          # 뛰면서 끝난 날은 절정으로 끝낸다
                role, lv = "outro", 1
            elif p["run"] > 0.3:
                role, lv = "peak", 4
            elif p["stop"] > 0.3 or p.get("new_outing"):
                role, lv = "break", 0
            elif lv == 4:
                role = "peak"
            else:
                role = "main"
            letter = {"peak": "B", "break": "C"}.get(role, "A")
            p["var"] = seen.get(letter, 0)
            seen[letter] = p["var"] + 1
            p["first"] = role != prev_role
        else:
            lab = p["part_label"]
            if lab == "V":
                role, letter, lv = "verse", "A", (1 if r < 0.5 else 2)
            elif lab == "P":
                role, letter, lv = "pre", "P", (2 if r < 0.5 else 3)
                if p["half"] == p["per"] - 1:
                    lv = min(3, lv + 1)
            else:
                role, letter, lv = "chorus", "B", (4 if (r >= 0.4 or p["run"] > 0.3) else 3)
            if i == 0:
                lv = 1
            p["var"] = seen.get(lab, 0) * p["per"] + p["half"]
            if p["half"] == p["per"] - 1:
                seen[lab] = seen.get(lab, 0) + 1
            p["first"] = p["half"] == 0
        p.update(role=role, letter=letter, level=int(lv))
        prev_role = role
