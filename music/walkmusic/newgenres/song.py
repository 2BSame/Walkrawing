"""곡 담기(Song) → MIDI 쓰기 → FluidSynth로 악기 묶음(드럼·베이스·나머지)별 연주 → 직접 합성한 소리(도시 소음·사물놀이) 더하기 → 섞기 → MP3.

FluidSynth와 사운드폰트는 music/tools 에 있는 것을 읽기만 한다.
"""
import glob
import os
import subprocess
import wave

import numpy as np
import pretty_midi

from .walk import ROOT

TOOLS = os.path.join(ROOT, "music", "tools")
SR = 44100


def find_renderer():
    exe = next((p for p in (os.path.join(TOOLS, "fluidsynth", "bin", "fluidsynth.exe"),
                            os.path.join(TOOLS, "fluidsynth", "bin", "fluidsynth")) if os.path.isfile(p)), None)
    sf2 = glob.glob(os.path.join(TOOLS, "soundfonts", "*.sf2")) + glob.glob(os.path.join(TOOLS, "*.sf2"))
    pref = [p for p in sf2 if os.path.basename(p).lower() == "musescore_general.sf2"]
    return exe, (pref or sf2 or [None])[0]


class Song:
    """박(beat) 단위로 음을 담는다. 마디 = 4박. 마디마다 템포를 바꿀 수 있다(set_bar_tempos)."""

    def __init__(self, genre, bpm, tonic, mode, seed=0, jitter_ms=4.0):
        self.genre, self.bpm, self.tonic, self.mode = genre, float(bpm), tonic, mode
        self.rng = np.random.default_rng(seed)
        self.seed = seed
        self.jitter = jitter_ms / 1000.0
        self.tracks = {}
        self.end_beat = 0.0
        self.bar_bpm = None
        self._bar_t = None
        self.extras = []        # [(묶음 이름, fn(샘플 수) -> (n, 2) 배열)]: 직접 합성하는 소리
        self.hits = []          # 직접 합성하는 타악기: (초, 종류, 세기, 좌우)
        self.tail = 3.0         # 마지막 음 뒤로 남길 초(잔향·소음)
        self.tempo_note = None
        self.filters = {}       # {묶음: [(초, 닫힘 0~1)]}: 필터를 닫았다 여는 효과(프렌치 하우스식)
        self.opts = {}          # 장르별 선택(예: pungak_intro)
        self.sampled = set()    # 실제 녹음 샘플러로 연주하는 트랙(FluidSynth에서 뺀다, MIDI 파일에는 남는다)
        self.filter_band = None  # None = 로우패스(420Hz), (lo, hi) = 밴드패스(저음·고음을 함께 깎은 '라디오' 소리)

    # 시간 -------------------------------------------------------------------
    def set_bar_tempos(self, bpms):
        self.bar_bpm = [float(b) for b in bpms]
        self._bar_t = np.concatenate([[0.0], np.cumsum([4 * 60.0 / b for b in self.bar_bpm])])

    def sec(self, beat):
        if self.bar_bpm is None:
            return beat * 60.0 / self.bpm
        bar = int(beat // 4)
        if bar >= len(self.bar_bpm):
            return float(self._bar_t[-1]) + (beat - 4 * len(self.bar_bpm)) * 60.0 / self.bar_bpm[-1]
        return float(self._bar_t[bar]) + (beat - 4 * bar) * 60.0 / self.bar_bpm[bar]

    # 담기 -------------------------------------------------------------------
    def track(self, name, program, stem="music", drum=False):
        self.tracks[name] = dict(program=program, stem=stem, drum=drum, notes=[], bends=[], bends_raw=[])

    def note(self, name, pitch, beat, dur, vel):
        t = self.tracks[name]
        j = self.rng.normal(0, self.jitter * (0.4 if t["drum"] else 1.0))
        s = max(0.0, self.sec(beat) + j)
        e = max(s + 0.04, self.sec(beat + max(dur, 0.05)) + j)
        v = int(np.clip(vel + self.rng.normal(0, 4), 1, 127))
        n = pretty_midi.Note(velocity=v, pitch=int(pitch), start=s, end=e)
        t["notes"].append(n)
        self.end_beat = max(self.end_beat, beat + dur)
        return n

    def bend(self, name, t_sec, semis):
        """피치 벤드(반음 단위, 기본 범위 ±2반음)."""
        v = int(np.clip(semis / 2.0 * 8191, -8192, 8191))
        self.tracks[name]["bends"].append(pretty_midi.PitchBend(v, max(0.0, t_sec)))
        self.tracks[name]["bends_raw"].append((max(0.0, t_sec), float(semis)))   # 샘플러용(자르지 않은 반음 값)

    def hit(self, kind, beat, vel, pan=0.0):
        self.hits.append((max(0.0, self.sec(beat) + self.rng.normal(0, self.jitter * 0.5)), kind, float(vel), pan))
        self.end_beat = max(self.end_beat, beat + 0.25)

    def end_sec(self):
        return self.sec(self.end_beat)

    def pretty(self, stem=None, skip=()):
        pm = pretty_midi.PrettyMIDI(initial_tempo=self.bpm)
        tail = self.end_sec() + self.tail
        for name, t in self.tracks.items():
            if not t["notes"] or (stem and t["stem"] != stem) or name in skip:
                continue
            ins = pretty_midi.Instrument(program=t["program"], is_drum=t["drum"], name=name)
            ins.notes = sorted(t["notes"], key=lambda n: n.start)
            ins.pitch_bends = sorted(t["bends"], key=lambda b: b.time)
            ins.control_changes.append(pretty_midi.ControlChange(64, 0, tail))   # 잔향이 끝까지 울리도록
            pm.instruments.append(ins)
        return pm

    def kicks(self):
        d = self.tracks.get("drums")
        return [n.start for n in d["notes"] if n.pitch in (35, 36)] if d else []


def _fluid(exe, sf2, mid, wav, reverb):
    room, level = reverb
    subprocess.run([exe, "-ni", "-q", "-g", "0.6", "-r", str(SR), "-O", "s16", "-T", "wav",
                    "-o", f"synth.reverb.room-size={room}", "-o", f"synth.reverb.level={level}",
                    "-o", "synth.reverb.width=0.8", "-o", "synth.reverb.damp=0.4", "-F", wav, sf2, mid],
                   capture_output=True, text=True)
    with wave.open(wav, "rb") as w:
        ch = w.getnchannels()
        a = np.frombuffer(w.readframes(w.getnframes()), np.int16).astype(np.float32).reshape(-1, ch) / 32768.0
    os.remove(wav)
    return a if ch == 2 else np.repeat(a, 2, axis=1)


def eq(x, hp=None, lp=None, hs=None, ls=None):
    """간단한 EQ. hp/lp = 차단 주파수, hs = (주파수, 배율) 고역 선반, ls = (주파수, 배율) 저역 선반."""
    from scipy.signal import butter, sosfilt
    y = x
    if hp:
        y = sosfilt(butter(2, hp, "high", fs=SR, output="sos"), y, axis=0)
    if lp:
        y = sosfilt(butter(2, lp, "low", fs=SR, output="sos"), y, axis=0)
    if hs:
        f, g = hs
        y = y + (g - 1) * sosfilt(butter(2, f, "high", fs=SR, output="sos"), y, axis=0)
    if ls:
        f, g = ls
        y = y + (g - 1) * sosfilt(butter(2, f, "low", fs=SR, output="sos"), y, axis=0)
    return y.astype(np.float32)


def _glue(x, ratio=2.0, att=0.01, rel=0.18):
    """묶음 압축: 큰 소리를 살짝 눌러 악기들이 한 덩어리로 들리게(문턱 = 곡 소리 크기 상위 30%)."""
    from scipy.signal import lfilter
    e = np.sqrt(lfilter([1 - np.exp(-1 / (0.02 * SR))], [1, -np.exp(-1 / (0.02 * SR))], x.mean(axis=1) ** 2) + 1e-12)
    lv = 20 * np.log10(e + 1e-9)
    th = np.percentile(lv[lv > lv.max() - 40], 70)
    gr = -np.maximum(0, lv - th) * (1 - 1 / ratio)
    a_, r_ = np.exp(-1 / (att * SR)), np.exp(-1 / (rel * SR))
    sm = np.empty_like(gr)
    g = 0.0
    for i in range(0, len(gr), 64):                          # 64샘플씩: 들어갈 땐 빠르게, 풀릴 땐 천천히
        t = gr[i]
        c = a_ ** 64 if t < g else r_ ** 64
        g = c * g + (1 - c) * t
        sm[i:i + 64] = g
    return x * (10 ** (sm / 20))[:, None]


def _duck(kicks, n, depth, release):
    env = np.ones(n, np.float32)
    L = int(release * 5 * SR)
    curve = 1.0 - depth * np.exp(-np.arange(L) / (release * SR))
    for k in kicks:
        i = int(k * SR)
        if i >= n:
            continue
        m = min(L, n - i)
        env[i:i + m] = np.minimum(env[i:i + m], curve[:m])
    return env


def _space(x, t60, wet, seed=1):
    """긴 잔향(노이즈 임펄스 합성곱)."""
    from scipy.signal import fftconvolve
    rng = np.random.default_rng(seed)
    n = int(t60 * SR)
    t = np.arange(n) / SR
    env = np.exp(-6.9 * t / t60)
    out = np.zeros((len(x) + n - 1, 2), np.float32)
    for c in range(2):
        ir = rng.normal(0, 1, n) * env
        ir[: int(0.02 * SR)] = 0
        ir /= np.sqrt((ir ** 2).sum())
        out[:, c] = fftconvolve(x[:, c], ir)
    dry = np.zeros_like(out)
    dry[: len(x)] = x
    return dry + wet * out


def render(song, mid_path, mix):
    """mix = dict(reverb=(room, level), gains={묶음: 배율}, duck=(깊이, 회복 초) 또는 None, space=(t60, wet) 또는 None)."""
    exe, sf2 = find_renderer()
    song.pretty().write(mid_path)
    if not exe or not sf2:
        return None, {}
    base = os.path.splitext(mid_path)[0]
    stems = {}
    for stem in sorted({t["stem"] for k, t in song.tracks.items() if t["notes"] and k not in song.sampled}):
        m, w = f"{base}__{stem}.mid", f"{base}__{stem}.wav"
        song.pretty(stem, skip=song.sampled).write(m)
        stems[stem] = _fluid(exe, sf2, m, w, mix["reverb"])
        os.remove(m)
    n = max([len(a) for a in stems.values()] + [int((song.end_sec() + song.tail) * SR)])
    for name, fn in song.extras:
        a = fn(n)
        stems[name] = stems[name] + np.pad(a, ((0, max(0, len(stems[name]) - len(a))), (0, 0)))[:len(stems[name])] \
            if name in stems else a
    for name, pts in song.filters.items():
        if name in stems and pts:
            a = stems[name]
            from scipy.signal import butter, sosfilt
            sos = (butter(3, list(song.filter_band), "band", fs=SR, output="sos") if song.filter_band
                   else butter(4, 420, "low", fs=SR, output="sos"))
            lp = sosfilt(sos, a, axis=0)
            pts = sorted(pts)
            amt = np.interp(np.arange(len(a)) / SR, [t for t, _ in pts], [v for _, v in pts])[:, None]
            stems[name] = (amt * lp + (1 - amt) * a).astype(np.float32)
    out = np.zeros((n, 2), np.float32)
    env = _duck(song.kicks(), n, *mix["duck"]) if mix.get("duck") else None
    level = {}
    for stem, a in stems.items():
        a = np.pad(a, ((0, max(0, n - len(a))), (0, 0)))[:n] * mix["gains"].get(stem, 1.0)
        if env is not None and stem not in ("drums", "city"):
            a = a * env[:, None]
        level[stem] = float(np.sqrt(np.mean(a ** 2)))
        out += a
    if mix.get("space"):
        out = _space(out, *mix["space"])[: n + int(1.0 * SR)]
    if mix.get("glue"):
        out = _glue(out, mix["glue"])
    out = out / max(float(np.abs(out).max()), 1e-9)
    out = np.tanh(1.25 * out) / np.tanh(1.25)
    fade = int(2.0 * SR)
    out[-fade:] *= np.linspace(1, 0, fade)[:, None]
    out = out / max(float(np.abs(out).max()), 1e-9) * 0.89     # 최대 -1dBFS
    pcm = np.clip(out * 32767, -32768, 32767).astype(np.int16)
    mp3 = base + ".mp3"
    import lameenc
    enc = lameenc.Encoder()
    enc.set_bit_rate(192)
    enc.set_in_sample_rate(SR)
    enc.set_channels(2)
    enc.set_quality(2)
    with open(mp3, "wb") as f:
        f.write(enc.encode(pcm.tobytes()) + enc.flush())
    return mp3, dict(seconds=round(len(out) / SR, 1), stem_rms={k: round(v, 4) for k, v in level.items()}, mix=out)
