"""신스 트랙별로 고음역(삐 소리) 에너지를 재서 FluidSynth 믹스와 비교."""
import os, sys, subprocess, wave, tempfile
import numpy as np
import pretty_midi
from scipy.signal import welch
sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import walk_music as wm

mid = sys.argv[1]
sr = 44100
pm = pretty_midi.PrettyMIDI(mid)
pm_fs = pretty_midi.PrettyMIDI(mid)
pm_fs.instruments = [i for i in pm_fs.instruments if i.name not in wm.SYNTH_PATCHES]
tmp = tempfile.mkdtemp()
fs_mid, fs_wav = os.path.join(tmp, "fs.mid"), os.path.join(tmp, "fs.wav")
pm_fs.write(fs_mid)
exe, sf2 = wm.find_renderer()
subprocess.run([exe, "-ni", "-q", "-g", "0.6", "-r", "44100", "-O", "s16", "-T", "wav", "-F", fs_wav, sf2, fs_mid],
               capture_output=True)
with wave.open(fs_wav) as w:
    fs = np.frombuffer(w.readframes(w.getnframes()), np.int16).astype(np.float32).reshape(-1, 2) / 32768
ref = wm._active_rms(fs)


def bands(x):
    f, p = welch(x.mean(axis=1), sr, nperseg=8192)
    out = {}
    for lo, hi in ((0, 1000), (1000, 3000), (3000, 8000), (8000, 16000)):
        m = (f >= lo) & (f < hi)
        out[f"{lo//1000}-{hi//1000}k"] = 10 * np.log10(p[m].sum() + 1e-20)
    pk = f[(f > 500)][np.argmax(p[f > 500])]
    return out, pk


b_fs, _ = bands(fs)
print("FluidSynth 믹스 대역(dB):", {k: round(v, 1) for k, v in b_fs.items()})
rng = np.random.default_rng(7)
n = len(fs)
for inst in pm.instruments:
    p = wm.SYNTH_PATCHES.get(inst.name)
    if p is None or not inst.notes:
        continue
    bus = np.zeros((n, 2), np.float32)
    for nt in inst.notes:
        y = wm._render_note(p, nt.pitch, nt.velocity, nt.end - nt.start, sr, rng, False)
        i = int(nt.start * sr); j = min(n, i + len(y))
        if j > i: bus[i:j] += y[:j - i]
    if p.get("formant"):
        bus = wm._formant(bus, p, sr).astype(np.float32)
    bus *= ref * 10 ** (p["mix_db"] / 20) / wm._active_rms(bus)
    b, pk = bands(bus)
    rel = {k: round(b[k] - b_fs[k], 1) for k in b}
    print(f"{inst.name:5s} 믹스 대비(dB): {rel}  가장 센 주파수 {pk:.0f}Hz  음높이 범위 {min(x.pitch for x in inst.notes)}~{max(x.pitch for x in inst.notes)}")
