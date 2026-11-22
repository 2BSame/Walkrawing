"""시험용 가짜 한 달 걸음 기록(Sensor Logger·걸음 기록 앱과 같은 CSV 형식, zip).

실제 기록은 아직 하루(2026-11-17)치뿐이라 주간·월간 작품을 시험하려고 만든다. 모두 가짜라는 것이
파일 이름(demo_walk_...)과 위치(서울시청 근처 임의 좌표)로 드러나게 했다.
하루 생활 패턴: 평일 아침 출근 걸음(신호 대기 멈춤 포함), 가끔 저녁 산책, 화·목 중 몇 번 저녁 달리기,
주말 긴 산책, 쉬는 날 몇 번, 한 달 뒤쪽으로 갈수록 조금 더 많이 걷는다.
"""
import os
import zipfile
from datetime import date, datetime, timedelta, timezone

import numpy as np

HEADERS = {   # walk_recorder/tools/check_session.py, music이 읽는 Sensor Logger 형식과 같은 머리줄
    "TotalAcceleration.csv": "time,seconds_elapsed,z,y,x",
    "Location.csv": "time,seconds_elapsed,bearingAccuracy,speedAccuracy,verticalAccuracy,"
                    "horizontalAccuracy,speed,bearing,altitude,longitude,latitude",
    "Pedometer.csv": "time,seconds_elapsed,steps",
}
FS = 50.0
KST = timezone(timedelta(hours=9))


def make_recording(out_zip, start_local, plan, seed=0):
    """plan = [(초, 분당 걸음, 'walk'|'run'|'stop'), ...] 이어 붙인 기록 하나."""
    rng = np.random.default_rng(seed)
    epoch0 = int(start_local.replace(tzinfo=KST).timestamp() * 1e9)
    dur = sum(p[0] for p in plan)
    t = np.arange(0, dur, 1 / FS)
    t = t + rng.normal(0, 0.001, len(t))
    t = np.sort(t[(t >= 0) & (t < dur)])
    edges = np.cumsum([0] + [p[0] for p in plan])
    seg = np.clip(np.searchsorted(edges, t, side="right") - 1, 0, len(plan) - 1)
    spm = np.array([p[1] for p in plan], float)[seg] * (1 + 0.03 * np.sin(2 * np.pi * t / 47.0))
    kind = np.array([p[2] for p in plan])[seg]
    moving = kind != "stop"
    f = np.where(moving, spm / 60.0, 0.0)
    phase = 2 * np.pi * np.cumsum(f / FS)
    amp = np.where(kind == "run", 4.6, 2.4) * (1 + 0.1 * rng.standard_normal(len(t)).cumsum() / np.sqrt(len(t)))
    up = np.array([0.25, 0.85, 0.45])
    up /= np.linalg.norm(up)
    vert = np.where(moving, amp * (np.sin(phase) + 0.4 * np.sin(2 * phase)), 0.0)
    xyz = np.outer(9.81 + vert, up) + rng.normal(0, 0.2, (len(t), 3))
    ns = (t * 1e9).astype(np.int64)

    def lines(header, rows):
        return (header + "\n" + "\n".join(rows) + "\n").encode()

    files = {"TotalAcceleration.csv": lines(HEADERS["TotalAcceleration.csv"], [
        f"{epoch0 + n},{n / 1e9:.4f},{z:.5g},{y:.5g},{x:.5g}" for n, (x, y, z) in zip(ns, xyz)])}
    lat, lon, head = 37.5665 + rng.uniform(-0.01, 0.01), 126.9780 + rng.uniform(-0.01, 0.01), rng.uniform(0, 360)
    loc = []
    for sec in range(int(dur)):
        k = min(int(np.searchsorted(edges, sec, side="right") - 1), len(plan) - 1)
        mv = plan[k][2] != "stop"
        if rng.random() < 0.01:
            head = (head + rng.choice([-90, 90])) % 360     # 가끔 모퉁이
        v = (1.1 if plan[k][2] == "run" else 0.72) * plan[k][1] / 60.0 if mv else 0.0
        lat += v * np.cos(np.radians(head)) / 111320.0
        lon += v * np.sin(np.radians(head)) / (111320.0 * np.cos(np.radians(lat)))
        n = int(sec * 1e9 + 0.3e9)
        loc.append(f"{epoch0 + n},{n / 1e9:.1f},12.5,0.2,2.1,{rng.uniform(3, 8):.2f},{v:.2f},{head:.1f},40.0,"
                   f"{lon:.7f},{lat:.7f}")
    files["Location.csv"] = lines(HEADERS["Location.csv"], loc)
    st = t[moving][np.where(np.diff(np.floor(phase[moving] / (2 * np.pi))) > 0)[0]]
    files["Pedometer.csv"] = lines(HEADERS["Pedometer.csv"], [f"{epoch0},0,0"] + [
        f"{epoch0 + int(x * 1e9)},{x:.3f},{i + 1}" for i, x in enumerate(st)])
    os.makedirs(os.path.dirname(out_zip), exist_ok=True)
    with zipfile.ZipFile(out_zip, "w", zipfile.ZIP_DEFLATED) as z:
        for name, data in files.items():
            z.writestr(name, data)
    return out_zip


