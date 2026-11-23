"""걸음 기록 앱(walk_recorder)에서 내보낸 기록을 PC에서 점검한다.

    ..\\.venv\\Scripts\\python.exe walk_recorder\\tools\\check_session.py <기록.zip 또는 폴더>
    ..\\.venv\\Scripts\\python.exe walk_recorder\\tools\\check_session.py --self-test
    ..\\.venv\\Scripts\\python.exe walk_recorder\\tools\\check_session.py --make-fake 가짜.zip

점검하는 것
  1. 형식: 파일 이름·머리줄이 앱이 쓰는 형식(= Sensor Logger 형식)과 같은지
  2. 끝난 상태: Metadata.csv의 status(completed / interrupted)와 stop reason
  3. 백그라운드: 가속도·GPS가 끊긴 곳, 화면이 꺼진 동안에도 기록이 이어졌는지(Events.csv)
  4. 배터리: 시간당 소모(%)
  5. 음악 프로그램 호환: music/walkmusic/data_io.py로 실제로 불러 [점검]/[경고]를 그대로 출력
     (음악 코드는 고치지 않고 가져다 쓰기만 한다. cli.run과 같은 순서로 부른다.)

--self-test 는 화면 꺼짐·3초 끊김·표시가 들어간 가짜 기록을 앱 형식으로 만들어 위 점검을 돌리고,
결과가 예상과 맞는지 확인한다. 폰 없이 PC에서 형식과 점검 스크립트를 시험하는 용도다.
"""
import argparse
import io
import math
import os
import sys
import tempfile
import zipfile
from collections import Counter
from pathlib import Path

import numpy as np
import pandas as pd

# 앱(SensorLoggerFormat.kt, SessionMetadata.kt)과 같은 머리줄. 한쪽을 바꾸면 다른 쪽도 바꾼다.
HEADERS = {
    "TotalAcceleration.csv": "time,seconds_elapsed,z,y,x",
    "Accelerometer.csv": "time,seconds_elapsed,z,y,x",
    "Gyroscope.csv": "time,seconds_elapsed,z,y,x",
    "Orientation.csv": "time,seconds_elapsed,qz,qy,qx,qw,roll,pitch,yaw",
    "Gravity.csv": "time,seconds_elapsed,z,y,x",
    "Location.csv": "time,seconds_elapsed,bearingAccuracy,speedAccuracy,verticalAccuracy,"
                    "horizontalAccuracy,speed,bearing,altitude,longitude,latitude",
    "Pedometer.csv": "time,seconds_elapsed,steps",
    "Events.csv": "time,seconds_elapsed,event,detail",
    "Metadata.csv": "version,device name,recording epoch time,recording time,recording timezone,"
                    "platform,appVersion,sensors,sampleRateMs,platform version,app,status,"
                    "stop epoch time,stop reason",
}
REQUIRED = ["TotalAcceleration.csv", "Events.csv", "Metadata.csv"]
# 가속도 말고 기록하는 움직임 센서(앱 RecorderConfig의 RECORD_* 로 켜고 끔)
EXTRA_MOTION = {"Accelerometer.csv": "중력 제외 가속도", "Gyroscope.csv": "자이로",
                "Orientation.csv": "방향", "Gravity.csv": "중력"}
ACC_GAP_SEC = 1.0       # 음악 쪽 data_report와 같은 기준
LOC_GAP_SEC = 10.0
MIN_HZ = 45.0

ROOT = Path(__file__).resolve().parents[2]          # Walkrawing/


# ----------------------------------------------------------------------------
# 읽기
# ----------------------------------------------------------------------------
class SessionFiles:
    """zip 또는 폴더 안의 CSV를 파일 이름(대소문자 무시)으로 읽는다."""

    def __init__(self, path):
        self.path = Path(path)
        self.label = self.path.stem if self.path.is_file() else self.path.name
        self.blobs = {}
        if self.path.is_file() and zipfile.is_zipfile(self.path):
            with zipfile.ZipFile(self.path) as z:
                for n in z.namelist():
                    if n.lower().endswith(".csv"):
                        self.blobs.setdefault(os.path.basename(n), z.read(n))
        elif self.path.is_dir():
            for f in sorted(self.path.iterdir()):
                if f.is_file() and f.suffix.lower() == ".csv":
                    self.blobs[f.name] = f.read_bytes()
        else:
            raise SystemExit(f"zip 파일이나 폴더가 아닙니다: {path}")
        self.lower = {k.lower(): k for k in self.blobs}

    def has(self, name):
        return name.lower() in self.lower

    def header(self, name):
        data = self.blobs[self.lower[name.lower()]]
        return data.split(b"\n", 1)[0].decode("utf-8-sig").strip()

    def csv(self, name):
        if not self.has(name):
            return None
        return pd.read_csv(io.BytesIO(self.blobs[self.lower[name.lower()]]))


