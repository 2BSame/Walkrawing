r"""작곡 엔진 Kotlin 이식의 기준값(golden) 만들기: 파이썬 엔진(music/walkmusic)을 그대로 돌려 JSON으로 저장한다.

  ..\.venv\Scripts\python.exe walk_recorder\tools\make_engine_golden.py            합성 기록(저장소에 넣음)
  ..\.venv\Scripts\python.exe walk_recorder\tools\make_engine_golden.py --local    + 실제 기록(music/data, 이 PC에만)

- 합성 기록: data_io.make_synthetic(0)으로 만든 가짜 걷기(GPS도 가짜) → app/src/test/resources/golden/
    synthetic_total.zip  중력 포함 가속도(TotalAcceleration.csv) + Location.csv  → 'total' 방식
    synthetic_linear.zip 중력 제외 가속도(Accelerometer.csv)만                   → 'linear-pca' 방식(GPS 없음)
- 실제 기록(--local): GPS가 들어 있어 저장소에 넣지 않는다 → app/build/golden_local/ (EngineAnalysisTest가 있으면 비교)
파이썬 엔진 코드는 고치지 않고 불러 쓰기만 한다(collect.analyze와 같은 순서).
"""
import argparse
import contextlib
import io
import json
import os
import sys
import zipfile

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, os.path.join(ROOT, "music"))
import walkmusic as wm  # noqa: E402

GOLDEN = os.path.join(HERE, "..", "app", "src", "test", "resources", "golden")
LOCAL = os.path.join(HERE, "..", "app", "build", "golden_local")


def fl(a):
    return [None if (x is None or (isinstance(x, float) and np.isnan(x))) else float(x) for x in np.asarray(a, dtype=float)]


def analyze(path, with_signal=False):
    cfg = wm.CONFIG
    data = wm.load_recording(path)
    present = [k for k in ("acc", "loc", "grav", "ped") if data.get(k) is not None and len(data[k])]
    aligned, basis, origin = wm.align_times([data[k] for k in present])
    frames = dict(zip(present, aligned))
    acc, loc, grav = frames["acc"], frames.get("loc"), frames.get("grav")
    start_hour = wm.start_hour_from(origin, cfg)
    steps, sig, sinfo = wm.detect_steps(acc, grav, cfg)
    out = {"label": data["label"], "files": data["files"], "basis": basis, "origin": origin, "start_hour": start_hour,
           "acc_rows": len(acc), "acc_t0": float(acc["t"].iloc[0]), "acc_t_last": float(acc["t"].iloc[-1]),
           "info": sinfo, "t_start": float(sig[0][0]), "t_end": float(sig[0][-1]), "n_signal": len(sig[0]),
           "step_t": fl(steps["t"]), "step_amp": fl(steps["amp"]), "step_cadence": fl(steps["cadence"])}
    if with_signal:
        out["smooth"] = fl(sig[1])
    if len(steps) < 10:
        return out
    gps = wm.clean_gps(loc, steps, cfg)
    bounds, stops, turns = wm.segment(steps, gps, out["t_start"], out["t_end"], cfg)
    seg_df, steps2, day = wm.build_summaries(steps, gps, bounds, stops, start_hour, cfg)
    if gps is not None:
        out["gps"] = {"t": fl(gps["t"]), "lat": fl(gps["lat"]), "lon": fl(gps["lon"]), "moving": [bool(x) for x in gps["moving"]],
                      "dist": fl(gps["dist"]), "cum": fl(gps["cum"]), "speed": fl(gps["speed"]), "speed_src": str(gps["speed_src"].iloc[0])}
    out["bounds"] = [float(b) for b in bounds]
    out["stops"] = [[float(a), float(b)] for a, b in stops]
    out["turns"] = turns
    rows = seg_df.to_dict("records")
    for r in rows:
        for k, v in list(r.items()):
            if isinstance(v, float) and np.isnan(v):
                r[k] = None
            elif isinstance(v, (np.integer,)):
                r[k] = int(v)
            elif isinstance(v, (np.floating,)):
                r[k] = float(v)
    out["segments"] = rows
    out["step_seg"] = [int(x) for x in steps2["seg"]]
    out["step_stride"] = fl(steps2["stride"])
    out["day"] = day
    return out


