"""소리 만들기: FluidSynth·사운드폰트 찾기, 로파이 질감, MIDI -> WAV/MP3(render_audio)

(walk_music.py를 역할별로 나눈 모듈. 다른 모듈에서 쓰는 이름은 아래 import에 모여 있다.)
"""
import os
import numpy as np

from .genres import GENRES
from .synth import ECHO_FILL, SYNTH_PATCHES, _duck_env, _pingpong, synth_mix


# tools/(FluidSynth·사운드폰트)는 walkmusic 패키지의 한 단계 위(음악기능 폴더)에 있다
TOOLS_DIR = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "tools")
# 사운드폰트 우선순위(tools/ 또는 tools/soundfonts/에 있으면 앞의 것부터). 없으면 이름순 첫 번째 .sf2
SOUNDFONT_PREFERENCE = ["MuseScore_General.sf2", "GeneralUser-GS.sf2"]


def find_renderer():
    """MIDI -> 소리 변환에 쓸 FluidSynth 실행 파일과 사운드폰트(.sf2)를 찾는다(tools/ 폴더 우선)."""
    import glob
    import shutil
    exe = None
    for c in (os.path.join(TOOLS_DIR, "fluidsynth", "bin", "fluidsynth.exe"),
              os.path.join(TOOLS_DIR, "fluidsynth", "bin", "fluidsynth")):
        if os.path.isfile(c):
            exe = c
            break
    exe = exe or shutil.which("fluidsynth")
    sf2 = sorted(glob.glob(os.path.join(TOOLS_DIR, "*.sf2")) + glob.glob(os.path.join(TOOLS_DIR, "soundfonts", "*.sf2")))
    for pref in SOUNDFONT_PREFERENCE:                         # 더 좋은 사운드폰트가 있으면 그것부터
        hit = [p for p in sf2 if os.path.basename(p).lower() == pref.lower()]
        if hit:
            return exe, hit[0]
    return exe, (sf2[0] if sf2 else None)


def lofi_post(a, sr, seed=0):
    """로파이 테이프 질감: 고음 깎기(4.2kHz), 저음 정리, 살짝 찌그러뜨리기, 바이닐 잡음."""
    from scipy.signal import butter, sosfilt
    rng = np.random.default_rng(seed)
    a = a / max(float(np.abs(a).max()), 1e-9) * 0.75
    a = sosfilt(butter(2, 4200, "low", fs=sr, output="sos"), a, axis=0)
    a = sosfilt(butter(1, 60, "high", fs=sr, output="sos"), a, axis=0)
    a = np.tanh(a * 1.8) / np.tanh(1.8)
    n, ch = a.shape
    hiss = sosfilt(butter(2, [400, 3500], "band", fs=sr, output="sos"), rng.normal(0, 0.012, (n, 1)), axis=0)
    crackle = np.zeros((n, 1))
    pos = rng.integers(0, n, int(n / sr * 7))
    crackle[pos, 0] = rng.choice([-1, 1], len(pos)) * rng.uniform(0.02, 0.09, len(pos))
    crackle = sosfilt(butter(2, [1200, 6000], "band", fs=sr, output="sos"), crackle, axis=0)
    return a + hiss + crackle




