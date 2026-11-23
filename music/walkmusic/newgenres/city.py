"""밤 도시 소음(직접 합성, 녹음 파일 없음, 빗소리 없음). 걸음 데이터와 이어진다.

  발소리     = 실제 케이던스(걸음/분)로. 음악이 조용한 곳(인트로·쉬어가기·끝)에서 잘 들린다.
  횡단보도   = 멈춘 비율이 높은 구간에서 신호음(뚜뚜뚜).
  버튼음     = 구핸드폰 키패드(DTMF): 도입에서 그날 걸음 수, 브레이크다운마다 그때 시각을 박에 맞춰 누른다.
  수다       = 멈춘 구간·도입·브레이크다운에서 여러 사람이 떠드는 소리(합성 음절, 알아듣는 말 없음, 가끔 웃음).
  경적       = 본 구간 들어가기 한 박 전 '빵빵', 가장 힘찬 구간에 긴 경적, 브레이크다운에 먼 경적.
  지나가는 차 = 구간 에너지가 클수록 자주.
  먼 차 소리  = 늘 낮게 깔린다. 음악이 커지면 뒤로 물러나고, 음악이 끝나면 다시 올라와 발소리와 함께 사라진다.
"""
import numpy as np
from scipy.signal import butter, sosfilt

from .song import SR


def _f(x, kind, f, order=2):
    return sosfilt(butter(order, f, kind, fs=SR, output="sos"), x)


def _pan(x, p):
    return np.stack([x * np.sqrt((1 - p) / 2), x * np.sqrt((1 + p) / 2)], axis=1)


def _add(out, x, i):
    if i >= len(out):
        return
    m = min(len(x), len(out) - i)
    out[i:i + m] += x[:m]


def footstep(rng, vel):
    n = int(0.12 * SR)
    t = np.arange(n) / SR
    thud = np.sin(2 * np.pi * (62 + 30 * np.exp(-t / 0.015)) * t) * np.exp(-t / 0.03)
    scuff = _f(rng.normal(0, 1, n), "band", [900, 4500]) * np.exp(-t / 0.018)
    grit = _f(rng.normal(0, 1, n), "high", 3000) * np.exp(-((t - 0.035) / 0.012) ** 2) * 0.35
    return (0.9 * thud + 0.45 * scuff + grit) * vel


def car_pass(rng, dur=4.0):
    n = int(dur * SR)
    t = np.arange(n) / SR
    bell = np.exp(-((t - dur / 2) / (dur / 5)) ** 2)
    rumble = _f(rng.normal(0, 1, n), "low", 380)
    hiss = _f(rng.normal(0, 1, n), "band", [700, 3200])            # 타이어
    f_eng = 85 * (1 + 0.06 * np.tanh((dur / 2 - t) * 2))            # 도플러: 다가오면 높고 멀어지면 낮다
    eng = np.sign(np.sin(2 * np.pi * np.cumsum(f_eng) / SR)) * 0.15
    eng = _f(eng, "low", 500)
    x = (rumble * 0.8 + hiss * 0.6 * bell ** 1.5 + eng) * bell
    p = np.tanh((t - dur / 2) * 1.2) * (1 if rng.random() < 0.5 else -1) * 0.8
    return np.stack([x * np.sqrt((1 - p) / 2), x * np.sqrt((1 + p) / 2)], axis=1)


def crosswalk(dur=3.2):
    n = int(dur * SR)
    t = np.arange(n) / SR
    gate = ((t % 0.16) < 0.07).astype(float)
    tone = 0.6 * np.sin(2 * np.pi * 1180 * t) + 0.25 * np.sin(2 * np.pi * 2360 * t)
    x = _f(tone * gate, "low", 3000) * np.minimum(1, t / 0.2) * np.minimum(1, (dur - t) / 0.3)
    return _pan(x, 0.55)


def horn():
    n = int(0.42 * SR)
    t = np.arange(n) / SR
    x = np.sign(np.sin(2 * np.pi * 370 * t)) + np.sign(np.sin(2 * np.pi * 466 * t))
    x = _f(x, "low", 1600) * np.minimum(1, t / 0.02) * np.minimum(1, (0.42 - t) / 0.06)
    return _pan(x, -0.5)


def double_horn():
    """'빵빵': 짧게 두 번."""
    a = horn()[: int(0.2 * SR)]
    gap = np.zeros((int(0.07 * SR), 2))
    return np.concatenate([a * np.linspace(1, 0.7, len(a))[:, None], gap, a])


# 구핸드폰 버튼음: DTMF(누른 숫자마다 낮은 음 + 높은 음) + 버튼 딸깍 + 작은 스피커 소리
DTMF = {"1": (697, 1209), "2": (697, 1336), "3": (697, 1477), "4": (770, 1209), "5": (770, 1336), "6": (770, 1477),
        "7": (852, 1209), "8": (852, 1336), "9": (852, 1477), "*": (941, 1209), "0": (941, 1336), "#": (941, 1477)}