def parse_detail(detail):
    """'level=80 charging=false' -> {'level': '80', 'charging': 'false'}"""
    out = {}
    for tok in str(detail if isinstance(detail, str) else "").split():
        if "=" in tok:
            k, v = tok.split("=", 1)
            out[k] = v
    return out


def overlap(a0, a1, intervals):
    return sum(max(0.0, min(a1, b1) - max(a0, b0)) for b0, b1 in intervals)


def screen_off_intervals(events, t_end):
    """Events.csv의 screen_off/screen_on으로 화면이 꺼져 있던 구간 [(시작, 끝), ...]을 만든다."""
    start = events[events["event"] == "start"]
    screen_on = True
    if len(start):
        screen_on = parse_detail(start.iloc[0]["detail"]).get("screen", "on") != "off"
    out, off_t = [], (0.0 if not screen_on else None)
    for _, r in events.sort_values("seconds_elapsed").iterrows():
        if r["event"] == "screen_off" and off_t is None:
            off_t = float(r["seconds_elapsed"])
        elif r["event"] == "screen_on" and off_t is not None:
            out.append((off_t, float(r["seconds_elapsed"])))
            off_t = None
    if off_t is not None and t_end > off_t:
        out.append((off_t, t_end))
    return out


def stream_gaps(t, limit):
    """간격이 limit초를 넘는 곳 [(시작, 끝), ...]"""
    if len(t) < 2:
        return []
    dt = np.diff(t)
    idx = np.where(dt > limit)[0]
    return [(float(t[i]), float(t[i + 1])) for i in idx]


def rate_in(t, intervals):
    dur = sum(b - a for a, b in intervals)
    if dur <= 0:
        return None
    n = sum(int(((t >= a) & (t < b)).sum()) for a, b in intervals)
    return n / dur


def complement(intervals, t0, t1):
    out, cur = [], t0
    for a, b in sorted(intervals):
        if a > cur:
            out.append((cur, a))
        cur = max(cur, b)
    if t1 > cur:
        out.append((cur, t1))
    return out


# ----------------------------------------------------------------------------
# 점검
# ----------------------------------------------------------------------------
def find_music_dir(explicit=None):
    cands = [Path(explicit)] if explicit else [ROOT / "music", ROOT / "음악기능"]
    for c in cands:
        if (c / "walkmusic" / "data_io.py").is_file():
            return c
    return None


def music_compat(path, music_dir):
    """음악 프로그램(cli.run 50~60줄)과 같은 순서로 불러 data_report 결과를 돌려준다."""
    if str(music_dir) not in sys.path:
        sys.path.insert(0, str(music_dir))
    from walkmusic.data_io import align_times, data_report, load_recording
    data = load_recording(str(path))
    present = [k for k in ("acc", "loc", "grav", "ped") if data.get(k) is not None and len(data[k])]
    aligned, basis, origin = align_times([data[k] for k in present])
    frames = dict(zip(present, aligned))
    info, warns = data_report(frames["acc"], frames.get("loc"), frames.get("grav"), basis)
    rows = {k: len(frames[k]) for k in present}
    return {"files": data["files"], "rows": rows, "basis": basis, "info": info, "warns": warns}


