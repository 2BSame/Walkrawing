"""국립국악원 국악기 음원으로 연주하는 샘플러.

음원: music/tools/gugak/ (music/tools/fetch_gugak.py로 받음, 공공누리 제1유형 — 출처: 국립국악원 국악 디지털 음원)
  타악(장구·꽹과리·징·용고): 한 파일 = 한 타격. 첫 소리에서 잘라 강·중·약 녹음을 세기에 따라 고른다.
  선율 악기(가야금·거문고·해금·태평소·피리): '기본음계' 파일에 음이 하나씩 차례로 녹음돼 있다.
    음높이를 재서(YIN) 음마다 잘라 두고, 연주할 음에 가장 가까운 녹음을 음높이만큼 늘리거나 줄여 쓴다.
    곡의 피치 벤드(농현·추성·퇴성)를 그대로 입힌다. 분석 결과는 music/tools/gugak/_index/ 에 캐시.
"""
import os
import warnings

import numpy as np
from scipy.io import wavfile
from scipy.signal import resample_poly

from .walk import MUSIC

SR = 44100
ROOT = os.path.join(MUSIC, "tools", "gugak")       # tools/fetch_gugak.py로 받는다(저장소에는 안 올림)
INDEX = os.path.join(ROOT, "_index")
CREDIT = "음원 출처: 국립국악원 국악 디지털 음원(공공누리 제1유형)"

KIT = {   # 종류 → [약, 중, 강] 파일
    "kung": ["janggu/Janggu_3_3.wav", "janggu/Janggu_3_2.wav", "janggu/Janggu_3_1.wav"],
    "deok": ["janggu/Janggu_5_3.wav", "janggu/Janggu_5_2.wav", "janggu/Janggu_5_1.wav"],
    "deong": ["janggu/Janggu_1_3.wav", "janggu/Janggu_1_2.wav", "janggu/Janggu_1_1.wav"],
    "kkwaeng": ["kkwaenggwari/Kkwaenggwari_1_3.wav", "kkwaenggwari/Kkwaenggwari_1_2.wav", "kkwaenggwari/Kkwaenggwari_1_1.wav"],
    "kkwaeng_m": ["kkwaenggwari/Kkwaenggwari_2_3.wav", "kkwaenggwari/Kkwaenggwari_2_2.wav", "kkwaenggwari/Kkwaenggwari_2_1.wav"],
    "jing": ["jing/Jing_2.wav", "jing/Jing_2.wav", "jing/Jing_1.wav"],
    "buk": ["yonggo/Yonggo_3.wav", "yonggo/Yonggo_2.wav", "yonggo/Yonggo_2.wav"],
}
MELODIC = {   # 악기 → (층별 파일들 [약, 중, 강], 뜯는 악기?, 한 음 최소 길이 초)
    "gayageum": ([["sanjo_gayageum/sanjo_gayageum_sus_qui_01.wav"], ["sanjo_gayageum/sanjo_gayageum_sus_mid_03.wav"],
                  ["sanjo_gayageum/sanjo_gayageum_sus_loud_03.wav"]], True),
    "geomungo": ([["geomungo/gumungo_D_scale_qui_79.wav", "geomungo/gumungo_U_scale_qui_01.wav"],
                  ["geomungo/gumungo_D_scale_mid_80.wav", "geomungo/gumungo_U_scale_mid_02.wav"],
                  ["geomungo/gumungo_D_scale_loud_81.wav", "geomungo/gumungo_U_scale_loud_02.wav"]], True),
    "haegeum": ([["haegeum/Haegeum_2.wav"], ["haegeum/Haegeum_1.wav"], ["haegeum/Haegeum_10.wav"]], False),
    "taepyeongso": ([["taepyeongso/태평소_강세별음계_중.wav"], ["taepyeongso/태평소_강세별음계_중.wav"],
                     ["taepyeongso/태평소_강세별음계_강.wav"]], False),
    "piri": ([["hyangpiri/hyangpiri_scale_05_06.wav"]] * 3, False),
    # 태평소 시김새 녹음(2026-11-22): 민속악 농음 = 임·황 긴 음의 떠는 소리, 퇴성 = 맺는 음이 흘러내림
    "taepyeongso_vib": ([["taepyeongso/태평소_민속악농음_중.wav"], ["taepyeongso/태평소_민속악농음_중.wav"],
                         ["taepyeongso/태평소_민속악농음_강.wav"]], False),
    "taepyeongso_fall": ([["taepyeongso/태평소_퇴성.wav"]] * 3, False),
}
RANGE = {"gayageum": (40, 80), "geomungo": (36, 70), "haegeum": (55, 82), "taepyeongso": (64, 90), "piri": (55, 82),
         "taepyeongso_vib": (64, 90), "taepyeongso_fall": (64, 90)}