def keypad(rng, d, dur=0.09):
    n = int((dur + 0.04) * SR)
    t = np.arange(n) / SR
    lo, hi = DTMF[d]
    gate = np.clip(np.minimum(t / 0.003, (dur - t) / 0.006), 0, 1)
    tone = (np.sin(2 * np.pi * lo * t) + np.sin(2 * np.pi * hi * t)) * gate * 0.5
    click = _f(rng.normal(0, 1, n), "high", 2000) * np.exp(-t / 0.003) * 0.6
    x = _f(tone + click, "band", [450, 3800])
    x = np.tanh(2.2 * x) / np.tanh(2.2)
    return _pan(x, 0.35)


# 수다 소리: 성대 떨림(톱니파) + 모음 공명 3개로 '말 같은 음절'을 만들어 여러 사람이 겹치게. 알아듣는 말은 없다
VOWELS = [(730, 1090, 2440), (530, 1840, 2480), (270, 2290, 3010), (570, 840, 2410), (300, 870, 2240), (660, 1700, 2400)]


def _bp(x, fc, bw):
    return _f(x, "band", [max(60, fc - bw), fc + bw])


def _voice(rng, dur, f0, laugh=False):
    n = int(dur * SR)
    x = np.zeros(n)
    t = 0.0
    while t < dur - 0.12:
        if laugh:
            syl, gap = 0.1, 0.06
        else:
            syl = rng.uniform(0.07, 0.2)
            gap = rng.uniform(0.25, 0.6) if rng.random() < 0.18 else rng.uniform(0.0, 0.04)
        m, i0 = int(syl * SR), int(t * SR)
        if i0 + m >= n:
            break
        tt = np.arange(m) / SR
        pitch = f0 * (1 + 0.07 * rng.normal()) * (1 + (0.18 if laugh else 0.06) * np.sin(np.pi * tt / syl))
        ph = np.cumsum(pitch) / SR
        src = 2 * (ph % 1) - 1 + (0.6 if laugh else 0.15) * rng.normal(0, 1, m)
        F1, F2, F3 = VOWELS[0 if laugh else int(rng.integers(len(VOWELS)))]
        y = _bp(src, F1, 90) + 0.6 * _bp(src, F2, 120) + 0.25 * _bp(src, F3, 180)
        y *= np.clip(np.minimum(tt / 0.015, (syl - tt) / 0.03), 0, 1)
        if not laugh and rng.random() < 0.35:                      # 자음(ㅅ·ㅊ 같은 바람 소리)
            y += _f(rng.normal(0, 1, m), "band", [2500, 7000]) * np.exp(-tt / 0.015) * 0.3
        x[i0:i0 + m] += y
        t += syl + gap
    return x


def chatter(rng, dur, voices=3):
    n = int(dur * SR)
    out = np.zeros((n, 2))
    for v in range(voices):
        f0 = rng.uniform(100, 140) if rng.random() < 0.5 else rng.uniform(185, 250)
        st = rng.uniform(0, 0.4 * dur)
        x = _voice(rng, dur - st, f0)
        _add(out, _pan(x, rng.uniform(-0.8, 0.8)), int(st * SR))
    if rng.random() < 0.4:                                         # 가끔 웃음
        st = rng.uniform(0.2, 0.7) * dur
        _add(out, _pan(_voice(rng, 0.75, rng.uniform(200, 260), laugh=True) * 1.3, rng.uniform(-0.6, 0.6)), int(st * SR))
    out = _f(_f(out.T, "high", 150), "low", 3500).T
    out /= max(np.abs(out).max(), 1e-9)
    fade = np.clip(np.minimum(np.arange(n) / (0.4 * SR), (n - np.arange(n)) / (0.6 * SR)), 0, 1)
    return out * fade[:, None]