def check(path, music_dir=None, quiet=False):
    """점검하고 결과 사전을 돌려준다. 실패가 있으면 result['fail']이 비어 있지 않다."""
    say = (lambda *a: None) if quiet else print
    s = SessionFiles(path)
    res = {"fail": [], "warn": [], "label": s.label}
    say(f"\n===== {s.label} =====")

    # 1. 형식
    missing = [n for n in REQUIRED if not s.has(n)]
    if missing:
        res["fail"].append(f"필수 파일 없음: {', '.join(missing)}")
    bad = [f"{n}: '{s.header(n)}'" for n in HEADERS if s.has(n) and s.header(n) != HEADERS[n]]
    if bad:
        res["fail"].append("머리줄이 앱 형식과 다름 - " + "; ".join(bad))
    present = [n for n in HEADERS if s.has(n)]
    say(f"[형식] {'통과' if not (missing or bad) else '실패'}: {', '.join(present)}")
    res["files"] = present
    if missing and "TotalAcceleration.csv" in missing:
        return finish(res, say)

    # 2. 상태
    meta = s.csv("Metadata.csv")
    m = meta.iloc[0].to_dict() if meta is not None and len(meta) else {}
    res["status"] = str(m.get("status", "?"))
    res["stop_reason"] = "" if pd.isna(m.get("stop reason")) else str(m.get("stop reason", ""))
    say(f"[상태] {res['status']} (이유: {res['stop_reason'] or '-'}), 기기 {m.get('device name', '?')}, "
        f"API {m.get('platform version', '?')}, 앱 {m.get('appVersion', '?')}, 센서 {m.get('sensors', '?')}")
    if res["status"] == "interrupted":
        res["warn"].append("기록이 정지 버튼 없이 끝났습니다(앱이 죽음). Events.csv 마지막 줄 근처를 보세요.")
    elif res["status"] == "recording":
        res["warn"].append("status가 recording입니다. 기록 중에 꺼낸 파일이거나, 앱을 다시 열지 않았습니다.")

    events = s.csv("Events.csv")
    if events is None:
        events = pd.DataFrame(columns=["time", "seconds_elapsed", "event", "detail"])

    # 3. 가속도와 화면
    acc = s.csv("TotalAcceleration.csv")
    t = np.sort(pd.to_numeric(acc["seconds_elapsed"], errors="coerce").dropna().to_numpy(float))
    if len(t) < 2:
        res["fail"].append("가속도 행이 2개 미만입니다.")
        return finish(res, say)
    dur = t[-1] - t[0]
    hz = 1.0 / np.median(np.diff(t))
    gaps = stream_gaps(t, ACC_GAP_SEC)
    stop_t = events.loc[events["event"] == "stop", "seconds_elapsed"]
    t_end = float(stop_t.iloc[-1]) if len(stop_t) else float(t[-1])
    offs = screen_off_intervals(events, t_end)
    res.update(acc_rows=len(t), acc_sec=dur, acc_hz=hz, acc_gaps=gaps, screen_off=offs)
    max_gap = max((b - a for a, b in gaps), default=float(np.max(np.diff(t))))
    say(f"[가속도] {len(t):,}행, {dur:.1f}초, 중앙 {hz:.1f}Hz, "
        f"{ACC_GAP_SEC:.0f}초 넘는 끊김 {len(gaps)}번(최대 {max_gap:.2f}초)")
    for a, b in gaps[:20]:
        where = "화면 꺼짐 중" if overlap(a, b, offs) > 0 else "화면 켜짐 중"
        say(f"    - {a:.1f}초부터 {b - a:.2f}초 끊김 ({where})")
    if len(gaps) > 20:
        say(f"    ... {len(gaps) - 20}번 더")
    if hz < MIN_HZ:
        res["warn"].append(f"가속도 빈도 {hz:.1f}Hz가 {MIN_HZ:.0f}Hz보다 낮습니다.")
    if gaps:
        res["warn"].append(f"가속도가 {ACC_GAP_SEC:.0f}초 넘게 끊긴 곳이 {len(gaps)}번 있습니다.")

    off_total = sum(b - a for a, b in offs)
    if off_total > 0:
        missing_off = sum(overlap(a, b, offs) for a, b in gaps)
        cover = 1.0 - missing_off / off_total
        r_off = rate_in(t, offs)
        r_on = rate_in(t, complement(offs, float(t[0]), float(t[-1])))
        res["screen_off_cover"] = cover
        say(f"[화면] 꺼진 시간 {off_total:.1f}초({len(offs)}번). 꺼진 동안 가속도 기록 {cover * 100:.1f}%, "
            f"빈도 꺼짐 {r_off or 0:.1f}Hz / 켜짐 {r_on or 0:.1f}Hz")
        if cover < 0.99:
            res["warn"].append(f"화면이 꺼진 동안 가속도가 {100 - cover * 100:.1f}% 비었습니다(백그라운드 제한 의심).")
        if r_on and r_off and r_off < 0.8 * r_on:
            res["warn"].append(f"화면이 꺼지면 빈도가 {r_on:.0f}Hz에서 {r_off:.0f}Hz로 떨어집니다.")
    else:
        say("[화면] 기록 중에 화면이 꺼진 적이 없습니다(백그라운드 시험이 아님).")

    # 다른 움직임 센서(중력 제외 가속도, 자이로, 방향, 중력)
    res["extra"] = {}
    for name, label in EXTRA_MOTION.items():
        df = s.csv(name)
        if df is None:
            continue
        et = np.sort(pd.to_numeric(df["seconds_elapsed"], errors="coerce").dropna().to_numpy(float))
        if len(et) < 2:
            res["warn"].append(f"{name}에 행이 거의 없습니다({len(et)}행).")
            continue
        ehz = 1.0 / np.median(np.diff(et))
        egaps = stream_gaps(et, ACC_GAP_SEC)
        msg = f"[센서] {label}({name}): {len(et):,}행, 중앙 {ehz:.1f}Hz, {ACC_GAP_SEC:.0f}초 넘는 끊김 {len(egaps)}번"
        if off_total > 0:
            ecover = 1.0 - sum(overlap(a, b, offs) for a, b in egaps) / off_total
            msg += f", 화면 꺼진 동안 기록 {ecover * 100:.1f}%"
        if name == "Orientation.csv":
            qn = np.sqrt(sum(pd.to_numeric(df[c], errors="coerce") ** 2 for c in ("qx", "qy", "qz", "qw")))
            bad = int((abs(qn - 1) > 0.01).sum())
            msg += f", 사원수 크기 1이 아닌 행 {bad}개"
            if bad:
                res["warn"].append(f"Orientation.csv에 단위 사원수가 아닌 행이 {bad}개 있습니다.")
        say(msg)
        res["extra"][name] = {"rows": len(et), "hz": ehz, "gaps": len(egaps)}
        if egaps:
            res["warn"].append(f"{label} 기록이 {ACC_GAP_SEC:.0f}초 넘게 끊긴 곳이 {len(egaps)}번 있습니다.")
    sensors = str(m.get("sensors", ""))
    for name in EXTRA_MOTION:
        stem = name[:-4]
        if stem in sensors.split("|") and name not in res["extra"]:
            res["warn"].append(f"Metadata의 센서 목록에는 {stem}이 있는데 {name} 파일이 없습니다.")

    # GPS
    loc = s.csv("Location.csv")
    if loc is None or not len(loc):
        say("[GPS] 없음(위치 권한이나 GPS가 꺼져 있었음)")
        res["warn"].append("GPS 기록이 없습니다.")
        res["loc_rows"] = 0
    else:
        lt = np.sort(pd.to_numeric(loc["seconds_elapsed"], errors="coerce").dropna().to_numpy(float))
        lgaps = stream_gaps(lt, LOC_GAP_SEC)
        accm = pd.to_numeric(loc["horizontalAccuracy"], errors="coerce")
        msg = (f"[GPS] {len(lt):,}점, 간격 중앙 {np.median(np.diff(lt)) if len(lt) > 1 else float('nan'):.1f}초, "
               f"정확도 중앙 {accm.median():.1f}m(25m보다 나쁜 점 {(accm > 25).sum()}개), "
               f"{LOC_GAP_SEC:.0f}초 넘는 끊김 {len(lgaps)}번")
        if off_total > 0:
            lcover = 1.0 - sum(overlap(a, b, offs) for a, b in lgaps) / off_total
            msg += f", 화면 꺼진 동안 기록 {lcover * 100:.0f}%"
            if lcover < 0.95:
                res["warn"].append("화면이 꺼진 동안 GPS가 끊겼습니다.")
        say(msg)
        res["loc_rows"] = len(lt)

    # 만보기
    ped = s.csv("Pedometer.csv")
    if ped is not None and len(ped):
        steps = int(pd.to_numeric(ped["steps"], errors="coerce").max())
        res["phone_steps"] = steps
        say(f"[만보기] 폰이 센 걸음 {steps:,} (분당 {steps / max(dur, 1) * 60:.0f})")
    else:
        say("[만보기] 없음(신체 활동 권한이 없었거나 센서가 없음)")

    # 4. 배터리
    bat = events[events["event"] == "battery"]
    if len(bat) >= 2:
        d = [parse_detail(x) for x in bat["detail"]]
        lv = [int(x.get("level", -1)) for x in d]
        tb = bat["seconds_elapsed"].to_numpy(float)
        charging = any(x.get("charging") == "true" for x in d)
        span_h = (tb[-1] - tb[0]) / 3600
        per_h = (lv[0] - lv[-1]) / span_h if span_h > 0 else float("nan")
        res["battery_per_hour"] = per_h
        say(f"[배터리] {lv[0]}% -> {lv[-1]}% ({span_h * 60:.0f}분), 시간당 {per_h:.1f}%"
            + (" (충전 중인 구간 있음)" if charging else ""))

    # 표시와 이벤트
    marks = events[events["event"] == "mark"]["seconds_elapsed"].to_numpy(float)
    res["marks"] = list(marks)
    if len(marks):
        say(f"[표시] {len(marks)}번: " + ", ".join(f"{x:.1f}초" for x in marks))
        if len(marks) >= 2:
            seg = acc_between(t, marks[0], marks[1])
            say(f"    처음 두 표시 사이 {marks[1] - marks[0]:.1f}초 (100m 보정이면 이 구간의 걸음을 셉니다)"
                + (f", 그 사이 가속도 {seg}행" if seg else ""))
    counts = Counter(events["event"])
    say("[이벤트] " + ", ".join(f"{k} {v}" for k, v in counts.most_common()))
    for name, why in (("device_idle", "Doze(기기 대기 모드)에 들어갔습니다"),
                      ("trim_memory", "메모리가 부족해 시스템이 정리를 요청했습니다"),
                      ("provider_disabled", "기록 중에 위치(GPS)가 꺼졌습니다"),
                      ("clock_offset", "센서 시각 기준이 달라 보정했습니다")):
        if counts.get(name):
            res["warn"].append(f"{why} ({name} {counts[name]}번)")

    # 5. 음악 호환
    mdir = find_music_dir(music_dir)
    if mdir is None:
        res["warn"].append("music 폴더(walkmusic/data_io.py)를 찾지 못해 음악 호환 점검을 건너뜁니다.")
    else:
        try:
            mc = music_compat(s.path, mdir)
            res["music"] = mc
            # walkrawing_app/server.py run_check가 이 줄의 "[음악 호환] music/walkmusic으로 불러옴"을 찾는다. 글자를 바꾸면 그쪽도 고친다.
            say(f"[음악 호환] {mdir.name}/walkmusic으로 불러옴: 파일 {mc['files']}, 행 {mc['rows']}")
            for line in mc["info"]:
                say("  [점검]", line)
            for line in mc["warns"]:
                say("  [경고]", line)
            if not mc["basis"].startswith("epoch"):
                res["fail"].append(f"음악 쪽 시간 기준이 epoch이 아닙니다: {mc['basis']}")
        except BaseException as e:            # SystemExit도 잡는다
            res["fail"].append(f"음악 프로그램이 이 기록을 읽지 못했습니다: {e!r}")
    return finish(res, say)