# ---------------------------------------------------------------- 2-3: 곡 뼈대(진행·구성·마디 계획·코드)
SKELETON_CASES = [("lofi", "auto", None), ("jazz", "auto", None)] + \
    [("pop", f, None) for f in ("basic", "sabi", "jpop", "rock")] + \
    [("pop", "basic", m) for m in ("normal", "sabi", "drums", "guitar", "piano", "bass", "synth")] + [("pop", "auto", None)]
INTRO_SEED = 1234
# pop 반주 방식(2026-11-24): 같은 곡을 반주 4가지로(cfg['pop_comp']). 마디 계획은 같고 반주만 다르다
COMP_CASES = [("pop", "basic", None, c) for c in ("stab", "arp", "sustain", "pulse8")]
PLAN_KEYS = ("k", "b", "nb", "role", "section", "sec_j", "sec_n", "level", "bpm", "mod", "pk", "opening", "only",
             "sabi", "ej", "en")


NEW_CASES = [(g, f, None) for g in ("ambient", "citypop", "bossa", "dnb", "pungak") for f in ("auto", "fixed")] +     [("pungak", "auto", i) for i in ("together", "gayageum", "janggu")]


def skeleton(path, mid_dir=None):
    """분석(파이썬) → cli.run과 같은 시드·진행·스타일 → 장르·구성마다 compose를 돌리고 마디 계획(plan)을 가로챈다.
    mid_dir가 있으면 2-4용으로 만든 MIDI 파일과 음표 목록(악기별 [음, 세기, 시작, 끝])도 저장한다."""
    import shutil
    import tempfile
    import pretty_midi
    import walkmusic.composer as comp
    notes_of = {}
    orig_write = pretty_midi.PrettyMIDI.write

    def spy_write(self, filename):
        notes_of["v"] = {ins.name: [[n.pitch, n.velocity, n.start, n.end] for n in ins.notes] for ins in self.instruments}
        notes_of["order"] = [ins.name for ins in self.instruments]
        notes_of["bends"] = {ins.name: [[b.pitch, b.time] for b in ins.pitch_bends] for ins in self.instruments}
        return orig_write(self, filename)
    pretty_midi.PrettyMIDI.write = spy_write
    g = analyze(path)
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
    prog, top3 = wm.choose_progression(day["mood"], seed)
    style = wm.pick_style(day["variability"], cfg)
    out = {"label": g["label"], "segments": g["segments"], "day": day, "seed": int(seed), "top3": top3,
           "prog": prog["name"], "style": style, "cases": [], "new_cases": []}
    captured = {}
    orig = comp.plan_bars

    def spy(*a, **k):
        p = orig(*a, **k)
        captured["plan"] = p
        return p
    comp.plan_bars = spy
    try:
        with tempfile.TemporaryDirectory() as td:
            for genre, form, intro, pop_comp in [x + (None,) for x in SKELETON_CASES] + COMP_CASES:
                c = dict(cfg, intro_seed=INTRO_SEED, intro_mode=intro)
                if pop_comp:
                    c["pop_comp"] = pop_comp
                with contextlib.redirect_stdout(io.StringIO()):
                    s = comp.compose(seg_df, steps2, day, prog, style, seed, os.path.join(td, "x.mid"), c, genre=genre, form=form)
                plan = [{k: (v if not isinstance(v, (tuple, set)) else list(v)) for k, v in pl.items() if k in PLAN_KEYS}
                        for pl in captured["plan"]]
                case = {"genre": genre, "form": form, "intro_mode": intro, "form_key": s.get("form"),
                        "intro": s.get("intro"), "tonic": s["key_pitch_class"], "bpm": s["bpm"],
                        "bars_per_segment": s["bars_per_segment"], "roles": s["roles"],
                        "levels": s["levels"], "plan": plan, "bar_chords": s["bar_chords"],
                        "chorus": s["chorus_royal_road"], "marusa": s["marusa"],
                        "intro_random": s["intro_random"], "song_length_sec": s["song_length_sec"],
                        "pickup_bars": s["pickup_bars"], "pop_comp": pop_comp, "comp": s.get("comp"),
                        "chorus_prog": s.get("chorus_prog"), "pre_prog": s.get("pre_prog")}
                if mid_dir:
                    os.makedirs(mid_dir, exist_ok=True)
                    stem = f"{g['label']}__{genre}_{form}_{intro or 'auto'}" + (f"_{pop_comp}" if pop_comp else "")
                    shutil.copy(os.path.join(td, "x.mid"), os.path.join(mid_dir, stem + ".mid"))
                    json.dump({"order": notes_of["order"], "notes": notes_of["v"]},
                              open(os.path.join(mid_dir, stem + ".notes.json"), "w", encoding="utf-8"))
                    case["mid"] = stem
                out["cases"].append(case)
            for genre, form, intro in NEW_CASES:                # 새 장르(2-4 뒷부분): 마디 계획이 따로라 결과만 저장
                c = dict(cfg, intro_seed=INTRO_SEED)
                if intro:
                    c["pungak_intro"] = intro
                with contextlib.redirect_stdout(io.StringIO()):
                    s = comp.compose(seg_df, steps2, day, prog, style, seed, os.path.join(td, "x.mid"), c, genre=genre, form=form)
                case = {"genre": genre, "form": form, "intro_mode": intro, "bpm": s["bpm"], "bpm_peak": s["bpm_peak"],
                        "levels": s["levels"], "roles": s["roles"], "song_length_sec": s["song_length_sec"],
                        "chords": s["chords"], "sections": s.get("sections")}
                if mid_dir:
                    stem = f"{g['label']}__{genre}_{form}_{intro or 'auto'}"
                    shutil.copy(os.path.join(td, "x.mid"), os.path.join(mid_dir, stem + ".mid"))
                    json.dump({"order": notes_of["order"], "notes": notes_of["v"], "bends": notes_of["bends"]},
                              open(os.path.join(mid_dir, stem + ".notes.json"), "w", encoding="utf-8"))
                    case["mid"] = stem
                out["new_cases"].append(case)
    finally:
        comp.plan_bars = orig
        pretty_midi.PrettyMIDI.write = orig_write
    return out


