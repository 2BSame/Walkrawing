"""데이터 불러오기·점검·합성: Sensor Logger zip/폴더 읽기, 시간 맞추기, 점검 보고, 가짜 데이터

(walk_music.py를 역할별로 나눈 모듈. 다른 모듈에서 쓰는 이름은 아래 import에 모여 있다.)
"""
import math
import os
import zipfile
import numpy as np
import pandas as pd
from datetime import datetime, timedelta, timezone

from .config import CONFIG, SENSOR_FILES

# ----------------------------------------------------------------------------
# 1. 데이터 불러오기 / 점검 / 합성
# ----------------------------------------------------------------------------
def find_col(df, candidates):
    """후보 이름 중 df에 있는 열을 대소문자 무시로 찾아 반환. 없으면 None."""
    lower = {str(c).strip().lower(): c for c in df.columns}
    for cand in candidates:
        if cand.lower() in lower:
            return lower[cand.lower()]
    return None


class Recording:
    """Sensor Logger 내보내기(zip 또는 폴더)에서 센서 CSV를 이름으로 찾아 읽는다."""

    def __init__(self, path):
        self.path = path
        self.is_zip = os.path.isfile(path) and zipfile.is_zipfile(path)
        if self.is_zip:
            self.zf = zipfile.ZipFile(path)
            names = [n for n in self.zf.namelist() if n.lower().endswith(".csv")]
        elif os.path.isdir(path):
            names = [os.path.join(dp, f) for dp, _, fs in os.walk(path)
                     for f in fs if f.lower().endswith(".csv")]
        else:
            raise SystemExit(f"폴더나 zip 파일이 아닙니다: {path}")
        self.by_stem = {}
        for n in sorted(names, key=len):
            stem = os.path.splitext(os.path.basename(n))[0].lower()
            self.by_stem.setdefault(stem, n)

    def find(self, kind):
        for stem in SENSOR_FILES[kind]:
            if stem.lower() in self.by_stem:
                return self.by_stem[stem.lower()]
        return None

    def read(self, name):
        if self.is_zip:
            with self.zf.open(name) as f:
                return pd.read_csv(f)
        return pd.read_csv(name)

    def files(self):
        return sorted(os.path.basename(n) for n in self.by_stem.values())


def parse_time(df):
    """시간 열 해석. 반환: (epoch 초 배열 또는 None, 기록 시작 기준 초 배열 또는 None, 단위 설명)."""
    t_abs, t_rel, unit = None, None, "?"
    col = find_col(df, ["seconds_elapsed", "elapsed", "time_s"])
    if col is not None:
        t_rel = pd.to_numeric(df[col], errors="coerce").to_numpy(float)
        unit = "seconds_elapsed(초)"
    col = find_col(df, ["time", "timestamp"])
    if col is not None:
        t = pd.to_numeric(df[col], errors="coerce").to_numpy(float)
        m = np.nanmax(np.abs(t)) if np.isfinite(t).any() else 0.0
        if m > 1e17:
            t, u = t / 1e9, "나노초"
        elif m > 1e14:
            t, u = t / 1e6, "마이크로초"
        elif m > 1e11:
            t, u = t / 1e3, "밀리초"
        else:
            u = "초"
        if 1e9 < np.nanmedian(t) < 4e9:          # 2001~2096년 범위면 epoch 시각
            t_abs = t
            unit = f"time={u}(epoch)" + (", seconds_elapsed 있음" if t_rel is not None else "")
        elif t_rel is None:
            t_rel = t - np.nanmin(t)
            unit = f"time={u}(상대 시각)"
    if t_abs is None and t_rel is None:
        raise ValueError(f"시간 열을 찾지 못했습니다. 현재 열: {list(df.columns)}")
    return t_abs, t_rel, unit


def _time_frame(df):
    t_abs, t_rel, unit = parse_time(df)
    n = len(df)
    out = pd.DataFrame({
        "t_abs": t_abs if t_abs is not None else np.full(n, np.nan),
        "t_rel": t_rel if t_rel is not None else np.full(n, np.nan),
    })
    out.attrs["unit"] = unit
    return out


def load_xyz(df, what="가속도"):
    x = find_col(df, ["x", "accelerometerx", "ax", "gravityx"])
    y = find_col(df, ["y", "accelerometery", "ay", "gravityy"])
    z = find_col(df, ["z", "accelerometerz", "az", "gravityz"])
    if None in (x, y, z):
        raise ValueError(f"{what} x,y,z 열을 못 찾음. 현재 열: {list(df.columns)}")
    out = _time_frame(df)
    for name, c in (("x", x), ("y", y), ("z", z)):
        out[name] = pd.to_numeric(df[c], errors="coerce").to_numpy(float)
    out.attrs["n_raw"] = len(out)
    out.attrs["n_nan"] = int(out[["x", "y", "z"]].isna().any(axis=1).sum())
    return out.dropna(subset=["x", "y", "z"]).reset_index(drop=True)


