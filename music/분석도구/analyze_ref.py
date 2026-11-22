"""참고곡 분석: 템포, 박 위치, 마디 1박(다운비트), 조성, 마디별 코드, 마디별 에너지."""
import sys
import numpy as np
from scipy.signal import stft, resample_poly
sys.path.insert(0, sys.argv[0].rsplit("/", 1)[0].rsplit("\\", 1)[0])
from sfread import load

a, sr, _ = load(sys.argv[1])
x = resample_poly(a.mean(axis=1), 1, 2); sr //= 2           # 22050
hop, nfft = 256, 4096
f, t, Z = stft(x, sr, nperseg=nfft, noverlap=nfft - hop, boundary=None, padded=False)
M = np.abs(Z)
fps = sr / hop
# 온셋 강도(스펙트럼 플럭스)
L = np.log1p(100 * M)
flux = np.maximum(0, np.diff(L, axis=1)).sum(axis=0)
flux = np.concatenate([[0], flux]); flux -= np.convolve(flux, np.ones(16) / 16, "same"); flux = np.maximum(flux, 0)
# 템포: 자기상관
ac = np.correlate(flux, flux, "full")[len(flux) - 1:]
lags = np.arange(len(ac)) / fps
bpm_c = np.arange(70, 200, 0.25)
score = [ac[int(round(60 / b * fps))] + 0.5 * ac[int(round(120 / b * fps))] for b in bpm_c]
bpm = bpm_c[int(np.argmax(score))]
cand = sorted(zip(score, bpm_c), reverse=True)
print(f"템포 후보: {[round(b, 1) for s, b in cand[:1]]}  (2배/절반 후보 점수 비교:",
      {round(b, 1): round(float(np.interp(b, bpm_c, score)) / max(score), 2) for b in (bpm / 2, bpm, bpm * 2) if 70 <= b < 200}, ")")
# 박 추적(동적 계획법, Ellis 2007)
period = 60 / bpm * fps
N = len(flux); D = flux.copy(); back = np.full(N, -1)
for i in range(N):
    lo, hi = int(i - 2 * period), int(i - period / 2)
    if hi <= 0: continue
    lo = max(lo, 0)
    js = np.arange(lo, hi)
    pen = -100 * (np.log((i - js) / period)) ** 2
    k = np.argmax(D[js] * 0 + D[js] + pen * flux.std()); D[i] = flux[i] + D[js][k] + pen[k] * flux.std(); back[i] = js[k]
i = int(np.argmax(D[-int(period * 2):])) + N - int(period * 2)
beats = []
while i >= 0:
    beats.append(i); i = back[i]
beats = np.array(beats[::-1]) / fps
ibi = np.diff(beats)
print(f"박 {len(beats)}개, 박 간격 평균 {ibi.mean():.3f}s (=> {60 / ibi.mean():.1f} BPM), 편차 {ibi.std() * 1000:.0f}ms, 첫 박 {beats[0]:.2f}s")
# 크로마
pc = np.full(len(f), -1)
ok = (f > 60) & (f < 2500)
pc[ok] = (np.round(12 * np.log2(f[ok] / 440)) + 9) % 12
C = np.zeros((12, M.shape[1]))
for k in range(12):
    C[k] = (M[pc == k] ** 2).sum(axis=0)
C = np.log1p(C / (C.max() + 1e-9) * 1000)
low = (M[(f > 40) & (f < 150)] ** 2).sum(axis=0)
rms = np.sqrt((M ** 2).sum(axis=0))
def seg_mean(arr, a0, a1):
    i0, i1 = int(a0 * fps), max(int(a1 * fps), int(a0 * fps) + 1)
    return arr[..., i0:i1].mean(axis=-1)
# 박별 크로마 -> 다운비트 위상: 화성 변화가 가장 큰 위상 + 저음 에너지
bc = np.array([seg_mean(C, beats[j], beats[j + 1]) for j in range(len(beats) - 1)])
bc_n = bc / (np.linalg.norm(bc, axis=1, keepdims=True) + 1e-9)
chg = np.r_[0, 1 - (bc_n[1:] * bc_n[:-1]).sum(axis=1)]
bl = np.array([seg_mean(low, beats[j], beats[j] + 0.08) for j in range(len(beats) - 1)])
bl = bl / bl.max()
ph = [(chg[p::4].mean(), bl[p::4].mean()) for p in range(4)]
print("위상별 (화성 변화, 저음 어택):", [(round(c, 3), round(b, 2)) for c, b in ph])
p0 = int(np.argmax([c / max(x[0] for x in ph) + 0.5 * b / max(x[1] for x in ph) for c, b in ph]))
bars = beats[p0::4]
print(f"다운비트 위상 {p0} -> 첫 마디 시작 {bars[0]:.2f}s, 마디 {len(bars)}개, 마디 길이 {np.diff(bars).mean():.3f}s")
# 조성
maj = np.array([6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88])
mnr = np.array([6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17])
tot = C.mean(axis=1)
names = "C Db D Eb E F Gb G Ab A Bb B".split()
ks = [(np.corrcoef(tot, np.roll(maj, k))[0, 1], names[k] + " major") for k in range(12)] + \
     [(np.corrcoef(tot, np.roll(mnr, k))[0, 1], names[k] + " minor") for k in range(12)]
ks.sort(reverse=True)
print("조성 후보:", [(n, round(s, 2)) for s, n in ks[:3]])
# 코드 템플릿(3화음 + 7th)
T = []
for r in range(12):
    for q, iv in (("", (0, 4, 7)), ("m", (0, 3, 7)), ("7", (0, 4, 7, 10)), ("m7", (0, 3, 7, 10)), ("maj7", (0, 4, 7, 11))):
        v = np.zeros(12); v[[(r + i) % 12 for i in iv]] = 1; v[r] += 0.5
        T.append((names[r] + q, v / np.linalg.norm(v), 0.0 if len(iv) == 3 else 0.03))
def chord(v):
    v = v - v.mean(); v = np.maximum(v, 0); v /= np.linalg.norm(v) + 1e-9
    sc = [(float(v @ tv) - pen, n) for n, tv, pen in T]
    return max(sc)
print("\n마디  시각   음량  저음  코드(전반 | 후반)")
E = []
for j in range(len(bars) - 1):
    a0, a1 = bars[j], bars[j + 1]; mid = (a0 + a1) / 2
    c1, c2, cw = chord(seg_mean(C, a0, mid)), chord(seg_mean(C, mid, a1)), chord(seg_mean(C, a0, a1))
    e = 20 * np.log10(seg_mean(rms, a0, a1) + 1e-9); lo_ = 10 * np.log10(seg_mean(low, a0, a1) + 1e-9)
    E.append(e)
    same = c1[1] == c2[1]
    print(f"{j + 1:3d} {a0:6.2f}s {e:5.1f} {lo_:5.1f}  {cw[1]:6s}" + ("" if same else f"  ({c1[1]} | {c2[1]})"))
E = np.array(E)
d = np.diff(E)
print("\n큰 음량 변화(±3dB 이상) 마디:", [(j + 2, round(float(v), 1)) for j, v in enumerate(d) if abs(v) >= 3])
# 마디 안 위치별 온셋 강도(16분음표 격자) -> 어디에 액센트가 몰리는지
grid = np.zeros(16)
for j in range(len(bars) - 1):
    for s in range(16):
        tt = bars[j] + (bars[j + 1] - bars[j]) * s / 16
        grid[s] += flux[max(0, int(tt * fps) - 2): int(tt * fps) + 3].max()
print("16분 격자 온셋 강도(1박=1.0):", np.round(grid / grid[0], 2).tolist())
