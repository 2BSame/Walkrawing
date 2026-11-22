"""기타만 렌더해서 마디별 중음역(500~1500Hz) 에너지: 주변 4마디 중앙값보다 4dB 넘게 튀는 마디 수, 뭉침 수."""
import sys, os, io, subprocess, wave, tempfile, contextlib
sys.stdout.reconfigure(encoding="utf-8"); sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
os.chdir(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import numpy as np, pretty_midi
from scipy.signal import stft
import walk_music as wm
SP = sys.argv[1]; exe, sf2 = wm.find_renderer(); tmp = tempfile.mkdtemp(dir=SP)
N = 'C Db D Eb E F Gb G Ab A Bb B'.split(); nm = lambda p: N[p % 12] + str(p // 12 - 1)

def measure(mid_path, tag):
    pm = pretty_midi.PrettyMIDI(mid_path); db = np.array(pm.get_downbeats())
    g = [i for i in pm.instruments if i.name == "gtr"][0]
    gm = pretty_midi.PrettyMIDI(mid_path); gm.instruments = [i for i in gm.instruments if i.name == "gtr"]
    mid, wav = os.path.join(tmp, tag + ".mid"), os.path.join(tmp, tag + ".wav"); gm.write(mid)
    subprocess.run([exe, "-ni", "-q", "-g", "0.6", "-r", "44100", "-O", "s16", "-T", "wav", "-F", wav, sf2, mid], capture_output=True)
    with wave.open(wav) as w:
        x = np.frombuffer(w.readframes(w.getnframes()), np.int16).astype(np.float32).reshape(-1, 2).mean(axis=1) / 32768
    f, t, Z = stft(x, 44100, nperseg=4096, noverlap=3072); M = np.abs(Z) ** 2
    band = M[(f >= 500) & (f < 1500)].sum(axis=0)
    E = []
    for b in range(len(db) - 1):
        m = (t >= db[b]) & (t < db[b + 1])
        E.append(10 * np.log10(band[m].mean() + 1e-12) if m.any() else -120)
    E = np.array(E)
    act = E > -80
    spikes = []
    for b in range(len(E)):
        if not act[b]: continue
        nb = [E[k] for k in range(max(0, b - 2), min(len(E), b + 3)) if k != b and act[k]]
        if nb and E[b] - np.median(nb) > 4:
            spikes.append((b + 1, round(float(E[b] - np.median(nb)), 1)))
    ns = sorted(g.notes, key=lambda n: n.start); chords, cur = [], []
    for n in ns:
        if cur and n.start - cur[0].start > 0.03: chords.append(cur); cur = []
        cur.append(n)
    chords.append(cur)
    ch = [sorted(n.pitch for n in c) for c in chords if len(c) >= 3]
    low2 = sum(1 for c in ch if any(b - a <= 2 and a < 64 for a, b in zip(c, c[1:])))
    lowb = sum(1 for c in ch if c[0] < 57)
    v46 = []
    for b in (44, 45, 46, 47):
        s16 = (db[b + 1] - db[b]) / 16
        fn = sorted([n for n in g.notes if db[b] - 0.03 <= n.start < db[b] + s16], key=lambda n: n.pitch)
        v46.append(f"{b + 1}:{'+'.join(nm(n.pitch) for n in fn)}")
    print(f"[{tag}] 기타 마디별 중음역이 주변보다 4dB 넘게 튀는 마디 {len(spikes)}개 {spikes[:12]}")
    print(f"      뭉침(E4 아래 온음 이내) {low2}개, 맨 아래 음 A3 미만 {lowb}개 / 스탭 {len(ch)}개 | {'  '.join(v46)}")

measure("output/intro_1011a/song.mid", "처음")

od = os.path.join(SP, "gtr_fix3")
with contextlib.redirect_stdout(io.StringIO()):
    wm.run(wm.load_recording("data/548-2-2026-11-17_01-11-30.zip"), od, audio=None, genre="pop", intro_seed=466422)
measure(os.path.join(od, "song.mid"), "3차수정")
