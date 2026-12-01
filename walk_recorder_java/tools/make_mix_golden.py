"""2-5 믹스 처리 기준값: 파이썬 소리 만들기(render_audio)를 그대로 돌리며 중간 결과를 저장한다(이 PC에만, build/golden_local/mix).

  ..\\.venv\\Scripts\\python.exe walk_recorder\\tools\\make_mix_golden.py

- 사운드폰트는 앱에 넣은 SF3(assets/sound/walkrawing.sf3)로 바꿔 연주한다(폰과 같은 재료).
- FluidSynth가 만든 WAV는 MIDI 파일 내용의 sha1 이름으로 저장한다. Kotlin 테스트는 같은 MIDI를 만들어 그 WAV를 읽는다.
- 풍악 국악 녹음은 앱의 Ogg(assets/sound/gugak)를 풀어 쓰고, 푼 값을 .pcm(16비트)으로 저장한다(JVM 테스트는 Ogg를 못 읽음).
- MP3로 넣기 직전의 16비트 PCM을 <장르>.pcm으로 저장한다. 곡은 짧게(목표 30초, pop은 basic 구성).
"""
import ctypes
import contextlib
import hashlib
import io
import json
import os
import shutil
import subprocess
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
APP = os.path.join(ROOT, "walk_recorder", "app")
SF3 = os.path.join(APP, "src", "main", "assets", "sound", "walkrawing.sf3")
GUGAK = os.path.join(APP, "src", "main", "assets", "sound", "gugak")
OUT = os.path.join(APP, "build", "golden_local", "mix")
sys.path.insert(0, os.path.join(ROOT, "music"))
sys.path.insert(0, HERE)
import walk_music as wm                                    # noqa: E402
import make_sound_assets as A                              # noqa: E402

GENRES = ["lofi", "jazz", "pop", "ambient", "citypop", "bossa", "dnb", "pungak"]
TARGET_SEC = 30.0


def decode_ogg(path):
    sf = A._sndfile()

    class Info(ctypes.Structure):
        _fields_ = [("frames", ctypes.c_int64), ("samplerate", ctypes.c_int), ("channels", ctypes.c_int),
                    ("format", ctypes.c_int), ("sections", ctypes.c_int), ("seekable", ctypes.c_int)]
    sf.sf_readf_short.argtypes = [ctypes.c_void_p, ctypes.c_void_p, ctypes.c_int64]
    sf.sf_readf_short.restype = ctypes.c_int64
    info = Info()
    h = sf.sf_open(path.encode("mbcs"), 0x10, ctypes.byref(info))
    buf = (ctypes.c_short * (info.frames * info.channels))()
    got = sf.sf_readf_short(h, buf, info.frames)
    sf.sf_close(h)
    return np.frombuffer(buf, np.int16)[:got * info.channels].reshape(-1, info.channels).copy()


def patch_sampler():
    """sampler가 앱의 Ogg 녹음을 쓰게(폰과 같은 재료). 푼 PCM은 Kotlin 테스트용으로 저장."""
    from walkmusic.newgenres import sampler as S
    idx = json.load(open(os.path.join(GUGAK, "gugak.json"), encoding="utf-8"))
    os.makedirs(os.path.join(OUT, "gugak"), exist_ok=True)
    shutil.copy(os.path.join(GUGAK, "gugak.json"), os.path.join(OUT, "gugak", "gugak.json"))
    mem = {}

    def load(o):
        f = o["file"]
        if f not in mem:
            pcm = decode_ogg(os.path.join(GUGAK, f))
            pcm.astype("<i2").tofile(os.path.join(OUT, "gugak", f.replace(".ogg", ".pcm")))
            mem[f] = (pcm.astype(np.float32) * (o["gain"] / 32767.0)).astype(np.float32)
        return mem[f]

    def load_inst(name):
        m = idx["melodic"][name]
        return [[(n["m"], load(n)) for n in lay] for lay in m["layers"]], m["pluck"]

    def kit_hit(kind, vel, rng):
        row = idx["kit"].get(kind)
        if not row:
            return None
        k = 0 if vel < 62 else (1 if vel < 96 else 2)
        if rng.random() < 0.25:
            k = int(np.clip(k + rng.choice([-1, 1]), 0, 2))
        return load(row[k])
    S._load_inst = load_inst
    S.kit_hit = kit_hit
    S.available = lambda kind="kit": True