def acc_between(t, a, b):
    return int(((t >= a) & (t <= b)).sum())


def finish(res, say):
    for w in res["warn"]:
        say("[주의]", w)
    for f in res["fail"]:
        say("[실패]", f)
    verdict = "실패" if res["fail"] else ("통과(주의 있음)" if res["warn"] else "통과")
    # walkrawing_app/server.py run_check가 마지막 "[판정] ..." 줄을 판정으로 쓴다. 형식을 바꾸면 그쪽도 고친다.
    say(f"[판정] {verdict}")
    return res


# ----------------------------------------------------------------------------
# 가짜 기록 (앱과 같은 형식)
# ----------------------------------------------------------------------------
def fmt_seconds(ns):
    """SensorLoggerFormat.seconds와 같은 표기."""
    neg = ns < 0
    whole, frac = divmod(abs(int(ns)), 1_000_000_000)
    s = ("-" if neg else "") + str(whole)
    f = str(frac).rjust(9, "0").rstrip("0")
    return s + ("." + f if f else "")


def make_fake(out_zip, seed=0):
    """5분 기록: 0~30초 화면 켜짐, 30~270초 꺼짐, 150~153초 가속도 끊김, 120~140초 멈춤, 표시 2번."""
    rng = np.random.default_rng(seed)
    epoch0_ns = 1_795_000_000_000 * 1_000_000          # 2026-11-18 근처
    dur, fs = 300.0, 60.0
    t = np.arange(0, dur, 1 / fs) + rng.normal(0, 0.001, int(dur * fs))
    t = np.sort(t[(t >= 0) & ~((t > 150.0) & (t < 153.0))])
    walking = ~((t > 120) & (t < 140))
    f = np.where(t < 120, 1.9, 2.0)                   # 114 -> 120 걸음/분
    phase = 2 * np.pi * np.cumsum(f / fs)
    up = np.array([0.25, 0.85, 0.45]); up /= np.linalg.norm(up)
    vert = np.where(walking, 2.4 * (np.sin(phase) + 0.4 * np.sin(2 * phase)), 0.0)
    xyz = np.outer(9.81 + vert, up) + rng.normal(0, 0.2, (len(t), 3))
    ns = (t * 1e9).astype(np.int64)

    def lines(header, rows):
        return (header + "\n" + "\n".join(rows) + "\n").encode()

    files = {}
    files["TotalAcceleration.csv"] = lines(HEADERS["TotalAcceleration.csv"], [
        f"{epoch0_ns + n},{fmt_seconds(n)},{z:.6g},{y:.6g},{x:.6g}" for n, (x, y, z) in zip(ns, xyz)])
    lin = xyz - 9.81 * up
    files["Accelerometer.csv"] = lines(HEADERS["Accelerometer.csv"], [
        f"{epoch0_ns + n},{fmt_seconds(n)},{z:.6g},{y:.6g},{x:.6g}" for n, (x, y, z) in zip(ns, lin)])
    gyr = rng.normal(0, 0.05, (len(t), 3)) + np.where(walking, 0.3 * np.sin(phase / 2), 0.0)[:, None]
    files["Gyroscope.csv"] = lines(HEADERS["Gyroscope.csv"], [
        f"{epoch0_ns + n},{fmt_seconds(n)},{z:.6g},{y:.6g},{x:.6g}" for n, (x, y, z) in zip(ns, gyr)])
    yaw = np.where(t < 120, 0.3, 1.87)                # 120초 무렵 모퉁이에서 90도 돈다
    qz, qw = np.sin(-yaw / 2), np.cos(-yaw / 2)       # z축 회전만 하는 사원수(안드로이드 방위각은 음의 회전)
    files["Orientation.csv"] = lines(HEADERS["Orientation.csv"], [
        f"{epoch0_ns + n},{fmt_seconds(n)},{a:.6g},0,0,{b:.6g},0,0,{c:.6g}"
        for n, a, b, c in zip(ns, qz, qw, yaw)])

    lat, lon, loc_rows = 36.5400, 128.8000, []
    for sec in range(int(dur)):
        moving = not (120 < sec < 140)
        lat += (0.75 * (1.9 if sec < 120 else 2.0) / 111320.0) if moving else 0.0
        n = int(sec * 1e9 + 0.3e9)
        loc_rows.append(f"{epoch0_ns + n},{fmt_seconds(n)},12.5,0.2,2.1,{rng.uniform(3, 8):.2f},"
                        f"{1.4 if moving else 0.1},0.0,151.6,{lon:.7f},{lat:.7f}")
    files["Location.csv"] = lines(HEADERS["Location.csv"], loc_rows)

    step_times = t[walking][np.where(np.diff(np.floor(phase[walking] / (2 * np.pi))) > 0)[0]]
    ped = [f"{epoch0_ns},0,0"] + [f"{epoch0_ns + int(x * 1e9)},{fmt_seconds(int(x * 1e9))},{i + 1}"
                                   for i, x in enumerate(step_times)]
    files["Pedometer.csv"] = lines(HEADERS["Pedometer.csv"], ped)

    ev = [(0.0, "start", "sdk=36 device=fake fgs=location|health screen=on"),
          (30.0, "screen_off", ""), (60.0, "mark", "1 notification"),
          (153.0, "gap", "acc 3"), (200.0, "mark", "2 notification"), (270.0, "screen_on", ""),
          (299.9, "stop", "reason=user")]
    ev += [(float(m * 60), "battery", f"level={80 - m} charging=false") for m in range(5)]
    ev.sort()
    files["Events.csv"] = lines(HEADERS["Events.csv"], [
        f"{epoch0_ns + int(x * 1e9)},{fmt_seconds(int(x * 1e9))},{e},{d}" for x, e, d in ev])
    files["Metadata.csv"] = lines(HEADERS["Metadata.csv"], [
        f"1,fake,{epoch0_ns // 1_000_000},walk_fake,Asia/Seoul,android,0.1.0,"
        f"TotalAcceleration|Accelerometer|Gyroscope|Orientation|Location|Pedometer,10,36,walk_recorder,completed,"
        f"{epoch0_ns // 1_000_000 + 300_000},user"])

    out_zip = Path(out_zip)
    out_zip.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(out_zip, "w", zipfile.ZIP_DEFLATED) as z:
        for name, data in files.items():
            z.writestr(name, data)
    return out_zip