def render_audio(midi_path, mp3=True, keep_wav=False, genre=None):
    """
    MIDI를 사운드폰트로 연주해 소리 파일로 저장. 반환: 만든 파일 경로 목록.
    FluidSynth로 WAV를 만들고(장르별 리버브), 로파이는 테이프 질감을 입히고,
    최대 음량을 -1dB로 맞춘 뒤, lameenc가 있으면 MP3(192kbps)로 저장.
    """
    import subprocess
    import wave
    from .newgenres import engine as _ng                       # 새 장르: 방금 만든 곡이면 그쪽에서 섞어 MP3로
    if genre and _ng.is_new(genre):
        made = _ng.render_new(midi_path, genre, mp3, keep_wav)
        if made is not None:
            return made
    exe, sf2 = find_renderer()
    if not exe or not sf2:
        print("[소리] FluidSynth 또는 사운드폰트(tools/*.sf2)가 없어 MP3 변환을 건너뜀")
        return []
    base = os.path.splitext(midi_path)[0]
    wav_path = base + ".wav"
    G = GENRES.get(genre) or {}
    opts = []
    if G.get("reverb"):
        room, level = G["reverb"]
        opts = ["-o", f"synth.reverb.room-size={room}", "-o", f"synth.reverb.level={level}",
                "-o", "synth.reverb.width=0.8", "-o", "synth.reverb.damp=0.4"]
    # 신스 엔진을 쓰는 장르(pop)는 pad·lead·air를 빼고 FluidSynth로 연주한 뒤, 신스로 합성해 섞는다
    src_mid, pm_full = midi_path, None
    duck = G.get("bass_duck") if G.get("synth") else None    # (깊이, 회복 초): 베이스를 따로 연주해 킥에 맞춰 누름
    echo = G.get("synth") and G.get("gap_fill") == "echo"    # 피아노·기타를 따로 연주해 점8분 핑퐁 에코를 더함
    bass_wav = echo_wav = None
    if G.get("synth"):
        import pretty_midi
        pm_full = pretty_midi.PrettyMIDI(midi_path)
        pm_fs = pretty_midi.PrettyMIDI(midi_path)
        pm_fs.instruments = [i for i in pm_fs.instruments if i.name not in SYNTH_PATCHES
                             and not (duck and i.name == "bass") and not (echo and i.name in ("keys", "gtr"))]
        src_mid = base + "_fs.mid"
        pm_fs.write(src_mid)
        if echo:
            pm_e = pretty_midi.PrettyMIDI(midi_path)
            pm_e.instruments = [i for i in pm_e.instruments if i.name in ("keys", "gtr")]
            echo_mid, echo_wav = base + "_echo.mid", base + "_echo.wav"
            pm_e.write(echo_mid)
            subprocess.run([exe, "-ni", "-q", "-g", "0.6", "-r", "44100", "-O", "s16", "-T", "wav"] + opts +
                           ["-F", echo_wav, sf2, echo_mid], capture_output=True, text=True)
            os.remove(echo_mid)
        if duck and any(i.name == "bass" for i in pm_full.instruments):
            pm_b = pretty_midi.PrettyMIDI(midi_path)
            pm_b.instruments = [i for i in pm_b.instruments if i.name == "bass"]
            bass_mid, bass_wav = base + "_bass.mid", base + "_bass.wav"
            pm_b.write(bass_mid)
            subprocess.run([exe, "-ni", "-q", "-g", "0.6", "-r", "44100", "-O", "s16", "-T", "wav"] + opts +
                           ["-F", bass_wav, sf2, bass_mid], capture_output=True, text=True)
            os.remove(bass_mid)
    r = subprocess.run([exe, "-ni", "-q", "-g", "0.6", "-r", "44100", "-O", "s16", "-T", "wav"] + opts +
                       ["-F", wav_path, sf2, src_mid], capture_output=True, text=True)
    if src_mid != midi_path and os.path.isfile(src_mid):
        os.remove(src_mid)
    if r.returncode != 0 or not os.path.isfile(wav_path):
        print(f"[소리] FluidSynth 실패: {(r.stderr or r.stdout).strip()[:200]}")
        return []
    with wave.open(wav_path, "rb") as w:
        ch, sr = w.getnchannels(), w.getframerate()
        a = np.frombuffer(w.readframes(w.getnframes()), np.int16).astype(np.float32)
    if bass_wav and os.path.isfile(bass_wav):
        # 킥 사이드체인 덕킹: 따로 연주한 베이스를 킥이 칠 때마다 눌렀다가 돌려놓고 다시 섞는다
        with wave.open(bass_wav, "rb") as w:
            bch = w.getnchannels()
            bs = np.frombuffer(w.readframes(w.getnframes()), np.int16).astype(np.float32).reshape(-1, bch)
        os.remove(bass_wav)
        kicks = [nt.start for i in pm_full.instruments if i.is_drum for nt in i.notes if nt.pitch in (35, 36)]
        bs = bs * _duck_env(kicks, len(bs), sr, duck[0], release=duck[1])[:, None]
        a2 = a.reshape(-1, ch)
        n_ = max(len(a2), len(bs))
        mixed_fs = np.zeros((n_, ch), np.float32)
        mixed_fs[:len(a2)] += a2
        mixed_fs[:len(bs)] += bs[:, :ch] if bch >= ch else np.repeat(bs, ch, axis=1)
        a = mixed_fs.reshape(-1)
    if echo_wav and os.path.isfile(echo_wav):
        # 스탭 사이 에코: 피아노·기타 원음 + 점8분 핑퐁 반복음(피드백 0.35, 원음보다 약 -7dB). 반복음이 스탭 사이 빈 곳을 채움
        with wave.open(echo_wav, "rb") as w:
            ech = w.getnchannels()
            es = np.frombuffer(w.readframes(w.getnframes()), np.int16).astype(np.float32).reshape(-1, ech) / 32768.0
        os.remove(echo_wav)
        if ech == 1:
            es = np.repeat(es, 2, axis=1)
        _, tempi = pm_full.get_tempo_changes()
        beat = 60.0 / float(np.mean(tempi)) if len(tempi) else 0.5
        wet = _pingpong(es, sr, ECHO_FILL["beats"] * beat, ECHO_FILL["feedback"], 9.0, 6) * ECHO_FILL["gain"]
        a2 = a.reshape(-1, ch)
        n_ = max(len(a2), len(es), len(wet))
        mixed_fs = np.zeros((n_, ch), np.float32)
        mixed_fs[:len(a2)] += a2
        mixed_fs[:len(es)] += es[:, :ch] * 32768.0
        mixed_fs[:len(wet)] += wet[:, :ch] * 32768.0
        a = mixed_fs.reshape(-1)
    if pm_full is not None and len(a):
        mixed = synth_mix(pm_full, a.reshape(-1, ch) / 32768.0, sr)
        mixed = mixed / max(float(np.abs(mixed).max()), 1e-9)
        mixed = np.tanh(1.3 * mixed) / np.tanh(1.3)            # 살짝 눌러 붙이기(소프트 클립)
        ch = mixed.shape[1]
        a = mixed.reshape(-1).astype(np.float32)
    if G.get("post") == "lofi" and len(a):
        a = lofi_post(a.reshape(-1, ch) / 32768.0, sr).reshape(-1).astype(np.float32)
    peak = float(np.abs(a).max()) if len(a) else 0.0
    if peak > 0:
        a = a * (0.89 * 32767 / peak)                 # 최대 음량 약 -1dBFS
    a = np.clip(a, -32768, 32767).astype(np.int16)
    out = []
    if mp3:
        try:
            import lameenc
            enc = lameenc.Encoder()
            enc.set_bit_rate(192)
            enc.set_in_sample_rate(sr)
            enc.set_channels(ch)
            enc.set_quality(2)
            with open(base + ".mp3", "wb") as f:
                f.write(enc.encode(a.tobytes()) + enc.flush())
            out.append(base + ".mp3")
        except ImportError:
            print("[소리] lameenc가 없어 WAV로만 저장: pip install lameenc")
            keep_wav = True
    if keep_wav or not mp3:
        with wave.open(wav_path, "wb") as w:
            w.setnchannels(ch)
            w.setsampwidth(2)
            w.setframerate(sr)
            w.writeframes(a.tobytes())
        out.append(wav_path)
    else:
        os.remove(wav_path)
    return out
