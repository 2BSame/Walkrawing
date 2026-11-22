"""구간·하루 요약값(케이던스, 에너지, 보폭, 굴곡도)과 성격 점수

(walk_music.py를 역할별로 나눈 모듈. 다른 모듈에서 쓰는 이름은 아래 import에 모여 있다.)
"""
import numpy as np
import pandas as pd

from .config import CONFIG
from .segments import angle_diff, bearing, overlap

# ----------------------------------------------------------------------------
# 4. 요약값과 성격 점수
# ----------------------------------------------------------------------------
def clip01(x):
    return float(np.clip(x, 0.0, 1.0))


def curviness_of(gps, cfg=CONFIG):
    """경로를 일정 거리마다 다시 찍어 방향 변화 누적(도)/이동 거리(m)를 계산."""
    if gps is None:
        return 0.0
    cum = gps["cum"].to_numpy()
    step = cfg["curviness_step_m"]
    if cum[-1] < 3 * step:
        return 0.0
    cu, idx = np.unique(cum, return_index=True)
    marks = np.arange(0.0, cu[-1], step)
    la = np.interp(marks, cu, gps["lat"].to_numpy()[idx])
    lo = np.interp(marks, cu, gps["lon"].to_numpy()[idx])
    brg = bearing(la[:-1], lo[:-1], la[1:], lo[1:])
    turns = np.maximum(angle_diff(brg[:-1], brg[1:]) - cfg["curviness_deadzone_deg"], 0.0)
    return float(turns.sum() / cum[-1])


def robust_cadence(s):
    """
    케이던스 = 60 / (정상 범위 걸음 간격의 중앙값).
    폰을 한쪽 주머니에 넣으면 왼발/오른발 피크 세기가 달라 간격이 들쭉날쭉한데,
    평균은 이런 튀는 값에 끌려가므로 중앙값을 쓴다.
    """
    if not len(s) or not s["cadence"].notna().any():
        return np.nan
    iv = s.loc[s["cadence"].notna(), "interval"].to_numpy()
    return float(60.0 / np.median(iv))


def build_summaries(steps, gps, bounds, stops, start_hour=None, cfg=CONFIG):
    """구간 표와 하루 요약값/성격 점수를 계산."""
    steps = steps.copy()
    steps["seg"] = np.searchsorted(bounds[1:-1], steps["t"].to_numpy(), side="right")

    amp_ref = float(np.nanpercentile(np.abs(steps["amp"]), 90)) if len(steps) else 1.0
    amp_ref = amp_ref or 1.0
    rows = []
    stride_per_seg = {}
    for k in range(len(bounds) - 1):
        a, b = bounds[k], bounds[k + 1]
        s = steps[steps["seg"] == k]
        dur = b - a
        n = len(s)
        cad = robust_cadence(s)
        amp = float(np.nanmean(np.abs(s["amp"]))) if n else 0.0
        stop_ratio = overlap(a, b, stops) / max(dur, 1e-6)
        # 에너지 = 케이던스(70%) + 흔들림(30%), 각각 0~1로 정규화. 멈춘 시간만큼 낮춤
        cad_n = clip01(((cad if not np.isnan(cad) else 70) - 70) / 60.0)
        amp_n = clip01(amp / amp_ref)
        energy = (0.7 * cad_n + 0.3 * amp_n) * (1 - 0.5 * stop_ratio)
        if gps is not None:
            g = gps[(gps["t"] > a) & (gps["t"] <= b)]
            dist = float(g["dist"].sum())
        else:
            dist = 0.0
        # 보폭 = 구간 거리 / 구간 걸음 수 (걸음마다 GPS 속도를 쓰면 잡음이 큼)
        stride = dist / n if (n >= 10 and dist > 0) else np.nan
        if np.isnan(stride) or not (0.3 <= stride <= 1.4):
            stride = cfg["default_stride_m"]
        stride_per_seg[k] = stride
        rows.append({
            "seg": k, "kind": "stop" if stop_ratio >= 0.7 else "walk",
            "start": round(a, 1), "end": round(b, 1), "duration": round(dur, 1),
            "steps": int(n), "cadence": None if np.isnan(cad) else round(cad, 1),
            "amp": round(amp, 3), "energy": round(energy, 3), "dist_m": round(dist, 1),
            "stop_ratio": round(stop_ratio, 2), "stride": round(stride, 2),
        })
    seg_df = pd.DataFrame(rows)
    steps["stride"] = steps["seg"].map(stride_per_seg).astype(float)

    # ---- 하루 요약 ----
    energies = seg_df["energy"].to_numpy()
    total_time = bounds[-1] - bounds[0]
    cad_all = robust_cadence(steps)
    cad_all = 100.0 if np.isnan(cad_all) else cad_all
    var_raw = float(np.std(energies)) if len(energies) > 1 else 0.0
    curv_raw = curviness_of(gps, cfg)
    stop_total = overlap(bounds[0], bounds[-1], stops) / max(total_time, 1e-6)

    day = {
        "duration_sec": round(total_time, 1),
        "steps": int(len(steps)),
        "mean_cadence": round(cad_all, 1),
        "energy": round(float(np.mean(energies)), 3),
        "variability": round(clip01(var_raw / cfg["variability_norm"]), 3),
        "variability_raw": round(var_raw, 3),
        "curviness": round(clip01(curv_raw / cfg["curviness_norm"]), 3),
        "curviness_deg_per_m": round(curv_raw, 3),
        "stop_ratio": round(stop_total, 3),
        "total_dist_m": round(float(gps["dist"].sum()), 1) if gps is not None else 0.0,
        "start_hour": start_hour,
    }

    # ---- 성격 점수 (0~1). 가중치는 시작값 -> 귀로 확인하며 조정 ----
    if start_hour is None:
        daytime, night = 0.5, 0.5
    else:
        daytime = 1.0 if 9 <= start_hour < 17 else 0.3
        night = 1.0 if (start_hour >= 19 or start_hour < 5) else 0.2
    e, v, c, sr = day["energy"], day["variability"], day["curviness"], stop_total
    mood = {
        "bright": clip01(0.6 * e + 0.4 * daytime),
        "calm": clip01(0.5 * (1 - e) + 0.5 * sr * 3),
        "sad": clip01(0.5 * night + 0.5 * (1 - e)),
        "dreamy": clip01(0.6 * c + 0.4 * (1 - v)),
        "tense": clip01(0.5 * v + 0.5 * e),
    }
    day["mood"] = {k: round(val, 3) for k, val in mood.items()}
    return seg_df, steps, day
