"""신스 엔진: pop의 pad·lead·air·gapfill 합성, 딜레이·리버브·덕킹(SYNTH_PATCHES)

(walk_music.py를 역할별로 나눈 모듈. 다른 모듈에서 쓰는 이름은 아래 import에 모여 있다.)
"""
import numpy as np

# ----------------------------------------------------------------------------
# 6-3. 신스 엔진: pop의 pad·lead·air를 사운드폰트 대신 직접 합성
# ----------------------------------------------------------------------------
# GM 사운드폰트로는 오실레이터·필터 엔벨로프·이펙트를 바꿀 수 없어서, 이 세 트랙만 파이썬으로 소리를 만들고
# 나머지(피아노·기타·베이스·드럼)는 FluidSynth로 연주한 뒤 섞는다.
#   - 오실레이터: 배음을 나이퀴스트 아래로 제한한 웨이브테이블(sine/saw/square/tri), 반음·센트 디튠, 스테레오로 펼침.
#     사인파는 배음이 없어서 디튠한 톱니파 두 개를 자동으로 더 얹는다(sine_partner).
#   - 앰프 ADSR: 어택은 부드러운 곡선, 노트가 끝난 뒤 릴리즈 꼬리. 어택이 짧은 패치는 프레이즈 첫 음만 부드럽게(soft_first).
#   - 필터: 공명 로우패스 + 필터 엔벨로프(음마다 컷오프가 열렸다 닫힘). 세게 친 음일수록, 높은 음일수록 더 열림.
#   - air: 패드 화음을 2옥타브 위 오실레이터로 연주하고 포먼트(공명 봉우리)를 올려 얇게 -> 빈 마디만 채움.
#   - 이펙트: 하스 오프셋(한쪽 채널을 몇 ms 늦춰 폭과 존재감), 핑퐁 딜레이(점8분, 오른쪽 탭을 ms 단위로 밀어 줌),
#     리버브(리드는 짧은 플레이트, 패드·에어는 긴 홀), 킥에 맞춘 사이드체인 덕킹(펌핑으로 리듬감).
# 숫자는 시작값이다. 귀로 들으며 바꾸면 된다.
SYNTH_PATCHES = {
    "pad": {
        "oscs": [("sine", 0, 0, 1.0)],              # (파형, 반음, 센트, 음량)
        "sine_partner": ("saw", 9, 0.38),           # 사인파 옆에 ±9센트 톱니파 2개
        "adsr": (0.35, 1.2, 0.75, 1.1),             # 어택, 디케이, 서스테인, 릴리즈(초)
        "cutoff": 650, "env_amt": 2400, "env_adsr": (0.7, 2.0, 0.2, 1.0), "q": 0.85, "keytrack": 0.3,
        "width": 0.85, "haas_ms": -14,              # 음수 = 왼쪽 채널을 늦춤
        "send_delay": 0.10, "send_plate": 0.0, "send_hall": 0.55, "duck": 0.70, "mix_db": -8.0,
    },
    "lead": {
        "oscs": [("saw", 0, -8, 0.55), ("saw", 0, 8, 0.55), ("square", -12, 0, 0.22)],
        "adsr": (0.005, 0.3, 0.65, 0.3), "soft_first": 0.045,
        # 2026-11-19: 고음에서 '삐' 소리가 심해서(1~8kHz가 전체 믹스보다 컸음) 필터를 덜 열고 공명·음량을 낮춤
        "cutoff": 750, "env_amt": 1800, "env_adsr": (0.004, 0.3, 0.15, 0.3), "q": 0.9, "keytrack": 0.2,
        "max_cutoff": 4500,
        "width": 0.45, "haas_ms": 11,
        "send_delay": 0.30, "send_plate": 0.25, "send_hall": 0.08, "duck": 0.25, "mix_db": -12.0,
    },
    "air": {
        # 2옥타브 위(+24반음) 톱니파 두 개를 ±7센트 디튠, 포먼트 봉우리를 1.6배 위로.
        # 2026-11-19: 사인파는 1~3kHz에서 순음 '삐' 소리가 나서 뺐고, 포먼트 대역을 넓히고 음량을 낮춤.
        # 2옥타브 올려 MIDI 96(약 2.1kHz)을 넘는 음은 한 옥타브만 올림(max_pitch)
        "oscs": [("saw", 24, 7, 0.5), ("saw", 24, -7, 0.5)],
        "max_pitch": 96,
        "adsr": (0.6, 1.0, 0.85, 1.5),
        "cutoff": 7000, "env_amt": 0, "env_adsr": (0.01, 0.1, 1.0, 0.1), "q": 0.7, "keytrack": 0.0,
        "formant": (850, 1250, 2700), "formant_shift": 1.6, "formant_width": 0.35, "highpass": 2000,
        "width": 1.0, "haas_ms": 19,
        "send_delay": 0.30, "send_plate": 0.0, "send_hall": 0.80, "duck": 0.70, "mix_db": -22.0,
    },
}
# 스탭 사이 패드(2026-11-21 테스트, GENRES["pop"]["gap_fill"] = "pad"): 피아노·기타 화음과 같은 음을 부드러운 톱니파 패드로 깔고,
# 피아노·기타 화음이 칠 때마다 90% 눌렀다가(duck_src) 0.16초에 걸쳐 올라와 스탭 사이 빈 곳을 채운다.
SYNTH_PATCHES["gapfill"] = {
    "oscs": [("saw", 0, -6, 0.5), ("saw", 0, 6, 0.5)],
    "adsr": (0.08, 0.6, 0.85, 0.4),
    "cutoff": 900, "env_amt": 500, "env_adsr": (0.4, 1.2, 0.5, 0.5), "q": 0.7, "keytrack": 0.2,
    "max_cutoff": 3000,
    "width": 0.9, "haas_ms": 8,
    "send_delay": 0.0, "send_plate": 0.12, "send_hall": 0.25,
    # 처음 -14dB·0.16초는 스탭 사이에서 스탭보다 25.8dB 작아 안 들렸고, -1dB는 -5.4dB로 너무 컸다 -> -7dB·0.10초(틈에서 약 -12dB)
    "duck": 0.90, "duck_src": ("keys", "gtr"), "duck_release": 0.10, "mix_db": -7.0,
}
# 스탭 사이 에코(GENRES["pop"]["gap_fill"] = "echo"): 점8분 핑퐁. 처음 gain 0.45는 틈에서 스탭보다 18dB 작아 0.9로 올림
ECHO_FILL = {"beats": 0.75, "feedback": 0.35, "gain": 0.9}
SYNTH_DELAY = {"beats": 0.75, "feedback": 0.45, "offset_ms": 9.0, "taps": 8}   # 점8분 핑퐁, 오른쪽 탭 +9ms
SYNTH_REVERB = {"plate": (1.6, 0.012), "hall": (3.4, 0.028)}                     # (잔향 길이 초, 프리딜레이 초)
_WAVETABLES = {}