def voicing_cases():
    """chord_tones · voice_chord · gtr_voicing를 여러 입력으로 돌린 결과(입력도 같이 저장)."""
    from walkmusic.voicing import chord_tones, gtr_voicing, voice_chord
    rng = np.random.default_rng(42)
    toks = ["I", "ii", "iii", "IV", "V", "vi", "vii", "bIII", "bVI", "bVII", "i", "iv", "v", "bII", "#IV",
            "ii7", "V7", "Imaj7", "IVmaj7", "iiø7", "vii°", "iv7", "bVImaj7", "bVII7", "III7", "I7", "vi7", "iii7", "v7"]
    ct = [{"rn": t, "mode": m, "ext": e, "out": list(chord_tones(t, m, e))}
          for t in toks for m in ("major", "minor") for e in ("", "7", "9", "add9")]
    vc, gv = [], []
    prev = None
    for _ in range(300):
        pcs = [int(x) for x in rng.choice(12, size=int(rng.integers(3, 6)), replace=False)]
        lo = int(rng.integers(40, 60)); hi = lo + int(rng.integers(14, 30))
        v = voice_chord(pcs, prev, lo, hi)
        vc.append({"pcs": pcs, "prev": prev, "lo": lo, "hi": hi, "out": [int(x) for x in v]})
        prev = [int(x) for x in v] if rng.random() < 0.7 else None
    gp = None
    for _ in range(300):
        pcs = [int(x) for x in rng.choice(12, size=int(rng.integers(3, 6)), replace=False)]
        top = int(rng.integers(58, 80))
        v = gtr_voicing(pcs, top, gp)
        gv.append({"pcs": pcs, "top": top, "prev": gp, "out": [int(x) for x in v]})
        gp = [int(x) for x in v] if rng.random() < 0.7 else None
    return {"chord_tones": ct, "voice_chord": vc, "gtr_voicing": gv}


