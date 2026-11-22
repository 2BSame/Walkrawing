"""참고곡을 A major 다이아토닉 코드로만 읽어 로마 숫자로 표시(2박 단위, 평활화)."""
import os
import sys
sys.stdout.reconfigure(encoding="utf-8")
import numpy as np
from scipy.signal import stft, resample_poly
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from sfread import load
a, sr, _ = load(sys.argv[1]); bpm, t0, tonic = float(sys.argv[2]), float(sys.argv[3]), int(sys.argv[4])
x = resample_poly(a.mean(axis=1), 1, 2); sr //= 2
nfft, hop, tune = 8192, 1024, 0.06
f, t, Z = stft(x, sr, nperseg=nfft, noverlap=nfft - hop, boundary=None, padded=False)
M = np.abs(Z); fps = sr / hop
def chroma(lo, hi):
    pc = np.full(len(f), -1); ok = (f > lo) & (f < hi)
    pc[ok] = (np.round(12 * np.log2(f[ok] / 440) - tune) + 9) % 12
    C = np.zeros((12, M.shape[1]))
    for k in range(12): C[k] = (M[pc == k] ** 2).sum(axis=0)
    return C
Cm, Cb = chroma(150, 2500), chroma(40, 160)
scale = [0, 2, 4, 5, 7, 9, 11]
rn = ["I", "ii", "iii", "IV", "V", "vi", "vii°"]
chords = []
for d in range(7):
    pcs = [(tonic + scale[(d + k) % 7]) % 12 for k in (0, 2, 4)]
    v = np.zeros(12); v[pcs] = 1; chords.append((rn[d], pcs[0], v / np.linalg.norm(v)))
beat = 60 / bpm; span = 2
segs = []
tt = t0
while tt + beat * span <= len(x) / sr:
    i0, i1 = int(tt * fps), int((tt + beat * span) * fps)
    c = np.sqrt(Cm[:, i0:i1].mean(axis=1)); c /= np.linalg.norm(c) + 1e-9
    b = np.sqrt(Cb[:, i0:i1].mean(axis=1)); b /= np.linalg.norm(b) + 1e-9
    sc = np.array([c @ v + 0.35 * b[r] for _, r, v in chords])
    segs.append(sc); tt += beat * span
S = np.array(segs)
# 평활화: 같은 코드 유지에 작은 보너스(비터비)
n, K = S.shape; stay = 0.04
D = S[0].copy(); bp = np.zeros((n, K), int)
for i in range(1, n):
    cand = D[:, None] + stay * np.eye(K)
    bp[i] = cand.argmax(axis=0); D = cand.max(axis=0) + S[i]
path = [int(D.argmax())]
for i in range(n - 1, 0, -1): path.append(bp[i][path[-1]])
path = path[::-1]
lab = [rn[k] for k in path]
for b in range(0, len(lab), 2):
    print(f"{b // 2 + 1:3d}  " + "  ".join(f"{l:5s}" for l in lab[b:b + 2]))