def _wavetable(kind, f0, sr, size=4096):
    """배음을 0.45*sr 아래로 제한한 한 주기 파형(에일리어싱 방지). 같은 배음 수는 캐시."""
    nh = 1 if kind == "sine" else max(1, int(sr * 0.45 / max(f0, 1.0)))
    key = (kind, nh)
    if key not in _WAVETABLES:
        ph = np.arange(size) * (2 * np.pi / size)
        if kind == "sine":
            tab = np.sin(ph)
        else:
            tab = np.zeros(size)
            for k in range(1, nh + 1):
                if kind == "saw":
                    a = 1.0 / k
                elif kind == "square":
                    a = 1.0 / k if k % 2 else 0.0
                else:                                          # tri
                    a = ((-1.0) ** ((k - 1) // 2)) / k ** 2 if k % 2 else 0.0
                if a:
                    tab += a * np.sin(k * ph)
        _WAVETABLES[key] = (tab / np.abs(tab).max()).astype(np.float32)
    return _WAVETABLES[key]


def _osc(kind, f, n, sr, phase0):
    tab = _wavetable(kind, f, sr)
    size = len(tab)
    pos = ((phase0 + f * np.arange(n) / sr) % 1.0) * size
    i0 = pos.astype(np.int64)
    frac = (pos - i0).astype(np.float32)
    return tab[i0] * (1 - frac) + tab[(i0 + 1) % size] * frac


def _adsr(n_on, n_tot, sr, a, d, s, r):
    """ADSR 엔벨로프. 어택은 sin² 곡선(부드럽게), 노트가 끝난 시점의 크기에서 릴리즈 시작."""
    t = np.arange(n_on) / sr
    a = max(a, 1e-3)
    att = np.sin(0.5 * np.pi * np.minimum(t / a, 1.0)) ** 2
    dec = s + (1 - s) * np.exp(-np.maximum(t - a, 0.0) / max(d / 3, 1e-3))
    on = np.where(t < a, att, dec)
    last = float(on[-1]) if n_on else 0.0
    tr = np.arange(n_tot - n_on) / sr
    return np.concatenate([on, last * np.exp(-tr / max(r / 4.6, 1e-3))])     # r초 뒤 약 -40dB


def _lp_sos(fc, q, sr):
    """공명 로우패스 바이쿼드(RBJ)."""
    w0 = 2 * np.pi * min(fc, 0.45 * sr) / sr
    alpha = np.sin(w0) / (2 * q)
    c = np.cos(w0)
    b = np.array([(1 - c) / 2, 1 - c, (1 - c) / 2])
    a = np.array([1 + alpha, -2 * c, 1 - alpha])
    return np.concatenate([b / a[0], a / a[0]])[None, :]


def _tv_lowpass(x, fc, q, sr):
    """컷오프가 시간에 따라 움직이는 로우패스: 로그 간격 필터 여러 개의 출력을 컷오프 곡선대로 섞는다."""
    from scipy.signal import sosfilt
    fc = np.clip(fc, 30.0, 0.45 * sr)
    lo, hi = float(fc.min()), float(fc.max())
    if hi / lo < 1.05:
        return sosfilt(_lp_sos(0.5 * (lo + hi), q, sr), x, axis=0)
    k = int(np.clip(np.ceil(np.log(hi / lo) / np.log(1.3)) + 1, 2, 16))
    levels = np.geomspace(lo, hi, k)
    outs = np.stack([sosfilt(_lp_sos(f, q, sr), x, axis=0) for f in levels])
    pos = np.log(fc / lo) / np.log(hi / lo) * (k - 1)
    i0 = np.clip(pos.astype(int), 0, k - 2)
    w = (pos - i0)[:, None]
    idx = np.arange(len(fc))
    return outs[i0, idx] * (1 - w) + outs[i0 + 1, idx] * w


def _render_note(p, pitch, vel, dur, sr, rng, soft):
    a, d, s, r = p["adsr"]
    if soft and a < 0.02 and p.get("soft_first"):            # 어택이 짧으면 프레이즈 첫 음을 부드럽게
        a, vel = p["soft_first"], vel * 0.85
    n_on = max(1, int(dur * sr))
    n = n_on + int(r * sr)
    f0 = 440.0 * 2 ** ((pitch - 69) / 12)
    oscs = list(p["oscs"])
    if p.get("sine_partner"):                                  # 사인파엔 배음이 없으니 디튠한 오실레이터를 더함
        kind, cents, g = p["sine_partner"]
        for k0, semi, _, _ in p["oscs"]:
            if k0 == "sine":
                oscs += [(kind, semi, cents, g), (kind, semi, -cents, g)]
    sig = np.zeros((n, 2), np.float32)
    m = len(oscs)
    for j, (kind, semi, cents, g) in enumerate(oscs):
        while p.get("max_pitch") and semi > 0 and pitch + semi > p["max_pitch"]:
            semi -= 12                                         # 너무 높아지는 음은 옥타브를 덜 올림
        f = f0 * 2 ** ((semi + cents / 100) / 12)
        if f >= 0.45 * sr:
            continue
        x = _osc(kind, f, n, sr, rng.random())
        pan = 0.0 if m == 1 else p["width"] * (2 * j / (m - 1) - 1)
        th = (pan + 1) * np.pi / 4
        sig[:, 0] += x * (g * np.cos(th))
        sig[:, 1] += x * (g * np.sin(th))
    fenv = _adsr(n_on, n, sr, *p["env_adsr"])                  # 필터 엔벨로프
    fc = p["cutoff"] * (f0 / 261.6) ** p.get("keytrack", 0.0) + p["env_amt"] * (0.55 + 0.45 * vel / 127) * fenv
    sig = _tv_lowpass(sig, np.minimum(fc, p.get("max_cutoff", 0.45 * sr)), p["q"], sr)
    amp = _adsr(n_on, n, sr, a, d, s, r) * (vel / 127) ** 1.3
    fade = min(n, int(0.005 * sr))
    amp[-fade:] *= np.linspace(1.0, 0.0, fade)
    return (sig * amp[:, None]).astype(np.float32)


def _formant(x, p, sr):
    """포먼트 올리기: 공명 봉우리(밴드패스)를 formant_shift배 높은 곳에 두고, 저음은 걷어 얇은 질감으로."""
    from scipy.signal import butter, sosfilt
    sh = p.get("formant_shift", 1.0)
    y = sosfilt(butter(2, p.get("highpass", 1500), "high", fs=sr, output="sos"), x, axis=0) * 0.35
    bw = p.get("formant_width", 0.1)                           # 넓을수록 휘파람 같은 순음이 덜함
    for f, g in zip(p["formant"], (0.7, 0.5, 0.3)):
        fc = min(f * sh, 0.38 * sr)
        y = y + g * sosfilt(butter(2, [fc * (1 - bw), fc * (1 + bw)], "band", fs=sr, output="sos"), x, axis=0)
    return y


def _haas(x, ms, sr):
    """한쪽 채널을 ms만큼 늦춤(양수 = 오른쪽). 짧은 시간차로 폭과 존재감이 생김."""
    k = int(abs(ms) * sr / 1000)
    if k == 0:
        return x
    y = x.copy()
    c = 1 if ms > 0 else 0
    y[k:, c] = x[:-k, c]
    y[:k, c] = 0
    return y


def _pingpong(x, sr, delay_s, feedback, offset_ms, taps):
    """핑퐁 딜레이: 반복음이 왼쪽/오른쪽을 번갈아 가며, 오른쪽 탭은 offset_ms만큼 더 밀림. 반복될수록 어두워짐."""
    from scipy.signal import butter, sosfilt
    n = len(x)
    out = np.zeros((n, 2), np.float32)
    tap = sosfilt(butter(2, 250, "high", fs=sr, output="sos"), x.mean(axis=1)) * 0.7
    lp = butter(1, 4200, "low", fs=sr, output="sos")
    off = int(offset_ms * sr / 1000)
    for k in range(1, taps + 1):
        if k > 1:
            tap = sosfilt(lp, tap) * feedback
        dly = int(round(k * delay_s * sr)) + (off if k % 2 == 0 else 0)
        if dly >= n:
            break
        out[dly:, 0 if k % 2 else 1] += tap[:n - dly].astype(np.float32)
    return out


def _reverb(x, sr, t60, predelay, seed):
    """합성한 잔향(감쇠하는 잡음, 고음이 더 빨리 사라짐)으로 컨볼루션 리버브. 좌우 잡음이 달라 넓게 퍼짐."""
    from scipy.signal import butter, oaconvolve, sosfilt
    rng = np.random.default_rng(seed)
    n_ir = int(t60 * sr)
    t = np.arange(n_ir) / sr
    pre = int(predelay * sr)
    src = sosfilt(butter(2, 200, "high", fs=sr, output="sos"), x.mean(axis=1)).astype(np.float32)
    out = np.zeros((len(x), 2), np.float32)
    for c in range(2):
        noise = rng.standard_normal(n_ir)
        low = sosfilt(butter(2, 2500, "low", fs=sr, output="sos"), noise)
        ir = low * np.exp(-6.91 * t / t60) + (noise - low) * np.exp(-6.91 * t / (0.45 * t60))
        ir *= np.minimum(t / 0.01, 1.0)
        ir = np.concatenate([np.zeros(pre), ir / np.sqrt((ir ** 2).sum())]).astype(np.float32)
        out[:, c] = oaconvolve(src, ir)[:len(x)]
    return out


def _duck_env(kicks, n, sr, depth, release=0.14, attack=0.004):
    """킥이 칠 때마다 depth만큼 내려갔다가 release초에 걸쳐 돌아오는 게인(사이드체인 덕킹)."""
    from scipy.signal import oaconvolve
    imp = np.zeros(n, np.float32)
    idx = (np.asarray(kicks, float) * sr).astype(int)
    imp[idx[(idx >= 0) & (idx < n)]] = 1.0
    t = np.arange(int(release * 5 * sr)) / sr
    ker = (np.minimum(t / attack, 1.0) * np.exp(-np.maximum(t - attack, 0.0) / release)).astype(np.float32)
    return (1.0 - depth * np.minimum(oaconvolve(imp, ker)[:n], 1.0)).astype(np.float32)


def _active_rms(x):
    m = np.abs(x).max(axis=1) if x.ndim == 2 else np.abs(x)
    act = x[m > 1e-4]
    return float(np.sqrt(np.mean(act ** 2))) if len(act) else 0.0


def _render_synth_track(inst, p, sr, n, rng):
    """신스 트랙 하나를 이펙트 없이(포먼트는 음색이라 포함) 합성한 (n, 2) 소리."""
    bus = np.zeros((n, 2), np.float32)
    prev_end = -1.0
    for nt in sorted(inst.notes, key=lambda x: x.start):
        soft = nt.start - prev_end > 0.25                        # 쉼 뒤 첫 음 = 프레이즈 첫 음
        prev_end = max(prev_end, nt.end)
        y = _render_note(p, nt.pitch, nt.velocity, nt.end - nt.start, sr, rng, soft)
        i = int(nt.start * sr)
        j = min(n, i + len(y))
        if j > i:
            bus[i:j] += y[:j - i]
    if p.get("formant"):
        bus = _formant(bus, p, sr).astype(np.float32)
    return bus


def synth_mix(pm, fs_mix, sr):
    """
    FluidSynth로 연주한 나머지 트랙(fs_mix, (n,2) float)에 신스 트랙(pad·lead·air)을 합성해 섞는다.
    각 신스 버스는 FluidSynth 믹스의 음량을 기준으로 mix_db만큼 맞춘다.
    """
    rng = np.random.default_rng(7)
    n = max(len(fs_mix), int((pm.get_end_time() + 4.0) * sr))
    mix = np.zeros((n, 2), np.float32)
    mix[:len(fs_mix)] = fs_mix
    ref = _active_rms(fs_mix) or 0.1
    kicks = [nt.start for i in pm.instruments if i.is_drum for nt in i.notes if nt.pitch in (35, 36)]
    _, tempi = pm.get_tempo_changes()
    beat = 60.0 / float(np.mean(tempi)) if len(tempi) else 0.5
    sends = {"delay": np.zeros((n, 2), np.float32), "plate": np.zeros((n, 2), np.float32),
             "hall": np.zeros((n, 2), np.float32)}
    hall_duck = 0.0
    made = []
    for inst in pm.instruments:
        p = SYNTH_PATCHES.get(inst.name)
        if p is None or not inst.notes:
            continue
        bus = _haas(_render_synth_track(inst, p, sr, n, rng), p["haas_ms"], sr)
        rms = _active_rms(bus)
        if rms <= 0:
            continue
        bus *= np.float32(ref * 10 ** (p["mix_db"] / 20) / rms)
        src = p.get("duck_src")                                  # 덕킹 기준: 기본은 킥, gapfill은 피아노·기타 화음
        trig = kicks if not src else sorted({round(nt.start, 3) for i in pm.instruments if i.name in src
                                             for nt in i.notes})
        bus *= _duck_env(trig, n, sr, p["duck"], release=p.get("duck_release", 0.14))[:, None]
        mix += bus
        for fx in ("delay", "plate", "hall"):
            if p.get("send_" + fx):
                sends[fx] += bus * np.float32(p["send_" + fx])
        if p.get("send_hall"):
            hall_duck = max(hall_duck, p["duck"] * 0.6)
        made.append(inst.name)
    if not made:
        return fs_mix
    d = SYNTH_DELAY
    mix += _pingpong(sends["delay"], sr, d["beats"] * beat, d["feedback"], d["offset_ms"], d["taps"]) \
        * _duck_env(kicks, n, sr, 0.3)[:, None]
    for i, fx in enumerate(("plate", "hall")):
        if np.abs(sends[fx]).max() > 0:
            ret = _reverb(sends[fx], sr, *SYNTH_REVERB[fx], seed=11 + i)
            if fx == "hall" and hall_duck:
                ret *= _duck_env(kicks, n, sr, hall_duck)[:, None]        # 패드 공간도 함께 펌핑
            mix += ret
    print(f"[신스] {', '.join(made)} 직접 합성(디튠 오실레이터, 필터 엔벨로프, 핑퐁 딜레이, 리버브, 덕킹)")
    last = np.nonzero(np.abs(mix).max(axis=1) > 1e-4)[0]
    return mix[:last[-1] + int(0.05 * sr)] if len(last) else mix