def jsonable(o):
    """numpy 정수·실수 → 파이썬 값(json으로 저장할 수 있게)"""
    if isinstance(o, dict):
        return {k: jsonable(v) for k, v in o.items()}
    if isinstance(o, (list, tuple, set)):
        return [jsonable(v) for v in o]
    if isinstance(o, np.integer):
        return int(o)
    if isinstance(o, np.floating):
        return float(o)
    if isinstance(o, np.bool_):
        return bool(o)
    return o


def zip_frames(path, frames):
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as z:
        for name, df in frames.items():
            buf = io.StringIO()
            df.to_csv(buf, index=False)
            z.writestr(name, buf.getvalue())


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--local", action="store_true")
    a = ap.parse_args()
    os.makedirs(GOLDEN, exist_ok=True)
    tot, lin, loc = wm.make_synthetic(0)
    zips = {"synthetic_total": {"TotalAcceleration.csv": tot, "Location.csv": loc},
            "synthetic_linear": {"Accelerometer.csv": lin}}
    for name, frames in zips.items():
        z = os.path.join(GOLDEN, name + ".zip")
        zip_frames(z, frames)
        g = analyze(z, with_signal=True)
        json.dump(g, open(os.path.join(GOLDEN, name + ".json"), "w", encoding="utf-8"), ensure_ascii=False)
        print(f"{name}: 걸음 {len(g['step_t'])}, 구간 {len(g.get('segments', []))}, 방식 {g['info']['mode']}")
    json.dump(voicing_cases(), open(os.path.join(GOLDEN, "voicing.json"), "w", encoding="utf-8"), ensure_ascii=False)
    sk = skeleton(os.path.join(GOLDEN, "synthetic_total.zip"), os.path.join(GOLDEN, "mid"))
    json.dump(jsonable(sk), open(os.path.join(GOLDEN, "skeleton_synthetic_total.json"), "w", encoding="utf-8"), ensure_ascii=False)
    print(f"뼈대 synthetic_total: 진행 {sk['prog']}, 스타일 {sk['style']}, 경우 {len(sk['cases'])}")
    if a.local:
        os.makedirs(LOCAL, exist_ok=True)
        data_dir = os.path.join(ROOT, "music", "data")
        for f in sorted(os.listdir(data_dir)):
            if f.lower().endswith(".zip"):
                g = analyze(os.path.join(data_dir, f), with_signal=True)
                g["zip"] = os.path.abspath(os.path.join(data_dir, f))
                json.dump(g, open(os.path.join(LOCAL, os.path.splitext(f)[0] + ".json"), "w", encoding="utf-8"), ensure_ascii=False)
                sk = skeleton(os.path.join(data_dir, f), os.path.join(LOCAL, "mid"))
                json.dump(jsonable(sk), open(os.path.join(LOCAL, "skeleton_" + os.path.splitext(f)[0] + ".json"), "w", encoding="utf-8"), ensure_ascii=False)
                print(f"[실제] {f}: 걸음 {len(g['step_t'])}, 구간 {len(g.get('segments', []))}, 진행 {sk['prog']}, 스타일 {sk['style']}")


if __name__ == "__main__":
    main()