def main():
    os.makedirs(os.path.join(OUT, "wav"), exist_ok=True)
    orig_run = subprocess.run

    def run(args, *a, **k):                                # FluidSynth: SF3로 바꾸고 결과 WAV를 MIDI sha1 이름으로 남김
        if isinstance(args, list) and args and os.path.basename(str(args[0])).lower().startswith("fluidsynth"):
            args = list(args)
            args[-2] = SF3
            r = orig_run(args, *a, **k)
            mid, wav = args[-1], args[args.index("-F") + 1]
            h = hashlib.sha1(open(mid, "rb").read()).hexdigest()
            shutil.copy(wav, os.path.join(OUT, "wav", h + ".wav"))
            return r
        return orig_run(args, *a, **k)
    subprocess.run = run
    import lameenc
    captured = {}
    RealEncoder = lameenc.Encoder

    class Enc:
        def __init__(self):
            self.e = RealEncoder()

        def __getattr__(self, n):
            return getattr(self.e, n)

        def encode(self, pcm):
            captured["pcm"] = bytes(pcm)
            return self.e.encode(pcm)
    lameenc.Encoder = Enc
    patch_sampler()
    from walkmusic import composer as comp, render as R
    path = os.path.join(APP, "src", "test", "resources", "golden", "synthetic_total.zip")
    cfg = wm.CONFIG
    data = wm.load_recording(path)
    present = [k for k in ("acc", "loc", "grav", "ped") if data.get(k) is not None and len(data[k])]
    aligned, basis, origin = wm.align_times([data[k] for k in present])
    frames = dict(zip(present, aligned))
    steps, sig, _ = wm.detect_steps(frames["acc"], frames.get("grav"), cfg)
    gps = wm.clean_gps(frames.get("loc"), steps, cfg)
    bounds, stops, _ = wm.segment(steps, gps, float(sig[0][0]), float(sig[0][-1]), cfg)
    seg_df, steps2, day = wm.build_summaries(steps, gps, bounds, stops, wm.start_hour_from(origin, cfg), cfg)
    seed = wm.seed_from_day(day)
    prog, _ = wm.choose_progression(day["mood"], seed)
    style = wm.pick_style(day["variability"], cfg)
    meta = {"seed": int(seed), "target_sec": TARGET_SEC, "genres": {}}
    for g in GENRES:
        c = dict(cfg, intro_seed=int(seed), target_song_sec=TARGET_SEC)
        mid = os.path.join(OUT, f"{g}.mid")
        with contextlib.redirect_stdout(io.StringIO()):
            s = comp.compose(seg_df, steps2, day, prog, style, seed, mid, c, genre=g, form="basic" if g == "pop" else "auto")
            R.render_audio(mid, mp3=True, genre=g)
        open(os.path.join(OUT, f"{g}.pcm"), "wb").write(captured["pcm"])
        meta["genres"][g] = {"sec": s["song_length_sec"], "frames": len(captured["pcm"]) // 4}
        for ext in (".mp3", ".wav"):
            if os.path.isfile(mid[:-4] + ext):
                os.remove(mid[:-4] + ext)
        print(f"{g}: {s['song_length_sec']}초, PCM {len(captured['pcm']) // 4}프레임")
    json.dump(meta, open(os.path.join(OUT, "meta.json"), "w"), indent=1)
    print(f"WAV {len(os.listdir(os.path.join(OUT, 'wav')))}개")


if __name__ == "__main__":
    main()