def self_test(music_dir=None):
    with tempfile.TemporaryDirectory() as d:
        z = make_fake(Path(d) / "walk_selftest.zip")
        r = check(z, music_dir)
    expect = [
        ("형식 실패 없음", not r["fail"]),
        ("가속도 끊김 1번(150~153초)", len(r["acc_gaps"]) == 1 and abs(r["acc_gaps"][0][0] - 150) < 0.1),
        ("화면 꺼짐 구간 30~270초", [(round(a), round(b)) for a, b in r["screen_off"]] == [(30, 270)]),
        ("꺼진 동안 기록 98~99%", 0.98 < r.get("screen_off_cover", 0) < 0.99),
        ("빈도 약 60Hz", abs(r["acc_hz"] - 60) < 1),
        ("표시 2번", len(r["marks"]) == 2),
        ("배터리 4분에 4% = 시간당 60%", abs(r.get("battery_per_hour", 0) - 60) < 0.5),
        ("음악 쪽이 epoch 시간으로 읽음", "music" in r and r["music"]["basis"].startswith("epoch")),
        ("음악 쪽 가속도 행 수 같음", "music" in r and r["music"]["rows"].get("acc") == r["acc_rows"]),
        ("중력 제외 가속도·자이로·방향 모두 약 60Hz, 끊김 1번",
         all(abs(r["extra"].get(n, {}).get("hz", 0) - 60) < 1 and r["extra"][n]["gaps"] == 1
             for n in ("Accelerometer.csv", "Gyroscope.csv", "Orientation.csv"))),
        ("Accelerometer.csv가 있어도 음악 쪽은 TotalAcceleration.csv로 걸음을 찾음",
         "music" in r and r["music"]["files"].get("acc") == "TotalAcceleration.csv"),
    ]
    print("\n===== 자체 시험 =====")
    for name, ok in expect:
        print(("[통과] " if ok else "[실패] ") + name)
    ok = all(v for _, v in expect)
    print("자체 시험 " + ("통과" if ok else "실패"))
    return 0 if ok else 1


def main(argv=None):
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    ap = argparse.ArgumentParser(description="걸음 기록 앱 기록 점검")
    ap.add_argument("path", nargs="?", help="기록 zip 또는 폴더")
    ap.add_argument("--music", help="music 폴더 위치(기본: Walkrawing/music)")
    ap.add_argument("--self-test", action="store_true", help="가짜 기록으로 점검 스크립트와 음악 호환을 시험")
    ap.add_argument("--make-fake", metavar="ZIP", help="앱 형식의 가짜 기록 zip을 만든다")
    a = ap.parse_args(argv)
    if a.self_test:
        return self_test(a.music)
    if a.make_fake:
        print(f"[가짜 기록] {make_fake(a.make_fake)}")
        return 0
    if not a.path:
        ap.error("기록 zip/폴더를 주거나 --self-test 를 쓰세요.")
    return 1 if check(a.path, a.music)["fail"] else 0


if __name__ == "__main__":
    sys.exit(main())
