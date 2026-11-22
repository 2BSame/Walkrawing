"""참고곡 코드 분석 2: 튜닝 보정 + 베이스 음 + 2박 단위 코드."""
import os
import sys
sys.stdout.reconfigure(encoding="utf-8")
import numpy as np
from scipy.signal import stft, resample_poly, find_peaks
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from sfread import load
a, sr, _ = load(sys.argv[1]); bpm = float(sys.argv[2]); t0 = float(sys.argv[3])
x = resample_poly(a.mean(axis=1), 1, 2); sr //= 2
nfft, hop = 8192, 1024
f, t, Z = stft(x, sr, nperseg=nfft, noverlap=nfft - hop, boundary=None, padded=False)
M = np.abs(Z); fps = sr / hop
# 튜닝: 스펙트럼 피크의 반음 편차 히스토그램
devs, w = [], []
for j in range(0, M.shape[1], 4):
    col = M[:, j]
    pk, pr = find_peaks(col, height=col.max() * 0.1)
    for p in pk:
        if 100 < f[p] < 2000:
            s = 12 * np.log2(f[p] / 440)
            devs.append(s - np.round(s)); w.append(col[p])
h, edges = np.histogram(devs, bins=40, range=(-0.5, 0.5), weights=w)
tune = (edges[np.argmax(h)] + edges[np.argmax(h) + 1]) / 2
print(f"튜닝 편차: {tune * 100:+.0f} cent")
names = "C Db D Eb E F Gb G Ab A Bb B".split()
def chroma(lo, hi):
    pc = np.full(len(f), -1); ok = (f > lo) & (f < hi)
    pc[ok] = (np.round(12 * np.log2(f[ok] / 440) - tune) + 9) % 12
    C = np.zeros((12, M.shape[1]))
    for k in range(12): C[k] = (M[pc == k] ** 2).sum(axis=0)
    return C
Cm, Cb = chroma(180, 2500), chroma(40, 180)
beat = 60 / bpm
T = []
for r in range(12):
    for q, iv in (("", (0, 4, 7)), ("m", (0, 3, 7)), ("7", (0, 4, 7, 10)), ("m7", (0, 3, 7, 10)), ("M7", (0, 4, 7, 11)), ("sus4", (0, 5, 7))):
        v = np.zeros(12); v[[(r + i) % 12 for i in iv]] = 1
        T.append((r, q, v / np.linalg.norm(v), 0 if len(iv) == 3 and q != "sus4" else 0.04))
def label(i0, i1):
    c = np.sqrt(Cm[:, i0:i1].mean(axis=1)); c /= np.linalg.norm(c) + 1e-9
    b = Cb[:, i0:i1].mean(axis=1); bass = int(np.argmax(b))
    best = max(((float(c @ tv) - pen + (0.06 if r == bass else 0), r, q) for r, q, tv, pen in T))
    _, r, q = best
    s = names[r] + q
    return s + ("" if bass == r else "/" + names[bass])
span = float(sys.argv[4]) if len(sys.argv) > 4 else 2      # 몇 박마다 코드를 볼지
end = len(x) / sr
rows, tt, k = [], t0, 0
while tt + beat * span <= end:
    i0, i1 = int(tt * fps), int((tt + beat * span) * fps)
    rows.append(label(i0, i1)); tt += beat * span
per_bar = int(round(4 / span))
for b in range(0, len(rows), per_bar):
    print(f"{b // per_bar + 1:3d} {t0 + b * span * beat:6.2f}s  " + "  ".join(f"{r:9s}" for r in rows[b:b + per_bar]))
