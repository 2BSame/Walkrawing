"""GPS 정리와 구간 나누기: 멈춤·모퉁이 찾기, 짧은 구간 합치기, 긴 구간 쪼개기

(walk_music.py를 역할별로 나눈 모듈. 다른 모듈에서 쓰는 이름은 아래 import에 모여 있다.)
"""
import numpy as np
import pandas as pd

from .config import CONFIG

# ----------------------------------------------------------------------------
# 3. GPS 정리와 구간 분할
# ----------------------------------------------------------------------------
def haversine(lat1, lon1, lat2, lon2):
    R = 6371000.0
    p1, p2 = np.radians(lat1), np.radians(lat2)
    dphi = p2 - p1
    dl = np.radians(np.asarray(lon2) - np.asarray(lon1))
    a = np.sin(dphi / 2) ** 2 + np.cos(p1) * np.cos(p2) * np.sin(dl / 2) ** 2
    return 2 * R * np.arcsin(np.sqrt(np.clip(a, 0, 1)))


def bearing(lat1, lon1, lat2, lon2):
    p1, p2 = np.radians(lat1), np.radians(lat2)
    dl = np.radians(np.asarray(lon2) - np.asarray(lon1))
    y = np.sin(dl) * np.cos(p2)
    x = np.cos(p1) * np.sin(p2) - np.sin(p1) * np.cos(p2) * np.cos(dl)
    return (np.degrees(np.arctan2(y, x)) + 360) % 360


def angle_diff(a, b):
    """두 방위각의 최소 차이(0~180)."""
    return np.abs((np.asarray(a) - np.asarray(b) + 180) % 360 - 180)


def near_step(times, step_t, within):
    """각 시각 앞뒤 within초 안에 걸음이 있는지."""
    times = np.asarray(times, float)
    if len(step_t) == 0:
        return np.zeros(len(times), bool)
    idx = np.searchsorted(step_t, times)
    left = np.abs(times - step_t[np.clip(idx - 1, 0, len(step_t) - 1)])
    right = np.abs(step_t[np.clip(idx, 0, len(step_t) - 1)] - times)
    return np.minimum(left, right) <= within


def clean_gps(loc, steps, cfg=CONFIG):
    """
    정확도 나쁜 점 제거 + 튀는 점 완화 + 이동 거리/속도 계산.
    걸음이 없는 동안(멈춤)의 GPS 흔들림은 거리에 더하지 않는다.
    """
    if loc is None or len(loc) < 2:
        return None
    df = loc.copy()
    if df["acc"].notna().any():
        df = df[df["acc"].isna() | (df["acc"] <= cfg["max_gps_accuracy_m"])]
    df = df.dropna(subset=["lat", "lon"])
    df = df[(df["lat"].abs() > 1e-6) | (df["lon"].abs() > 1e-6)]
    df = df.drop_duplicates(subset="t").sort_values("t").reset_index(drop=True)
    if len(df) < 2:
        return None
    k = cfg["gps_smooth_points"]
    for c in ("lat", "lon"):
        df[c] = (df[c].rolling(3, center=True, min_periods=1).median()
                 .rolling(k, center=True, min_periods=1).mean())

    t = df["t"].to_numpy()
    moving = near_step(t, steps["t"].to_numpy(), cfg["moving_step_sec"])
    d = haversine(df["lat"].to_numpy()[:-1], df["lon"].to_numpy()[:-1],
                  df["lat"].to_numpy()[1:], df["lon"].to_numpy()[1:])
    d = d * (moving[:-1] & moving[1:])
    df["moving"] = moving
    df["dist"] = np.append(0.0, d)              # 점 i의 값 = (i-1 -> i) 이동 거리
    df["cum"] = np.cumsum(df["dist"].to_numpy())

    gs = df["gps_speed"].to_numpy(float).copy()
    gs[gs < 0] = np.nan
    if np.isfinite(gs).mean() > 0.5:            # 폰이 준 GPS 속도(도플러)가 더 정확
        speed = pd.Series(gs).interpolate(limit_direction="both").rolling(
            3, center=True, min_periods=1).median().to_numpy()
        df["speed_src"] = "gps"
    else:                                       # 없으면 앞뒤 2점 거리로 계산
        cum = df["cum"].to_numpy()
        i = np.arange(len(df))
        i0, i1 = np.clip(i - 2, 0, len(df) - 1), np.clip(i + 2, 0, len(df) - 1)
        speed = (cum[i1] - cum[i0]) / np.maximum(t[i1] - t[i0], 1e-6)
        df["speed_src"] = "position"
    df["speed"] = np.where(moving, speed, 0.0)
    return df