def load_location(df):
    lat = find_col(df, ["latitude", "lat"])
    lon = find_col(df, ["longitude", "lon", "lng"])
    if None in (lat, lon):
        raise ValueError(f"위도/경도 열을 못 찾음. 현재 열: {list(df.columns)}")
    out = _time_frame(df)
    out["lat"] = pd.to_numeric(df[lat], errors="coerce").to_numpy(float)
    out["lon"] = pd.to_numeric(df[lon], errors="coerce").to_numpy(float)
    acc = find_col(df, ["horizontalAccuracy", "accuracy", "horizontal_accuracy"])
    spd = find_col(df, ["speed"])
    out["acc"] = pd.to_numeric(df[acc], errors="coerce").to_numpy(float) if acc else np.nan
    out["gps_speed"] = pd.to_numeric(df[spd], errors="coerce").to_numpy(float) if spd else np.nan
    out.attrs["n_raw"] = len(out)
    return out


def align_times(frames):
    """
    여러 센서의 시간을 같은 기준(초)으로 맞춘다. 결과는 각 frame의 't' 열.
    1순위 epoch 시각(time 열), 2순위 seconds_elapsed(같은 기록이면 기준이 같음).
    반환: (기준 설명, 기준 epoch 초 또는 None)
    """
    frames = [f.copy() for f in frames]
    if all(f["t_abs"].notna().any() for f in frames):
        origin = float(frames[0]["t_abs"].min())      # 첫 번째(가속도) 시작 = 0초
        for f in frames:
            f["t"] = f["t_abs"] - origin
        basis = "epoch 시각(time 열)"
    elif all(f["t_rel"].notna().any() for f in frames):
        origin = None
        for f in frames:
            f["t"] = f["t_rel"]
        basis = "seconds_elapsed"
    else:
        origin = None
        for f in frames:
            src = f["t_abs"] if f["t_abs"].notna().any() else f["t_rel"]
            f["t"] = src - src.min()
        basis = "파일별 시작 기준(센서 간 시간 정렬 불확실!)"
    out = []
    for f in frames:
        attrs = dict(f.attrs)
        g = (f.dropna(subset=["t"]).sort_values("t")
             .drop_duplicates(subset="t").reset_index(drop=True))
        g.attrs.update(attrs)
        out.append(g)
    return out, basis, origin


def start_hour_from(origin, cfg=CONFIG):
    if origin is None:
        return None
    tz = timezone(timedelta(hours=cfg["utc_offset_hours"]))
    return datetime.fromtimestamp(origin, tz).hour


def load_recording(path):
    rec = Recording(path)
    names = {k: rec.find(k) for k in SENSOR_FILES}
    if names["acc"] is None:
        raise SystemExit(f"가속도 CSV를 찾지 못했습니다. 들어 있는 CSV: {rec.files()}")
    acc = load_xyz(rec.read(names["acc"]), "가속도")
    grav = load_xyz(rec.read(names["grav"]), "중력") if names["grav"] else None
    loc = load_location(rec.read(names["loc"])) if names["loc"] else None
    ped = None
    if names["ped"]:
        try:
            raw = rec.read(names["ped"])
            col = find_col(raw, ["steps", "stepcount"])
            if col is not None and len(raw):
                ped = _time_frame(raw)
                ped["steps"] = pd.to_numeric(raw[col], errors="coerce").to_numpy(float)
        except Exception:
            ped = None
    label = os.path.splitext(os.path.basename(os.path.normpath(path)))[0]
    used = {k: os.path.basename(v) for k, v in names.items() if v}
    return {"acc": acc, "grav": grav, "loc": loc, "ped": ped, "label": label, "files": used,
            "all_files": rec.files()}


def load_files(acc_path, loc_path=None, grav_path=None):
    acc = load_xyz(pd.read_csv(acc_path), "가속도")
    loc = load_location(pd.read_csv(loc_path)) if loc_path else None
    grav = load_xyz(pd.read_csv(grav_path), "중력") if grav_path else None
    label = os.path.basename(os.path.dirname(os.path.abspath(acc_path))) or "data"
    used = {"acc": os.path.basename(acc_path)}
    if loc_path:
        used["loc"] = os.path.basename(loc_path)
    if grav_path:
        used["grav"] = os.path.basename(grav_path)
    return {"acc": acc, "grav": grav, "loc": loc, "label": label, "files": used, "all_files": []}