def _walk_plan(rng, minutes, cadence, stops=2, stop_sec=(30, 80)):
    total, plan = minutes * 60.0, []
    cuts = sorted(rng.uniform(0.15, 0.85, stops)) if stops else []
    pos = 0.0
    for c in cuts + [1.0]:
        plan.append((max(c * total - pos, 20.0), cadence + rng.uniform(-4, 4), "walk"))
        pos = c * total
        if c < 1.0:
            plan.append((float(rng.uniform(*stop_sec)), 0.0, "stop"))
    return plan


def make_month(out_dir, year=2026, month=11, seed=2026, say=print):
    """그달의 가짜 기록 zip들을 out_dir에 만든다. 반환: 만든 파일 목록."""
    rng = np.random.default_rng(seed)
    first = date(year, month, 1)
    nxt = date(year + (month == 12), month % 12 + 1, 1)
    rest = set(rng.choice(range(1, (nxt - first).days + 1), 4, replace=False).tolist()) | {10, 11}   # 쉬는 날
    made = []
    for i in range((nxt - first).days):
        d = first + timedelta(days=i)
        if d.day in rest:
            continue
        boost = 1.0 + 0.25 * i / (nxt - first).days            # 달 뒤쪽일수록 조금 더 걷는다
        recs = []
        if d.weekday() < 5:                                     # 평일 아침 출근
            recs.append((datetime(d.year, d.month, d.day, 8, int(rng.integers(0, 40))),
                         _walk_plan(rng, rng.uniform(9, 15) * boost, rng.uniform(108, 122), stops=2)))
            if d.weekday() in (1, 3) and rng.random() < 0.55:   # 화·목 저녁 달리기
                recs.append((datetime(d.year, d.month, d.day, 19, int(rng.integers(0, 50))),
                             [(rng.uniform(6, 10) * 60 * boost, rng.uniform(160, 172), "run")]))
            elif rng.random() < 0.3:                            # 가끔 저녁 산책
                recs.append((datetime(d.year, d.month, d.day, 20, int(rng.integers(0, 50))),
                             _walk_plan(rng, rng.uniform(6, 10), rng.uniform(98, 106), stops=1)))
        else:                                                   # 주말 긴 산책(카페·구경 멈춤)
            recs.append((datetime(d.year, d.month, d.day, 14, int(rng.integers(0, 50))),
                         _walk_plan(rng, rng.uniform(18, 26) * boost, rng.uniform(96, 110), stops=4,
                                    stop_sec=(60, 180))))
        for start, plan in recs:
            p = os.path.join(out_dir, f"demo_walk_{start:%Y-%m-%d_%H-%M-%S}.zip")
            if not os.path.isfile(p):
                make_recording(p, start, plan, seed=int(rng.integers(1 << 30)))
            made.append(p)
    say(f"[데모] 가짜 기록 {len(made)}개 ({year}-{month:02d}, 쉬는 날 {sorted(rest)}) -> {out_dir}")
    return made