def detect_turns(gps, cfg=CONFIG):
    """앞쪽 turn_window_m 과 뒤쪽 turn_window_m 의 진행 방향을 비교해 모퉁이를 찾는다."""
    if gps is None or len(gps) < 5:
        return []
    cum = gps["cum"].to_numpy()
    lat, lon, t = gps["lat"].to_numpy(), gps["lon"].to_numpy(), gps["t"].to_numpy()
    mv = gps["moving"].to_numpy()
    L = cfg["turn_window_m"]
    n = len(gps)
    ang = np.zeros(n)
    for i in range(n):
        if not mv[i]:
            continue
        j = np.searchsorted(cum, cum[i] - L, side="right") - 1
        k = np.searchsorted(cum, cum[i] + L, side="left")
        if j < 0 or k >= n:
            continue
        h1 = bearing(lat[j], lon[j], lat[i], lon[i])
        h2 = bearing(lat[i], lon[i], lat[k], lon[k])
        ang[i] = float(angle_diff(h1, h2))
    turns, group = [], []

    def flush():
        if group:
            best = max(group, key=lambda q: ang[q])
            turns.append({"t": float(t[best]), "lat": float(lat[best]), "lon": float(lon[best]),
                          "angle": round(float(ang[best]), 1)})
    for i in np.where(ang > cfg["turn_angle_deg"])[0]:
        if group and cum[i] - cum[group[-1]] > L:
            flush()
            group = []
        group.append(i)
    flush()
    return turns


def find_stops(steps, t_start, t_end, cfg=CONFIG):
    """걸음이 stop_gap_sec 이상 끊긴 구간 = 멈춤. 반환: [(시작, 끝), ...]"""
    edges = np.concatenate([[t_start], steps["t"].to_numpy(), [t_end]])
    return [(float(a), float(b)) for a, b in zip(edges[:-1], edges[1:])
            if b - a >= cfg["stop_gap_sec"]]


def overlap(a, b, spans):
    return sum(max(0.0, min(b, y) - max(a, x)) for x, y in spans)


def merge_short(bounds, min_len):
    """가장 짧은 구간부터 더 짧은 이웃과 합친다."""
    b = list(bounds)
    while len(b) > 2:
        lens = np.diff(b)
        i = int(np.argmin(lens))
        if lens[i] >= min_len:
            break
        if i == 0:
            del b[1]
        elif i == len(lens) - 1:
            del b[-2]
        elif lens[i - 1] <= lens[i + 1]:
            del b[i]
        else:
            del b[i + 1]
    return b


def split_long(bounds, max_len, stops):
    """너무 긴 걷기 구간은 같은 길이로 나눔(멈춤 구간은 나누지 않음)."""
    out = [bounds[0]]
    for a, c in zip(bounds[:-1], bounds[1:]):
        if overlap(a, c, stops) < 0.8 * (c - a):
            n = int(np.ceil((c - a) / max_len))
            out += [a + (c - a) * j / n for j in range(1, n)]
        out.append(c)
    return out


def segment(steps, gps, t_start, t_end, cfg=CONFIG):
    """
    경계 시각 리스트 반환 (처음과 끝 포함).
    기준: ① 멈춤(걸음 끊김)  ② 모퉁이(GPS 방향 급변)  ③ 너무 긴 구간은 같은 길이로 나눔
    짧은 구간은 이웃과 합침. 긴 멈춤은 그 자체로 한 구간(곡에서 쉬어 가는 부분)이 된다.
    """
    stops = find_stops(steps, t_start, t_end, cfg)
    turns = detect_turns(gps, cfg)
    cands = []
    for a, b in stops:
        if b - a >= cfg["min_segment_sec"]:
            cands += [a, b]
        else:
            cands.append((a + b) / 2)
    cands += [tr["t"] for tr in turns]
    cands = sorted({c for c in cands if t_start + 1e-6 < c < t_end - 1e-6})
    bounds = merge_short([t_start] + cands + [t_end], cfg["min_segment_sec"])
    bounds = split_long(bounds, cfg["max_segment_sec"], stops)
    return bounds, stops, turns