def data_report(acc, loc, grav, basis, cfg=CONFIG):
    """가이드의 'CSV 점검' 항목을 자동으로 확인. 반환: (정보 줄 목록, 경고 줄 목록)."""
    info, warn = [], []
    t = acc["t"].to_numpy()
    dur = t[-1] - t[0]
    dts = np.diff(t)
    fs = 1.0 / np.median(dts) if len(dts) else 0.0
    info.append(f"시간 기준: {basis}  (가속도 시간 단위: {acc.attrs.get('unit')})")
    info.append(f"가속도: {len(acc)}행, {dur:.1f}초, 약 {fs:.1f}Hz "
                f"({'50Hz 이상 OK' if fs >= 45 else '50Hz 미만'})")
    if acc.attrs.get("n_nan"):
        warn.append(f"가속도 빈 값이 있는 행 {acc.attrs['n_nan']}개를 버렸습니다.")
    if fs < 45:
        warn.append(f"가속도 샘플링이 {fs:.1f}Hz로 낮습니다. 앱에서 50Hz 이상으로 맞추세요.")
    big = dts[dts > 1.0]
    if len(big):
        warn.append(f"가속도 기록이 1초 넘게 끊긴 곳 {len(big)}번(최대 {big.max():.1f}초). "
                    "백그라운드 제한(배터리/위치 권한)을 확인하세요.")
    mag = np.linalg.norm(acc[["x", "y", "z"]].to_numpy(), axis=1)
    kind = "중력 포함" if np.median(mag) > 5 else "중력 제외(선형 가속도)"
    info.append(f"가속도 크기 중앙값 {np.median(mag):.2f} -> {kind}")
    if grav is not None:
        info.append(f"중력: {len(grav)}행 (수직 방향 계산에 사용)")
    if loc is None or not len(loc):
        warn.append("위치(GPS) 데이터가 없습니다. 지도, 거리, 모퉁이 경계 없이 진행합니다.")
    else:
        lt = loc["t"].to_numpy()
        ldt = np.diff(lt)
        info.append(f"위치: {len(loc)}행, {lt[-1] - lt[0]:.1f}초, 간격 중앙값 "
                    f"{np.median(ldt) if len(ldt) else float('nan'):.1f}초")
        if loc["acc"].notna().any():
            bad = int((loc["acc"] > cfg["max_gps_accuracy_m"]).sum())
            info.append(f"GPS 정확도 중앙값 {loc['acc'].median():.1f}m, "
                        f"{cfg['max_gps_accuracy_m']:.0f}m보다 나쁜 점 {bad}개(버림)")
        if len(ldt) and ldt.max() > 10:
            warn.append(f"위치 기록이 10초 넘게 끊긴 곳 {(ldt > 10).sum()}번(최대 {ldt.max():.0f}초).")
        if loc["gps_speed"].notna().any():
            info.append("위치 파일에 speed 열 있음 -> GPS 속도 사용")
        overlap = min(t[-1], lt[-1]) - max(t[0], lt[0])
        if overlap < 0.5 * dur:
            warn.append(f"가속도와 위치의 시간 구간이 거의 겹치지 않습니다(겹침 {overlap:.0f}초). "
                        "시간 기준/단위를 확인하세요.")
        lat0, lon0 = loc["lat"].median(), loc["lon"].median()
        info.append(f"위치 중앙: {lat0:.5f}, {lon0:.5f} (지도에서 실제 경로와 맞는지 확인)")
    return info, warn


