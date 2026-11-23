"""사물놀이 소리 직접 합성(꽹과리·징·장구·북). 사운드폰트에 국악 타악기가 없어서 수식으로 만든다.

장구 소리: 쿵(궁편, 낮고 둥근 소리) · 따(채편, 날카로운 소리, 코드에선 deok) · 덩(둘 다) · 끼(작은 따)
북 소리: 쿵(북면) · 따(북통, buk_rim)
"""
import numpy as np
from scipy.signal import butter, sosfilt

from .song import SR


def _f(x, kind, f, order=2):
    return sosfilt(butter(order, f, kind, fs=SR, output="sos"), x)


def _sweep(f, n):
    return np.sin(2 * np.pi * np.cumsum(f) / SR)


def kkwaenggwari(rng, muted=False):
    dur = 0.07 if muted else 0.5
    n = int(dur * SR)
    t = np.arange(n) / SR
    f0 = 1450 * rng.uniform(0.99, 1.01)
    x = np.zeros(n)
    for r, a in ((1.0, 1.0), (1.51, 0.8), (2.14, 0.55), (2.79, 0.45), (3.43, 0.3), (4.22, 0.2), (5.1, 0.12)):
        x += a * np.sin(2 * np.pi * f0 * r * t + rng.uniform(0, 6.28)) * np.exp(-t / (dur * 0.28 / r ** 0.25))
    click = _f(rng.normal(0, 1, n), "high", 3500) * np.exp(-t / 0.004)
    return (0.5 * x + 0.8 * click) * (0.7 if muted else 1.0)


def jing(rng):
    dur = 5.0
    n = int(dur * SR)
    t = np.arange(n) / SR
    f0 = 112 * (1 + 0.025 * (1 - np.exp(-t / 0.8)))                 # 치고 나서 살짝 올라가는 징 소리
    x = np.zeros(n)
    for r, a, d in ((1.0, 1.0, 2.6), (1.004, 0.6, 2.6), (2.01, 0.45, 1.6), (2.98, 0.3, 1.1), (4.1, 0.18, 0.7), (5.3, 0.1, 0.5)):
        x += a * _sweep(f0 * r, n) * np.exp(-t / d)
    att = np.minimum(1, t / 0.018)
    thump = _f(rng.normal(0, 1, n), "low", 300) * np.exp(-t / 0.05) * 0.5
    return (x * att + thump) * 0.55


def drum(rng, f_hi, f_lo, drop, decay, noise_band, noise_decay, noise_amt):
    n = int(decay * 5 * SR)
    t = np.arange(n) / SR
    f = f_lo + (f_hi - f_lo) * np.exp(-t / drop)
    x = _sweep(f, n) * np.exp(-t / decay)
    nz = _f(rng.normal(0, 1, n), "band", noise_band) * np.exp(-t / noise_decay)
    return x + noise_amt * nz


def kung(rng):
    return drum(rng, 140, 86, 0.025, 0.28, [80, 900], 0.02, 0.5)


def deok(rng):
    return drum(rng, 520, 380, 0.01, 0.05, [1800, 7000], 0.018, 1.1) * 0.8


def buk(rng):
    return drum(rng, 115, 68, 0.035, 0.42, [60, 700], 0.03, 0.6) * 1.1


def buk_rim(rng):
    """북 '따': 북채로 북통(나무 테)을 치는 딱 소리."""
    n = int(0.12 * SR)
    t = np.arange(n) / SR
    body = np.sin(2 * np.pi * 640 * t) * np.exp(-t / 0.016) + 0.6 * np.sin(2 * np.pi * 1230 * t) * np.exp(-t / 0.01)
    click = _f(rng.normal(0, 1, n), "band", [1500, 6500]) * np.exp(-t / 0.007)
    return (0.6 * body + 0.9 * click) * 0.75


PAN = {"kkwaeng": -0.35, "kkwaeng_m": -0.35, "jing": 0.4, "kung": -0.05, "deok": 0.08, "deong": 0.0, "buk": 0.2, "buk_rim": 0.2}
# 실제 녹음(국립국악원)을 쓸 때 종류별 크기
KIT_GAIN = {"kung": 0.8, "deok": 0.75, "deong": 0.85, "kkwaeng": 0.42, "kkwaeng_m": 0.4, "jing": 0.6, "buk": 0.8}


BUS = {"kung": "janggu", "deok": "janggu", "deong": "janggu", "kkwaeng": "kkwaeng", "kkwaeng_m": "kkwaeng",
       "jing": "jing", "buk": "buk", "buk_rim": "buk"}
# 실제 녹음을 쓸 때 묶음별 EQ와 크기(2026-11-22 "북은 살아있긴 하니?", "악기들이 어우러지지 않고")
#   북 = 저역 주인(약 +6dB, 140Hz 아래 더), 장구 = 100Hz 아래 비켜 줌, 꽹과리 = 700Hz 위만
BUS_EQ = {"janggu": dict(hp=100, gain=1.05), "kkwaeng": dict(hp=700, gain=1.0), "jing": dict(gain=1.0),
          "buk": dict(lp=3500, ls=(140, 1.8), gain=2.0)}


def render_hits(hits, n, seed=0):
    rng = np.random.default_rng(seed + 5)
    from . import sampler
    from .song import eq
    use_kit = sampler.available("kit")
    buses = {}
    for t, kind, vel, pan in hits:
        x = sampler.kit_hit(kind, vel, rng) if use_kit else None
        if x is not None:
            x = x.mean(axis=1) * KIT_GAIN.get(kind, 0.7) * 1.9
        elif kind == "deong":
            a, b = kung(rng), deok(rng)
            x = np.zeros(max(len(a), len(b)))
            x[:len(a)] += a * 0.92
            x[:len(b)] += b
        else:
            x = {"kkwaeng": lambda: kkwaenggwari(rng), "kkwaeng_m": lambda: kkwaenggwari(rng, True),
                 "jing": lambda: jing(rng), "kung": lambda: kung(rng), "deok": lambda: deok(rng),
                 "buk": lambda: buk(rng), "buk_rim": lambda: buk_rim(rng)}[kind]()
        p = PAN.get(kind, 0.0) + pan
        i = int(t * SR)
        if i >= n:
            continue
        out = buses.setdefault(BUS.get(kind, kind) if use_kit else "all", np.zeros((n, 2), np.float32))
        m = min(len(x), n - i)
        g = vel / 127.0
        out[i:i + m, 0] += x[:m] * g * np.sqrt((1 - p) / 2)
        out[i:i + m, 1] += x[:m] * g * np.sqrt((1 + p) / 2)
    total = np.zeros((n, 2), np.float32)
    for name, x in buses.items():
        cfg = dict(BUS_EQ.get(name, {})) if use_kit else {}
        gain = cfg.pop("gain", 1.0)
        total += (eq(x, **cfg) if cfg else x) * gain
    return total
