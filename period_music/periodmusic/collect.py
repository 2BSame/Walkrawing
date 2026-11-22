"""기록 찾기와 분석. 기록 하나 = Sensor Logger zip/폴더(걸음 기록 앱 walk_recorder의 저장 형식도 같다).

분석은 music의 하루 작곡과 똑같은 단계를 쓴다:
불러오기 → 시간 맞추기 → 걸음 감지 → GPS 정리 → 구간 나누기 → 구간·하루 요약.
결과는 cache/에 JSON으로 저장해 두고, 파일이 바뀌지 않았으면 다시 분석하지 않는다.
"""
import contextlib
import io
import json
import os
import re
from datetime import datetime, timedelta, timezone

import numpy as np

from .music_link import CONFIG, wm

CACHE_VERSION = 1
AMP_PER_SEG = 80          # 구간마다 저장해 둘 걸음 세기 표본 수(작곡 때 음 세기에 쓰임)


def find_recordings(folders, skip=("sample",)):
    """폴더 안의 zip 파일과, CSV가 든 하위 폴더를 기록으로 본다(music의 --batch와 같은 기준).
    music/data/sample(시험용 가짜 CSV)처럼 skip에 있는 이름은 빼고 본다."""
    out = []
    for folder in folders:
        if not os.path.isdir(folder):
            continue
        for p in wm.find_recordings(folder):
            if os.path.basename(p.rstrip("/\\")) in skip:
                continue
            if p not in out:
                out.append(p)
    return out


def _mtime(path):
    if os.path.isfile(path):
        return os.path.getmtime(path)
    return max((os.path.getmtime(os.path.join(d, f)) for d, _, fs in os.walk(path) for f in fs), default=0.0)


def _date_from_name(label):
    m = re.search(r"(\d{4})-(\d{2})-(\d{2})[_ T-](\d{2})-(\d{2})-(\d{2})", label)
    if not m:
        return None
    y, mo, d, h, mi, s = map(int, m.groups())
    return datetime(y, mo, d, h, mi, s)


def analyze(path, cfg=CONFIG):
    """기록 하나를 분석해 저장할 수 있는 dict로. 걸음이 너무 적으면 steps=0 기록으로 남긴다."""
    tz = timezone(timedelta(hours=cfg["utc_offset_hours"]))
    with contextlib.redirect_stdout(io.StringIO()):
        data = wm.load_recording(path)
        present = [k for k in ("acc", "loc", "grav", "ped") if data.get(k) is not None and len(data[k])]
        aligned, basis, origin = wm.align_times([data[k] for k in present])
        frames = dict(zip(present, aligned))
        acc, loc, grav = frames["acc"], frames.get("loc"), frames.get("grav")
        start_hour = wm.start_hour_from(origin, cfg)
        steps, sig, sinfo = wm.detect_steps(acc, grav, cfg)
    if origin is not None:
        start = datetime.fromtimestamp(origin, tz).replace(tzinfo=None)
        when = "기록 시각"
    else:                                                  # 절대 시각이 없으면 이름의 날짜, 없으면 파일 시각
        start = _date_from_name(data["label"]) or datetime.fromtimestamp(_mtime(path))
        when = "파일 이름/수정 시각"
        start_hour = start.hour
    rec = {"version": CACHE_VERSION, "path": os.path.abspath(path), "label": data["label"],
           "mtime": _mtime(path), "start": start.strftime("%Y-%m-%d %H:%M:%S"),
           "date": start.strftime("%Y-%m-%d"), "start_hour": start_hour, "time_source": when,
           "steps": int(len(steps))}
    if len(steps) < 10:                                    # 걸음이 거의 없는 기록(폰을 두고 기록 등)
        rec.update({"day": None, "segments": [], "amps": []})
        return rec
    with contextlib.redirect_stdout(io.StringIO()):
        t_start, t_end = float(sig[0][0]), float(sig[0][-1])
        gps = wm.clean_gps(loc, steps, cfg)
        bounds, stops, turns = wm.segment(steps, gps, t_start, t_end, cfg)
        seg_df, steps, day = wm.build_summaries(steps, gps, bounds, stops, start_hour, cfg)
    amps = []
    for k in range(len(seg_df)):
        a = np.abs(steps.loc[steps["seg"] == k, "amp"].to_numpy(dtype=float))
        if len(a) > AMP_PER_SEG:
            a = a[np.linspace(0, len(a) - 1, AMP_PER_SEG).round().astype(int)]
        amps.append([round(float(x), 4) for x in a])
    segs = seg_df.to_dict("records")
    for s in segs:                                          # NaN/None은 그대로 None으로
        for key, v in list(s.items()):
            if isinstance(v, float) and np.isnan(v):
                s[key] = None
    rec.update({"day": day, "segments": segs, "amps": amps})
    return rec


def load_all(folders, cache_dir, cfg=CONFIG, say=print):
    """모든 기록을 분석(캐시 사용)해 시작 시각 순으로 돌려준다."""
    os.makedirs(cache_dir, exist_ok=True)
    out = []
    for p in find_recordings(folders):
        key = re.sub(r"[^0-9A-Za-z_.-]", "_", os.path.basename(p.rstrip("/\\")))
        cp = os.path.join(cache_dir, key + ".json")
        rec = None
        if os.path.isfile(cp):
            try:
                rec = json.load(open(cp, encoding="utf-8"))
                if rec.get("version") != CACHE_VERSION or abs(rec.get("mtime", 0) - _mtime(p)) > 1 \
                        or rec.get("path") != os.path.abspath(p):
                    rec = None
            except (ValueError, OSError):
                rec = None
        if rec is None:
            try:
                rec = analyze(p, cfg)
            except (Exception, SystemExit) as e:             # 읽을 수 없는 기록은 건너뜀
                say(f"[건너뜀] {os.path.basename(p)}: {e}")
                continue
            json.dump(rec, open(cp, "w", encoding="utf-8"), ensure_ascii=False, indent=1, default=float)
            say(f"[분석] {rec['label']}: {rec['start']} · {rec['steps']}걸음")
        out.append(rec)
    out.sort(key=lambda r: r["start"])
    return out
