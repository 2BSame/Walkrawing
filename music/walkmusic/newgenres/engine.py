"""walkmusic 쪽 입구: compose(...)와 render_audio(...)가 새 장르 이름을 받으면 여기로 넘어온다.

  compose_new: 걸음 구간표(seg_df)·걸음 세기(steps)·하루 요약(day) → 새 장르 곡(MIDI)을 쓰고, 소리를 낼 준비를 해 둔다.
  render_new : 같은 프로세스에서 방금 만든 곡을 MP3로(도시 소음·사물놀이·국악기 녹음 샘플러까지 섞는다).
               준비해 둔 곡이 없으면(예: MIDI 파일만 따로 소리 내기) None → walkmusic이 보통 방식으로 소리 낸다.
cfg에서 읽는 값: target_song_sec(시간 흐름 곡 길이), steps_per_part·bars_per_part(파트 고정), pungak_intro(풍악 시작 방식).
form: "fixed" = 파트 고정(파트 하나 = 8마디 = 걸음 400개), 그 밖 = 시간 흐름.
"""
import math
import os
from datetime import datetime

import numpy as np

from . import styles as G, theory as T, walk as W
from .song import Song, render

NEW_GENRES = dict(G.GENRE_KO)          # 장르 이름 → 한국어 이름
_pending = {}                          # MIDI 경로 → 아직 소리를 안 낸 곡


def is_new(genre):
    return genre in NEW_GENRES


def _num(v):
    if v is None:
        return None
    try:
        f = float(v)
    except (TypeError, ValueError):
        return v
    return None if math.isnan(f) else f


def _rec(seg_df, steps, day):
    """walkmusic 입력 → 새 장르가 쓰는 기록 하나(day 요약 + segments + amps)."""
    segs = []
    for r in seg_df.to_dict("records"):
        s = {k: _num(v) if k not in ("kind",) else v for k, v in r.items()}
        s["seg"] = int(s.get("seg") or len(segs))
        segs.append(s)
    by_seg = {}
    if steps is not None and len(steps) and "seg" in steps.columns and "amp" in steps.columns:
        by_seg = steps.groupby("seg")["amp"].apply(lambda a: [float(x) for x in a]).to_dict()
    amps = [by_seg.get(s["seg"]) or [float(s.get("amp") or 1.0)] for s in segs]
    start = str(day.get("start") or day.get("start_local") or "")[:19]
    try:
        datetime.fromisoformat(start)
    except ValueError:
        start = "2000-01-01 00:00:00"
    total_steps = int(sum(int(s.get("steps") or 0) for s in segs))
    return {"day": {"duration_sec": float(max((s["end"] for s in segs), default=1.0)), "steps": total_steps,
                    "mean_cadence": day.get("mean_cadence")},
            "segments": segs, "amps": amps, "start": start, "date": start[:10]}


def compose_new(seg_df, steps, day, seed, out_path, genre, cfg=None, form="auto"):
    cfg = cfg or {}
    recs = [_rec(seg_df, steps, day)]
    walk_cad, run_cad = W.cadences(recs)
    bpm = G.bpm_for(genre, walk_cad, run_cad)
    if form == "fixed":
        spp, bpp = int(cfg.get("steps_per_part", 400)), int(cfg.get("bars_per_part", 8))
        phr = W.plan_fixed(recs, spp, bpp)
        form_name = f"파트 고정(파트 하나 = {bpp}마디 = 걸음 {spp}개)"
    else:
        target = float(cfg.get("target_song_sec") or 125)
        phr = W.plan_time(recs, max(3, int(round(target / (16 * 60 / bpm)))))
        form_name = "시간 흐름"
    total = W.total_steps(recs)
    tonic, mode = total % 12, G.PROGS[genre]["mode"]
    song = Song(genre, bpm, tonic, mode, int(seed), G.JITTER_MS[genre])
    song.opts = dict(day_steps=total, pungak_intro=cfg.get("pungak_intro", "random"))
    bars = G.bar_chords(phr, genre, tonic)
    G.BUILDERS[genre](song, phr, bars, np.random.default_rng(int(seed) + 1))
    os.makedirs(os.path.dirname(os.path.abspath(out_path)), exist_ok=True)
    song.pretty().write(out_path)
    _pending[os.path.abspath(out_path)] = song
    names = [" ".join(c["name"] for c in b) for b in bars]
    tempos = song.bar_bpm or [bpm]
    if genre == "pungak":
        prog = f"{T.key_name(tonic, mode)} 한 가락(화음 없음)"
    else:
        prog = " - ".join(list(dict.fromkeys(n for n in names))[:4])
    notes = [x for x in (f"시작: {song.intro_note}" if getattr(song, "intro_note", None) else "",
                         f"독주: {song.solo_note}" if getattr(song, "solo_note", None) else "",
                         getattr(song, "sound_note", None) or "") if x]
    return {"genre": genre, "genre_ko": NEW_GENRES[genre], "bpm": int(round(min(tempos))), "bpm_peak": int(round(max(tempos))),
            "key": T.key_name(tonic, mode), "song_length_sec": round(song.end_sec(), 1),
            "levels": [p["level"] for p in phr], "roles": [p["role"] for p in phr], "form": None, "form_name": form_name,
            "intro": None, "progression": prog, "chords": names, "bars_per_segment": None, "pickup_bars": 0,
            "tempo_note": song.tempo_note, "sections": getattr(song, "sections", None), "notes": notes}


def render_new(mid_path, genre, mp3=True, keep_wav=False):
    """방금 만든 곡을 MP3로. 준비해 둔 곡이 없으면 None(보통 방식으로 소리 내게)."""
    song = _pending.pop(os.path.abspath(mid_path), None)
    if song is None:
        return None
    out, _ = render(song, mid_path, G.MIX[genre])
    return [out] if out else []