def make_synthetic(seed=0):
    """
    폰 없이 테스트하기 위한 가짜 걷기 데이터 (약 5분).
    걷기 / 신호 대기 / 모퉁이 / 짧은 멈춤 / 완만한 커브 / 느린 걸음이 섞여 있다.
    반환: (중력 포함 가속도, 중력 제외 가속도, 위치) - 모두 Sensor Logger와 같은 형식의 열 구성
    """
    rng = np.random.default_rng(seed)
    fs = 50.0
    # dur 초, spm 분당 걸음, turn 초당 방향 변화(도), amp 수직 가속도(m/s^2), jump 시작 시 꺾는 각도
    phases = [
        dict(dur=70, spm=105, turn=0.0, amp=2.2, jump=0),     # 평범한 걷기
        dict(dur=22, spm=0, turn=0.0, amp=0.0, jump=0),       # 신호 대기 (중간에 폰 만지기)
        dict(dur=80, spm=128, turn=0.0, amp=3.2, jump=90),    # 모퉁이 돌고 빠르게
        dict(dur=8, spm=0, turn=0.0, amp=0.0, jump=0),        # 짧은 멈춤
        dict(dur=60, spm=116, turn=1.3, amp=2.7, jump=0),     # 완만한 커브
        dict(dur=65, spm=92, turn=0.0, amp=1.5, jump=-90),    # 모퉁이 돌고 천천히
    ]
    # 폰이 기울어져 있다고 가정: 폰 좌표계에서 본 수직/좌우/전후 방향
    up = np.array([0.25, 0.85, 0.45]); up /= np.linalg.norm(up)
    side = np.cross(up, [0, 0, 1.0]); side /= np.linalg.norm(side)
    fwd = np.cross(side, up)

    t_list, lin_list = [], []
    gps_rows = []
    t0, phase = 0.0, 0.0
    heading = 45.0
    lat, lon = 36.5400, 128.8000
    drift = np.zeros(2)
    for ph in phases:
        n = int(ph["dur"] * fs)
        tt = t0 + np.arange(n) / fs + rng.normal(0, 0.002, n)       # 안드로이드식 시각 흔들림
        f = ph["spm"] / 60.0
        ph_arr = phase + 2 * np.pi * f * np.arange(1, n + 1) / fs
        phase = ph_arr[-1] if n else phase
        a = ph["amp"]
        vert = a * (np.sin(ph_arr) + 0.4 * np.sin(2 * ph_arr)) if f > 0 else np.zeros(n)
        lateral = 0.3 * a * np.sin(ph_arr / 2) if f > 0 else np.zeros(n)
        forward = 0.4 * a * np.sin(ph_arr + 1.0) if f > 0 else np.zeros(n)
        if f == 0 and ph["dur"] > 15:                               # 멈춤 중 폰 만지기 1초
            k0 = int(n * 0.5)
            vert[k0:k0 + int(fs)] += rng.normal(0, 1.5, int(fs))
        lin = (np.outer(vert, up) + np.outer(lateral, side) + np.outer(forward, fwd)
               + rng.normal(0, 0.25, (n, 3)))
        t_list.append(tt)
        lin_list.append(lin)

        heading += ph["jump"]
        stride = 0.7 + 0.1 * (ph["spm"] - 105) / 30.0
        speed = stride * f
        for sec in range(int(ph["dur"])):
            heading += ph["turn"]
            lat += speed * math.cos(math.radians(heading)) / 111320.0
            lon += speed * math.sin(math.radians(heading)) / (111320.0 * math.cos(math.radians(lat)))
            drift = 0.9 * drift + rng.normal(0, 0.6, 2)              # GPS의 느린 흔들림
            noise = drift + rng.normal(0, 0.5, 2)
            accm = float(rng.uniform(4, 9))
            if rng.random() < 0.02:                                  # 가끔 크게 튀는 점
                noise = noise + rng.normal(0, 40, 2)
                accm = 45.0
            gps_rows.append((t0 + sec, lat + noise[0] / 111320.0,
                             lon + noise[1] / (111320.0 * math.cos(math.radians(lat))),
                             accm, max(0.0, speed + rng.normal(0, 0.1)), heading % 360))
        t0 += ph["dur"]

    t = np.concatenate(t_list)
    lin = np.concatenate(lin_list)
    tot = lin + 9.81 * up
    epoch0 = datetime(2026, 11, 17, 18, 0, 0, tzinfo=timezone(timedelta(hours=9))).timestamp()

    def acc_df(xyz):
        return pd.DataFrame({"time": ((epoch0 + t) * 1e9).astype(np.int64), "seconds_elapsed": t,
                             "z": xyz[:, 2], "y": xyz[:, 1], "x": xyz[:, 0]})

    g = np.array(gps_rows)
    loc = pd.DataFrame({
        "time": ((epoch0 + g[:, 0]) * 1e9).astype(np.int64), "seconds_elapsed": g[:, 0],
        "bearingAccuracy": 10.0, "speedAccuracy": 0.3, "verticalAccuracy": 5.0,
        "horizontalAccuracy": g[:, 3], "speed": g[:, 4], "bearing": g[:, 5],
        "altitude": 120.0, "longitude": g[:, 2], "latitude": g[:, 1],
    })
    return acc_df(tot), acc_df(lin), loc


def write_sample(out_dir):
    """Sensor Logger 형식의 CSV(중력 제외 Accelerometer.csv + Location.csv)를 저장."""
    os.makedirs(out_dir, exist_ok=True)
    _, lin, loc = make_synthetic()
    lin.to_csv(os.path.join(out_dir, "Accelerometer.csv"), index=False)
    loc.to_csv(os.path.join(out_dir, "Location.csv"), index=False)
    print(f"[샘플] {out_dir}/Accelerometer.csv ({len(lin)}행), Location.csv ({len(loc)}행) 저장")