def bed(song, phr, n, seed=0):
    """도시 소음 전체(n 샘플, 스테레오). 포인트 소리(버튼음·경적·드롭 앞 차)는 음악 크기에 따라 눌리지 않는다."""
    rng = np.random.default_rng(seed + 77)
    out = np.zeros((n, 2), np.float32)
    pts = np.zeros((n, 2), np.float32)
    starts = [song.sec(i * 16) for i in range(len(phr))] + [song.end_sec()]
    secs = getattr(song, "sections", None) or [None] * len(phr)
    day_steps = int(song.opts.get("day_steps") or round(sum(p["steps"] for p in phr)))

    def dial(digits, beat, step=0.5, gain=0.26):
        for k, d in enumerate(digits):
            if d in DTMF:
                _add(pts, keypad(rng, d) * gain, int(song.sec(beat + k * step) * SR))

    for i, p in enumerate(phr):
        t0, t1 = starts[i], starts[i + 1]
        quiet = p["level"] <= 1 or p["role"] in ("intro", "outro", "break") or secs[i] in ("도입", "브레이크다운")
        b0 = i * 16
        # 구핸드폰 버튼: 도입에서 그날 걸음 수, 브레이크다운마다 그때 시각을 누른다(8분음표에 맞춰)
        if i == 0:
            dial(str(day_steps), b0 + 5)
        elif secs[i] == "브레이크다운" and secs[i - 1] != "브레이크다운":
            dial(p["clock"].replace(":", ""), b0 + 1)
        # 수다: 멈춘 곳(신호 기다림), 도입, 브레이크다운
        if p["stop"] > 0.12 or i == 0 or secs[i] == "브레이크다운" or p["role"] == "break":
            d = min(t1 - t0, rng.uniform(4.0, 6.5))
            _add(out, chatter(rng, d, int(rng.integers(2, 5))) * 0.2, int(rng.uniform(t0, max(t0, t1 - d)) * SR))
        # 본 구간이 시작될 때: 차 한 대가 바로 그 박에 지나가고, 빵빵
        if secs[i] == "본 구간" and i and secs[i - 1] != "본 구간":
            _add(pts, car_pass(rng, 4.0) * 0.75, int((t0 - 2.0) * SR))
            _add(pts, double_horn() * 0.17, int(song.sec(b0 - 1.0) * SR))                  # 들어가기 한 박 전
    # 늘 깔리는 소리: 먼 차 소리(브라운 노이즈)
    brown = np.cumsum(rng.normal(0, 1, n))
    brown = _f(_f(brown, "high", 25), "low", 300)
    brown /= max(np.abs(brown).max(), 1e-9)
    swell = 0.7 + 0.3 * np.sin(2 * np.pi * np.arange(n) / SR / 23.0)
    base = brown * swell * 0.14                                   # 먼 차 소리는 아주 낮게(곡의 저음 대비를 덮지 않게). 빗소리는 뺐다(2026-11-22)
    out += np.stack([base, np.roll(base, int(0.013 * SR))], axis=1)
    # 구간마다
    for i, p in enumerate(phr):
        t0, t1 = starts[i], starts[i + 1]
        quiet = p["level"] <= 1 or p["role"] in ("intro", "outro", "break")
        # 지나가는 차: 에너지가 클수록 자주
        for _ in range(int(rng.poisson(0.6 + 1.6 * p["energy"]))):
            _add(out, car_pass(rng, rng.uniform(3.0, 5.0)) * rng.uniform(0.35, 0.7), int(rng.uniform(t0, t1) * SR))
        # 횡단보도 신호: 멈춘 구간
        if p["stop"] > 0.12 or p["role"] == "break":
            _add(out, crosswalk() * 0.22, int((t0 + 0.3 * (t1 - t0)) * SR))
        # 발소리: 실제 케이던스로
        cad = p["cadence"] or 110
        step = 60.0 / cad
        t = t0 + rng.uniform(0, step)
        k = 0
        while t < t1 and p["stop"] < 0.6:
            v = (0.55 if quiet else 0.22) * rng.uniform(0.75, 1.0)
            _add(out, _pan(footstep(rng, v), -0.25 if k % 2 else 0.25), int(t * SR))
            t += step * rng.uniform(0.97, 1.03)
            k += 1
    # 가장 힘찬 구간 하나에 긴 경적, 브레이크다운 하나에 먼 경적
    j = int(np.argmax([p["energy"] for p in phr]))
    _add(pts, horn() * 0.16, int((starts[j] + 0.6 * (starts[j + 1] - starts[j])) * SR))
    far = [i for i, s in enumerate(secs) if s == "브레이크다운"]
    if far:
        i = far[len(far) // 2]
        _add(out, _f(horn().T, "low", 900).T * 0.1, int((starts[i] + 0.7 * (starts[i + 1] - starts[i])) * SR))
    # 끝: 음악이 끝난 뒤에도 발소리가 이어지다 멀어진다
    t, k = song.end_sec(), 0
    cad = phr[-1]["cadence"] or 110
    while t < n / SR - 0.2:
        far = max(0.0, 1 - (t - song.end_sec()) / max(n / SR - song.end_sec(), 1e-3))
        _add(out, _pan(footstep(rng, 0.5 * far), -0.25 if k % 2 else 0.25), int(t * SR))
        t += 60.0 / cad
        k += 1
    # 음악이 조용하면 크게, 커지면 뒤로
    gt = [0.0]
    gv = [1.0]
    for i, p in enumerate(phr):
        quiet = p["level"] <= 1 or p["role"] in ("intro", "outro", "break") or secs[i] in ("도입", "브레이크다운")
        gt += [starts[i] + 0.5, starts[i + 1] - 0.5]
        gv += [0.75 if quiet else 0.45] * 2
    gt += [song.end_sec() + 0.5, n / SR]
    gv += [1.0, 1.0]
    g = np.interp(np.arange(n) / SR, gt, gv)
    return (out * g[:, None] + pts).astype(np.float32)
