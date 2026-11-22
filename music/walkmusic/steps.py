"""걸음 감지: 가속도 필터, 수직 신호, 피크로 걸음 찾기

(walk_music.py를 역할별로 나눈 모듈. 다른 모듈에서 쓰는 이름은 아래 import에 모여 있다.)
"""
import numpy as np
import pandas as pd
from scipy.signal import butter, filtfilt, find_peaks

from .config import CONFIG

# ----------------------------------------------------------------------------
# 2. 걸음 감지
# ----------------------------------------------------------------------------
def butter_filter(sig, fs, low=None, high=None, order=3):
    """low만: 고역 통과, high만: 저역 통과, 둘 다: 대역 통과 (위상 지연 없는 filtfilt)."""
    nyq = fs / 2.0
    if high is not None:
        high = min(high, nyq * 0.9)
    if low and high:
        b, a = butter(order, [low / nyq, high / nyq], btype="band")
    elif high:
        b, a = butter(order, high / nyq, btype="low")
    elif low:
        b, a = butter(order, low / nyq, btype="high")
    else:
        return sig
    return filtfilt(b, a, sig, axis=0)


def pca_projection(xyz, fs, win_sec):
    """중력 정보가 없을 때: 창마다 가장 크게 흔들리는 축(주성분)에 투영. 걷기에서는 대개 수직축."""
    n = len(xyz)
    w = max(int(win_sec * fs), 20)
    out = np.zeros(n)
    prev = None
    for s in range(0, n, w):
        seg = xyz[s:s + w]
        segc = seg - seg.mean(axis=0)
        if len(seg) >= 5:
            _, _, vt = np.linalg.svd(segc, full_matrices=False)
            ax = vt[0]
        else:
            ax = prev if prev is not None else np.array([0, 0, 1.0])
        if prev is not None and np.dot(ax, prev) < 0:   # 창마다 부호가 뒤집히지 않게
            ax = -ax
        out[s:s + w] = segc @ ax
        prev = ax
    return out


def vertical_signal(t, xyz, fs, grav=None, cfg=CONFIG):
    """
    3축 가속도 -> 걸음이 잘 보이는 1차원 신호.
    - 중력 포함 데이터(크기 ~9.8): 저역 필터로 중력 방향을 구해 수직 성분만 사용
    - 중력 제외 + Gravity.csv: 중력 벡터 방향으로 투영
    - 중력 제외만(Sensor Logger 기본 Accelerometer): 주성분 축으로 투영
    """
    mag = np.linalg.norm(xyz, axis=1)
    if np.median(mag) > 5.0:
        g = butter_filter(xyz, fs, high=cfg["gravity_lowpass_hz"])
        gu = g / np.maximum(np.linalg.norm(g, axis=1, keepdims=True), 1e-9)
        return np.sum((xyz - g) * gu, axis=1), "total", "중력 포함 가속도 -> 수직 성분"
    if grav is not None and len(grav) > 10:
        gt = grav["t"].to_numpy()
        g = np.column_stack([np.interp(t, gt, grav[c].to_numpy()) for c in ("x", "y", "z")])
        gu = g / np.maximum(np.linalg.norm(g, axis=1, keepdims=True), 1e-9)
        return np.sum(xyz * gu, axis=1), "linear+gravity", "선형 가속도 + Gravity.csv -> 수직 성분"
    return (pca_projection(xyz, fs, cfg["pca_window_sec"]), "linear-pca",
            "선형 가속도(중력 정보 없음) -> 주 흔들림 축")


def detect_steps(acc, grav=None, cfg=CONFIG):
    """
    가속도 -> 걸음 목록.
    반환: steps DataFrame (t, amp, interval, cadence), 그래프용 (t, smooth) 신호, 정보 dict
    """
    t = acc["t"].to_numpy(float)
    xyz = acc[["x", "y", "z"]].to_numpy(float)
    if len(t) < 200:
        raise SystemExit(f"가속도 행이 {len(t)}개뿐이라 걸음을 찾을 수 없습니다.")
    fs_raw = 1.0 / np.median(np.diff(t))
    fs = float(np.clip(round(fs_raw), 20, 200))
    # 안드로이드 센서는 간격이 들쭉날쭉하므로 균일한 시간 격자로 다시 찍음
    tu = np.arange(t[0], t[-1], 1.0 / fs)
    xyzu = np.column_stack([np.interp(tu, t, xyz[:, i]) for i in range(3)])

    v, mode, mode_desc = vertical_signal(tu, xyzu, fs, grav, cfg)
    smooth = butter_filter(v, fs, low=cfg["highpass_hz"], high=cfg["lowpass_hz"])

    prom = max(cfg["prominence_ratio"] * float(np.std(smooth)), cfg["min_prominence"])
    peaks, _ = find_peaks(smooth, distance=max(1, int(fs * cfg["min_step_gap_sec"])),
                          prominence=prom)
    # 피크 위치를 샘플 사이까지 보간(포물선) -> 케이던스가 샘플 간격 단위로 끊기지 않게
    pk = peaks[(peaks > 0) & (peaks < len(smooth) - 1)]
    y0, y1, y2 = smooth[pk - 1], smooth[pk], smooth[pk + 1]
    den = y0 - 2 * y1 + y2
    off = np.where(np.abs(den) > 1e-12, 0.5 * (y0 - y2) / np.where(den == 0, 1, den), 0.0)
    off = np.clip(off, -0.5, 0.5)
    step_t = tu[pk] + off / fs
    amp = y1 - 0.25 * (y0 - y2) * off

    removed = 0
    if len(step_t) >= 3:      # 외딴 피크(멈춤 중 폰 만지기 등) 제거
        gp = np.diff(step_t, prepend=-np.inf)
        gn = np.diff(step_t, append=np.inf)
        keep = np.minimum(gp, gn) <= cfg["isolated_step_sec"]
        removed = int((~keep).sum())
        step_t, amp = step_t[keep], amp[keep]

    interval = np.diff(step_t, prepend=np.nan)
    with np.errstate(divide="ignore", invalid="ignore"):
        cadence = 60.0 / interval
    lo, hi = cfg["cadence_range"]
    # 간격이 범위를 벗어난 걸음은 '멈춤 뒤 첫 걸음' 등이라 케이던스만 비움
    cadence = np.where((cadence >= lo) & (cadence <= hi), cadence, np.nan)

    steps = pd.DataFrame({"t": step_t, "amp": amp, "interval": interval, "cadence": cadence})
    info = {"fs_raw": round(float(fs_raw), 2), "fs": fs, "mode": mode, "mode_desc": mode_desc,
            "prominence": round(prom, 3), "isolated_removed": removed}
    return steps, (tu, smooth), info