TAIL_BY_ENERGY = {"taepyeongso_fall"}   # 음높이가 흘러내리는 끝까지 한 음으로 자른다
ALIGN_END = {"taepyeongso_fall"}        # 녹음의 끝(흘러내림)이 음의 끝에 오도록 뒤쪽을 읽는다
_cache = {}


def _read(path):
    """wav → float32 (n, 2), 44.1kHz."""
    with warnings.catch_warnings():
        warnings.simplefilter("ignore")
        sr, a = wavfile.read(path)
    if a.dtype == np.int16:
        a = a.astype(np.float32) / 32768
    elif a.dtype == np.int32:
        a = a.astype(np.float32) / 2147483648
    elif a.dtype == np.uint8:
        a = a.astype(np.float32) / 128 - 1
    a = a.astype(np.float32)
    if a.ndim == 1:
        a = np.stack([a, a], axis=1)
    a = a[:, :2]
    if sr != SR:
        g = np.gcd(sr, SR)
        a = resample_poly(a, SR // g, sr // g, axis=0).astype(np.float32)
    return a


def available(kind="kit"):
    need = [f for v in KIT.values() for f in v] if kind == "kit" else \
        [f for layers, _ in MELODIC.values() for lay in layers for f in lay]
    return all(os.path.isfile(os.path.join(ROOT, f)) for f in need)


# ---------------------------------------------------------------------------- 타악
def _oneshot(rel):
    if rel in _cache:
        return _cache[rel]
    a = _read(os.path.join(ROOT, rel))
    m = np.abs(a).max(axis=1)
    pk = m.max() + 1e-9
    i0 = max(0, int(np.argmax(m > 0.05 * pk)) - int(0.003 * SR))
    env = np.convolve(m, np.ones(441) / 441, "same")
    tail = np.where(env > pk * 0.0015)[0]
    i1 = min(len(a), (tail[-1] if len(tail) else len(a)) + int(0.05 * SR))
    x = a[i0:i1].copy()
    f = min(len(x), int(0.03 * SR))
    x[-f:] *= np.linspace(1, 0, f)[:, None]
    x /= np.abs(x).max() + 1e-9
    _cache[rel] = x
    return x


def kit_hit(kind, vel, rng):
    files = KIT.get(kind)
    if not files:
        return None
    k = 0 if vel < 62 else (1 if vel < 96 else 2)
    if rng.random() < 0.25:                                   # 같은 소리만 되풀이되지 않게 가끔 옆 층
        k = int(np.clip(k + rng.choice([-1, 1]), 0, 2))
    return _oneshot(files[k])


# ---------------------------------------------------------------------------- 선율 악기
def _yin(x, fmin=70.0, fmax=1600.0, frame=4096, hop=441):
    tmin, tmax = int(SR / fmax), int(SR / fmin)
    win = np.hanning(frame)
    f0, conf, rms = [], [], []
    for i in range(0, len(x) - frame, hop):
        seg = x[i:i + frame] * win
        r = np.fft.irfft(np.abs(np.fft.rfft(seg, 2 * frame)) ** 2)[:tmax + 2]
        d = 2 * (r[0] - r)
        d[0] = 0
        cm = d[1:] * np.arange(1, len(d)) / (np.cumsum(d[1:]) + 1e-12)
        cm = np.r_[1.0, cm]
        band = cm[tmin:tmax]
        below = np.where(band < 0.2)[0]
        if len(below):
            j = below[0]
            while j + 1 < len(band) and band[j + 1] < band[j]:
                j += 1
        else:
            j = int(np.argmin(band))
        tau = j + tmin
        if 1 <= tau < len(cm) - 1:                            # 포물선 보간
            a_, b_, c_ = cm[tau - 1], cm[tau], cm[tau + 1]
            den = a_ - 2 * b_ + c_
            tau = tau + (0.5 * (a_ - c_) / den if abs(den) > 1e-12 else 0)
        f0.append(SR / tau)
        conf.append(1 - float(band.min()))
        rms.append(float(np.sqrt(np.mean(x[i:i + frame] ** 2))))
    return np.array(f0), np.array(conf), np.array(rms), hop


def _notes_in(rel, tail_by_energy=False):
    """기본음계 파일 하나 → [(midi, 시작, 끝)]."""
    a = _read(os.path.join(ROOT, rel))
    mono = a.mean(axis=1)
    f0, conf, rms, hop = _yin(mono)
    midi = 69 + 12 * np.log2(np.maximum(f0, 1) / 440)
    voiced = (rms > 0.04 * rms.max()) & (conf > 0.6)
    out, i = [], 0
    while i < len(midi):
        if not voiced[i]:
            i += 1
            continue
        j = i
        while j + 1 < len(midi) and voiced[j + 1] and abs(midi[j + 1] - np.median(midi[i:j + 1])) < 0.6:
            j += 1
        if (j - i + 1) * hop / SR >= 0.35:
            m = float(np.median(midi[i:i + max(3, (j - i + 1) * 2 // 3)]))
            s = i * hop
            back = int(0.12 * SR)                             # 소리가 막 시작하는 곳까지 조금 되돌아감
            seg = np.abs(mono[max(0, s - back):s + 1])
            s0 = max(0, s - back) + int(np.argmax(seg > 0.1 * (seg.max() + 1e-9))) - int(0.005 * SR)
            e = j
            if tail_by_energy:                                  # 흘러내리는 끝까지(소리가 남아 있는 동안)
                while e + 1 < len(rms) and rms[e + 1] > 0.04 * rms.max() and (e + 1 - j) * hop < 1.5 * SR:
                    e += 1
            out.append((m, max(0, s0), min(len(mono), e * hop + 4096)))
        i = j + 1
    return a, out


def _load_inst(name):
    if name in _cache:
        return _cache[name]
    layers_files, pluck = MELODIC[name]
    os.makedirs(INDEX, exist_ok=True)
    layers = []
    for files in layers_files:
        notes = []
        for rel in files:
            key = os.path.join(INDEX, rel.replace("/", "__").replace(".wav", ".npz"))
            src = os.path.join(ROOT, rel)
            if os.path.isfile(key) and os.path.getmtime(key) >= os.path.getmtime(src):
                z = np.load(key)
                a, segs = None, [tuple(r) for r in z["segs"]]
            else:
                a, segs = _notes_in(rel, name in TAIL_BY_ENERGY)
                np.savez(key, segs=np.array(segs, float))
            if a is None:
                a = _read(src)
            for m, s, e in segs:
                x = a[int(s):int(e)].copy()
                ref = np.sqrt(np.mean(x[: int(0.5 * SR)] ** 2)) + 1e-9
                notes.append((m, (x / ref * 0.12).astype(np.float32)))
        lo, hi = RANGE[name]
        notes = [(m, x) for m, x in notes if lo <= m <= hi]   # 옥타브를 잘못 잰 음은 버린다
        best = {}
        for m, x in notes:                                    # 반음마다 가장 긴 녹음 하나
            k = int(round(m))
            if k not in best or len(x) > len(best[k][1]):
                best[k] = (m, x)
        layers.append(sorted(best.values(), key=lambda t: t[0]))
    _cache[name] = (layers, pluck)
    return _cache[name]


def inst_pitches(name):
    layers, _ = _load_inst(name)
    return [[round(m, 2) for m, _ in lay] for lay in layers]


def _extend(x, need):
    """지속음이 모자라면 가운데를 겹쳐 이어 붙여 늘린다."""
    if len(x) >= need:
        return x
    a, b = int(len(x) * 0.35), int(len(x) * 0.85)
    loop = x[a:b]
    fade = min(len(loop) // 4, int(0.08 * SR))
    out = x[:b].copy()
    while len(out) < need + fade:
        seg = loop.copy()
        w = np.linspace(0, 1, fade)[:, None]
        out[-fade:] = out[-fade:] * (1 - w) + seg[:fade] * w
        out = np.concatenate([out, seg[fade:]])
    return out


LEGATO_INST = {"piri", "taepyeongso"}   # 이어 부는 악기(해금은 음마다 새로 켠다, 2026-11-22)
LEGATO_GAP = 0.06      # 피리·태평소: 앞 음이 끝나고 이 안에 다음 음이 오면 끊지 않고 이어 분다
LEGATO_XF = 0.05       # 이어 부를 때 두 녹음을 겹치는 길이(초)
LEGATO_SKIP = 0.25     # 이어 부를 때 다음 녹음의 첫소리(어택)를 건너뛰는 길이(초)
GLIDE = 0.035          # 이어 부를 때 앞 음에서 미끄러져 들어가는 시간(초)


def _bend_at(bt, bv, tt):
    if not len(bt):
        return 0.0
    k = np.searchsorted(bt, tt, "right") - 1
    return np.where(k >= 0, bv[np.clip(k, 0, None)], 0.0)


def _play(src, m, target, tt, bt, bv, offset=0, glide_from=None):
    """녹음 src(음높이 m)를 target 음높이로, 피치 벤드·미끄러짐을 입혀 len(tt)만큼 읽는다."""
    semis = target - m + _bend_at(bt, bv, tt)
    if glide_from is not None:
        semis = semis + (glide_from - target) * np.exp(-(tt - tt[0]) / GLIDE)
    rate = 2.0 ** (semis / 12.0) * np.ones(len(tt))
    pos = offset + np.cumsum(rate) - rate[0]
    src = _extend(src, int(pos[-1]) + 2)
    ok = pos < len(src) - 1
    pos = pos[ok]
    idx = np.arange(len(src))
    return np.stack([np.interp(pos, idx, src[:, 0]), np.interp(pos, idx, src[:, 1])], axis=1)


def _render_legato(layers, notes, bt, bv, n, gl, gr, gain):
    """지속 악기: 이어지는 음들은 어택 없이 겹쳐 이어 분다. 틈이 LEGATO_GAP보다 크면 그때만 숨을 쉰다(끊김)."""
    out = np.zeros((n, 2), np.float32)
    groups = []
    for nt in notes:
        if groups and nt.start - groups[-1][-1].end < LEGATO_GAP:
            groups[-1].append(nt)
        else:
            groups.append([nt])
    xf = int(LEGATO_XF * SR)
    for grp in groups:
        for k, nt in enumerate(grp):
            lay = layers[0 if nt.velocity < 62 else (1 if nt.velocity < 96 else 2)] or layers[1]
            m, src = min(lay, key=lambda q: abs(q[0] - nt.pitch))
            last = k == len(grp) - 1
            s0 = nt.start if k == 0 else max(nt.start - LEGATO_XF, grp[k - 1].start)
            e0 = nt.end + 0.12 if last else grp[k + 1].start + LEGATO_XF
            i0, L = int(s0 * SR), int((e0 - s0) * SR)
            if i0 >= n or L <= 8:
                continue
            L = min(L, n - i0)
            tt = s0 + np.arange(L) / SR
            y = _play(src, m, nt.pitch, tt, bt, bv, offset=0 if k == 0 else int(LEGATO_SKIP * SR),
                      glide_from=None if k == 0 else grp[k - 1].pitch)
            env = np.ones(len(y))
            if k > 0:                                          # 앞 음과 겹치며 들어온다
                f = min(xf, len(y))
                env[:f] = np.linspace(0, 1, f)
            if last:                                           # 숨: 놓아 준다
                r = min(int(0.12 * SR), len(y))
                env[-r:] *= np.linspace(1, 0, r)
            else:                                              # 다음 음과 겹치며 나간다
                f = min(xf, len(y))
                env[-f:] *= np.linspace(1, 0, f)
            y *= env[:, None] * gain * (nt.velocity / 100.0) ** 1.3
            out[i0:i0 + len(y), 0] += y[:, 0] * gl * 1.41
            out[i0:i0 + len(y), 1] += y[:, 1] * gr * 1.41
    return out


def render_track(S, track, name, n, pan=0.0, gain=1.0):
    """곡의 한 트랙(음표 + 피치 벤드)을 국악기 녹음으로 연주한 (n, 2) 배열."""
    layers, pluck = _load_inst(name)
    t = S.tracks[track]
    notes = sorted(t["notes"], key=lambda x: x.start)
    raw = sorted(t.get("bends_raw") or [(b.time, b.pitch / 8191 * 2) for b in t["bends"]], key=lambda q: q[0])
    bt = np.array([q[0] for q in raw])
    bv = np.array([q[1] for q in raw])
    gl, gr = np.sqrt((1 - pan) / 2), np.sqrt((1 + pan) / 2)
    if not pluck and name in LEGATO_INST:
        return _render_legato(layers, notes, bt, bv, n, gl, gr, gain)
    out = np.zeros((n, 2), np.float32)
    for nt in notes:
        lay = layers[0 if nt.velocity < 62 else (1 if nt.velocity < 96 else 2)] or layers[1]
        m, src = min(lay, key=lambda q: abs(q[0] - nt.pitch))
        dur = nt.end - nt.start
        tail = 0.6 if pluck else 0.12
        L = int((dur + tail) * SR)
        i0 = int(nt.start * SR)
        if i0 >= n or L <= 0:
            continue
        L = min(L, n - i0)
        tt = nt.start + np.arange(L) / SR
        if len(bt):
            k = np.searchsorted(bt, tt, "right") - 1
            b = np.where(k >= 0, bv[np.clip(k, 0, None)], 0.0)
        else:
            b = 0.0
        rate = 2.0 ** ((nt.pitch - m + b) / 12.0) * np.ones(L)
        pos = np.cumsum(rate) - rate[0]
        if name in ALIGN_END:                                  # 녹음 끝(흘러내림)이 음 끝에 오게
            pos = pos + max(0.0, len(src) - 2 - pos[-1] - 0.05 * SR)
        need = int(pos[-1]) + 2
        if not pluck:
            src = _extend(src, need)
        ok = pos < len(src) - 1
        if not ok.any():
            continue
        pos = pos[ok]
        idx = np.arange(len(src))
        y = np.stack([np.interp(pos, idx, src[:, 0]), np.interp(pos, idx, src[:, 1])], axis=1)
        env = np.ones(len(y))
        rel = int(tail * SR)
        cut = int(dur * SR)
        if len(y) > cut:                                       # 음 길이가 끝나면 놓아 준다
            r = min(len(y) - cut, rel)
            env[cut:cut + r] = np.linspace(1, 0, r) if pluck is False else np.exp(-np.arange(r) / (0.18 * SR))
            env[cut + r:] = 0
        y *= env[:, None] * gain * (nt.velocity / 100.0) ** 1.3
        out[i0:i0 + len(y), 0] += y[:, 0] * gl * 1.41
        out[i0:i0 + len(y), 1] += y[:, 1] * gr * 1.41
    return out
