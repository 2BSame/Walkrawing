#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
walk_music.py  -  걸음 데이터(가속도계 + GPS)로 곡(MIDI)과 경로 지도(HTML)를 만드는 통합 스크립트

[사용법]
  pip install -r requirements.txt

  1) 합성 데이터로 전체 흐름 확인 (폰 데이터 없이)
       python walk_music.py --synthetic
  2) Sensor Logger 내보내기(zip 파일 또는 압축 푼 폴더)를 그대로 사용  <- 권장
       python walk_music.py --dir data/2026-11-17_10-30-00.zip
       python walk_music.py --dir data/2026-11-17_10-30-00
  3) CSV 파일을 직접 지정
       python walk_music.py --acc Accelerometer.csv --loc Location.csv
  4) 데이터 점검만 (곡/지도 생성 없이 CSV 상태만 확인)
       python walk_music.py --dir data/기록 --check
  5) 100m 보정 걸음 (실제로 센 걸음 수와 비교)
       python walk_music.py --dir data/기록 --true-steps 140 --true-dist 100
  6) data 폴더 안의 모든 기록을 한 번에 처리하고 곡끼리 비교
       python walk_music.py --batch data
  7) Sensor Logger 형식의 가짜 CSV 만들기 (불러오기 경로 시험용)
       python walk_music.py --make-sample data/sample
  8) 장르 고르기 (기본 lofi) / 전부 만들어 비교
       python walk_music.py --dir data/기록.zip --genre jazz
       python walk_music.py --dir data/기록.zip --genre all

  옵션: --out 결과폴더   --seed 정수(곡 선택 고정)   --genre lofi|jazz|pop|all
        --audio mp3|wav|none   --render 파일.mid (MIDI를 소리 파일로 변환만)

[결과물 (기본: output/<기록 이름>/)]
  song.mid        MIDI 곡 (Windows 미디어 플레이어, GarageBand, LMMS, VLC+사운드폰트 등)
  route.html      경로 지도 (구간별 색상, 멈춤/모퉁이 표시)
  summary.json    데이터 점검 결과, 하루 요약값, 선택된 진행, 구간표
  steps.png       걸음 감지/케이던스/속도 확인 그래프

[코드 구성]
  0. 설정(CONFIG)            1. 데이터 불러오기/점검/합성   2. 걸음 감지
  3. GPS 정리와 구간 분할     4. 요약값과 성격 점수          5. 코드 진행 프리셋
  6. 작곡                     7. 지도와 그래프               8. 실행(파이프라인/메인)
"""

import argparse
import json
import math
import os
import re
import sys
import zipfile
import zlib
from datetime import datetime, timedelta, timezone

import numpy as np
import pandas as pd
from scipy.signal import butter, filtfilt, find_peaks

# ----------------------------------------------------------------------------
# 0. 설정 (여기 숫자만 바꿔가며 튜닝)
# ----------------------------------------------------------------------------
CONFIG = {
    # --- 걸음 감지 ---
    "gravity_lowpass_hz": 0.3,    # 중력 포함 데이터에서 중력 방향을 추정할 때 쓰는 저역 필터
    "highpass_hz": 0.5,           # 이보다 느린 흔들림(자세 변화, 드리프트) 제거
    "lowpass_hz": 4.0,            # 이보다 빠른 진동은 잡음으로 보고 제거
    "min_step_gap_sec": 0.3,      # 걸음 사이 최소 간격(초)
    "prominence_ratio": 0.5,      # 피크 돌출도 = 이 값 x 신호 표준편차
    "min_prominence": 0.3,        # 돌출도 하한(m/s^2). 멈춰 있을 때 잡음을 걸음으로 세지 않게
    "isolated_step_sec": 2.0,     # 앞뒤 이 시간 안에 다른 걸음이 없으면 잡음(폰 만지기 등)으로 제거
    "cadence_range": (60, 180),   # 이 범위 밖의 걸음 간격은 케이던스 계산에서 제외 (분당 걸음 수)
    "pca_window_sec": 10.0,       # 중력 정보가 없을 때 주 흔들림 축을 찾는 창 길이
    "default_stride_m": 0.7,      # GPS로 보폭을 못 구할 때 기본값(m)

    # --- GPS 정리 ---
    "max_gps_accuracy_m": 25.0,   # 정확도가 이보다 나쁜 점은 버림(정확도 열이 있을 때만)
    "gps_smooth_points": 5,       # 위치 이동평균 점 수(튀는 점 완화)
    "moving_step_sec": 1.5,       # GPS 시각 앞뒤 이 시간 안에 걸음이 있으면 '이동 중'으로 봄

    # --- 구간 분할 ---
    "stop_gap_sec": 5.0,          # 걸음이 이 시간 이상 끊기면 '멈춤' (GPS보다 가속도가 정확)
    "turn_angle_deg": 60.0,       # 앞뒤 turn_window_m 의 진행 방향이 이 각도 이상 꺾이면 경계 후보
    "turn_window_m": 15.0,        # 방향 비교에 쓰는 거리(m). GPS 잡음 때문에 점 단위로 비교하지 않음
    "max_segment_sec": 90.0,      # 이보다 긴 걷기 구간은 같은 길이로 나눔
    "min_segment_sec": 15.0,      # 이보다 짧은 구간은 이웃 구간과 합침

    # --- 하루 요약 정규화 (summary.json의 *_raw 값을 보고 다시 잡기) ---
    "variability_norm": 0.25,     # 구간 에너지 표준편차가 이 값이면 변동성 1.0
    "curviness_step_m": 20.0,     # 굴곡도 계산 시 경로를 이 거리마다 다시 찍음
    "curviness_deadzone_deg": 5.0,  # 이보다 작은 방향 변화는 GPS 잡음으로 보고 무시
    "curviness_norm": 2.0,        # 1m당 방향 변화(도)가 이 값이면 굴곡도 1.0
    "utc_offset_hours": 9,        # 시작 시각 계산 기준(한국 시간)

    # --- 곡 ---
    "bpm_range": (70, 130),       # 케이던스 -> BPM 제한
    "target_song_sec": 120.0,     # 곡 길이 목표(초). 하루 데이터를 이 길이로 압축
    "bars_per_segment": (2, 8),   # 구간 하나의 마디 수 범위 (목표 길이를 못 채우면 상한 자동 확장)
    "melody_contour": 0.35,       # 걸음 세기 변화가 멜로디 높낮이에 주는 영향(0이면 보폭만 사용)
    "style_variability_high": 0.55,  # 변동성이 이 이상이면 'highlight'(하이라이트 구조)
    "style_variability_low": 0.25,   # 이 미만이면 'vamp'(원코드 밀기), 중간은 'drone'
}

# 성격 라벨 이름(진행 프리셋의 tags와 같은 키를 써야 함)
MOODS = ["bright", "calm", "sad", "dreamy", "tense"]

# Sensor Logger 내보내기 안의 파일 이름(확장자 제외). 앞에 있는 것을 우선 사용
SENSOR_FILES = {
    "acc": ["TotalAcceleration", "Accelerometer", "AccelerometerUncalibrated"],
    "grav": ["Gravity"],
    "loc": ["Location", "LocationGps"],
    "ped": ["Pedometer"],          # 폰이 센 걸음 수(있으면 감지 결과와 비교만 함)
}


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


# ----------------------------------------------------------------------------
# 2. 걸음 감지
# ----------------------------------------------------------------------------
def butter_filter(sig, fs, low=None, high=None, order=3):
    """low만: 고역 통과, high만: 저역 통과, 둘 다: 대역 통과 (위상 지연 없는 filtfilt)."""
    nyq = fs / 2.0
    if high is not None:
        high = min(high, nyq * 0.9)
    if low and high:
        b, a = butter(order, [low / nyq, high / nyq], btype="band")
    elif high:
        b, a = butter(order, high / nyq, btype="low")
    elif low:
        b, a = butter(order, low / nyq, btype="high")
    else:
        return sig
    return filtfilt(b, a, sig, axis=0)


def pca_projection(xyz, fs, win_sec):
    """중력 정보가 없을 때: 창마다 가장 크게 흔들리는 축(주성분)에 투영. 걷기에서는 대개 수직축."""
    n = len(xyz)
    w = max(int(win_sec * fs), 20)
    out = np.zeros(n)
    prev = None
    for s in range(0, n, w):
        seg = xyz[s:s + w]
        segc = seg - seg.mean(axis=0)
        if len(seg) >= 5:
            _, _, vt = np.linalg.svd(segc, full_matrices=False)
            ax = vt[0]
        else:
            ax = prev if prev is not None else np.array([0, 0, 1.0])
        if prev is not None and np.dot(ax, prev) < 0:   # 창마다 부호가 뒤집히지 않게
            ax = -ax
        out[s:s + w] = segc @ ax
        prev = ax
    return out


def vertical_signal(t, xyz, fs, grav=None, cfg=CONFIG):
    """
    3축 가속도 -> 걸음이 잘 보이는 1차원 신호.
    - 중력 포함 데이터(크기 ~9.8): 저역 필터로 중력 방향을 구해 수직 성분만 사용
    - 중력 제외 + Gravity.csv: 중력 벡터 방향으로 투영
    - 중력 제외만(Sensor Logger 기본 Accelerometer): 주성분 축으로 투영
    """
    mag = np.linalg.norm(xyz, axis=1)
    if np.median(mag) > 5.0:
        g = butter_filter(xyz, fs, high=cfg["gravity_lowpass_hz"])
        gu = g / np.maximum(np.linalg.norm(g, axis=1, keepdims=True), 1e-9)
        return np.sum((xyz - g) * gu, axis=1), "total", "중력 포함 가속도 -> 수직 성분"
    if grav is not None and len(grav) > 10:
        gt = grav["t"].to_numpy()
        g = np.column_stack([np.interp(t, gt, grav[c].to_numpy()) for c in ("x", "y", "z")])
        gu = g / np.maximum(np.linalg.norm(g, axis=1, keepdims=True), 1e-9)
        return np.sum(xyz * gu, axis=1), "linear+gravity", "선형 가속도 + Gravity.csv -> 수직 성분"
    return (pca_projection(xyz, fs, cfg["pca_window_sec"]), "linear-pca",
            "선형 가속도(중력 정보 없음) -> 주 흔들림 축")


def detect_steps(acc, grav=None, cfg=CONFIG):
    """
    가속도 -> 걸음 목록.
    반환: steps DataFrame (t, amp, interval, cadence), 그래프용 (t, smooth) 신호, 정보 dict
    """
    t = acc["t"].to_numpy(float)
    xyz = acc[["x", "y", "z"]].to_numpy(float)
    if len(t) < 200:
        raise SystemExit(f"가속도 행이 {len(t)}개뿐이라 걸음을 찾을 수 없습니다.")
    fs_raw = 1.0 / np.median(np.diff(t))
    fs = float(np.clip(round(fs_raw), 20, 200))
    # 안드로이드 센서는 간격이 들쭉날쭉하므로 균일한 시간 격자로 다시 찍음
    tu = np.arange(t[0], t[-1], 1.0 / fs)
    xyzu = np.column_stack([np.interp(tu, t, xyz[:, i]) for i in range(3)])

    v, mode, mode_desc = vertical_signal(tu, xyzu, fs, grav, cfg)
    smooth = butter_filter(v, fs, low=cfg["highpass_hz"], high=cfg["lowpass_hz"])

    prom = max(cfg["prominence_ratio"] * float(np.std(smooth)), cfg["min_prominence"])
    peaks, _ = find_peaks(smooth, distance=max(1, int(fs * cfg["min_step_gap_sec"])),
                          prominence=prom)
    # 피크 위치를 샘플 사이까지 보간(포물선) -> 케이던스가 샘플 간격 단위로 끊기지 않게
    pk = peaks[(peaks > 0) & (peaks < len(smooth) - 1)]
    y0, y1, y2 = smooth[pk - 1], smooth[pk], smooth[pk + 1]
    den = y0 - 2 * y1 + y2
    off = np.where(np.abs(den) > 1e-12, 0.5 * (y0 - y2) / np.where(den == 0, 1, den), 0.0)
    off = np.clip(off, -0.5, 0.5)
    step_t = tu[pk] + off / fs
    amp = y1 - 0.25 * (y0 - y2) * off

    removed = 0
    if len(step_t) >= 3:      # 외딴 피크(멈춤 중 폰 만지기 등) 제거
        gp = np.diff(step_t, prepend=-np.inf)
        gn = np.diff(step_t, append=np.inf)
        keep = np.minimum(gp, gn) <= cfg["isolated_step_sec"]
        removed = int((~keep).sum())
        step_t, amp = step_t[keep], amp[keep]

    interval = np.diff(step_t, prepend=np.nan)
    with np.errstate(divide="ignore", invalid="ignore"):
        cadence = 60.0 / interval
    lo, hi = cfg["cadence_range"]
    # 간격이 범위를 벗어난 걸음은 '멈춤 뒤 첫 걸음' 등이라 케이던스만 비움
    cadence = np.where((cadence >= lo) & (cadence <= hi), cadence, np.nan)

    steps = pd.DataFrame({"t": step_t, "amp": amp, "interval": interval, "cadence": cadence})
    info = {"fs_raw": round(float(fs_raw), 2), "fs": fs, "mode": mode, "mode_desc": mode_desc,
            "prominence": round(prom, 3), "isolated_removed": removed}
    return steps, (tu, smooth), info


# ----------------------------------------------------------------------------
# 3. GPS 정리와 구간 분할
# ----------------------------------------------------------------------------
def haversine(lat1, lon1, lat2, lon2):
    R = 6371000.0
    p1, p2 = np.radians(lat1), np.radians(lat2)
    dphi = p2 - p1
    dl = np.radians(np.asarray(lon2) - np.asarray(lon1))
    a = np.sin(dphi / 2) ** 2 + np.cos(p1) * np.cos(p2) * np.sin(dl / 2) ** 2
    return 2 * R * np.arcsin(np.sqrt(np.clip(a, 0, 1)))


def bearing(lat1, lon1, lat2, lon2):
    p1, p2 = np.radians(lat1), np.radians(lat2)
    dl = np.radians(np.asarray(lon2) - np.asarray(lon1))
    y = np.sin(dl) * np.cos(p2)
    x = np.cos(p1) * np.sin(p2) - np.sin(p1) * np.cos(p2) * np.cos(dl)
    return (np.degrees(np.arctan2(y, x)) + 360) % 360


def angle_diff(a, b):
    """두 방위각의 최소 차이(0~180)."""
    return np.abs((np.asarray(a) - np.asarray(b) + 180) % 360 - 180)


def near_step(times, step_t, within):
    """각 시각 앞뒤 within초 안에 걸음이 있는지."""
    times = np.asarray(times, float)
    if len(step_t) == 0:
        return np.zeros(len(times), bool)
    idx = np.searchsorted(step_t, times)
    left = np.abs(times - step_t[np.clip(idx - 1, 0, len(step_t) - 1)])
    right = np.abs(step_t[np.clip(idx, 0, len(step_t) - 1)] - times)
    return np.minimum(left, right) <= within


def clean_gps(loc, steps, cfg=CONFIG):
    """
    정확도 나쁜 점 제거 + 튀는 점 완화 + 이동 거리/속도 계산.
    걸음이 없는 동안(멈춤)의 GPS 흔들림은 거리에 더하지 않는다.
    """
    if loc is None or len(loc) < 2:
        return None
    df = loc.copy()
    if df["acc"].notna().any():
        df = df[df["acc"].isna() | (df["acc"] <= cfg["max_gps_accuracy_m"])]
    df = df.dropna(subset=["lat", "lon"])
    df = df[(df["lat"].abs() > 1e-6) | (df["lon"].abs() > 1e-6)]
    df = df.drop_duplicates(subset="t").sort_values("t").reset_index(drop=True)
    if len(df) < 2:
        return None
    k = cfg["gps_smooth_points"]
    for c in ("lat", "lon"):
        df[c] = (df[c].rolling(3, center=True, min_periods=1).median()
                 .rolling(k, center=True, min_periods=1).mean())

    t = df["t"].to_numpy()
    moving = near_step(t, steps["t"].to_numpy(), cfg["moving_step_sec"])
    d = haversine(df["lat"].to_numpy()[:-1], df["lon"].to_numpy()[:-1],
                  df["lat"].to_numpy()[1:], df["lon"].to_numpy()[1:])
    d = d * (moving[:-1] & moving[1:])
    df["moving"] = moving
    df["dist"] = np.append(0.0, d)              # 점 i의 값 = (i-1 -> i) 이동 거리
    df["cum"] = np.cumsum(df["dist"].to_numpy())

    gs = df["gps_speed"].to_numpy(float).copy()
    gs[gs < 0] = np.nan
    if np.isfinite(gs).mean() > 0.5:            # 폰이 준 GPS 속도(도플러)가 더 정확
        speed = pd.Series(gs).interpolate(limit_direction="both").rolling(
            3, center=True, min_periods=1).median().to_numpy()
        df["speed_src"] = "gps"
    else:                                       # 없으면 앞뒤 2점 거리로 계산
        cum = df["cum"].to_numpy()
        i = np.arange(len(df))
        i0, i1 = np.clip(i - 2, 0, len(df) - 1), np.clip(i + 2, 0, len(df) - 1)
        speed = (cum[i1] - cum[i0]) / np.maximum(t[i1] - t[i0], 1e-6)
        df["speed_src"] = "position"
    df["speed"] = np.where(moving, speed, 0.0)
    return df


def detect_turns(gps, cfg=CONFIG):
    """앞쪽 turn_window_m 과 뒤쪽 turn_window_m 의 진행 방향을 비교해 모퉁이를 찾는다."""
    if gps is None or len(gps) < 5:
        return []
    cum = gps["cum"].to_numpy()
    lat, lon, t = gps["lat"].to_numpy(), gps["lon"].to_numpy(), gps["t"].to_numpy()
    mv = gps["moving"].to_numpy()
    L = cfg["turn_window_m"]
    n = len(gps)
    ang = np.zeros(n)
    for i in range(n):
        if not mv[i]:
            continue
        j = np.searchsorted(cum, cum[i] - L, side="right") - 1
        k = np.searchsorted(cum, cum[i] + L, side="left")
        if j < 0 or k >= n:
            continue
        h1 = bearing(lat[j], lon[j], lat[i], lon[i])
        h2 = bearing(lat[i], lon[i], lat[k], lon[k])
        ang[i] = float(angle_diff(h1, h2))
    turns, group = [], []

    def flush():
        if group:
            best = max(group, key=lambda q: ang[q])
            turns.append({"t": float(t[best]), "lat": float(lat[best]), "lon": float(lon[best]),
                          "angle": round(float(ang[best]), 1)})
    for i in np.where(ang > cfg["turn_angle_deg"])[0]:
        if group and cum[i] - cum[group[-1]] > L:
            flush()
            group = []
        group.append(i)
    flush()
    return turns


def find_stops(steps, t_start, t_end, cfg=CONFIG):
    """걸음이 stop_gap_sec 이상 끊긴 구간 = 멈춤. 반환: [(시작, 끝), ...]"""
    edges = np.concatenate([[t_start], steps["t"].to_numpy(), [t_end]])
    return [(float(a), float(b)) for a, b in zip(edges[:-1], edges[1:])
            if b - a >= cfg["stop_gap_sec"]]


def overlap(a, b, spans):
    return sum(max(0.0, min(b, y) - max(a, x)) for x, y in spans)


def merge_short(bounds, min_len):
    """가장 짧은 구간부터 더 짧은 이웃과 합친다."""
    b = list(bounds)
    while len(b) > 2:
        lens = np.diff(b)
        i = int(np.argmin(lens))
        if lens[i] >= min_len:
            break
        if i == 0:
            del b[1]
        elif i == len(lens) - 1:
            del b[-2]
        elif lens[i - 1] <= lens[i + 1]:
            del b[i]
        else:
            del b[i + 1]
    return b


def split_long(bounds, max_len, stops):
    """너무 긴 걷기 구간은 같은 길이로 나눔(멈춤 구간은 나누지 않음)."""
    out = [bounds[0]]
    for a, c in zip(bounds[:-1], bounds[1:]):
        if overlap(a, c, stops) < 0.8 * (c - a):
            n = int(np.ceil((c - a) / max_len))
            out += [a + (c - a) * j / n for j in range(1, n)]
        out.append(c)
    return out


def segment(steps, gps, t_start, t_end, cfg=CONFIG):
    """
    경계 시각 리스트 반환 (처음과 끝 포함).
    기준: ① 멈춤(걸음 끊김)  ② 모퉁이(GPS 방향 급변)  ③ 너무 긴 구간은 같은 길이로 나눔
    짧은 구간은 이웃과 합침. 긴 멈춤은 그 자체로 한 구간(곡에서 쉬어 가는 부분)이 된다.
    """
    stops = find_stops(steps, t_start, t_end, cfg)
    turns = detect_turns(gps, cfg)
    cands = []
    for a, b in stops:
        if b - a >= cfg["min_segment_sec"]:
            cands += [a, b]
        else:
            cands.append((a + b) / 2)
    cands += [tr["t"] for tr in turns]
    cands = sorted({c for c in cands if t_start + 1e-6 < c < t_end - 1e-6})
    bounds = merge_short([t_start] + cands + [t_end], cfg["min_segment_sec"])
    bounds = split_long(bounds, cfg["max_segment_sec"], stops)
    return bounds, stops, turns


# ----------------------------------------------------------------------------
# 4. 요약값과 성격 점수
# ----------------------------------------------------------------------------
def clip01(x):
    return float(np.clip(x, 0.0, 1.0))


def curviness_of(gps, cfg=CONFIG):
    """경로를 일정 거리마다 다시 찍어 방향 변화 누적(도)/이동 거리(m)를 계산."""
    if gps is None:
        return 0.0
    cum = gps["cum"].to_numpy()
    step = cfg["curviness_step_m"]
    if cum[-1] < 3 * step:
        return 0.0
    cu, idx = np.unique(cum, return_index=True)
    marks = np.arange(0.0, cu[-1], step)
    la = np.interp(marks, cu, gps["lat"].to_numpy()[idx])
    lo = np.interp(marks, cu, gps["lon"].to_numpy()[idx])
    brg = bearing(la[:-1], lo[:-1], la[1:], lo[1:])
    turns = np.maximum(angle_diff(brg[:-1], brg[1:]) - cfg["curviness_deadzone_deg"], 0.0)
    return float(turns.sum() / cum[-1])


def robust_cadence(s):
    """
    케이던스 = 60 / (정상 범위 걸음 간격의 중앙값).
    폰을 한쪽 주머니에 넣으면 왼발/오른발 피크 세기가 달라 간격이 들쭉날쭉한데,
    평균은 이런 튀는 값에 끌려가므로 중앙값을 쓴다.
    """
    if not len(s) or not s["cadence"].notna().any():
        return np.nan
    iv = s.loc[s["cadence"].notna(), "interval"].to_numpy()
    return float(60.0 / np.median(iv))


def build_summaries(steps, gps, bounds, stops, start_hour=None, cfg=CONFIG):
    """구간 표와 하루 요약값/성격 점수를 계산."""
    steps = steps.copy()
    steps["seg"] = np.searchsorted(bounds[1:-1], steps["t"].to_numpy(), side="right")

    amp_ref = float(np.nanpercentile(np.abs(steps["amp"]), 90)) if len(steps) else 1.0
    amp_ref = amp_ref or 1.0
    rows = []
    stride_per_seg = {}
    for k in range(len(bounds) - 1):
        a, b = bounds[k], bounds[k + 1]
        s = steps[steps["seg"] == k]
        dur = b - a
        n = len(s)
        cad = robust_cadence(s)
        amp = float(np.nanmean(np.abs(s["amp"]))) if n else 0.0
        stop_ratio = overlap(a, b, stops) / max(dur, 1e-6)
        # 에너지 = 케이던스(70%) + 흔들림(30%), 각각 0~1로 정규화. 멈춘 시간만큼 낮춤
        cad_n = clip01(((cad if not np.isnan(cad) else 70) - 70) / 60.0)
        amp_n = clip01(amp / amp_ref)
        energy = (0.7 * cad_n + 0.3 * amp_n) * (1 - 0.5 * stop_ratio)
        if gps is not None:
            g = gps[(gps["t"] > a) & (gps["t"] <= b)]
            dist = float(g["dist"].sum())
        else:
            dist = 0.0
        # 보폭 = 구간 거리 / 구간 걸음 수 (걸음마다 GPS 속도를 쓰면 잡음이 큼)
        stride = dist / n if (n >= 10 and dist > 0) else np.nan
        if np.isnan(stride) or not (0.3 <= stride <= 1.4):
            stride = cfg["default_stride_m"]
        stride_per_seg[k] = stride
        rows.append({
            "seg": k, "kind": "stop" if stop_ratio >= 0.7 else "walk",
            "start": round(a, 1), "end": round(b, 1), "duration": round(dur, 1),
            "steps": int(n), "cadence": None if np.isnan(cad) else round(cad, 1),
            "amp": round(amp, 3), "energy": round(energy, 3), "dist_m": round(dist, 1),
            "stop_ratio": round(stop_ratio, 2), "stride": round(stride, 2),
        })
    seg_df = pd.DataFrame(rows)
    steps["stride"] = steps["seg"].map(stride_per_seg).astype(float)

    # ---- 하루 요약 ----
    energies = seg_df["energy"].to_numpy()
    total_time = bounds[-1] - bounds[0]
    cad_all = robust_cadence(steps)
    cad_all = 100.0 if np.isnan(cad_all) else cad_all
    var_raw = float(np.std(energies)) if len(energies) > 1 else 0.0
    curv_raw = curviness_of(gps, cfg)
    stop_total = overlap(bounds[0], bounds[-1], stops) / max(total_time, 1e-6)

    day = {
        "duration_sec": round(total_time, 1),
        "steps": int(len(steps)),
        "mean_cadence": round(cad_all, 1),
        "energy": round(float(np.mean(energies)), 3),
        "variability": round(clip01(var_raw / cfg["variability_norm"]), 3),
        "variability_raw": round(var_raw, 3),
        "curviness": round(clip01(curv_raw / cfg["curviness_norm"]), 3),
        "curviness_deg_per_m": round(curv_raw, 3),
        "stop_ratio": round(stop_total, 3),
        "total_dist_m": round(float(gps["dist"].sum()), 1) if gps is not None else 0.0,
        "start_hour": start_hour,
    }

    # ---- 성격 점수 (0~1). 가중치는 시작값 -> 귀로 확인하며 조정 ----
    if start_hour is None:
        daytime, night = 0.5, 0.5
    else:
        daytime = 1.0 if 9 <= start_hour < 17 else 0.3
        night = 1.0 if (start_hour >= 19 or start_hour < 5) else 0.2
    e, v, c, sr = day["energy"], day["variability"], day["curviness"], stop_total
    mood = {
        "bright": clip01(0.6 * e + 0.4 * daytime),
        "calm": clip01(0.5 * (1 - e) + 0.5 * sr * 3),
        "sad": clip01(0.5 * night + 0.5 * (1 - e)),
        "dreamy": clip01(0.6 * c + 0.4 * (1 - v)),
        "tense": clip01(0.5 * v + 0.5 * e),
    }
    day["mood"] = {k: round(val, 3) for k, val in mood.items()}
    return seg_df, steps, day


# ----------------------------------------------------------------------------
# 5. 코드 진행 프리셋 (로마 숫자로 저장 -> 어떤 조로도 변환 가능)
# ----------------------------------------------------------------------------
# 표기: 대문자=장3화음, 소문자=단3화음, b=반음 내림, 끝의 7 / maj7 / m7 은 7th
# mode가 minor면 멜로디에 마이너 펜타토닉을 사용.
PROGRESSIONS = [
    {"name": "팝 기본",       "chords": ["I", "V", "vi", "IV"],   "mode": "major",
     "tags": {"bright": 0.8, "calm": 0.3, "sad": 0.1, "dreamy": 0.1, "tense": 0.2}},
    {"name": "따뜻한 향수",   "chords": ["I", "vi", "IV", "V"],   "mode": "major",
     "tags": {"bright": 0.6, "calm": 0.6, "sad": 0.2, "dreamy": 0.2, "tense": 0.1}},
    {"name": "기본 해결형",   "chords": ["I", "IV", "V", "I"],    "mode": "major",
     "tags": {"bright": 0.7, "calm": 0.4, "sad": 0.1, "dreamy": 0.0, "tense": 0.2}},
    {"name": "재즈 종지",     "chords": ["ii7", "V7", "Imaj7", "Imaj7"], "mode": "major",
     "tags": {"bright": 0.4, "calm": 0.5, "sad": 0.2, "dreamy": 0.5, "tense": 0.4}},
    # 장조 코드(vi-IV-I-V)로 만드는 단조 느낌이라, 새 엔진에서는 음계를 장음계로 쓰고 vi로 끝낸다
    {"name": "쓸쓸한 시작",   "chords": ["vi", "IV", "I", "V"],   "mode": "minor",
     "scale": "major", "final": "vi",
     "tags": {"bright": 0.3, "calm": 0.4, "sad": 0.8, "dreamy": 0.2, "tense": 0.2}},
    {"name": "단조 하행",     "chords": ["i", "bVII", "bVI", "V"], "mode": "minor",
     "tags": {"bright": 0.2, "calm": 0.1, "sad": 0.4, "dreamy": 0.2, "tense": 0.9}},
    {"name": "단조 서정",     "chords": ["i", "bVI", "bIII", "bVII"], "mode": "minor",
     "tags": {"bright": 0.3, "calm": 0.4, "sad": 0.7, "dreamy": 0.4, "tense": 0.3}},
    {"name": "몽환 maj7",     "chords": ["Imaj7", "IVmaj7", "Imaj7", "IVmaj7"], "mode": "major",
     "tags": {"bright": 0.4, "calm": 0.6, "sad": 0.2, "dreamy": 0.9, "tense": 0.0}},
    {"name": "차분 순환",     "chords": ["I", "iii", "IV", "V"],  "mode": "major",
     "tags": {"bright": 0.5, "calm": 0.7, "sad": 0.2, "dreamy": 0.3, "tense": 0.1}},
    {"name": "긴장 상승",     "chords": ["vi", "V", "IV", "V"],   "mode": "major",
     "tags": {"bright": 0.2, "calm": 0.1, "sad": 0.4, "dreamy": 0.2, "tense": 0.9}},
]

DEGREES = {"I": 0, "II": 2, "III": 4, "IV": 5, "V": 7, "VI": 9, "VII": 11}


def seed_from_day(day):
    """같은 데이터 -> 같은 시드 (hash()는 실행마다 달라지므로 crc32 사용)."""
    key = f"{day['duration_sec']}|{day['steps']}|{day['mean_cadence']}|{day['total_dist_m']}"
    return zlib.crc32(key.encode("utf-8"))


def choose_progression(mood, seed, k=3):
    """하루 성격과 태그의 거리가 가까운 상위 k개 중 시드로 하나 선택."""
    scored = []
    for p in PROGRESSIONS:
        dist = sum((mood[m] - p["tags"].get(m, 0.0)) ** 2 for m in MOODS)
        scored.append((dist, p))
    scored.sort(key=lambda x: x[0])
    top = [p for _, p in scored[:k]]
    rng = np.random.default_rng(seed)
    return top[int(rng.integers(len(top)))], [p["name"] for p in top]


def parse_roman(rn):
    """
    'bVII', 'ii7', 'Imaj7', 'iiø7' -> (루트 반음 오프셋, 구성음 간격 리스트).
    ø7(=m7b5)은 반감7화음(IIm7(b5)), °는 감3화음.
    """
    m = re.match(r"^([b#]?)([ivIV]+)(maj7|m7b5|ø7|°|dim|m7|7)?$", rn)
    if not m:
        raise ValueError(f"알 수 없는 코드 표기: {rn}")
    acc, numeral, ext = m.groups()
    is_minor = numeral.islower()
    root = DEGREES[numeral.upper()] + (-1 if acc == "b" else 1 if acc == "#" else 0)
    if ext in ("m7b5", "ø7"):
        return root % 12, [0, 3, 6, 10]
    if ext in ("°", "dim"):
        return root % 12, [0, 3, 6]
    intervals = [0, 3, 7] if is_minor else [0, 4, 7]
    if ext == "7":
        intervals.append(10)
    elif ext == "maj7":
        intervals.append(11)
    elif ext == "m7":
        intervals.append(10)
    return root % 12, intervals


# ----------------------------------------------------------------------------
# 6. 작곡
# ----------------------------------------------------------------------------
def pick_style(variability, cfg=CONFIG):
    if variability >= cfg["style_variability_high"]:
        return "highlight"       # 변화 큼: 코드 진행 + 하이라이트 구조
    if variability < cfg["style_variability_low"]:
        return "vamp"       # 변화 작음: 원코드 밀기 + 지속음, 변화는 질감으로
    return "drone"          # 중간: 코드 진행 + 지속음


def nearest_in(pitches, target):
    return min(pitches, key=lambda p: abs(p - target))


def allocate_bars(weights, target_bars, bmin, bmax):
    """
    구간별 마디 수 배분. 가중치(걸음 수)에 비례하되 [bmin, bmax] 범위를 지키고 합이 목표가 되게.
    목표를 채울 수 없으면 상한을 자동으로 늘린다(예전 버전에서 곡이 80초로 짧아지던 문제).
    """
    w = np.maximum(np.asarray(weights, float), 0) + 1e-6
    n = len(w)
    target = max(int(target_bars), n * bmin)

    def fill(cap):
        alloc = np.zeros(n)
        fixed = np.zeros(n, bool)
        for _ in range(n + 1):
            free = ~fixed
            if not free.any():
                break
            rem = target - alloc[fixed].sum()
            alloc[free] = rem * w[free] / w[free].sum()
            lo = free & (alloc < bmin)
            hi = free & (alloc > cap)
            if not (lo.any() or hi.any()):
                break
            alloc[lo], alloc[hi] = bmin, cap
            fixed |= lo | hi
        base = np.clip(np.floor(alloc + 1e-9).astype(int), bmin, cap)
        short = target - int(base.sum())
        for i in np.argsort(-(alloc - np.floor(alloc + 1e-9))):
            if short <= 0:
                break
            if base[i] < cap:
                base[i] += 1
                short -= 1
        return base

    cap = bmax
    base = fill(cap)
    while base.sum() < target and cap < target:   # 상한에 막혀 목표를 못 채우면 상한을 늘림
        cap += 1
        base = fill(cap)
    return [int(x) for x in base]


def plan_structure(seg_df, style, bar, cfg=CONFIG):
    """구간별 마디 수(하루를 목표 길이로 압축)와 구조 역할(intro/verse/chorus/rest/outro)."""
    n_seg = len(seg_df)
    target_bars = max(8, int(round(cfg["target_song_sec"] / bar)) - 1)   # -1: 마무리 마디 몫
    bmin, bmax = cfg["bars_per_segment"]
    bars_per_seg = allocate_bars(seg_df["steps"].to_numpy(), target_bars, bmin, bmax)

    kinds = seg_df["kind"].tolist()
    roles = ["verse"] * n_seg
    if n_seg >= 1:
        roles[0] = "intro"
    if n_seg >= 2:
        roles[-1] = "outro"
    if style == "highlight" and n_seg >= 3:
        mid = [i for i in range(1, n_seg - 1) if kinds[i] == "walk"]
        if mid:
            peak = max(mid, key=lambda i: seg_df.loc[i, "energy"])
            roles[peak] = "chorus"                    # 에너지 최고 구간 = 하이라이트
            if peak - 1 >= 1 and kinds[peak - 1] == "walk":
                roles[peak - 1] = "prechorus"
    for i in range(1, n_seg - 1):
        if kinds[i] == "stop":
            roles[i] = "rest"                         # 멈춘 구간 = 쉬어 가는 부분
    return bars_per_seg, roles


# ----------------------------------------------------------------------------
# 6-2. 장르 작곡 엔진 (--genre lofi | jazz | pop)
# ----------------------------------------------------------------------------
# 곡이 단조롭지 않게 하는 장치:
#   - 편곡 단계(0~4): 곡이 진행될수록 올라가고(구간 에너지로 ±1), 4마디 프레이즈 단위로 바뀐다.
#     단계가 오를 때마다 드럼·반주·베이스 패턴이 바뀌고 악기가 더해진다.
#   - 필인: 4마디마다 짧은 필인, 8마디마다 큰 필인, 단계가 오르기 직전에는 빌드업.
#   - 같은 단계가 길어지면 8마디마다 패턴 변형(variant)을 바꾼다.
#   - 템포 곡선: jazz는 느리게 시작해 점점 빨라지고(약 +35%), pop은 조금(+8%), lofi는 고정.
#   - 멜로디: 앞부분은 벌스 모티프, 단계 4(코러스)에서는 따로 만든 훅 모티프.
# program은 General MIDI 악기 번호(0부터), 드럼은 GM 드럼 음높이.
GENRES = {
    "lofi": {
        "desc": "로파이: 느긋한 고정 템포, 16분 스윙, 전자 피아노, 7th·9th 화음, 테이프 질감",
        "tempo_ratio": 0.75, "bpm_range": (70, 92), "bpm_max": 92, "tempo_push": 0.0,
        "swing": 0.60, "swing_unit": 16, "ext": "9",
        "programs": {"keys": 4, "melody": 4, "bass": 33, "pad": 89, "arp": 4, "drone": 89},
        "melody_range": (62, 84), "keys_range": (50, 74), "bass_range": (31, 47),
        "legato": 0.92, "post": "lofi", "reverb": (0.55, 0.55),
        # 4마디 격자(2026-11-21): 변화는 4마디 프레이즈 1박에서만, 필인은 변화 직전 마디에만
        "grid": True, "fills": "sections",
    },
    "jazz": {
        "desc": "재즈: 느리게 시작해 점점 빨라지는 스윙, 피아노 컴핑, 워킹 베이스, "
                "클라이맥스에 브라스와 알토 색소폰 빠른 솔로(기타와 4마디씩 주고받기)",
        "tempo_ratio": 0.95, "bpm_range": (92, 132), "bpm_max": 172, "tempo_push": 0.35,
        "swing": 0.64, "swing_unit": 8, "ext": "9",
        "programs": {"keys": 0, "melody": 26, "bass": 32, "brass": 61, "solo": 65, "drone": 89},
        "melody_range": (60, 82), "keys_range": (50, 72), "bass_range": (28, 50),
        "solo_range": (55, 82),
        "legato": 0.85, "post": None, "reverb": (0.4, 0.4),
        "grid": True, "fills": "sections",                      # 4마디 격자(2026-11-21)
    },
    "pop": {
        "desc": "팝: 16분 당김음 피아노, 뮤트 기타 16분 커팅, 촘촘한 하이햇·고스트 스네어·싱코페이션 베이스, "
                "브레이크다운에서 악기가 하나씩 쌓여 화음 완성",
        # 템포: 빠르게 시작해 조금 더 빨라지고, 느려지는 곳이 없다(tempo_hold)
        # 빨라지는 폭은 작게: 곡 전체 +5%, 뛴 구간은 케이던스를 약하게만 따라감(cadence_follow)
        "tempo_ratio": 1.08, "bpm_range": (114, 134), "bpm_max": 136, "tempo_push": 0.05,
        "tempo_hold": True, "cadence_follow": 0.12,
        # pop은 중후반 브레이크다운(곡을 깔고 악기를 하나씩 쌓는 구간)을 넣지 않는다. 다시 넣으려면 둘 다 True
        "swing": 0.5, "swing_unit": 16, "ext": "add9", "breakdown": False, "stack_build": False,
        "fills": "sections",      # 드럼 필인은 섹션 경계에만(2026-11-19). None이면 예전처럼 4·8마디마다 + 하이햇 롤
        # 화성 규칙으로 코드 짜기(plan_pop_harmony): 벌스 = 데이터 진행, 후렴 = 4536251, 조건부 마루사,
        # 이음새 세컨더리 도미넌트, 정격 종지, 단조는 내추럴 마이너 7th 코드. 끄려면 None(진행만 순환)
        "harmony": "functional",
        # melody = 벌스 주 멜로디(전자 피아노), lead = 신스 리드(톱니파): 후렴에서 멜로디를 옥타브 위로 겹쳐 강조,
        # 간주(후렴 직후 2마디)에서는 혼자 훅 리프. 신스 리드를 없애려면 "lead"를 지운다.
        # pad·lead·air는 MP3를 만들 때 신스 엔진(SYNTH_PATCHES)으로 직접 합성. 번호는 MIDI 파일용(DAW에서 열 때)
        # gtr = 리듬 기타(클린 일렉 27): 다운·업 스트로크 커팅/스트로크(2026-11-19, 예전 뮤트 기타 커팅 대신)
        "programs": {"keys": 0, "melody": 4, "lead": 81, "bass": 38, "pad": 90, "arp": 27, "mute": 28, "drone": 90,
                     "air": 94, "gtr": 27, "egtr": 29,    # egtr = 오버드라이브 일렉 기타(2026-11-19)
                     "gsolo": 29},                         # gsolo = 간주 기타 솔로(J-pop 구성의 K 섹션)
        "forms": True,            # 곡 구성(FORMS: 기본/サビ 시작/J-pop 정석/록·애니송형)을 데이터로 고르거나 --form으로 지정
        "synth": True,
        # 킥 사이드체인: 킥이 칠 때 베이스를 35% 눌렀다가 0.09초에 걸쳐 돌려놓음(저음역에서 킥이 베이스에 덮이지 않게,
        # 2026-11-21). 0이면 끔. MP3에만 걸리고 DAW 스템(드라이)에는 안 걸린다.
        "bass_duck": (0.35, 0.09),
        # 댄스 그루브(2026-11-21, r-906 참고 요청): 후렴·サビ 시작·인트로 훅을 4분 킥 하우스 비트 + 뒷박 베이스로. False면 끔
        "dance": True,
        # 이어치기(2026-11-21 테스트): 피아노·기타 스탭 사이를 코드 구성음으로 채우고, 피아노·기타·베이스를 레가토로. False면 예전 끊어치기
        # 이어 칠 트랙: True = 피아노·기타·베이스 전부(채움음 + 레가토), 튜플이면 그 트랙만.
        # 2026-11-21: 사용자가 "피아노 기타를 정상으로 돌리라"고 해서 베이스 레가토만 남김
        "connect": ("bass",),
        # 반주 방식(2026-11-21 테스트): "arp" = 피아노·기타가 1박에 화음 한 번 + 분산화음 단음, 음량도 조금 낮춤.
        # "stab" = 16분 당김음 스탭(원래 방식). 사용자 지시로 다시 stab
        "comp": "stab",
        # 스탭 사이 소리(2026-11-21 테스트, "피아노 기타는 정상으로, 이번에는 사이사이 소리를 넣어보자"):
        #   "pad"  = 피아노·기타 화음이 칠 때마다 눌렸다가 틈에서 부풀어 오르는 부드러운 패드(SYNTH_PATCHES["gapfill"])
        #   "echo" = 피아노·기타 스탭에 점8분 핑퐁 에코(MP3에만)   None = 끔
        "gap_fill": "pad",
        "melody_range": (62, 84), "keys_range": (52, 76), "bass_range": (28, 45),
        "legato": 0.9, "post": None, "reverb": (0.5, 0.5),
    },
}

# 멜로디 리듬 셀: 한 마디 = 16칸(16분음표), (시작 칸, 길이 칸)
CELLS = {
    "lofi": {"dense": [[(0, 3), (3, 3), (6, 4), (10, 6)], [(4, 2), (6, 4), (10, 6)],
                       [(2, 2), (4, 4), (8, 8)]],
             "sparse": [[(2, 4), (6, 10)], [(0, 6), (10, 6)], [(4, 12)]],
             "hook": [[(0, 2), (2, 2), (4, 4), (10, 6)], [(2, 2), (4, 2), (6, 2), (8, 4), (12, 4)]]},
    "jazz": {"dense": [[(0, 2), (2, 2), (4, 2), (6, 4), (12, 2), (14, 2)],
                       [(2, 2), (4, 2), (6, 2), (8, 4), (14, 2)],
                       [(0, 2), (2, 2), (4, 2), (6, 2), (8, 2), (10, 2), (12, 4)]],
             "sparse": [[(2, 2), (4, 6), (12, 4)], [(0, 6), (6, 2), (8, 8)], [(4, 4), (10, 6)]],
             "hook": [[(0, 2), (2, 2), (4, 2), (6, 2), (8, 2), (10, 2), (12, 2), (14, 2)],
                      [(2, 2), (4, 2), (6, 2), (8, 2), (10, 2), (12, 4)]]},
    "pop": {"dense": [[(0, 2), (2, 2), (4, 4), (10, 2), (12, 4)], [(0, 3), (3, 3), (6, 2), (8, 4), (12, 4)]],
            "sparse": [[(0, 4), (4, 4), (8, 8)], [(2, 6), (8, 8)], [(0, 8), (10, 6)]],
            "hook": [[(0, 2), (2, 2), (4, 2), (6, 2), (8, 4), (12, 4)], [(0, 3), (3, 3), (6, 2), (8, 8)],
                     [(2, 2), (4, 2), (6, 4), (10, 2), (12, 4)]]},
}

MAJOR_SCALE = [0, 2, 4, 5, 7, 9, 11]
MINOR_SCALE = [0, 2, 3, 5, 7, 8, 10]

# ----------------------------------------------------------------------------
# pop 화성 설계 (기능 화성 기반, GENRES["pop"]["harmony"] = "functional")
#   - 섹션(인트로·벌스·후렴·브레이크다운·멈춤·아웃트로) 단위로 코드를 짠다. 벌스는 데이터로 고른 진행을
#     섹션 첫 마디부터 시작한다(프레이즈 맞춤).
#   - 후렴은 4536251 계열(ROYAL_ROAD). 곡 흐름이 맞으면 후렴 앞 벌스 끝에 마루사 진행(MARUSA, 전위형).
#   - 이음새 규칙: 후렴 앞 마디 = 후렴 첫 코드로 가는 세컨더리 도미넌트(1전위, 이끎음이 베이스),
#     섹션 경계의 딸림→버금딸림(역행)과 해결되지 않는 딸림7은 다음 코드의 딸림7로 바꿈,
#     곡 끝 = 버금딸림 - 딸림7 - 으뜸화음 정격 종지.
# 코드 표기: 대문자=장3화음, 소문자=단3화음, 7=단7도 추가(V7=딸림7, vi7=m7), maj7=장7도,
#            '/1' '/2' '/3' = 1·2·3전위(3음·5음·7음이 베이스). 예: III7/1 = 장조 E7/G#(C조)
# ----------------------------------------------------------------------------
# 4536251 진행(IV-V-iii-vi-ii-V-I)과 변형. 한 패턴 = 8마디, 마디당 코드 하나.
# 같은 진행만 반복하면 지루하므로 후렴마다 변형을 바꾼다.
ROYAL_ROAD = {
    "A": ["IV", "V", "iii", "vi", "ii", "V", "I", "I"],      # 기본 4-5-3-6-2-5-1, 1에서 확실히 끝
    "B": ["IV", "V", "III7", "vi", "ii", "V", "iii", "vi"],  # 3을 III7(6으로 끌어당기는 세컨더리 도미넌트)로,
                                                             # 끝은 1 대신 3-6으로 비켜 가서 다음으로 이어짐
    "C": ["IV", "V", "III7", "vi", "iv", "V", "I", "I"],     # 2 자리에 단조에서 빌려온 iv(애틋함), 1로 마무리
}
# 8마디보다 짧은 후렴: 패턴에서 쓸 자리(종지는 남기고 가운데를 줄임)
ROYAL_SHORT = {
    "A": {1: [6], 2: [5, 6], 3: [0, 5, 6], 4: [0, 1, 2, 3], 5: [0, 1, 3, 5, 6], 6: [0, 1, 3, 4, 5, 6],
          7: [0, 1, 2, 3, 4, 5, 6]},
    "B": {1: [7], 2: [5, 7], 3: [0, 5, 7], 4: [0, 1, 2, 3], 5: [0, 2, 3, 5, 7], 6: [0, 2, 3, 4, 5, 7],
          7: [0, 1, 2, 3, 4, 5, 7]},
    "C": {1: [6], 2: [5, 6], 3: [4, 5, 6], 4: [0, 4, 5, 6], 5: [0, 2, 3, 4, 6], 6: [0, 2, 3, 4, 5, 6],
          7: [0, 1, 2, 3, 4, 5, 6]},
}
# 마루사 진행(丸サ進行) IVmaj7 - III7 - vim7 - Vm7 - I7 과 전위형.
# 마지막 I7은 IV로 가는 세컨더리 도미넌트라, IV로 시작하는 4536251 후렴 바로 앞에 두면 그대로 해결된다.
MARUSA = {
    # 8마디: 화성 리듬 2-2-2-1-1(종지로 갈수록 빨라짐), 같은 코드가 이어지는 마디는 전위로 베이스를 움직임.
    # 베이스(C조): F - A - E - G# - A - G - G - E -> (후렴 F). G#->A, E->F는 이끎음처럼 반음 위로 해결
    8: ["IVmaj7", "IVmaj7/1", "III7", "III7/1", "vi7", "vi7/3", "v7", "I7/1"],
    # 4마디: 베이스 F - G# - A - E -> (후렴 F)
    4: ["IVmaj7", "III7/1", "vi7", "I7/1"],
}
JAZZY_PROGS = {"재즈 종지", "몽환 maj7"}     # 마루사 진행과 색이 맞는 데이터 진행
# 록·애니송형(rock 구성) 진행(2026-11-21 사용자 요청). 4마디 단위, 마디당 코드 하나, 4마디마다 진행이 바뀜.
#   4536 = IV-V-iii-vi(왕도 진행)   4516 = IV-V-I-vi   6451 = vi-IV-V-I   251 = ii-V-I(투파이브원)
# 단조 곡은 나란한조 숫자로 바뀐다(REL_IN_MINOR): 6451 -> i-bVI-bVII-bIII 같은 단조 록 진행.
ROCK = {
    "V": [["vi", "IV", "V", "I"], ["vi", "IV", "ii", "V"]],    # A메로: 6451, 두 번째는 6-4-2-5로 다음을 엶
    "P": [["ii7", "V", "I", "vi"], ["ii7", "V", "I", "I"]],    # B메로: 2-5-1(-6), 끝 마디는 이음새 규칙이
                                                               # 후렴 첫 IV로 가는 세컨더리 도미넌트(I7/3음 베이스)로 바꿈
    "C": [["IV", "V", "iii", "vi"], ["IV", "V", "I", "vi"],    # サビ: 4536 -> 4516 -> 4536(III7) 돌아가며
          ["IV", "V", "III7", "vi"]],                          # III7 = vi로 끌어당기는 세컨더리 도미넌트(진행 보강)
    "C_end": ["ii", "V", "I", "I"],                            # 마지막 サビ의 끝 4마디: 2-5-1로 확실히 끝맺음
    "K": [["vi", "IV", "V", "I"], ["IV", "V", "I", "vi"]],     # 기타 솔로 간주: 6451 -> 4516
    "outro": [["I", "vi", "IV", "V"]],                         # 아웃트로: 1-6-4-5(끝 V는 끝맺음 규칙이 V7로) -> 마무리 I
}
ROCK_NAMES = {("vi", "IV", "V", "I"): "6451", ("vi", "IV", "ii", "V"): "6425", ("ii7", "V", "I", "vi"): "2516",
              ("ii7", "V", "I", "I"): "251", ("IV", "V", "iii", "vi"): "4536", ("IV", "V", "I", "vi"): "4516",
              ("ii", "V", "I", "I"): "251", ("I", "vi", "IV", "V"): "1645", ("IV", "V", "III7", "vi"): "4536(III7)"}


# pop 시작 섹션(인트로 8마디 또는 サビ 시작 4마디)의 랜덤 진행 후보(2026-11-21 사용자 요청:
# "pop의 시작 부분만 진행 코드를 랜덤한 값으로"). 장조 기준, 마디당 코드 하나, 4마디(캐논만 8마디).
# 단조 곡은 나란한조 숫자로 바뀐다(REL_IN_MINOR). 나머지 섹션은 원래 규칙을 따른다.
INTRO_POOL = {
    "1564": ["I", "V", "vi", "IV"],                            # 팝 기본
    "1645": ["I", "vi", "IV", "V"],                            # 50년대 진행
    "6415": ["vi", "IV", "I", "V"],
    "6451": ["vi", "IV", "V", "I"],
    "4536": ["IV", "V", "iii", "vi"],                          # 왕도 진행
    "4516": ["IV", "V", "I", "vi"],
    "2516": ["ii7", "V", "I", "vi"],                           # 투파이브원 + 6
    "1345": ["I", "iii", "IV", "V"],                           # 한 칸씩 올라감
    "4321": ["IV", "iii", "ii7", "I"],                         # 한 칸씩 내려옴
    "1451": ["I", "IV", "V", "I"],
    "캐논": ["I", "V", "vi", "iii", "IV", "I", "IV", "V"],    # 캐논 진행(8마디, 4마디 시작이면 앞 4마디)
}


def pick_intro_progression(n, next_chord, to_key, seed=None):
    """
    시작 섹션(n마디) 진행을 INTRO_POOL에서 랜덤으로 고른다. seed가 없으면 매번 새로 뽑고, 쓴 시드를 돌려준다
    (--intro-seed로 같은 진행을 다시 만들 수 있게). 시작 섹션의 마지막 코드가 다음 섹션 첫 코드와 같으면
    1박에서 코드가 안 바뀌므로 다른 진행을 고른다. 반환: {"name", "chords", "seed", "bars"}
    """
    rs = int(seed) if seed is not None else int(np.random.SeedSequence().entropy % 1_000_000)
    rr = np.random.default_rng(rs)
    names = list(INTRO_POOL)
    first = None
    for o in rr.permutation(len(names)):
        pat = INTRO_POOL[names[o]]
        cand = [to_key(pat[j % len(pat)]) for j in range(n)]
        first = first or (names[o], cand)
        if next_chord is None or split_inv(cand[-1])[0] != split_inv(next_chord)[0]:
            return {"name": names[o], "chords": cand, "seed": rs, "bars": n}
    return {"name": first[0], "chords": first[1], "seed": rs, "bars": n}


# ---- 진행 변형(2026-11-21 "팝이 진행 하나로만 가는 느낌" 피드백) ----
# 측정해 보니 A메로가 데이터 진행 4코드를 변형 없이 4~8번 반복했고(곡의 평균 25%, 최대 38%),
# 많이 쓴 코드 4개가 마디의 49~79%, 코드는 82~96%의 마디에서 마디마다 같은 속도로 바뀌었다.
# 그래서 반복할 때마다 같은 기능의 대리화음·빌려온 화음으로 2번째 코드를 바꾸고, 4번째 마디는 다음 4마디 첫 코드로
# 끌어당기는 (세컨더리) 도미넌트로 바꾼다. 반 마디(3박) 코드 변화는 쓰지 않는다(3·4박 피드백).
VARY_MAJOR = {"I": "vi7", "Imaj7": "vi7", "vi": "iii7", "vi7": "iii7", "iii": "Imaj7", "iii7": "Imaj7",
              "IV": "ii7", "IVmaj7": "ii7", "ii": "IVmaj7", "ii7": "IVmaj7",
              "V": "bVII", "V7": "bVII"}                  # V -> bVII: 같은 조 단조에서 빌려온 '록 딸림'
VARY_MINOR = {"i": "bIIImaj7", "i7": "bIIImaj7", "bIII": "i7", "bIIImaj7": "i7", "iv": "iiø7", "iv7": "iiø7",
              "bVI": "iv7", "bVImaj7": "iv7", "bVII": "V7", "bVII7": "V7",   # bVII -> V7: 화성단음계 딸림(이끎음)
              "v": "V7", "v7": "V7", "V": "bVII7", "V7": "bVII7"}


def vary_cycle(cyc, next_first, scale_mode):
    """4마디 진행 하나의 변형: 2번째 코드를 대리·빌려온 화음으로, 4번째를 next_first로 가는 도미넌트로."""
    v = list(cyc)
    sub = (VARY_MINOR if scale_mode == "minor" else VARY_MAJOR).get(split_inv(v[1])[0])
    if sub and sub not in (split_inv(v[0])[0], split_inv(v[2])[0]):
        v[1] = sub
    if next_first is not None:
        dom = dominant_of(next_first)
        if dom not in (split_inv(v[2])[0],) and chord_root(next_first) != chord_root(v[2]):
            v[3] = dom
    return v


def cycle_with_variants(base, n, scale_mode, stretch=False):
    """
    4코드 진행으로 n마디: (stretch면 앞 8마디는 코드 하나를 2마디씩 = 느린 화성 리듬) 그 뒤로는
    원래 진행과 변형을 번갈아. 변형 끝 마디는 다음 4마디 첫 코드(= 원래 진행 첫 코드)로 가는 도미넌트.
    """
    base = list(base)[:4] if len(base) >= 4 else (list(base) * 4)[:4]
    out = [c for c in base for _ in range(2)] if (stretch and n >= 12) else []
    k = 0
    while len(out) < n:
        out += vary_cycle(base, base[0], scale_mode) if k % 2 == 1 else list(base)
        k += 1
    out = out[:n]
    # 같은 코드가 3마디 넘게 이어지면(예: ii7 V7 Imaj7 Imaj7을 2마디씩 늘리면 Imaj7 4마디) 3번째 마디를 대리화음으로
    subs = VARY_MINOR if scale_mode == "minor" else VARY_MAJOR
    for i in range(2, n):
        if out[i] == out[i - 1] == out[i - 2]:
            alt = subs.get(split_inv(out[i])[0])
            if alt and (i + 1 >= n or alt != out[i + 1]):
                out[i] = alt
    return out


def rock_cycle(kind, n, last=False):
    """rock 구성 섹션 하나(n마디)의 코드와 쓰인 진행 이름. 4마디마다 ROCK[kind]의 진행을 번갈아 씀."""
    pats = [list(p) for p in ROCK[kind]]
    seq = [pats[(j // 4) % len(pats)][j % 4] for j in range(n)]
    if kind == "C" and last and n >= 8:
        seq[-4:] = ROCK["C_end"]
    names = [ROCK_NAMES.get(tuple(seq[j:j + 4]), "-".join(seq[j:j + 4])) for j in range(0, n - n % 4, 4)]
    return seq, names
# B메로(프리코러스): 6-5-4로 내려왔다가 3-2-3-4로 다시 올라 후렴을 민다(마지막 마디는 이음새 규칙이
# 후렴 첫 코드로 가는 세컨더리 도미넌트로 바꿈)
PRECHORUS = ["vi7", "V", "IVmaj7", "iii7", "ii7", "iii7", "IVmaj7", "V"]
# 단조 B메로: iv-v-bVI-bVII로 한 칸씩 올라가 후렴을 밀어 올리는 애니송 단골 상승(A메로와 색이 겹치지 않게)
# 뒤 4마디는 bVI-bVII 다음 화성단음계 V7(빌려온 이끎음)로 긴장을 더 올림(2026-11-21 진행 보강, 끝 마디는 이음새 규칙이 바꿈)
PRECHORUS_MINOR = ["iv7", "v7", "bVImaj7", "bVII7", "bVImaj7", "bVII7", "V7", "V7"]
# C메로(브리지): 같은 으뜸음의 단조에서 빌려온 bVI-bVII-I(애니송·J-pop 단골 '빌려온 화음' 상승)로 색을 바꿈
CMELO = ["bVImaj7", "bVII7", "Imaj7", "Imaj7", "bVImaj7", "bVII7", "IVmaj7", "V"]
CMELO_MINOR = ["bVImaj7", "bVII7", "i7", "i7", "bVImaj7", "bVII7", "iv7", "V7"]

# 단조 곡에서는 나란한조(장조)의 진행을 쓴다: 장조 기준 숫자 -> 단조 으뜸음 기준 숫자
REL_IN_MINOR = {"I": "bIII", "ii": "iv", "iii": "v", "III7": "V7", "IV": "bVI", "iv": "bvi", "V": "bVII",
                "vi": "i", "IVmaj7": "bVImaj7", "vi7": "i7", "v7": "bvii7", "I7": "bIII7",
                "iii7": "v7", "ii7": "iv7"}
# 내추럴 마이너 다이아토닉 7th 코드: Im7 - IIm7(b5) - bIIIM7 - IVm7 - Vm7 - bVIM7 - bVII7
# 단조 pop은 3화음을 이 7th 코드로 바꿔 쓴다. 단, 장3화음 V(화성단음계 딸림)는 이끎음이 있는 V7로 둔다.
MINOR_DIATONIC_7 = {"i": "i7", "ii": "iiø7", "ii°": "iiø7", "bIII": "bIIImaj7", "iv": "iv7", "v": "v7",
                    "bVI": "bVImaj7", "bVII": "bVII7", "V": "V7"}
NUM = {0: "I", 1: "bII", 2: "II", 3: "bIII", 4: "III", 5: "IV", 6: "#IV", 7: "V", 8: "bVI", 9: "VI",
       10: "bVII", 11: "VII"}


def split_inv(rn):
    """'III7/1' -> ('III7', 1). 전위 표기가 없으면 0(기본형)."""
    if "/" in rn:
        base, k = rn.split("/", 1)
        return base, int(k)
    return rn, 0


def roman_of(off, minor=False, ext=""):
    """으뜸음에서의 반음 거리 -> 로마 숫자(minor면 소문자)."""
    tok = NUM[off % 12]
    if minor:
        acc = tok.rstrip("IV")
        tok = acc + tok[len(acc):].lower()
    return tok + ext


def chord_root(rn):
    return parse_roman(split_inv(rn)[0])[0]


def is_dom7(rn):
    _, iv = parse_roman(split_inv(rn)[0])
    return len(iv) >= 4 and iv[1] == 4 and iv[3] == 10


def dominant_of(rn, inv=0):
    """rn으로 해결되는 딸림7화음(세컨더리 도미넌트 포함). inv=1이면 3음(이끎음)이 베이스."""
    return roman_of(chord_root(rn) + 7, ext="7") + (f"/{inv}" if inv else "")


def harm_func(rn, scale_mode):
    """화성 기능: T(으뜸), S(버금딸림), D(딸림). 으뜸음에서 근음까지의 거리로 판단."""
    off = chord_root(rn)
    if off in (7, 11):
        return "D"
    return "S" if off in ((2, 5, 8) if scale_mode == "minor" else (2, 5)) else "T"


def is_chorus_bar(pl):
    """후렴 마디: 형식의 C 섹션이거나 뛴 구간(chorus 역할). 인트로·아웃트로·멈춤은 제외."""
    return (pl.get("section") == "C" or pl["role"] == "chorus") and pl["role"] not in ("intro", "outro", "rest")


def interlude_bars(plan, n=4):
    """
    간주 마디: 후렴이 끝난 직후 n마디(아웃트로·멈춤·후렴이면 제외).
    4마디 한 프레이즈를 통째로 쓰고, 그 뒤에 멜로디가 들어올 마디가 4마디 이상 남을 때만 둔다
    (예전 2마디 간주는 멜로디가 프레이즈 3번째 마디에 들어와 박이 어긋나게 들렸다 - 2026-11-21).
    """
    out = set()
    for c in range(len(plan) - 1):
        if is_chorus_bar(plan[c]) and not is_chorus_bar(plan[c + 1]):
            sec = plan[c + 1].get("section")
            run = 0
            for q in range(c + 1, len(plan)):
                if plan[q].get("section") != sec or plan[q]["role"] in ("outro", "rest", "intro"):
                    break
                run += 1
            if run < n + 4:
                continue
            for q in range(c + 1, c + 1 + n):
                if (plan[q]["role"] in ("outro", "rest", "intro") or is_chorus_bar(plan[q])
                        or plan[q].get("section") in ("K", "A0")):    # 기타 솔로 간주·힘 뺀 A메로에는 리드 리프 없음
                    break
                out.add(q)
    return out


def section_blocks(plan):
    """연속한 같은 종류의 마디 묶음 [(종류, 시작 마디, 길이)]. 종류 = intro/V/chorus/B/rest/outro."""
    def kind(pl):
        if is_chorus_bar(pl):
            return "chorus"
        if pl["role"] in ("intro", "outro", "rest"):
            return pl["role"]
        return pl.get("section", "V")
    blocks = []
    for i, pl in enumerate(plan):
        k = kind(pl)
        if blocks and blocks[-1][0] == k:
            blocks[-1][2] += 1
        else:
            blocks.append([k, i, 1])
    return [tuple(b) for b in blocks]


def royal_block(n, bi, nblocks):
    """
    후렴 하나(n마디)의 4536251 코드. 첫 후렴은 A로, 중간 후렴은 B로(다음 벌스로 이어짐), 마지막 후렴은 C로 끝난다.
    8마디보다 길면 끝에서부터 다른 변형을 번갈아 쓰고, 남는 마디는 첫 패턴 앞쪽 코드를 2마디씩 늘린다
    (화성 리듬이 느리게 시작해 종지로 갈수록 빨라짐). 8마디보다 짧으면 ROYAL_SHORT.
    """
    last = bi == nblocks - 1 and nblocks > 1
    end_v = "C" if last else ("A" if bi == 0 else "B")
    if n < 8:
        pat = ROYAL_ROAD[end_v]
        return [pat[k] for k in ROYAL_SHORT[end_v][n]], [end_v + "(짧게)"]
    cycles, r = divmod(n, 8)
    pre = {"A": "B", "B": "A", "C": "B"}[end_v]
    names = [end_v if (cycles - 1 - c) % 2 == 0 else pre for c in range(cycles)]
    seq = []
    for c, v in enumerate(names):
        pat = list(ROYAL_ROAD[v])
        if c == 0 and r:
            pat = [x for k, x in enumerate(pat) for _ in range(2 if k < r else 1)]
        seq += pat
    return seq, names


def plan_pop_harmony(plan, prog, style, scale_mode, seg_df, day, form_key=None, intro_seed=None):
    """
    pop의 마디별 코드를 화성 규칙으로 짠다.
    form_key="rock"이면 A메로·B메로·サビ·간주에 록 진행(ROCK: 4536·4516·6451·251)을 쓴다.
    시작 섹션(첫 섹션)의 진행만 INTRO_POOL에서 랜덤으로 고른다(intro_seed로 재현).
    반환: (마디별 코드, 출력용 설명 줄, 후렴 정보, 마루사 결정, 시작 섹션 랜덤 진행 정보)
    """
    rock = form_key == "rock"
    chords = prog["chords"]
    final_rn = prog.get("final", "i" if prog["mode"] == "minor" else "I")

    def to_key(tok):                                   # 장조 기준 진행 -> 이 곡의 으뜸음 기준
        if scale_mode != "minor":
            return tok
        base, k = split_inv(tok)
        return REL_IN_MINOR.get(base, base) + (f"/{k}" if k else "")

    blocks = section_blocks(plan)
    seq = [None] * len(plan)
    chorus_used, fixes = [], []

    # 1) 섹션별 기본 코드: 데이터 진행은 섹션 첫 마디부터, 후렴은 4536251
    n_ch = sum(1 for b in blocks if b[0] == "chorus")
    ci = 0
    verse_occ, verse_info = 0, {}                       # A메로 몇 번째인지, 블록별 (느린 화성, 반 바퀴 돌림)
    for kind, s, n in blocks:
        if rock and kind in ("chorus", "V", "A0", "P", "K", "outro"):
            rk = {"chorus": "C", "A0": "V"}.get(kind, kind)
            pat, names = rock_cycle(rk, n, last=(kind == "chorus" and ci == n_ch - 1 and n_ch > 1))
            if rk == "V" and n >= 12:                    # 록 A메로도 앞 8마디는 코드 하나를 2마디씩(느린 화성 리듬)
                pat = [c for c in ROCK["V"][0] for _ in range(2)] + rock_cycle("V", n - 8)[0]
                verse_info[s] = (True, False)
            seq[s:s + n] = [to_key(x) for x in pat]
            if kind == "chorus":
                chorus_used.append({"bar": s, "bars": n, "variants": names})
                ci += 1
        elif kind == "chorus":
            pat, names = royal_block(n, ci, n_ch)
            seq[s:s + n] = [to_key(x) for x in pat]
            chorus_used.append({"bar": s, "bars": n, "variants": names})
            ci += 1
        elif kind == "P":                                # B메로
            if scale_mode == "minor":
                seq[s:s + n] = [PRECHORUS_MINOR[j % len(PRECHORUS_MINOR)] for j in range(n)]
            else:
                seq[s:s + n] = [PRECHORUS[j % len(PRECHORUS)] for j in range(n)]
        elif kind == "D":                                # C메로
            pat = CMELO_MINOR if scale_mode == "minor" else CMELO
            seq[s:s + n] = [pat[j % len(pat)] for j in range(n)]
        elif kind == "K":                                # 간주 기타 솔로: 후렴 앞 4코드(4-5-3-6) 위에서
            seq[s:s + n] = [to_key(ROYAL_ROAD["A"][j % 4]) for j in range(n)]
        elif kind in ("V", "A0") and style != "vamp" and len(chords) >= 4:
            # A메로: 앞 8마디는 느린 화성 리듬(코드 하나 2마디), 그 뒤 원래 진행과 변형을 번갈아.
            # 두 번째 A메로부터는 진행을 반 바퀴 돌려(I V vi IV -> vi IV I V) 첫 A메로와 다른 자리에서 시작
            rot = verse_occ % 2 == 1
            base = list(chords[2:4]) + list(chords[0:2]) if rot else list(chords[:4])
            seq[s:s + n] = cycle_with_variants(base, n, scale_mode, stretch=True)
            verse_info[s] = (n >= 12, rot)
            verse_occ += 1
        else:
            seq[s:s + n] = [chords[0] if style == "vamp" else chords[j % len(chords)] for j in range(n)]

    # 1-1) 시작 섹션만 랜덤 진행(아래 이음새 규칙이 다음 섹션으로 넘어가는 마지막 마디를 다듬는다)
    intro_info = None
    if blocks:
        kind0, s0, n0 = blocks[0]
        n_open = sum(1 for pl in plan if pl.get("opening"))   # 드럼 인트로는 드럼·기타·전원 12마디 전체가 시작 섹션
        if n_open:
            n0 = n_open
        nxt0 = seq[s0 + n0] if s0 + n0 < len(seq) else None
        intro_info = pick_intro_progression(n0, nxt0, to_key, intro_seed)
        pat0 = intro_info["chords"]
        if n0 >= 8 and len(INTRO_POOL[intro_info["name"]]) == 4:
            # 시작 섹션도 두 번째 4마디는 변형(진행 보강). 마지막 4마디가 변형이면 끝 마디는 다음 섹션 첫 코드의 도미넌트
            pat0 = cycle_with_variants(pat0[:4], n0, scale_mode)
            if (n0 // 4) % 2 == 0 and nxt0 is not None and chord_root(nxt0) != chord_root(pat0[-2]):
                pat0[-1] = dominant_of(nxt0)
            if nxt0 is not None and split_inv(pat0[-1])[0] == split_inv(nxt0)[0]:
                pat0[-1] = intro_info["chords"][n0 - 1]          # 1박에서 코드가 안 바뀌면 원래 코드로
            intro_info["chords"] = pat0
        seq[s0:s0 + n0] = pat0
        if kind0 == "chorus" and chorus_used and chorus_used[0]["bar"] == s0:
            chorus_used[0]["variants"] = [f"랜덤 {intro_info['name']}"]

    # 2) 마루사 진행: IV로 시작하는 후렴 바로 앞 벌스의 끝에, 곡 흐름이 맞을 때만 넣는다
    marusa, why = {"used": False}, []
    day_e = float(day["energy"])
    jazzy = prog["name"] in JAZZY_PROGS
    seen_chorus = False
    if style == "vamp":
        why.append("vamp 스타일(화음 변화를 최소로 두는 곡)")
    elif rock:
        why.append("록 구성은 록 진행(4536·4516·6451·251)으로 곧게 밀고 감")
    else:
        for t, (kind, s, n) in enumerate(blocks):
            if kind == "chorus":
                seen_chorus = True
                continue
            if kind not in ("V", "A0", "P") or t + 1 >= len(blocks) or blocks[t + 1][0] != "chorus":
                continue
            label = f"{s + 1}~{s + n}마디 " + ("B메로" if kind == "P" else "벌스")
            e = float(np.mean([seg_df.loc[plan[i]["k"], "energy"] for i in range(s, s + n)]))
            if seq[blocks[t + 1][1]] != to_key("IV"):
                why.append(f"{label}: 뒤 후렴이 IV로 시작하지 않음")
            elif n < 4:
                why.append(f"{label}: {n}마디라 짧음")
            elif not (seen_chorus or jazzy):
                why.append(f"{label}: 첫 벌스는 곡 고유의 진행을 들려주는 자리")
            elif e > day_e + 0.05:
                why.append(f"{label}: 걸음 에너지가 높은 구간({e:.2f}, 평균 {day_e:.2f})이라 곧게 밀고 감")
            else:
                m = 8 if n >= 8 else 4
                seq[s + n - m:s + n] = [to_key(x) for x in MARUSA[m]]
                marusa = {"used": True, "bar": s + n - m, "bars": m, "reason":
                          f"{label}의 끝 {m}마디. " + ("두 번째 이후 벌스라 색을 바꿀 자리이고, " if seen_chorus
                                                      else "재즈풍 진행과 색이 맞고, ")
                          + f"걸음 에너지 {e:.2f}가 평균 {day_e:.2f}보다 크게 높지 않아 느긋한 그루브가 어울림. "
                            f"마지막 I7이 후렴 첫 IV로 해결됨"}
                break
    if not marusa["used"]:
        marusa["reason"] = "넣지 않음 - " + ("; ".join(why) if why else "후렴 바로 앞 벌스가 없음")

    # 3) 섹션 이음새
    for t in range(1, len(blocks)):
        kind, s, n = blocks[t]
        a, b = seq[s - 1], seq[s]
        if kind == "chorus":
            want = dominant_of(b, inv=1)
            if split_inv(a)[0] != split_inv(want)[0]:
                seq[s - 1] = want
                fixes.append(f"{s}마디 {a}→{want}: 후렴 첫 {b}로 가는 세컨더리 도미넌트(이끎음이 베이스)")
        elif is_dom7(a) and (chord_root(b) - chord_root(a)) % 12 != 5:
            seq[s - 1] = dominant_of(b)
            fixes.append(f"{s}마디 {a}→{seq[s - 1]}: 해결되지 않는 딸림7을 다음 {b}의 딸림7로")
        elif harm_func(a, scale_mode) == "D" and harm_func(b, scale_mode) == "S":
            seq[s - 1] = dominant_of(b)
            fixes.append(f"{s}마디 {a}→{seq[s - 1]}: 딸림→버금딸림 역행을 피함")

    # 4) 곡 끝: (버금딸림) - 딸림7 - 으뜸화음 정격 종지. 단조 끝맺음은 IIm7(b5) - V7 - i (단조 2-5-1)
    f_root, f_iv = parse_roman(final_rn)
    f_minor = f_iv[1] == 3
    end = [dominant_of(final_rn)]
    if blocks[-1][0] == "outro" and blocks[-1][2] >= 3:
        pd = roman_of(f_root + 2, minor=True, ext="ø7") if f_minor else roman_of(f_root + 5)
        end = [pd] + end
    seq[len(seq) - len(end):] = end
    fixes.append(f"끝맺음 {' - '.join(end)} - {final_rn}: 정격 종지")

    # 5) 단조 곡은 내추럴 마이너 다이아토닉 7th 코드로(전위 표기는 유지)
    if scale_mode == "minor":
        for i, tok in enumerate(seq):
            base, k = split_inv(tok)
            seq[i] = MINOR_DIATONIC_7.get(base, base) + (f"/{k}" if k else "")

    if intro_info:                                     # 출력·summary에는 이음새·7th 변환까지 끝난 실제 코드를 남김
        intro_info["chords"] = seq[blocks[0][1]:blocks[0][1] + intro_info["bars"]]
    names = {"intro": "인트로", "V": "A메로", "A0": "A메로(힘 뺌)", "P": "B메로", "chorus": "サビ",
             "I": "인트로 훅(전원 + 리드 리프)",
             "K": "간주(기타 솔로)", "D": "C메로", "B": "브레이크다운", "rest": "멈춤", "outro": "아웃트로"}
    lines, ci = [], 0
    for kind, s, n in blocks:
        tag = "サビ 시작" if plan[s].get("sabi") else names[kind]
        if plan[s].get("only"):
            tag = {"drums": "인트로(드럼 카운트인 뒤 기타 합류 4마디)",
                   "guitar": "인트로(기타 4마디 → 드럼·베이스 합류 4마디)",
                   "piano": "인트로(피아노 4마디 → 드럼·베이스 합류 4마디)"}.get(plan[s].get("opening"), "인트로")
        if intro_info and s == 0:
            tag += f"(랜덤 진행 {intro_info['name']}, 시드 {intro_info['seed']})"
            if kind == "chorus":
                ci += 1
        elif kind == "chorus":
            tag += (f"(록 진행 {'+'.join(chorus_used[ci]['variants'])})" if rock
                    else f"(4536251-{'+'.join(chorus_used[ci]['variants'])})")
            ci += 1
        elif rock and kind in ("V", "A0", "P", "K"):
            rk = {"A0": "V"}.get(kind, kind)
            tag += f"(록 진행 {'+'.join(rock_cycle(rk, n)[1])}" + (", 앞 8마디 느린 화성" if s in verse_info else "") + ")"
        elif s in verse_info:
            st_, rot_ = verse_info[s]
            tag += "(" + ", ".join(x for x in ("앞 8마디 느린 화성" if st_ else "", "진행 반 바퀴 돌림" if rot_ else "",
                                               "반복마다 변형") if x) + ")"
        if plan[s].get("mod"):
            tag += f"(転調 +{MOD_STEP})"
        elif plan[s + n - 1].get("mod"):
            tag += "(마지막 마디부터 転調)"
        if marusa["used"] and s <= marusa["bar"] < s + n:
            tag += f"(끝 {marusa['bars']}마디 마루사)"
        lines.append(f"{s + 1:>3}~{s + n:<3} {tag}: {' '.join(seq[s:s + n])}")
    lines.append("[이음새] " + " / ".join(fixes))
    lines.append("[마루사] " + ("사용 - " if marusa["used"] else "") + marusa["reason"])
    return seq, lines, chorus_used, marusa, intro_info


def chord_tones(rn, mode, ext):
    """로마 숫자 -> (루트 오프셋, 간격 목록). ext='9': 7th+9th, 'add9': 3화음+9th (음계에 맞는 것만)."""
    root_off, iv = parse_roman(rn)
    iv = list(iv)
    acc, numeral = re.match(r"^([b#]?)([ivIV]+)", rn).groups()
    if ext in ("7", "9") and len(iv) == 3:
        if numeral.islower():
            iv.append(10)                                   # m7
        elif numeral == "V" or (numeral == "VII" and acc == "b"):
            iv.append(10)                                   # 도미넌트 7
        else:
            iv.append(11)                                   # maj7
    if ext in ("9", "add9"):
        skip = ((numeral.upper() in ("III", "VII") and acc == "")
                or (mode == "minor" and numeral.upper() == "V" and acc == "")
                or (len(iv) >= 3 and iv[2] == 6))                 # 감·반감 화음은 9음이 음계 밖

        if not skip:
            iv.append(14)
    return root_off, iv


def voice_chord(pcs, prev, lo, hi):
    """화음 구성음(pitch class)을 lo~hi 안에서, 직전 화음과 가장 덜 움직이게 쌓는다."""
    pcs = list(dict.fromkeys(pcs))
    cands = []
    for rot in range(len(pcs)):
        order = pcs[rot:] + pcs[:rot]
        first = lo + ((order[0] - lo) % 12)
        stack = [first]
        for pc in order[1:]:
            stack.append(stack[-1] + ((pc - stack[-1]) % 12 or 12))
        while stack[-1] <= hi:
            cands.append(list(stack))
            stack = [p + 12 for p in stack]
    if not cands:
        return sorted(lo + ((pc - lo) % 12) for pc in pcs)
    if prev:
        pm = float(np.mean(prev))
        return min(cands, key=lambda c: sum(min(abs(p - q) for q in prev) for p in c) + 0.3 * abs(np.mean(c) - pm))
    mid = (lo + hi) / 2
    return min(cands, key=lambda c: abs(np.mean(c) - mid))


def gtr_voicing(pcs, target_top, prev, lo=52, hi=76):
    """
    기타 코드 보이싱: 구성음을 lo~hi 안에 쌓은 후보 중 맨 위 음이 target_top에 가깝고,
    직전 보이싱과 덜 움직이는 것. target_top을 마디마다 움직이면 맨 위 음이 선율처럼 오르내린다.
    """
    pcs = list(dict.fromkeys(pcs))[:4]
    # 음이름을 첫 음부터 원형으로 정렬해 밀집 배치로 쌓는다(정렬 안 하면 9음이 끝에 붙어 Gb3+Bb3+F4+Eb5처럼
    # 두 옥타브 가까이 벌어진 보이싱이 나오고, 그 마디만 기타가 튐 - 2026-11-21)
    pcs = sorted(pcs, key=lambda p: (p - pcs[0]) % 12)
    cands = []
    for rot in range(len(pcs)):
        order = pcs[rot:] + pcs[:rot]
        first = lo + ((order[0] - lo) % 12)
        while first <= hi:
            stack = [first]
            for pc in order[1:]:
                stack.append(stack[-1] + ((pc - stack[-1]) % 12 or 12))
            if stack[-1] <= hi:
                cands.append(stack)
            first += 12
    if not cands:
        return sorted(lo + ((pc - lo) % 12) for pc in pcs)

    def score(c):
        s = abs(c[-1] - target_top)
        if prev:
            s += 0.15 * sum(min(abs(p - q) for q in prev) for p in c)
        # 뭉친 음 피하기(2026-11-21, 1:28 '챙' 피드백): E4(64) 아래에서 온음 이내로 붙은 두 음은 탁하게 뭉치고,
        # 반음으로 붙은 두 음은 어느 음역이든 부딪친다. 다른 후보가 있으면 그쪽을 고른다.
        for a, b in zip(c, c[1:]):
            if b - a == 1:
                s += 5
            elif b - a == 2 and a < 64:
                s += 12                                  # 맨 위 음 목표에서 몇 반음 멀어지더라도 뭉침을 피함
        # 맨 아래 음이 A3(57)보다 낮으면 클린 기타 중음역이 확 두꺼워져 그 마디만 튄다(뭉침을 피하려다 생긴 1:26~1:28)
        if c[0] < 57:
            s += 1.5 * (57 - c[0])
        return s
    return min(cands, key=score)


def smoothstep(a, b, x):
    t = min(max((x - a) / max(b - a, 1e-9), 0.0), 1.0)
    return t * t * (3 - 2 * t)


# ----------------------------------------------------------------------------
# pop 곡 구성(J-pop에서 가져온 형식). 섹션 기호:
#   V  = A메로(벌스): 단계 2 -> 3          A0 = 힘을 뺀 A메로: 단계 1 -> 2 (サビ 시작 뒤 천천히 다시 쌓기)
#   P  = B메로(프리코러스): 단계 2 -> 3, 후렴 앞을 밀어 올림
#   C  = サビ(후렴): 단계 4                 C+ = 転調(키 반음 위)한 마지막 후렴
#   K  = 간주: 기타 솔로(멜로디 없음), 단계 3   D = C메로(브리지): 다른 색의 코드, 단계 2 -> 3
# intro: "normal" = 지금까지의 인트로(화음 -> 하이햇), "sabi" = サビ 시작(첫 4마디에 후렴 훅을 기타와 함께 터뜨림)
# 중후반 브레이크다운(곡을 깔고 악기를 하나씩 쌓기)은 어느 구성에도 넣지 않는다.
# ----------------------------------------------------------------------------
FORMS = {
    "basic": {"name": "기본", "intro": "normal", "sec": 120,
              "sections": [("V", 1.2), ("C", 1.0), ("V", 1.0), ("C", 1.4)]},
    "sabi": {"name": "サビ 시작(후렴 훅으로 터뜨리고 힘 뺐다가 다시 쌓기)", "intro": "sabi", "sec": 150,
             "sections": [("A0", 1.4), ("P", 0.6), ("C", 1.0), ("V", 0.9), ("P", 0.5), ("C", 1.4)]},
    "jpop": {"name": "J-pop 정석(A-B-サビ x2, 간주, C메로, 転調 마지막 サビ)", "intro": "normal", "sec": 200,
             "sections": [("V", 1.0), ("P", 0.6), ("C", 1.0), ("K", 0.4), ("V", 0.8), ("P", 0.5), ("C", 1.0),
                          ("D", 0.7), ("C+", 1.3)]},
    "rock": {"name": "록·애니송형(サビ 시작, 기타 솔로, 転調)", "intro": "sabi", "sec": 170,
             "sections": [("V", 1.0), ("P", 0.5), ("C", 1.0), ("K", 0.7), ("P", 0.5), ("C+", 1.4)]},
}
MOD_STEP = 1                     # 転調: 마지막 サビ에서 올리는 반음 수
# 시작 방식(--intro로 구성의 기본값을 바꿀 수 있음):
#   normal = 화음 4마디 -> 하이햇 합류 4마디   sabi = サビ 시작(첫 4마디 후렴 훅)
#   drums  = 드럼만 4마디 -> 기타가 들어오는 4마디 -> 전원 + 리드 훅 4마디(2026-11-21 사용자 제안)
#   guitar = 기타만 4마디 -> 드럼·베이스가 들어오는 4마디 -> 전원 + 리드 훅 4마디
#   piano  = 피아노만 4마디 -> 드럼·베이스가 들어오는 4마디 -> 전원 + 리드 훅 4마디
# --intro auto(기본, 2026-11-21 사용자 지시): 처음부터 달린 기록(첫 구간 케이던스 150 이상)만 sabi(전원이 한 번에),
#   나머지는 drums·guitar·piano 중 하나(랜덤, --intro-seed로 재현)로 한 악기씩 들어간다.
INTRO_KINDS = {"normal": "화음 → 하이햇", "sabi": "サビ 시작(전원이 한 번에)",
               "drums": "드럼 카운트인(5초 이내) → 기타 → 전원",
               "guitar": "기타 → 드럼·베이스 → 전원", "piano": "피아노 → 드럼·베이스 → 전원"}
# 한 악기씩 시작하는 인트로의 4마디 단계들: (단계, 울릴 트랙). 그 다음 4마디는 전원 + 리드 훅(섹션 I)
# 드럼 인트로는 드럼 혼자 5초를 넘지 않게(2026-11-21 사용자 지시) 드럼 단독을 4마디 격자 밖의 예비 마디
# (카운트인, DRUM_SOLO_MAX_SEC 안에 드는 1~2마디)로 빼고, 격자 첫 마디 1박에 기타가 들어온다.
INTRO_STAGES = {"drums": [(4, ("drums", "gtr", "egtr"))],
                "guitar": [(4, ("gtr", "arp")), (4, ("gtr", "arp", "drums", "bass"))],
                "piano": [(3, ("keys",)), (4, ("keys", "drums", "bass"))]}
DRUM_SOLO_MAX_SEC = 5.0
SOLO_STARTS = ("drums", "guitar", "piano")       # auto에서 한 악기씩 시작할 때 고르는 후보
RUN_START_CADENCE = 150          # 첫 구간 케이던스가 이 이상이면 '처음부터 달림'


def choose_form(day, prog, style):
    """걸음 데이터로 곡 구성을 고른다. 반환: (구성 키, 이유)."""
    if day["mean_cadence"] >= 150 or day["energy"] >= 0.8:
        return "rock", "뛴 기록(케이던스 150 이상 또는 에너지 0.8 이상)이라 サビ로 시작해 기타 솔로와 転調로 밀어붙임"
    if prog["name"] in JAZZY_PROGS:
        return "jpop", "재즈풍 진행이라 C메로와 転調가 있는 J-pop 정석 구성"
    if day["variability"] >= 0.6:
        return "sabi", "걸음 기복이 커서(변동성 0.6 이상) 후렴으로 터뜨리고 힘을 뺐다가 다시 쌓는 구성"
    return "basic", "기복이 크지 않아 기본 구성"


def phrase_grid(plan, head_n=4, tail_n=4):
    """
    pop 곡 구성용 4마디 격자(2026-11-21). 인트로는 0 또는 head_n마디, 아웃트로는 0 또는 tail_n마디,
    그 사이는 4의 배수 마디로 맞춘다. 모자라면 걸음 구간 순서를 지키며 고르게 한 마디씩 더 쓰고,
    남으면 고르게 덜어 낸다. 그래야 섹션 경계·단계 변화·템포 변화가 모두 4마디 프레이즈의 1박에 온다
    (예전에는 17마디 A메로처럼 4로 안 나눠지는 섹션 때문에 뒤가 전부 1~3마디씩 밀렸다).
    ej/en = 인트로·아웃트로 안에서의 순서와 길이(같은 마디를 두 번 쓰면 b가 겹치므로 따로 둠).
    """
    head = [pl for pl in plan if pl["role"] == "intro"]
    tail = [pl for pl in plan if pl["role"] == "outro"]
    mid = [pl for pl in plan if pl["role"] not in ("intro", "outro")]

    def fit(group, n, at_end):
        if not group:
            return []
        if len(group) >= n:
            return group[-n:] if at_end else group[:n]
        extra = [dict(group[-1] if at_end else group[0]) for _ in range(n - len(group))]
        return group + extra if at_end else extra + group
    head, tail = fit(head, head_n, False), fit(tail, tail_n, True)
    for grp in (head, tail):
        for j, pl in enumerate(grp):
            pl["ej"], pl["en"] = j, len(grp)
    if mid:
        m4 = max(4, int(round(len(mid) / 4)) * 4)
        if m4 != len(mid):
            idx = np.linspace(0, len(mid) - 1, m4).round().astype(int)
            mid = [dict(mid[i]) for i in idx]
    return head + mid + tail


def plan_bars(seg_df, roles, bars_per_seg, day, base_bpm, G, F=None):
    """
    마디마다 편곡 단계(0~4)와 템포를 정한다.
    단계는 노래 형식 틀을 따른다(F가 없으면 예전 형식: 인트로 - 벌스 - 코러스 - 벌스 - 코러스 - 브레이크다운 - 코러스).
      벌스(V): 앞 절반 2, 뒤 절반 3(쌓아 올리기)   코러스(C): 4   브레이크다운(B): 앞 절반 1, 뒤 절반 2
      pop은 F(FORMS의 곡 구성)를 받아 A0/P/K/D/C+ 섹션과 サビ 시작 인트로를 쓴다.
    걸음 데이터는 여기에 얹힌다: 구간 에너지가 하루 평균보다 높으면 +1, 낮으면 -1(형식 범위 안에서),
    뛴 구간(chorus 역할)은 4, 멈춘 구간(rest)은 1.
    F가 있으면(pop) 모든 변화를 4마디 프레이즈 단위로 맞춘다(phrase_grid): 섹션 길이는 4의 배수,
    섹션 안 단계 변화·걸음 에너지 ±1·뛴/멈춘 구간·템포는 4마디 묶음마다 한 번만 바뀐다.
    """
    plan = []
    for k, nb in enumerate(bars_per_seg):
        for b in range(nb):
            plan.append({"k": k, "b": b, "nb": nb, "role": roles[k]})
    # 구간이 적은 짧은 기록은 첫/마지막 구간이 통째로 인트로·아웃트로가 되어 수십 마디가 비므로,
    # 인트로는 앞 4마디, 아웃트로는 뒤 4마디만 남기고 나머지는 벌스로 돌린다.
    edge = 4
    for pl in plan:
        if pl["role"] == "intro" and pl["b"] >= edge:
            pl["role"] = "verse"
        elif pl["role"] == "outro" and pl["b"] < pl["nb"] - edge:
            pl["role"] = "verse"
    # 4마디 격자: pop(F)과 grid 장르(lofi·jazz, 2026-11-21 사용자 요청으로 확대)
    grid = bool(F) or bool(G.get("grid"))
    intro_kind = F.get("intro", "normal") if F else "normal"
    if grid:
        # 기본 인트로는 화음 4마디 -> 하이햇이 들어오는 4마디(하이햇이 3번째 마디가 아니라 새 프레이즈 1박에 들어옴)
        # 드럼 인트로는 드럼 4 -> +기타 4 -> 전원 4(12마디), サビ 시작은 4마디
        head_n = 4 * (len(INTRO_STAGES[intro_kind]) + 1) if intro_kind in INTRO_STAGES else \
            {"normal": 8, "sabi": 4}.get(intro_kind, 8)
        plan = phrase_grid(plan, head_n=head_n)
    total = len(plan)
    mean_e = float(day["energy"])
    mean_cad = float(day["mean_cadence"])
    if F and F.get("intro") == "sabi":                  # サビ 시작: 첫 4마디를 후렴 훅으로
        for pl in plan[:edge]:
            pl["role"], pl["sabi"] = "chorus", True

    # 형식 틀: 인트로/아웃트로(와 サビ 시작 마디) 사이 마디에 섹션을 배치
    mid = [i for i, pl in enumerate(plan) if pl["role"] not in ("intro", "outro") and not pl.get("sabi")]
    form = [("V", 1.2), ("C", 1.0), ("V", 1.0), ("C", 1.0), ("B", 0.8), ("C", 1.2)]
    if len(mid) < 24:
        form = [("V", 1.0), ("C", 1.0), ("B", 0.6), ("C", 1.0)]
    if F:
        form = F["sections"]
    elif not G.get("breakdown", True):
        # 중후반 브레이크다운(곡을 낮게 깔고 악기를 하나씩 다시 쌓는 구간) 없이: 벌스-후렴-벌스-긴 마지막 후렴
        form = [("V", 1.2), ("C", 1.0), ("V", 1.0), ("C", 1.4)] if len(mid) >= 24 else \
               [("V", 1.0), ("C", 1.0), ("V", 0.6), ("C", 1.0)]
    wsum = sum(w for _, w in form)
    edges = np.round(np.cumsum([0] + [w / wsum * len(mid) for _, w in form])).astype(int)
    if grid:
        # 섹션 길이를 4마디 단위로 나눔(최대 나머지 방식), 섹션마다 최소 4마디
        units = len(mid) // 4
        ideal = np.array([w / wsum * units for _, w in form])
        cnt = np.floor(ideal).astype(int)
        if units >= len(form):
            cnt = np.maximum(cnt, 1)
        while cnt.sum() > units:
            j = max((i for i in range(len(cnt)) if cnt[i] > 1), key=lambda i: cnt[i] - ideal[i])
            cnt[j] -= 1
        while cnt.sum() < units:
            cnt[int(np.argmax(ideal - cnt))] += 1
        edges = np.cumsum([0] + [4 * c for c in cnt])
    orig_role = [pl["role"] for pl in plan]
    section = {}
    for (name, _), a, c in zip(form, edges[:-1], edges[1:]):
        for j, i in enumerate(mid[a:c]):
            section[i] = (name, j, c - a)
    limits = {"V": (1, 3), "C": (3, 4), "B": (1, 2), "A0": (1, 2), "P": (2, 3), "K": (3, 3), "D": (2, 3),
              "C+": (3, 4)}

    ema = None
    for i, pl in enumerate(plan):
        p = i / max(total - 1, 1)
        e = float(seg_df.loc[pl["k"], "energy"])
        role, b, nb = pl["role"], pl["b"], pl["nb"]
        if pl.get("sabi"):
            level = 4
            pl["section"], pl["sec_j"], pl["sec_n"] = "C", i, edge
        elif role == "intro" and intro_kind in INTRO_STAGES and "ej" in pl:
            # 한 악기씩 시작하는 인트로(2026-11-21)
            #   drums : 드럼만 4마디 -> 기타(클린 스탭 + 오버드라이브 파워코드)가 들어오는 4마디
            #   guitar: 기타만 4마디(클린 스탭 + 16분 아르페지오) -> 드럼·베이스가 들어오는 4마디
            # -> 전원이 들어와 신스 리드가 훅 리프를 치는 4마디. 단계와 악기는 4마디 프레이즈 1박에서만 바뀐다.
            ej = pl["ej"]
            pl["opening"] = intro_kind
            n_st = 4 * len(INTRO_STAGES[intro_kind])
            if ej < n_st:
                level, pl["only"] = INTRO_STAGES[intro_kind][ej // 4]
                pl["section"] = "intro"
            else:
                level, pl["role"], pl["section"] = 4, "verse", "I"   # 인트로 훅: 전원 + 리드 훅(멜로디 대신)
                pl["sec_j"], pl["sec_n"] = ej - n_st, pl["en"] - n_st
        elif role == "intro":
            if grid:                                      # 화음만 -> (새 프레이즈 1박에) 하이햇 합류
                level = 0 if pl["ej"] < max(1, pl["en"] // 2) else 1
            else:
                ni = min(nb, edge)
                level = 0 if b < max(1, ni // 2) else 1
            pl["section"] = "intro"
        elif role == "outro":
            no = min(nb, edge)
            # 격자: 아웃트로 4마디는 같은 단계로 두고 음량만 줄임(마디마다 악기가 빠지면 프레이즈 중간에 변화가 생김)
            level = 2 if grid else int(round(3 * (1 - (b - (nb - no)) / max(no, 1))))
            pl["section"] = "outro"
        else:
            name, j, n = section[i]
            if grid:
                # 섹션 안 단계 변화도 4마디 경계에서만: 앞쪽 4마디 묶음들 / 뒤쪽 묶음들
                split = 4 * max(1, int(round(n / 8))) if n >= 8 else n
                base = {"V": 2 if j < split else 3, "C": 4, "A0": 1 if j < split else 2, "B": 1 if j < split else 2,
                        "P": 2 if (n >= 8 and j < 4) else 3, "K": 3, "D": 2 if j < split else 3, "C+": 4}[name]
                grp = range(i - j % 4, i - j % 4 + 4)          # 이 마디가 속한 4마디 프레이즈
                e = float(np.mean([seg_df.loc[plan[x]["k"], "energy"] for x in grp]))
            else:
                base = {"V": 2 if j < n / 2 else 3, "C": 4, "B": 1 if j < n / 2 else 2,
                        "A0": 1 if j < n / 2 else 2, "P": 2 if j < n / 3 else 3, "K": 3,
                        "D": 2 if j < n / 2 else 3, "C+": 4}[name]
            off = 1 if e > mean_e + 0.12 else (-1 if e < mean_e - 0.12 else 0)
            lo, hi = limits[name]
            level = int(np.clip(base + off, lo, hi))
            if F:
                # 곡 구성(FORMS)을 쓸 때는 구성이 흐름을 이끈다: 뛴 구간은 그 섹션 안에서 단계만 +1,
                # 멈춘 구간은 A메로에서만 쉬어 가고(후렴·B메로·간주·C메로는 끊지 않음).
                # 둘 다 4마디 프레이즈의 절반 넘게 차지할 때만, 프레이즈 전체에 적용
                g_roles = [orig_role[x] for x in grp]
                if g_roles.count("chorus") * 2 > len(g_roles):
                    level = int(np.clip(level + 1, lo, hi))
                if g_roles.count("rest") * 2 > len(g_roles) and name in ("V", "A0"):
                    level, pl["role"] = 1, "rest"
                elif role in ("chorus", "rest"):
                    pl["role"] = "verse"
            elif grid:
                # lofi·jazz 격자: 뛴 구간 = 단계 4, 멈춘 구간 = 단계 1도 4마디 프레이즈의 절반 넘게 차지할 때만,
                # 그 프레이즈 전체에 적용(프레이즈 중간에 갑자기 터지거나 멈추지 않게)
                g_roles = [orig_role[x] for x in grp]
                if g_roles.count("chorus") * 2 > len(g_roles):
                    level, pl["role"] = 4, "chorus"
                elif g_roles.count("rest") * 2 > len(g_roles):
                    level, pl["role"] = 1, "rest"
                elif role in ("chorus", "rest"):
                    pl["role"] = "verse"
            elif role == "chorus":
                level = 4
            elif role == "rest":
                level = 1
            if name == "C+":                                 # 転調 후렴: 후렴으로 취급 + 키 표시
                name, pl["mod"] = "C", True
            pl["section"], pl["sec_j"], pl["sec_n"] = name, j, n
        pl["level"] = level

        hold = bool(G.get("tempo_hold"))
        target = base_bpm * (1 + G["tempo_push"] * smoothstep(0.05, 0.75, p))
        cad = seg_df.loc[pl["k"], "cadence"]
        if G["tempo_push"] > 0 and cad is not None and not pd.isna(cad):
            f = (float(cad) / mean_cad) ** G.get("cadence_follow", 0.3)   # 빨리 걸은 구간은 조금 더 빠르게
            target *= max(f, 1.0) if hold else f              # hold면 느리게 걸은 구간도 늦추지 않음
        if role == "outro" and b >= nb - 2 and G["tempo_push"] > 0 and not hold:
            target *= 0.94                                    # 마지막 두 마디는 살짝 늦춤
        ema = target if ema is None else ema + 0.35 * (target - ema)
        bpm = float(np.clip(round(ema), G["bpm_range"][0], G["bpm_max"]))
        if hold and i > 0:
            bpm = max(bpm, plan[i - 1]["bpm"])                # 한 번 올라간 템포는 내려가지 않음
        pl["bpm"] = bpm
    if grid:
        # 템포도 4마디 프레이즈마다 한 번만 바꿈(프레이즈 평균, hold면 계속 오르기만 함).
        # pk = 프레이즈를 대표하는 걸음 구간(가장 많은 마디가 속한 구간): 세기·음역은 이 구간으로 정해
        # 프레이즈 중간에 걸음 구간이 바뀌어도 소리가 갑자기 달라지지 않게 한다.
        bpms = [pl["bpm"] for pl in plan]
        for i, pl in enumerate(plan):
            g = range(i - i % 4, min(i - i % 4 + 4, total))
            pl["bpm"] = float(round(np.mean([bpms[x] for x in g])))
            ks = [plan[x]["k"] for x in g]
            pl["pk"] = max(set(ks), key=ks.count)
    # 転調: 마지막 サビ 바로 앞 마디(새 키의 딸림화음)부터 끝까지 키를 MOD_STEP 반음 올림
    first_mod = next((i for i, pl in enumerate(plan) if pl.get("mod")), None)
    if first_mod is not None:
        for pl in plan[max(first_mod - 1, 0):]:
            pl["mod"] = True
    return plan


def compose_genre(seg_df, steps, day, prog, style, seed, out_path, genre, cfg=CONFIG, form="auto"):
    import pretty_midi
    G = GENRES[genre]
    P = G["programs"]
    rng = np.random.default_rng(seed + 1)

    # ---- 곡 구성(pop만): 지정이 없으면 걸음 데이터로 고름. 구성마다 곡 길이가 다름 ----
    form_key = form_why = None
    F, intro_why = None, None
    if G.get("forms"):
        form_key, form_why = (form, "직접 지정") if form in FORMS else choose_form(day, prog, style)
        cfg = dict(cfg, target_song_sec=FORMS[form_key]["sec"])
        F = dict(FORMS[form_key])
        # 시작 시드: 시작 방식(드럼/기타)과 시작 진행을 함께 정한다. 없으면 새로 뽑고 출력해 --intro-seed로 재현
        iseed = cfg.get("intro_seed")
        if iseed is None:
            iseed = int(np.random.SeedSequence().entropy % 1_000_000)
        cfg = dict(cfg, intro_seed=iseed)
        if cfg.get("intro_mode") in INTRO_KINDS:              # --intro: 구성의 시작 방식만 바꿈
            F["intro"], intro_why = cfg["intro_mode"], "직접 지정"
        else:
            # 2026-11-21 사용자 지시: 처음부터 달리는 기록만 전원이 한 번에(サビ 시작), 나머지는 드럼이나 기타가 먼저
            c0 = seg_df.loc[0]
            cad0 = float(c0["cadence"]) if pd.notna(c0["cadence"]) else 0.0
            if c0["kind"] == "walk" and cad0 >= RUN_START_CADENCE:
                F["intro"] = "sabi"
                intro_why = f"처음부터 달린 기록(첫 구간 케이던스 {cad0:.0f})이라 전원이 한 번에 들어감"
            else:
                F["intro"] = SOLO_STARTS[int(np.random.default_rng(iseed + 1).integers(len(SOLO_STARTS)))]
                first = "멈춤(케이던스 {:.0f})이라".format(cad0) if c0["kind"] == "stop" else \
                    "걷기(케이던스 {:.0f})라".format(cad0)
                who = {"drums": "드럼이", "guitar": "기타가", "piano": "피아노가"}[F["intro"]]
                intro_why = f"첫 구간이 {first} 한 악기씩 들어감 - {who} 먼저(드럼/기타/피아노는 시작 시드로 랜덤)"

    # ---- 뼈대: 템포, 조, 음계, 구조 ----
    lo_bpm, hi_bpm = G["bpm_range"]
    base_bpm = float(np.clip(round(day["mean_cadence"] * G["tempo_ratio"]), lo_bpm, hi_bpm))
    est_bpm = base_bpm * (1 + 0.6 * G["tempo_push"])
    bars_per_seg, roles = plan_structure(seg_df, style, 240.0 / est_bpm, cfg)
    plan = plan_bars(seg_df, roles, bars_per_seg, day, base_bpm, G, F)

    tonic = int(np.random.default_rng(seed + 7).integers(12))
    mode = prog["mode"]
    scale_mode = prog.get("scale", mode)
    scale_steps = MAJOR_SCALE if scale_mode == "major" else MINOR_SCALE

    def tonic_at(gb):
        """마디의 으뜸음. 転調(mod) 마디부터는 MOD_STEP 반음 위. 마지막 마디 뒤(마무리 화음)는 마지막 마디를 따름."""
        pl_ = plan[min(max(gb, 0), len(plan) - 1)]
        return (tonic + (MOD_STEP if pl_.get("mod") else 0)) % 12

    scale_pcs = {(tonic + x) % 12 for x in scale_steps}
    chords = prog["chords"]
    final_rn = prog.get("final", "i" if mode == "minor" else "I")

    # 마디별 코드: 기본은 데이터로 고른 진행을 순환(vamp는 첫 코드 유지), pop 코러스는 4536251 계열
    bar_chords = [chords[0] if style == "vamp" else chords[gb % len(chords)] for gb in range(len(plan))]
    chorus_used, harmony_lines, marusa, intro_random = [], None, None, None
    if G.get("harmony") == "functional":
        bar_chords, harmony_lines, chorus_used, marusa, intro_random = plan_pop_harmony(
            plan, prog, style, scale_mode, seg_df, day, form_key, cfg.get("intro_seed"))
    lead_breaks = interlude_bars(plan) if "lead" in G["programs"] else set()   # 신스 리드 간주 마디
    if "lead" in G["programs"]:                               # 드럼 인트로의 전원 4마디: 리드가 훅 리프
        lead_breaks |= {i for i, pl in enumerate(plan) if pl.get("section") == "I"}

    insts = {}

    def get(name, program, drum=False):
        if name not in insts:
            insts[name] = pretty_midi.Instrument(program=program, is_drum=drum, name=name)
        return insts[name]

    bar_ctx = {"only": None}                                  # 이 마디에 울릴 수 있는 트랙(드럼 인트로)

    def add(name, program, pitch, start, dur, vel, drum=False, jitter=0.008, vmax=127):
        if bar_ctx["only"] is not None and name not in bar_ctx["only"]:
            return
        st = max(0.0, start + (rng.normal(0, jitter) if jitter else 0.0))
        v = int(np.clip(vel + rng.normal(0, 4), 1, vmax))          # vmax: 사람 흔들림을 더한 뒤의 상한
        get(name, program, drum).notes.append(pretty_midi.Note(velocity=v, pitch=int(pitch), start=float(st),
                                                               end=float(st + max(dur, 0.03))))

    def cc(name, program, num, val, t, drum=False):
        get(name, program, drum).control_changes.append(
            pretty_midi.ControlChange(num, int(np.clip(val, 0, 127)), float(t)))

    def pos(t0, p, s16):
        """16분 칸 p의 실제 시각(스윙 적용)."""
        s, unit = G["swing"], G["swing_unit"]
        if unit == 16 and p % 2 == 1:
            p = p - 1 + 2 * s
        elif unit == 8 and p % 4 == 2:
            p = p - 2 + 4 * s
        return t0 + p * s16

    amps = np.abs(steps["amp"].to_numpy())
    amp_lo, amp_hi = np.percentile(amps, 10), np.percentile(amps, 90)

    def amp01(a):
        return float(np.clip((abs(a) - amp_lo) / max(amp_hi - amp_lo, 1e-6), 0, 1))

    def chord_at(gb):
        rn = bar_chords[gb] if 0 <= gb < len(bar_chords) else final_rn   # 마지막 마디 다음 = 마무리 화음
        root_off, iv = chord_tones(split_inv(rn)[0], mode, G["ext"])
        root_pc = (tonic_at(gb) + root_off) % 12
        return rn, root_pc, [(root_pc + i) % 12 for i in iv], iv

    def bass_at(gb):
        """베이스 음(pitch class): 기본형은 근음, 전위형(/1 /2 /3)은 3음·5음·7음."""
        rn = bar_chords[gb] if 0 <= gb < len(bar_chords) else final_rn
        base, inv = split_inv(rn)
        root_off, iv = parse_roman(base)
        return (tonic_at(gb) + root_off + (iv[inv] if 0 < inv < len(iv) else 0)) % 12

    def in_range(pc, lo, hi, near):
        cands = [p for p in range(lo, hi + 1) if p % 12 == pc]
        return min(cands, key=lambda p: abs(p - near)) if cands else lo + ((pc - lo) % 12)

    def upper_of(cpcs, root_pc):
        return [pc for pc in cpcs if pc != root_pc] if len(cpcs) >= 4 else cpcs

    # ---- 모티프: 벌스용 2개 + 훅(코러스)용 2개 ----
    mrng = np.random.default_rng(seed + 11)
    cells = CELLS[genre]

    def pick(kind):
        lst = cells[kind]
        return lst[int(mrng.integers(len(lst)))]
    verse = {"sparse": [pick("sparse"), pick("sparse")], "dense": [pick("dense"), pick("dense")]}
    hook = [pick("hook"), pick("hook")]
    contour_v = [0] + [int(x) for x in mrng.choice([-2, -1, 1, 2], size=7, p=[0.2, 0.3, 0.3, 0.2])]
    contour_h = [0] + [int(x) for x in mrng.choice([-2, -1, 1, 2, 3], size=7, p=[0.15, 0.25, 0.25, 0.2, 0.15])]

    mlo, mhi = G["melody_range"]
    klo, khi = G["keys_range"]
    blo, bhi = G["bass_range"]
    leg = G["legato"]

    # ---- 믹스: 리버브(91), 팬(10), 볼륨(7) ----
    mix = {"keys": (P["keys"], 65, 54, 96), "melody": (P["melody"], 60, 74, 96),
           "bass": (P["bass"], 25, 64, 104)}
    if "lead" in P:
        mix["melody"] = (P["melody"], 55, 70, 92)
        mix["lead"] = (P["lead"], 70, 58, 80)
    for extra, pan in (("pad", 40), ("arp", 88), ("brass", 80), ("mute", 30), ("solo", 72), ("air", 64)):
        if extra in P:
            mix[extra] = (P[extra], 75, pan, 84)
    if "gtr" in P:
        mix["gtr"] = (P["gtr"], 45, 28, 102)                  # 리듬 기타: 왼쪽, 리버브 적게, 잘 들리게
    if G.get("comp") == "arp":                                # 분산화음 테스트: 피아노·기타 음량을 낮춤(2026-11-21)
        mix["keys"] = (mix["keys"][0], mix["keys"][1], mix["keys"][2], 84)    # 96 -> 84 (약 -2.3dB)
        if "gtr" in mix:
            mix["gtr"] = (mix["gtr"][0], mix["gtr"][1], mix["gtr"][2], 88)    # 102 -> 88 (약 -2.6dB)
    if "egtr" in P:
        mix["egtr"] = (P["egtr"], 40, 100, 94)                # 일렉(오버드라이브): 오른쪽
    if "gsolo" in P:
        mix["gsolo"] = (P["gsolo"], 60, 64, 104)              # 간주 기타 솔로: 가운데, 앞으로
    for name, (pg, rev, pan, vol) in mix.items():
        cc(name, pg, 91, rev, 0.0)
        cc(name, pg, 10, pan, 0.0)
        cc(name, pg, 7, vol, 0.0)
    cc("drums", 0, 91, 30, 0.0, drum=True)
    cc("drums", 0, 7, 92 if genre == "lofi" else 104, 0.0, drum=True)

    solo_state = {"pitch": None, "dir": 1}

    def jazz_solo(t0, s16, cpcs, nroot_pc, energy, step_at, fade):
        """
        빠른 비밥풍 솔로(알토 색소폰). 박마다 리듬을 고른다:
        16분 4개 / 셋잇단 / 스윙 8분 / 숨 고르기 (에너지가 높을수록 16분·셋잇단이 많아짐).
        음은 음계를 따라 오르내리고, 박 첫 음은 화음 구성음, 마디 마지막 음은 다음 코드 근음에 반음으로 접근.
        """
        slo, shi = G["solo_range"]
        sp = [p for p in range(slo, shi + 1) if p % 12 in (set(cpcs) | scale_pcs)]
        ct = [p for p in sp if p % 12 in cpcs]
        cur = solo_state["pitch"] or nearest_in(ct, (slo + shi) // 2)
        events = []
        for q in range(4):
            b0 = q * 4
            r_ = rng.random()
            if r_ < 0.15 + 0.25 * energy:
                events += [(b0 + i, 1.0) for i in range(4)]
            elif r_ < 0.30 + 0.35 * energy:
                events += [(b0 + i * 4 / 3, 4 / 3) for i in range(3)]
            elif r_ < 0.92:
                events += [(b0, 2.0), (b0 + 2, 2.0)]
            else:
                events += [(b0, 3.0)]
        for e_i, (p, d) in enumerate(events):
            if e_i == len(events) - 1:
                tgt = in_range(nroot_pc, slo + 1, shi, cur)
                cur = tgt - 1
            else:
                i0 = sp.index(nearest_in(sp, cur))
                if rng.random() < 0.15:
                    solo_state["dir"] *= -1
                i1 = i0 + solo_state["dir"] * (1 if rng.random() < 0.7 else 2)
                if not 0 <= i1 < len(sp):
                    solo_state["dir"] *= -1
                    i1 = i0 + solo_state["dir"]
                cur = sp[int(np.clip(i1, 0, len(sp) - 1))]
                if abs(p % 4) < 1e-6 and ct:
                    cur = nearest_in(ct, cur)
            swung = abs(p - round(p)) < 1e-6 and int(round(p)) % 4 == 2 and d == 2.0
            t = pos(t0, int(round(p)), s16) if swung else t0 + p * s16
            st = step_at(int(p))
            vel = (72 + 22 * amp01(st["amp"]) if st is not None else 80) * (1.08 if p % 4 == 0 else 0.92)
            add("solo", P["solo"], cur, t, d * s16 * 0.92, vel * fade, jitter=0.004)
        solo_state["pitch"] = cur

    clock = 0.0
    prev_voicing = None
    # 기타 상태: 직전 보이싱, 마지막 응답 릭 마디·끝음, 릭 방향(번갈아 위/아래)
    gtr_state = {"v": None, "lick": -9, "lick_p": None, "dir": 1}
    # 섹션 경계(필인 위치): 각 섹션의 마지막 마디, 그중 다음이 후렴인 마디
    _blocks = section_blocks(plan)
    sec_end = {s + n - 1 for _, s, n in _blocks[:-1]}
    into_chorus = {s - 1 for kind, s, n in _blocks if kind == "chorus" and s > 0}
    # 다음 마디에서 단계가 바뀌는 마디. pop은 섹션 경계·단계 변화 바로 앞 마디에서만 3·4박에 무언가(필인·응답 릭)를
    # 넣는다: 3·4박에 일이 생기면 다음 1박에 반드시 코드 흐름이나 세기가 바뀐다(2026-11-21 피드백)
    lvl_end = {i for i in range(len(plan) - 1) if plan[i + 1]["level"] != plan[i]["level"]}
    lick_bars = set()
    if G.get("fills") == "sections" and "gtr" in P:
        cands = sorted(b for b in (sec_end | lvl_end)
                       if b not in into_chorus and b not in lead_breaks and plan[b]["level"] >= 2
                       and plan[b]["role"] not in ("intro", "outro", "rest") and plan[b].get("section") != "K")
        lick_bars = set(cands[1::2])                          # 변화 자리를 드럼 필인과 기타 응답 릭이 번갈아 맡음
    # 에어 레이어도 4마디 프레이즈 단위로 켜고 끈다(pop): 프레이즈 네 마디 모두 메인 멜로디가 울리는
    # A메로·B메로·C메로(단계 2 이상, 신스 리드 없음)일 때만. 마디마다 켜졌다 꺼지면 프레이즈 중간에 소리가 바뀐다.
    seg_has_steps = set(steps["seg"].unique())

    def _air_bar(x):
        q = plan[x]
        return (q["level"] >= 2 and q.get("section") in ("V", "A0", "P", "D") and x not in lead_breaks
                and q["role"] not in ("intro", "outro", "rest") and q["k"] in seg_has_steps)
    air_phrase = None
    if "air" in P and any("pk" in q for q in plan):
        air_phrase = set()
        for g0 in range(0, len(plan), 4):
            grp = range(g0, min(g0 + 4, len(plan)))
            if all(_air_bar(x) for x in grp):
                air_phrase.update(grp)
    prev_bass = (blo + bhi) // 2
    prev_mel = None
    day_energy = float(day["energy"])
    bar_starts = []

    mod_clock = None                                          # 転調이 시작되는 시각(초)
    open_t = None                                             # 모든 트랙이 처음 울릴 수 있는 시각(드럼 인트로 뒤)
    # 이어치기(2026-11-21 사용자 테스트 요청: "단 단단 끊어치는 건 드럼으로 충분하니 사이사이에 음을 넣어 이어지게"):
    # 피아노·기타 스탭 사이 빈 곳을 코드 구성음 단음으로 8분마다 채우고(위아래로 걸어 다녀 같은 음 반복 없음),
    # 끝에서 피아노·기타·베이스 음을 다음 음 직전까지 늘린다(레가토). GENRES["pop"]["connect"]로 끄고 켬
    _cv = G.get("connect")
    conn = set(_cv) if isinstance(_cv, (tuple, list, set)) else ({"bass", "keys", "gtr"} if _cv else set())
    connect = bool(conn)
    arp_comp = G.get("comp") == "arp"                     # 분산화음 반주(테스트): 피아노·기타는 1박 화음 + 단음
    gap_pad = G.get("gap_fill") == "pad"                  # 스탭 사이를 채우는 패드(테스트)
    walk = {}

    def arp_walk(name, program, tones, positions, vel):
        """정해진 16분 칸마다 화음 구성음 단음을 하나씩, 위아래로 걸어 다니며(같은 음 반복 없이) 다음 칸까지 이어 침."""
        tones = sorted(set(tones))
        if len(tones) < 2:
            return
        i, d = walk.get(name + "_arp", (0, 1))
        i = min(i, len(tones) - 1)
        for k, q in enumerate(positions):
            i += d
            if not 0 <= i < len(tones):
                d = -d
                i = min(max(i + 2 * d, 0), len(tones) - 1)
            end = positions[k + 1] if k + 1 < len(positions) else 16
            add(name, program, tones[i], pos(t0, q, s16), (end - q) * s16 * 0.95, vel * fade, jitter=0.004)
        walk[name + "_arp"] = (i, d)

    def fill_gaps(name, program, hits, tones, vel, min_gap):
        tones = sorted(set(tones))
        if len(tones) < 2:
            return
        i, d = walk.get(name, (len(tones) - 1, -1))
        i = min(i, len(tones) - 1)
        hs = sorted(set(hits)) + [16]
        for a, b in zip(hs, hs[1:]):
            if b - a < min_gap:
                continue
            for q in range(a + 2, b, 2):
                i += d
                if not 0 <= i < len(tones):
                    d = -d
                    i += 2 * d
                    i = min(max(i, 0), len(tones) - 1)
                add(name, program, tones[i], pos(t0, q, s16), (min(q + 2, b) - q) * s16 * 0.95, vel * fade, jitter=0.004)
        walk[name] = (i, d)

    # ---- 드럼 카운트인(드럼 인트로): 드럼 혼자는 DRUM_SOLO_MAX_SEC(5초) 안. 4마디 격자 밖의 예비 마디라
    #      곡의 1마디(기타가 들어오는 1박)부터 4마디 프레이즈가 그대로 맞는다. 마지막 예비 마디 3·4박은 필인 ----
    pickup_bars = 0
    if F and F.get("intro") == "drums":
        bpm0 = float(plan[0]["bpm"])
        bar0 = 240.0 / bpm0
        pickup_bars = 2 if 2 * bar0 <= DRUM_SOLO_MAX_SEC else 1
        s16p = bar0 / 16
        toms = [50, 48, 47, 45, 43, 41]
        for pb in range(pickup_bars):
            t0p = clock
            bar_starts.append((t0p, bpm0))
            groove_to = 8 if pb == pickup_bars - 1 else 16      # 마지막 마디는 3박부터 필인

            def Pd(pitch, p16, vel, t0p=t0p):
                add("drums", 0, pitch, pos(t0p, p16, s16p), 0.1, vel, True, 0.004)
            for p in (0, 3, 6, 10):
                if p < groove_to:
                    Pd(36, p, 92 if p == 0 else 76)
            for p in (4, 12):
                if p < groove_to:
                    Pd(38, p, 76)
                    Pd(39, p, 50)
            for p in range(groove_to):
                Pd(42, p, 44 if p % 4 == 0 else (32 if p % 2 == 0 else 22))
            if groove_to < 16:
                for j, p in enumerate(list(range(8, 14)) + [14, 14.5, 15, 15.5]):
                    Pd(38 if j % 2 == 0 else toms[min(j, len(toms) - 1)], p, 52 + 5 * j)
            clock += 16 * s16p

    for gb, pl in enumerate(plan):
        k, b, nb, role, L = pl["k"], pl["b"], pl["nb"], pl["role"], pl["level"]
        bpm_i = pl["bpm"]
        beat = 60.0 / bpm_i
        s16 = beat / 4
        t0 = clock
        bar_ctx["only"] = pl.get("only")
        if open_t is None and not pl.get("only"):
            open_t = t0
        bar_starts.append((t0, bpm_i))
        scale_pcs = {(tonic_at(gb) + x) % 12 for x in scale_steps}   # 転調 뒤에는 새 키의 음계
        if pl.get("mod") and mod_clock is None:
            mod_clock = t0
        pk = pl.get("pk", k)                                  # pop: 4마디 프레이즈를 대표하는 걸음 구간
        seg_energy = float(seg_df.loc[pk, "energy"])
        seg_steps = steps[steps["seg"] == k]
        nst = len(seg_steps)
        reg = float(np.clip((float(seg_df.loc[pk, "stride"]) - 0.5) / 0.4, 0, 1))
        variant = (gb // 8) % 2
        nxt = plan[gb + 1] if gb + 1 < len(plan) else None
        prv = plan[gb - 1] if gb > 0 else None
        phrase_end = gb % 4 == 3
        big_end = gb % 8 == 7
        build = nxt is not None and nxt["level"] >= 3 and nxt["level"] > L
        level_up = prv is not None and L > prv["level"] and L >= 2
        no = min(nb, 4)                                       # 아웃트로는 구간의 마지막 4마디(plan_bars)
        oj, on_ = (pl["ej"], pl["en"]) if "ej" in pl else (b - (nb - no), no)
        fade = 1.0 - 0.5 * (oj / max(on_ - 1, 1)) if role == "outro" else 1.0
        # 격자 장르: 코드는 마디 1박에서만 바뀐다. 다음 코드를 4박 뒷박(16분 14번째)에 당겨 치지 않음(2026-11-21).
        # 베이스의 반음 접근음(다음 근음 바로 앞 음)은 1박을 가리키는 음이라 남긴다.
        antic = not (G.get("grid") or G.get("forms"))
        # 2마디마다 같은 패턴 -> 반복감. pop은 프레이즈 안에서 A-B-A-B(2마디 패턴 반복)로 두고 새 패턴 쌍은
        # 다음 4마디 프레이즈 1박에서 시작(예전 A-A-B-B는 프레이즈 3번째 마디에서 패턴이 바뀜)
        pkey = (gb // 4) * 2 + gb % 2 if (G.get("grid") or G.get("forms")) else gb // 2
        prng = np.random.default_rng(seed * 7919 + pkey * 31 + L)
        solo_bar = ("solo" in P and L >= 4 and (gb // 4) % 2 == 0
                    and role not in ("intro", "outro", "rest"))
        # 댄스 그루브(2026-11-21, r-906·사카낙션식 댄스 록 참고): 후렴·サビ 시작·인트로 훅(전원)의 단계 3~4 마디는
        # (걸음 에너지가 낮아 단계 3이 된 후렴도 같은 비트로, 후렴 안에서 비트 성격이 바뀌지 않게)
        # 4분 킥 하우스 비트 + 뒷박 베이스. 섹션 단위라 비트는 섹션 첫 1박에서만 바뀐다.
        dance_bar = (bool(G.get("dance")) and L >= 3 and role not in ("intro", "outro", "rest")
                     and (pl.get("section") in ("C", "I") or bool(pl.get("sabi"))))

        # pop 브레이크다운: 악기가 하나씩 들어와 화음을 쌓는 구간(그동안 화음 고정)
        stack = (bool(G.get("stack_build")) and pl.get("section") == "B"
                 and role not in ("chorus", "intro", "outro"))
        if stack:
            sj, sn = pl["sec_j"], pl["sec_n"]
            # 화음은 고정, 단 화성 규칙을 쓰면 마지막 마디는 자기 코드(후렴 앞 세컨더리 도미넌트)
            own_last = G.get("harmony") == "functional"
            cur_i = gb if (own_last and sj == sn - 1) else gb - sj
            nxt_i = gb + 1 if sj >= (sn - 2 if own_last else sn - 1) else gb - sj
        else:
            cur_i, nxt_i = gb, gb + 1
        rn, root_pc, cpcs, iv = chord_at(cur_i)
        _, nroot_pc, ncpcs, _ = chord_at(nxt_i)
        bass_pc, nbass_pc = bass_at(cur_i), bass_at(nxt_i)
        # 전위 화음이면 베이스 음은 반주 윗성부에서 빼서 겹치지 않게(특히 이끎음 중복 방지)
        vc = voice_chord(upper_of(cpcs, bass_pc), prev_voicing, klo, khi)
        prev_voicing = vc

        def nxt_vc():
            return voice_chord(upper_of(ncpcs, nbass_pc), vc, klo, khi)

        def step_at(p16):
            if not nst:
                return None
            f = (b * 16 + p16) / (nb * 16)
            return seg_steps.iloc[min(int(f * nst), nst - 1)]

        def hit(notes, p16, d16, vel, name="keys", program=None, roll=0.012):
            st = pos(t0, p16, s16)
            for j, pitch in enumerate(notes):
                add(name, program if program is not None else P["keys"], pitch, st + j * roll,
                    d16 * s16 * leg, (vel - 2 * j) * fade)

        # ================= 악기 쌓기 (pop 브레이크다운) =================
        # 피아노 근음 -> 뮤트 기타 3음 -> 패드 5음 -> 기타 9음 -> 베이스·하이햇, 마지막 마디는 스네어 롤
        if stack:
            stage = min(4, int(sj * 5 / max(sn, 1)))
            rm = in_range(root_pc, 48, 59, 52)
            tones = [rm, in_range(cpcs[1], rm + 1, rm + 12, rm + 4), in_range(cpcs[2], rm + 5, rm + 16, rm + 7),
                     in_range(cpcs[3] if len(cpcs) > 3 else root_pc, rm + 10, rm + 26, rm + 14)]
            sv = 58 + 4 * stage
            for p16, d16 in ((0, 3), (3, 3), (6, 2), (10, 3), (13, 3)):
                add("keys", P["keys"], tones[0], pos(t0, p16, s16), d16 * s16 * 0.9, sv)
            add("keys", P["keys"], tones[0] - 12, t0, 6 * s16, sv - 10)
            if stage >= 1:
                mask = [1, 0, 1, 1, 0, 1, 1, 0, 1, 0, 1, 1, 0, 1, 1, 0]
                for p in range(16):
                    if mask[p]:
                        add("mute", P["mute"], tones[1], pos(t0, p, s16), s16 * 0.5,
                            50 if p % 4 == 0 else 38, jitter=0.003)
            if stage >= 2:
                add("pad", P["pad"], tones[2], t0, 16 * s16 * 0.99, 46 + 4 * stage, jitter=0)
            if stage >= 3:
                for p16, d16 in ((0, 3), (3, 3), (6, 3), (9, 3), (12, 4)):
                    add("arp", P["arp"], tones[3], pos(t0, p16, s16), d16 * s16 * 0.85, 58)
                for p in range(0, 16, 2):
                    add("drums", 0, 42, pos(t0, p, s16), 0.05, 26 + 4 * stage, True, 0.004)
            if stage >= 4:
                r = in_range(bass_pc, blo, bhi, prev_bass)
                for p16, d16 in ((0, 6), (10, 6)):
                    add("bass", P["bass"], r, pos(t0, p16, s16), d16 * s16 * leg, 72)
                prev_bass = r
            if sj == sn - 1:
                for p in range(8, 16):
                    add("drums", 0, 38, pos(t0, p, s16), 0.1, 40 + 7 * (p - 8), True, 0.003)
                for p in (14.5, 15.5):
                    add("drums", 0, 38, t0 + p * s16, 0.1, 90, True, 0.003)
            clock += 16 * s16
            continue

        # ================= 화음 반주 =================
        kv = 44 + 5 * L + 8 * seg_energy
        if genre == "lofi":
            if L == 0:
                pat = [(0, 16)]
            elif L == 1:
                pat = [[(0, 8), (8, 8)], [(0, 16)]][variant]
            elif L == 2:
                pats = [[(0, 6), (10, 6)], [(0, 4), (6, 10)], [(0, 10), (14, 2)], [(0, 14)]]
                pat = pats[int(prng.integers(len(pats)))]
            else:
                pats = [[(0, 3), (3, 3), (6, 4), (10, 2), (14, 2)], [(0, 2), (4, 4), (10, 4), (14, 2)],
                        [(2, 4), (6, 2), (8, 6), (14, 2)]]
                pat = pats[int(prng.integers(len(pats)))]
            for p16, d16 in pat:
                hit(nxt_vc() if (p16 == 14 and antic) else vc, p16, d16, kv)
            if L >= 4:
                for pitch in vc:
                    add("pad", P["pad"], pitch, t0, 16 * s16 * 0.99, 36 * fade, jitter=0)
                tones = vc + [vc[0] + 12]
                order = [0, 1, 2, 3, 2, 1, 0, 1] if variant == 0 else [3, 2, 1, 0, 1, 2, 3, 2]
                for q in range(8):
                    add("arp", P["arp"], tones[order[q] % len(tones)] + 12, pos(t0, 2 * q, s16),
                        2 * s16 * 0.8, 30 * fade)
        elif genre == "jazz":
            if L == 0:
                pat = [(0, 16)]
            elif L == 1:
                pat = [(0, 6), (8, 6)]
            elif L == 2:
                pats = [[(0, 3), (6, 2)], [(2, 2), (10, 2)], [(0, 2), (6, 2), (12, 2)], [(6, 2), (14, 2)]]
                pat = pats[int(prng.integers(len(pats)))]
            else:
                pats = [[(0, 2), (6, 2), (10, 2), (14, 2)], [(2, 2), (6, 2), (12, 2), (14, 2)],
                        [(0, 3), (4, 2), (10, 2), (14, 2)], [(0, 2), (2, 2), (8, 2), (14, 2)]]
                pat = pats[int(prng.integers(len(pats)))]
            for p16, d16 in pat:
                hit(nxt_vc() if (p16 == 14 and L >= 3 and antic) else vc, p16, d16, kv + 6)
            if L >= 4 and not solo_bar:                    # 클라이맥스: 브라스 스탭(솔로와 번갈아)
                for p16 in ((6, 14) if variant == 0 else (2, 10)):
                    hit([p + 12 for p in (nxt_vc() if (p16 == 14 and antic) else vc)], p16, 2, 76, name="brass",
                        program=P["brass"], roll=0.004)
        else:  # pop: 일정한 펄스 대신 16분 당김음 피아노 + 뮤트 기타 커팅
            lh = in_range(bass_pc, 40, 51, 45)              # 피아노 왼손 = 베이스 음(전위면 3·5·7음)
            if arp_comp:
                # 분산화음 반주(2026-11-21 테스트): 화음은 1박에 한 번 쳐서 마디 내내 울리고, 2·3·4박은 화음 구성음
                # 단음이 위아래로 걸어 다님(같은 화음을 다시 치는 '단 단단'은 드럼에 맡김). 기타는 그 사이 뒷박에 피킹
                pat = [(0, 16)]
            elif L == 0:
                pat = [(0, 16)]
            elif L == 1:
                pat = [[(0, 6), (10, 6)], [(0, 3), (6, 10)]][variant]
            else:
                # 모든 패턴이 1박(16분 0)에서 시작해 코드가 바뀌는 순간을 분명히 친다
                pats = [[(0, 3), (3, 3), (6, 2), (10, 3), (13, 3)], [(0, 2), (3, 2), (6, 4), (11, 2), (14, 2)],
                        [(0, 2), (4, 3), (7, 3), (12, 4)], [(0, 3), (3, 3), (8, 2), (11, 3), (14, 2)]]
                pat = pats[int(prng.integers(len(pats)))]
            for p16, d16 in pat:
                notes = nxt_vc() if (p16 == 14 and antic) else vc
                hit(notes, p16, d16 * (0.8 if L >= 2 else 1.0), kv + (8 if p16 % 4 == 0 else 0), roll=0.004)
                if L >= 4:
                    hit([notes[-1] + 12], p16, d16 * 0.8, kv - 6)
            if arp_comp and L >= 2:                         # 2·3·4박: 화음 구성음 단음(분산화음)
                arp_walk("keys", P["keys"], sorted(vc) + [sorted(vc)[0] + 12], (4, 8, 12), kv - 10)
            elif "keys" in conn and 2 <= L <= 3:            # 스탭 사이 빈 곳을 코드 구성음으로 이어 줌(A·B·C메로)
                fill_gaps("keys", P["keys"], [p for p, _ in pat], vc, kv - 16, 3)
            if gap_pad and L >= 2 and not arp_comp:
                # 스탭 사이 패드: 같은 화음을 마디 내내 깔고, 신스 엔진이 피아노·기타 화음이 칠 때마다 눌렀다가 틈에서 올림
                for pitch in vc:
                    add("gapfill", 89, pitch, t0, 16 * s16 * 0.99, (46 + 3 * L) * fade, jitter=0)
            for p16, d16 in (((0, 16),) if (arp_comp or L < 1) else ((0, 6), (10, 6))):
                add("keys", P["keys"], lh, pos(t0, p16, s16), d16 * s16 * leg, (kv - 4) * fade)
            # ---- 클린 기타 코드 스탭: 한 마디에 2~3번만, 맨 위 음이 선율처럼 움직이게 (2026-11-19 개편) ----
            # 예전처럼 같은 보이싱을 8·16분으로 계속 긁으면 같은 음만 '챙챙챙챙' 반복된다. 그래서
            #   - 보이싱은 맨 위 음이 8마디에 걸쳐 오르내리는 목표 음에 가깝게 고른다(gtr_voicing).
            #   - 두 번째 스탭은 위 음을 음계에서 한 칸 올린 겹음(서스·이웃음), 세 번째에 원래 화음으로 돌아온다.
            #   - 리듬은 2마디마다 바뀌고, 후렴은 마디 끝에서 다음 코드를 당겨 친다.
            # 멜로디가 쉬는 틈의 '응답 릭'은 멜로디를 만든 뒤(아래 기타 응답 릭)에 넣는다.
            if "gtr" in P and L >= 1:
                target_top = 70 + 4 * np.sin(gb * np.pi / 4)
                gv = gtr_voicing(upper_of(cpcs, bass_pc), target_top, gtr_state["v"])
                gtr_state["v"] = gv
                gvel = 62 + 8 * seg_energy

                def stab(notes, p16, d16, vel):
                    # 세기 상한 74: 첫 스탭 액센트 + 사람 흔들림이 겹쳐 한 번씩 튀던 것(1:28, 세기 79)을 막음
                    st = pos(t0, p16, s16)
                    for j, pitch in enumerate(notes):
                        add("gtr", P["gtr"], pitch, st + j * 0.007, max(d16 * s16 * 0.85 - j * 0.007, 0.05),
                            (vel - 3 * j) * fade, jitter=0.002, vmax=74)

                if L == 1:
                    stab(gv, 0, 14, gvel - 8)                  # 한 번 울리게 둠
                elif arp_comp:
                    # 분산화음 반주: 1박에 한 번 긁어 마디 내내 울리고, 단계 2~3은 8분 뒷박(2·6·10·14)에 단음 피킹.
                    # 피아노(4·8·12)와 번갈아 8분 흐름을 만든다. 후렴(단계 4)은 16분 아르페지오 기타가 있어 긁기만.
                    stab(gv, 0, 15, gvel)
                    if L <= 3:
                        picks = (2, 6, 10, 14) if gb not in lick_bars else (2, 6)   # 응답 릭 자리(3·4박)는 비움
                        top = gv[-1]
                        up = next((p for p in range(top + 1, top + 4) if p % 12 in scale_pcs), top)
                        arp_walk("gtr", P["gtr"], sorted(set(gv + [up])), picks, gvel - 12)
                else:
                    # 첫 스탭은 늘 1박(코드가 바뀌는 자리), 마지막 스탭은 4박 앞까지(4박 뒷박 당김 없음)
                    rhythms = [[(0, 3), (8, 1), (11, 3)], [(0, 3), (6, 2), (12, 2)],
                               [(0, 2), (6, 3), (10, 2)], [(0, 2), (7, 1), (10, 4)]]
                    rh = rhythms[pkey % len(rhythms)]
                    top = gv[-1]
                    up = next((p for p in range(top + 1, top + 4) if p % 12 in scale_pcs), top)
                    sus = [gv[-2], up] if len(gv) >= 2 else [up]
                    for i, (p16, d16) in enumerate(rh):
                        stab(sus if i == 1 else gv, p16, d16, gvel + (2 if i == 0 else 0))   # 첫 스탭 액센트 +6 -> +2
                    if "gtr" in conn and L <= 3 and gb not in lick_bars and not arp_comp:   # 기타도 스탭 사이를 단음으로
                        fill_gaps("gtr", P["gtr"], [p for p, _ in rh], gv, gvel - 14, 4)
            # ---- 일렉 기타(오버드라이브): 후렴에서만. 파워코드를 1박에 쳐서 한 마디 내내 울림 ----
            # (예전 팜뮤트 8분 칩·당김 연타는 같은 음 반복이라 뺐고, 4박 뒷박에 다음 코드를 당겨 치던 것도
            #  '3·4박에 뭔가 일어난다'는 피드백으로 뺐다 - 2026-11-21)
            if "egtr" in P and L >= 4:
                r0 = in_range(root_pc, 40, 52, 46)
                power = [r0, r0 + (iv[2] if len(iv) > 2 else 7), r0 + 12]
                for j, pitch in enumerate(power):
                    add("egtr", P["egtr"], pitch, t0 + j * 0.006, 16 * s16 * 0.97, (74 - 3 * j) * fade, jitter=0.002)
            if L >= 3:
                for pitch in vc:
                    add("pad", P["pad"], pitch + 12, t0, 16 * s16 * 0.99, (30 + 5 * L) * fade, jitter=0)
            if L >= 4:                                      # 기타 16분 아르페지오(3개씩 묶음)
                tones = sorted(vc + [vc[0] + 12])
                order = [0, 2, 4, 1, 3, 4, 0, 2, 4, 1, 3, 4, 2, 4, 3, 1]
                for q in range(16):
                    add("arp", P["arp"], tones[order[q] % len(tones)] + 12, pos(t0, q, s16), s16 * 0.9,
                        (44 if q % 3 == 0 else 34) * fade)

        # ================= 베이스 =================
        r = in_range(bass_pc, blo, bhi, prev_bass)
        nr = in_range(nbass_pc, blo, bhi, r)
        bv = (64 + 4 * L) * fade
        B = lambda pitch, p16, d16, v=bv: add("bass", P["bass"], pitch, pos(t0, p16, s16), d16 * s16 * leg, v)
        if L >= 1:
            if genre == "lofi":
                if L == 1:
                    B(r, 0, 12)
                else:
                    B(r, 0, 6)
                    B(r + 7 if (r + 7 <= bhi and prng.random() < 0.4) else r, 10, 3, bv - 8)
                    if L >= 3:
                        B(r + 12, 7, 1, bv - 14)
                    if prng.random() < 0.6 or L >= 4:
                        B(nr + (-1 if prng.random() < 0.6 else 2), 14, 2, bv - 10)
            elif genre == "jazz":
                if L == 1:                                   # 투 필(2분음표)
                    B(r, 0, 7)
                    B(in_range(cpcs[2], blo, bhi, r + 7), 8, 7)
                else:                                        # 워킹 베이스
                    tones = [r, in_range(cpcs[1], blo, bhi, r + 4), in_range(cpcs[2], blo, bhi, r + 7)]
                    line = [tones[0], tones[int(prng.integers(1, 3))], tones[int(prng.integers(1, 3))],
                            nr + (1 if prng.random() < 0.5 else -1)]
                    for q, pitch in enumerate(line):
                        skip = L >= 4 and q == 3 and prng.random() < 0.5
                        B(pitch, q * 4, 2 if skip else 3.6, bv + (8 if q == 0 else 0))
                        if skip:                             # 8분 '스킵' 음
                            B(pitch + (2 if nr > pitch else -2), q * 4 + 2, 2, bv - 10)
            else:  # pop: 16분 싱코페이션 베이스
                fifth = in_range((root_pc + 7) % 12, blo, bhi, r + 7)
                appr = nr - 1 if nr > r else nr + 1
                if L == 1:
                    for p16, d16 in ((0, 6), (10, 6)):
                        B(r, p16, d16)
                elif L == 2:
                    for p16, d16, pitch in ((0, 3, r), (3, 1, r + 12), (6, 2, r), (8, 3, r), (11, 1, r + 12),
                                            (14, 2, r)):
                        B(pitch, p16, d16, bv - (10 if pitch != r else 0))
                elif dance_bar:
                    # 댄스 그루브: 1박에 근음을 짧게(코드가 바뀌는 자리) 찍고 나머지는 8분 뒷박에.
                    # 4분 킥과 엇갈려 저음이 겹치지 않고, 근음·옥타브·5음을 오가 같은 음만 반복하지 않는다.
                    line = [(0, 1, r), (2, 2, r), (6, 2, r + 12), (10, 2, fifth),
                            (14, 1, r + 12 if variant else fifth), (15, 1, appr)]
                    for p16, d16, pitch in line:
                        B(pitch, p16, d16 * 0.9, bv + (4 if p16 in (0, 2) else -4))
                else:
                    line = [(0, 2, r), (3, 1, r + 12), (4, 2, r), (6, 2, fifth), (8, 2, r), (10, 1, r + 12),
                            (11, 2, r), (14, 1, fifth if variant else r), (15, 1, appr)]
                    for p16, d16, pitch in line:
                        B(pitch, p16, d16 * 0.9, bv + (6 if p16 % 4 == 0 else -6))
        prev_bass = r

        # ================= 드럼 =================
        ds = 0.78 + 0.07 * L

        def D(pitch, p16, vel, lag=0.0):
            add("drums", 0, pitch, pos(t0, p16, s16) + lag, 0.1, vel * fade * ds, True, 0.004)

        def hat_vel(p16, base):
            st = step_at(p16)
            return base * (0.75 + 0.5 * amp01(st["amp"])) if st is not None else base

        fill_from = 16
        if G.get("fills") == "sections":
            # pop: 필인은 다음 마디에서 무언가 바뀔 때만 - 섹션 경계는 3·4박, 섹션 안 단계 변화는 4박만,
            # 후렴 진입은 스네어 롤. 기타 응답 릭이 맡은 마디(lick_bars)는 드럼이 비켜 줌.
            # (예전의 '16마디마다 필인'은 다음 1박에 아무 변화가 없어 프레이즈 중간에 뭔가 터지는 느낌이라 뺐다)
            build = gb in into_chorus and L < 4
            if not build and L >= 2 and gb not in lick_bars:
                if gb in sec_end:
                    fill_from = 8
                elif gb in lvl_end:
                    fill_from = 12
        else:
            if phrase_end and L >= 2 and not build:
                fill_from = 8 if big_end else 12
        if build:
            fill_from = 8
        entry = ((prv is not None and prv.get("only") and pl.get("only") != prv.get("only"))
                 or (gb == 0 and pickup_bars > 0))                  # 카운트인 뒤 곡 1마디(기타 합류)
        if level_up or entry:
            D(49, 0, 84)                                     # 단계가 오르거나 드럼 인트로에서 악기가 들어오면 크래시

        if genre == "lofi" and L >= 1:
            kicks = [0] if L == 1 else [0, 10] + ([7] if (L >= 3 or prng.random() < 0.35) else [])
            for p in kicks:
                if p < fill_from:
                    D(36, p, 78 if p == 0 else 64)
            back = 37 if L == 1 else 38                      # 단계 1은 림샷
            for p in (4, 12):
                if p < fill_from:
                    D(back, p, 62 if L > 1 else 50, lag=0.018)
                    if L >= 4:
                        D(39, p, 42, lag=0.022)              # 클랩 겹치기
            for p in range(0, min(16, fill_from), 2):
                pitch = 46 if (L >= 3 and p == 14 and variant == 1) else 42
                D(pitch, p, hat_vel(p, 44 if p % 4 == 0 else 30))
            if L >= 2:
                for p in range(1, min(16, fill_from), 2):
                    if prng.random() < (0.22 + 0.08 * L):
                        D(42, p, 18)
            if L >= 3:
                for p in range(0, min(16, fill_from)):
                    D(82, p, 20 + (8 if p % 4 == 2 else 0))   # 셰이커
        elif genre == "jazz" and L >= 1:
            if L == 1:
                for p in (0, 4, 8, 12):
                    D(51, p, 50)
                for p in (4, 12):
                    D(44, p, 44)
            else:
                ride = [(0, 66), (4, 56), (6, 40), (8, 64), (12, 56), (14, 40)]
                if L >= 4 and variant == 1:
                    ride += [(10, 34)]
                for p, v in ride:
                    if p < fill_from:
                        D(51, p, v + 3 * L)
                for p in (4, 12):
                    D(44, p, 46)
                for p in (0, 8):
                    if p < fill_from:
                        D(36, p, 22)
                comp_p = 0.25 + 0.12 * (L - 2)
                for p in (2, 6, 10, 14):
                    if p < fill_from and prng.random() < comp_p:
                        D(38, p, 26 + 10 * prng.random() + 4 * L)
                bomb_ok = (gb in sec_end or gb in lvl_end) if G.get("grid") else prng.random() < 0.4
                if L >= 3 and bomb_ok and fill_from > 14:
                    D(36, 14, 60)                            # '폭탄' 킥(격자: 다음 1박에 변화가 있을 때만)
        elif genre == "pop" and dance_bar:
            # 하우스(four-on-the-floor): 매 박 킥, 2·4박 스네어 + 클랩, 8분 뒷박 오픈 하이햇('츠'),
            # 그 사이 16분 클로즈 하이햇은 작게. 킥이 매 박이라 패드·베이스 덕킹이 박마다 펌핑한다.
            for p in (0, 4, 8, 12):
                if p < fill_from:
                    D(36, p, 96 if p == 0 else 90)
            for p in (4, 12):
                if p < fill_from:
                    D(38, p, 80)
                    D(39, p, 60)
            for p in (2, 6, 10, 14):
                if p < fill_from:
                    D(46, p, hat_vel(p, 50))
            for p in range(1, min(16, fill_from), 2):
                D(42, p, hat_vel(p, 24))
        elif genre == "pop" and L >= 1:
            # 박자 쪼개기: 당김 킥, 16분 하이햇, 고스트 스네어, 32분 하이햇 롤, 16분 뒷박 탬버린
            if L == 1:
                kicks, snares = [0, 10], []                  # 스네어 대신 2·4박 림샷(아래)
            elif L == 2:
                kicks, snares = ([0, 6, 10] if variant else [0, 3, 8, 10]), [4, 12]
            elif L == 3:
                kicks, snares = ([0, 3, 6, 10] if variant == 0 else [0, 6, 8, 11, 14]), [4, 12]
            else:
                kicks, snares = ([0, 3, 6, 8, 10, 14] if variant == 0 else [0, 6, 8, 11, 13]), [4, 12]
            for p in kicks:                                  # 킥은 베이스에 덮이지 않게 조금 세게(84/70 -> 94/78, 2026-11-21)
                if p < fill_from:
                    D(36, p, 94 if p % 4 == 0 else 78)
            for p in snares:
                if p < fill_from:
                    D(38, p, 78)
                    if L >= 3:
                        D(39, p, 56)
            if L == 1:                                       # 단계 1: 2·4박 림샷(사이드스틱)으로 박이 느껴지게
                for p in (4, 12):
                    if p < fill_from:
                        D(37, p, 62, lag=0.006)
            if L >= 2:
                for p in ((7, 9, 15) if L >= 3 else (7, 15)):
                    if p < fill_from and prng.random() < 0.6:
                        D(38, p, 22)
            hstep = 2 if L == 1 else 1
            opens = (14,) if variant == 0 else (6, 14)
            for p in range(0, min(16, fill_from), hstep):
                base = 48 if p % 4 == 0 else (36 if p % 2 == 0 else 26)
                D(46 if (L >= 3 and p in opens) else 42, p, hat_vel(p, base))
            # 셰이커(마라카스 같은 소리)와 16분 뒷박 탬버린은 뺐다(2026-11-19 사용자 요청)
            if L >= 3 and gb % 2 == 1 and fill_from >= 16 and G.get("fills") != "sections":
                for p in (12.5, 13.5, 14.5, 15.5):           # 32분 하이햇 롤(fills="sections"면 안 씀)
                    D(42, p, 22 + 6 * (p - 12))

        # ---- 필인 / 빌드업 ----
        if build and L >= 1:
            for p in range(8, 16):                           # 스네어 롤 크레셴도
                D(38, p, 40 + 6 * (p - 8))
        elif fill_from < 16:
            toms = [50, 48, 47, 45, 43, 41]
            if genre == "jazz":
                fpos = list(range(fill_from, 16, 2))
            elif genre == "pop":
                fpos = list(range(fill_from, 14)) + [14, 14.5, 15, 15.5]   # 마지막 박은 32분
            else:
                fpos = list(range(fill_from, 16))
            for j, p in enumerate(fpos):
                pitch = 38 if (j % 2 == 0 and not big_end) else toms[min(j, len(toms) - 1)]
                D(pitch, p, 50 + 5 * j)

        # ================= 재즈 솔로 (최고 단계, 4마디씩 기타와 주고받기) =================
        if solo_bar:
            jazz_solo(t0, s16, cpcs, nroot_pc, seg_energy, step_at, fade)

        # ================= 멜로디 =================
        mel_cover, lead_on = 0.0, False                       # 이 마디에서 메인 멜로디가 울린 시간(초), 리드 유무
        mel_spans = []                                        # 메인 멜로디가 차지한 16분 칸 (시작, 끝)
        gtr_solo_bar = pl.get("section") == "K" and "gsolo" in P   # 간주: 멜로디 대신 기타 솔로
        if L >= 1 and role not in ("rest", "intro") and nst and not solo_bar and not gtr_solo_bar:
            ph = gb % 4
            is_break = gb in lead_breaks                      # 간주: 신스 리드 혼자 훅 리프
            use_hook = L >= 4 or role == "chorus" or is_break
            if use_hook:
                cellset, cont0, reg_shift = hook, contour_h, 5
            else:
                cellset, cont0, reg_shift = verse["dense" if L >= 3 else "sparse"], contour_v, 0
            if is_break:
                cell, shift, cont = cellset[gb % 2], 0, cont0
            elif L == 1 and ph in (1, 3):
                cell, shift, cont = [], 0, cont0
            elif ph == 0:
                cell, shift, cont = cellset[0], 0, cont0
            elif ph == 1:
                cell, shift, cont = cellset[0], (2 if seg_energy >= day_energy else -2), cont0
            elif ph == 2:
                cell, shift, cont = cellset[1], 1, [-c for c in cont0]
            elif gb in lick_bars:                             # 프레이즈 끝: 3박에서 멈추고 기타가 3·4박에 대답
                cell, shift, cont = [(0, 4), (4, 4)], 0, [0, -1]
            else:
                cell = [(0, 4), (6, 10)] if L >= 2 and role != "outro" else []
                shift, cont = 0, [0, -1]
            allowed_pcs = set(cpcs) | {s for s in scale_pcs
                                       if all(min((s - c) % 12, (c - s) % 12) >= 2 for c in cpcs)}
            allowed = [p for p in range(mlo, mhi + 1) if p % 12 in allowed_pcs]
            # 전위 화음의 베이스 음(예: E7/G#의 G#)은 멜로디 강박에서 겹치지 않게 뺌
            ctones = [p for p in allowed if p % 12 in cpcs and (p % 12 != bass_pc or bass_pc == root_pc)]
            target = mlo + reg * (mhi - mlo - 9) + shift * 2 + reg_shift
            if prev_mel is not None:
                target = 0.5 * target + 0.5 * prev_mel
            idx = allowed.index(nearest_in(ctones, target)) if ctones else len(allowed) // 2
            for j, (p16, d16) in enumerate(cell):
                if j > 0:
                    idx = int(np.clip(idx + cont[j % len(cont)], 0, len(allowed) - 1))
                pitch = allowed[idx]
                if (p16 % 8 == 0 or d16 >= 6 or j == len(cell) - 1) and ctones:
                    pitch = nearest_in(ctones, pitch)
                    idx = allowed.index(pitch)
                prev_mel = pitch
                st = step_at(p16)
                vel = (58 + 30 * amp01(st["amp"]) if st is not None else 66) * (0.8 + 0.06 * L)
                t_n, d_n = pos(t0, p16, s16), d16 * s16 * leg
                if is_break:
                    lead_on = True
                    add("lead", P["lead"], pitch if pitch <= 81 else pitch - 12, t_n, d_n, vel * fade)
                    continue
                mel_cover += d_n
                mel_spans.append((p16, p16 + d16))
                add("melody", P["melody"], pitch, t_n, d_n, vel * fade)
                if use_hook and "lead" in P:                   # 후렴: 신스 리드가 옥타브 위로 겹쳐 강조
                    lead_on = True                             # 단, A5(81)를 넘으면 '삐' 소리가 나서 같은 옥타브로
                    add("lead", P["lead"], pitch + 12 if pitch + 12 <= 81 else pitch, t_n, d_n, vel * 0.7 * fade)

        # ================= 간주 기타 솔로 (J-pop 구성의 K 섹션) =================
        # 오버드라이브 기타가 한 마디를 채우는 프레이즈. 4마디 단위로 오르는 아치(앞 두 마디 위로, 뒤 두 마디 아래로),
        # 박 첫 음은 코드 구성음, 마디 마지막 음은 다음 코드 구성음, 프레이즈 첫 음은 반음 아래에서 미끄러짐.
        if gtr_solo_bar:
            srng = np.random.default_rng(seed * 977 + gb)
            pent = {(tonic_at(gb) + x) % 12
                    for x in ((0, 2, 4, 7, 9) if scale_mode == "major" else (0, 3, 5, 7, 10))}
            pool = [p for p in range(62, 91) if p % 12 in pent | set(cpcs)]
            ct = [p for p in pool if p % 12 in cpcs]
            nct = [p for p in pool if p % 12 in ncpcs] or ct
            rhythms = [[2, 1, 1, 2, 2, 1, 1, 2, 4], [1, 1, 2, 1, 1, 2, 4, 2, 2], [3, 1, 2, 2, 1, 1, 2, 4],
                       [2, 2, 1, 1, 1, 1, 2, 2, 4], [1, 1, 1, 1, 2, 2, 2, 6]]
            durs = rhythms[int(srng.integers(len(rhythms)))]
            ph4 = pl.get("sec_j", 0) % 4
            direction = 1 if ph4 < 2 else -1
            cur = gtr_state.get("solo_p") or nearest_in(ct, 72)
            i = pool.index(nearest_in(pool, cur))
            t16 = 0
            for k_, d in enumerate(durs):
                if k_ > 0:
                    i = int(np.clip(i + direction * (1 if srng.random() < 0.65 else 2), 0, len(pool) - 1))
                    if i in (0, len(pool) - 1):
                        direction = -direction
                pitch = pool[i]
                if t16 % 4 == 0 and ct:
                    pitch = nearest_in(ct, pitch)
                if k_ == len(durs) - 1:
                    pitch = nearest_in(nct, pitch)
                i = pool.index(nearest_in(pool, pitch))
                st = pos(t0, t16, s16)
                if k_ == 0 and ph4 == 0:
                    add("gsolo", P["gsolo"], pitch - 1, st - 0.04, 0.04, 70, jitter=0)
                add("gsolo", P["gsolo"], pitch, st, d * s16 * 0.95, (84 if t16 % 4 == 0 else 74) * fade, jitter=0.003)
                t16 += d
            gtr_state["solo_p"] = pitch

        # ================= 기타 응답 릭: 멜로디가 쉬는 틈에 짧게 대답 =================
        # 멜로디가 비는 가장 긴 틈(16분 5칸 이상)에 4~6음 프레이즈. 리듬·방향·음은 매번 다르게
        # (펜타토닉 + 코드 구성음, 위/아래 번갈아), 마지막 음은 코드 구성음, 첫 음은 반쯤은 반음 아래에서 미끄러짐.
        # 두 마디에 한 번까지만, 리드 간주·인트로·아웃트로·멈춤에는 넣지 않는다.
        # pop(fills="sections"): 다음 마디에 변화가 있는 프레이즈 끝 마디(lick_bars)에서만 - 3·4박의 릭이
        # 다음 1박의 변화로 이어지게(프레이즈 중간에 불쑥 나오지 않게)
        lick_ok = (gb in lick_bars) if G.get("fills") == "sections" else (gb - gtr_state["lick"] >= 2)
        if ("gtr" in P and L >= 2 and role not in ("intro", "outro", "rest") and gb not in lead_breaks
                and lick_ok and not gtr_solo_bar):
            busy = np.zeros(16, bool)
            for a, b_ in mel_spans:
                busy[int(a):min(16, int(np.ceil(b_)))] = True
            g0, glen, run = 0, 0, None
            for p in range(17):
                if p < 16 and not busy[p]:
                    run = p if run is None else run
                elif run is not None:
                    if p - run > glen:
                        g0, glen = run, p - run
                    run = None
            if glen >= 5:
                lrng = np.random.default_rng(seed * 131 + gb)
                length = min(glen - 1, 8)
                tmpl = [t for t in ([1, 1, 2, 2], [2, 1, 1, 3], [1, 1, 1, 1, 2], [1, 2, 1, 3], [2, 2, 3],
                                    [1, 1, 3, 2], [1, 1, 2]) if sum(t) <= length]
                durs = tmpl[int(lrng.integers(len(tmpl)))]
                pent = {(tonic_at(gb) + x) % 12
                        for x in ((0, 2, 4, 7, 9) if scale_mode == "major" else (0, 3, 5, 7, 10))}
                pool = [p for p in range(60, 85) if p % 12 in pent | set(cpcs)]
                ct = [p for p in pool if p % 12 in cpcs]
                gtr_state["dir"] = direction = -gtr_state["dir"]
                i = pool.index(nearest_in(pool, (gtr_state["lick_p"] or 70) - direction * 3))
                t16 = g0 + 1
                pitch = pool[i]
                for k, d in enumerate(durs):
                    if k > 0:
                        i = int(np.clip(i + direction * (1 if lrng.random() < 0.7 else 2), 0, len(pool) - 1))
                    pitch = pool[i]
                    if k == len(durs) - 1 and ct:
                        pitch = nearest_in(ct, pitch)
                    st = pos(t0, t16, s16)
                    if k == 0 and lrng.random() < 0.5:
                        add("gtr", P["gtr"], pitch - 1, st - 0.035, 0.035, 50 * fade, jitter=0)
                    add("gtr", P["gtr"], pitch, st, d * s16 * 0.9, (78 if k == 0 else 70) * fade, jitter=0.003)
                    t16 += d
                gtr_state["lick"], gtr_state["lick_p"] = gb, pitch

        # ================= 에어: 메인 멜로디 위 빈 공간 채우기 =================
        # 메인 멜로디가 마디의 35% 이상 울리고, 그 위 고음역이 비어 있을 때(신스 리드가 없을 때)만
        # 반주 화음 위쪽 두 음을 길게 깐다. 신스 엔진에서 2옥타브 위 오실레이터 + 포먼트를 올린 얇은 소리로
        # 연주되어 멜로디·반주와 같이 울리며 위쪽을 채운다(SYNTH_PATCHES["air"]).
        # 멜로디가 없는 마디(인트로·멈춤·쉼)에 혼자 남으면 곡이 죽어서 넣지 않는다.
        air_here = (gb in air_phrase and mel_cover > 0) if air_phrase is not None else \
            (mel_cover >= 0.35 * 16 * s16 and role not in ("intro", "outro", "rest"))
        if "air" in P and air_here and not lead_on:
            for pitch in sorted(vc)[-2:]:
                add("air", P["air"], pitch, t0, 16 * s16 * 0.98, (40 + 4 * L) * fade, jitter=0)

        clock += 16 * s16
    bar_ctx["only"] = None

    # ---- 마무리 화음 (2마디) ----
    last_bpm = plan[-1]["bpm"]
    beat = 60.0 / last_bpm
    final = prog.get("final", "i" if mode == "minor" else "I")
    root_off, iv = chord_tones(final, mode, G["ext"])
    root_pc = (tonic_at(len(plan)) + root_off) % 12          # 転調했으면 새 키의 으뜸화음
    fpcs = [(root_pc + i) % 12 for i in iv]
    end_len = beat * 8
    vc = voice_chord(upper_of(fpcs, root_pc), prev_voicing, klo, khi)
    for j, pitch in enumerate(vc):
        add("keys", P["keys"], pitch, clock + j * 0.03, end_len, 58, jitter=0)
    add("bass", P["bass"], in_range(root_pc, blo, bhi, prev_bass), clock, end_len, 72, jitter=0)
    if "egtr" in P:                                           # 마지막 화음: 일렉 파워코드를 길게 울림
        er = in_range(root_pc, 40, 52, 46)
        for j, pitch in enumerate((er, er + 7, er + 12)):
            add("egtr", P["egtr"], pitch, clock + j * 0.012, end_len * 0.9, 70, jitter=0)
    add("melody", P["melody"], in_range(root_pc, mlo, mhi, prev_mel or (mlo + mhi) // 2),
        clock + beat * 0.5, end_len - beat * 0.5, 62, jitter=0)
    add("drums", 0, 49, clock, 2.0, 70, True, 0)
    add("drums", 0, 36, clock, 0.1, 70, True, 0)
    bar_starts.append((clock, last_bpm))
    clock += end_len

    # ---- 지속음(drone·vamp 스타일) ----
    if style in ("drone", "vamp"):
        spans = [(tonic, open_t or 0.0, mod_clock or clock)]  # 転調하면 지속음도 새 키로 바꿈(드럼 인트로 동안은 쉼)
        if mod_clock is not None:
            spans.append(((tonic + MOD_STEP) % 12, mod_clock, clock))
        for t_pc, a_, b_ in spans:
            d = 36 + ((t_pc - 36) % 12) + 12
            add("drone", P["drone"], d, a_, b_ - a_, 28, jitter=0)
            add("drone", P["drone"], d + 7, a_, b_ - a_, 20, jitter=0)

    # ---- 이어치기: 피아노·기타·베이스 음을 다음 음(다음 화음) 직전까지 늘림. 쉼이 긴 곳(max_gap 초과)은 그대로 ----
    if connect:
        import bisect
        for nm, max_gap in (("bass", 0.30), ("keys", 0.25), ("gtr", 0.25)):
            if nm not in insts or nm not in conn:
                continue
            ns = insts[nm].notes
            onsets = sorted({round(nt.start, 3) for nt in ns})
            for nt in ns:
                k = bisect.bisect_right(onsets, round(nt.start, 3) + 0.03)   # 같은 화음(롤 0.03초 안)은 건너뜀
                if k < len(onsets) and 0 < onsets[k] - nt.end <= max_gap:
                    nt.end = onsets[k] - 0.012

    # ---- MIDI 저장 (마디마다 템포가 바뀌는 템포 맵 포함) ----
    pm = pretty_midi.PrettyMIDI(initial_tempo=plan[0]["bpm"])
    res = pm.resolution
    scales, tick, last = [], 0, None
    for _, bpm_i in bar_starts:
        if bpm_i != last:
            scales.append((tick, 60.0 / (bpm_i * res)))
            last = bpm_i
        tick += 4 * res
    try:
        pm._tick_scales = scales
        pm._update_tick_to_time(tick + 16 * res)
    except Exception:
        pm = pretty_midi.PrettyMIDI(initial_tempo=plan[0]["bpm"])
    for name in ("keys", "pad", "gapfill", "arp", "mute", "gtr", "egtr", "gsolo", "brass", "bass", "melody", "lead",
                 "air", "solo", "drone", "drums"):
        if name in insts and insts[name].notes:
            pm.instruments.append(insts[name])
    pm.write(out_path)

    names = ["C", "C#", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B"]
    bpms = [pl["bpm"] for pl in plan]
    return {
        "genre": genre, "bpm": int(bpms[0]), "bpm_peak": int(max(bpms)), "bpm_end": int(bpms[-1]),
        "key": names[tonic] + (" minor" if mode == "minor" else " major")
               + (f" → {names[(tonic + MOD_STEP) % 12]} (転調)" if mod_clock is not None else ""),
        "key_pitch_class": int(tonic), "mode": mode, "style": style,
        "form": form_key, "form_name": FORMS[form_key]["name"] if form_key else None, "form_why": form_why,
        "intro": F["intro"] if F else None, "intro_why": intro_why,
        "pickup_bars": pickup_bars,                               # 곡 1마디 앞의 드럼 카운트인 마디 수(MIDI 마디 = 곡 마디 + 이것)
        "progression": prog["name"], "chords": chords, "roles": roles,
        "bars_per_segment": bars_per_seg, "song_length_sec": round(clock, 1),
        "levels": "".join(str(pl["level"]) for pl in plan),
        "bar_chords": bar_chords, "chorus_royal_road": chorus_used or None,
        "harmony_lines": harmony_lines, "marusa": marusa, "intro_random": intro_random,
        "sections": [{"bar": s, "bars": n, "kind": kind, "sabi": bool(plan[s].get("sabi")),
                      "mod": bool(plan[s].get("mod"))} for kind, s, n in _blocks],
    }


def compose(seg_df, steps, day, prog, style, seed, out_path, cfg=CONFIG, genre="lofi", form="auto"):
    try:
        import pretty_midi  # noqa: F401
    except ImportError:
        raise SystemExit("pretty_midi가 없습니다: pip install -r requirements.txt")
    return compose_genre(seg_df, steps, day, prog, style, seed, out_path, genre, cfg, form)


TOOLS_DIR = os.path.join(os.path.dirname(os.path.abspath(__file__)), "tools")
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


# ----------------------------------------------------------------------------
# 6-3. 신스 엔진: pop의 pad·lead·air를 사운드폰트 대신 직접 합성
# ----------------------------------------------------------------------------
# GM 사운드폰트로는 오실레이터·필터 엔벨로프·이펙트를 바꿀 수 없어서, 이 세 트랙만 파이썬으로 소리를 만들고
# 나머지(피아노·기타·베이스·드럼)는 FluidSynth로 연주한 뒤 섞는다.
#   - 오실레이터: 배음을 나이퀴스트 아래로 제한한 웨이브테이블(sine/saw/square/tri), 반음·센트 디튠, 스테레오로 펼침.
#     사인파는 배음이 없어서 디튠한 톱니파 두 개를 자동으로 더 얹는다(sine_partner).
#   - 앰프 ADSR: 어택은 부드러운 곡선, 노트가 끝난 뒤 릴리즈 꼬리. 어택이 짧은 패치는 프레이즈 첫 음만 부드럽게(soft_first).
#   - 필터: 공명 로우패스 + 필터 엔벨로프(음마다 컷오프가 열렸다 닫힘). 세게 친 음일수록, 높은 음일수록 더 열림.
#   - air: 패드 화음을 2옥타브 위 오실레이터로 연주하고 포먼트(공명 봉우리)를 올려 얇게 -> 빈 마디만 채움.
#   - 이펙트: 하스 오프셋(한쪽 채널을 몇 ms 늦춰 폭과 존재감), 핑퐁 딜레이(점8분, 오른쪽 탭을 ms 단위로 밀어 줌),
#     리버브(리드는 짧은 플레이트, 패드·에어는 긴 홀), 킥에 맞춘 사이드체인 덕킹(펌핑으로 리듬감).
# 숫자는 시작값이다. 귀로 들으며 바꾸면 된다.
SYNTH_PATCHES = {
    "pad": {
        "oscs": [("sine", 0, 0, 1.0)],              # (파형, 반음, 센트, 음량)
        "sine_partner": ("saw", 9, 0.38),           # 사인파 옆에 ±9센트 톱니파 2개
        "adsr": (0.35, 1.2, 0.75, 1.1),             # 어택, 디케이, 서스테인, 릴리즈(초)
        "cutoff": 650, "env_amt": 2400, "env_adsr": (0.7, 2.0, 0.2, 1.0), "q": 0.85, "keytrack": 0.3,
        "width": 0.85, "haas_ms": -14,              # 음수 = 왼쪽 채널을 늦춤
        "send_delay": 0.10, "send_plate": 0.0, "send_hall": 0.55, "duck": 0.70, "mix_db": -8.0,
    },
    "lead": {
        "oscs": [("saw", 0, -8, 0.55), ("saw", 0, 8, 0.55), ("square", -12, 0, 0.22)],
        "adsr": (0.005, 0.3, 0.65, 0.3), "soft_first": 0.045,
        # 2026-11-19: 고음에서 '삐' 소리가 심해서(1~8kHz가 전체 믹스보다 컸음) 필터를 덜 열고 공명·음량을 낮춤
        "cutoff": 750, "env_amt": 1800, "env_adsr": (0.004, 0.3, 0.15, 0.3), "q": 0.9, "keytrack": 0.2,
        "max_cutoff": 4500,
        "width": 0.45, "haas_ms": 11,
        "send_delay": 0.30, "send_plate": 0.25, "send_hall": 0.08, "duck": 0.25, "mix_db": -12.0,
    },
    "air": {
        # 2옥타브 위(+24반음) 톱니파 두 개를 ±7센트 디튠, 포먼트 봉우리를 1.6배 위로.
        # 2026-11-19: 사인파는 1~3kHz에서 순음 '삐' 소리가 나서 뺐고, 포먼트 대역을 넓히고 음량을 낮춤.
        # 2옥타브 올려 MIDI 96(약 2.1kHz)을 넘는 음은 한 옥타브만 올림(max_pitch)
        "oscs": [("saw", 24, 7, 0.5), ("saw", 24, -7, 0.5)],
        "max_pitch": 96,
        "adsr": (0.6, 1.0, 0.85, 1.5),
        "cutoff": 7000, "env_amt": 0, "env_adsr": (0.01, 0.1, 1.0, 0.1), "q": 0.7, "keytrack": 0.0,
        "formant": (850, 1250, 2700), "formant_shift": 1.6, "formant_width": 0.35, "highpass": 2000,
        "width": 1.0, "haas_ms": 19,
        "send_delay": 0.30, "send_plate": 0.0, "send_hall": 0.80, "duck": 0.70, "mix_db": -22.0,
    },
}
# 스탭 사이 패드(2026-11-21 테스트, GENRES["pop"]["gap_fill"] = "pad"): 피아노·기타 화음과 같은 음을 부드러운 톱니파 패드로 깔고,
# 피아노·기타 화음이 칠 때마다 90% 눌렀다가(duck_src) 0.16초에 걸쳐 올라와 스탭 사이 빈 곳을 채운다.
SYNTH_PATCHES["gapfill"] = {
    "oscs": [("saw", 0, -6, 0.5), ("saw", 0, 6, 0.5)],
    "adsr": (0.08, 0.6, 0.85, 0.4),
    "cutoff": 900, "env_amt": 500, "env_adsr": (0.4, 1.2, 0.5, 0.5), "q": 0.7, "keytrack": 0.2,
    "max_cutoff": 3000,
    "width": 0.9, "haas_ms": 8,
    "send_delay": 0.0, "send_plate": 0.12, "send_hall": 0.25,
    # 처음 -14dB·0.16초는 스탭 사이에서 스탭보다 25.8dB 작아 안 들렸고, -1dB는 -5.4dB로 너무 컸다 -> -7dB·0.10초(틈에서 약 -12dB)
    "duck": 0.90, "duck_src": ("keys", "gtr"), "duck_release": 0.10, "mix_db": -7.0,
}
# 스탭 사이 에코(GENRES["pop"]["gap_fill"] = "echo"): 점8분 핑퐁. 처음 gain 0.45는 틈에서 스탭보다 18dB 작아 0.9로 올림
ECHO_FILL = {"beats": 0.75, "feedback": 0.35, "gain": 0.9}
SYNTH_DELAY = {"beats": 0.75, "feedback": 0.45, "offset_ms": 9.0, "taps": 8}   # 점8분 핑퐁, 오른쪽 탭 +9ms
SYNTH_REVERB = {"plate": (1.6, 0.012), "hall": (3.4, 0.028)}                     # (잔향 길이 초, 프리딜레이 초)
_WAVETABLES = {}


def _wavetable(kind, f0, sr, size=4096):
    """배음을 0.45*sr 아래로 제한한 한 주기 파형(에일리어싱 방지). 같은 배음 수는 캐시."""
    nh = 1 if kind == "sine" else max(1, int(sr * 0.45 / max(f0, 1.0)))
    key = (kind, nh)
    if key not in _WAVETABLES:
        ph = np.arange(size) * (2 * np.pi / size)
        if kind == "sine":
            tab = np.sin(ph)
        else:
            tab = np.zeros(size)
            for k in range(1, nh + 1):
                if kind == "saw":
                    a = 1.0 / k
                elif kind == "square":
                    a = 1.0 / k if k % 2 else 0.0
                else:                                          # tri
                    a = ((-1.0) ** ((k - 1) // 2)) / k ** 2 if k % 2 else 0.0
                if a:
                    tab += a * np.sin(k * ph)
        _WAVETABLES[key] = (tab / np.abs(tab).max()).astype(np.float32)
    return _WAVETABLES[key]


def _osc(kind, f, n, sr, phase0):
    tab = _wavetable(kind, f, sr)
    size = len(tab)
    pos = ((phase0 + f * np.arange(n) / sr) % 1.0) * size
    i0 = pos.astype(np.int64)
    frac = (pos - i0).astype(np.float32)
    return tab[i0] * (1 - frac) + tab[(i0 + 1) % size] * frac


def _adsr(n_on, n_tot, sr, a, d, s, r):
    """ADSR 엔벨로프. 어택은 sin² 곡선(부드럽게), 노트가 끝난 시점의 크기에서 릴리즈 시작."""
    t = np.arange(n_on) / sr
    a = max(a, 1e-3)
    att = np.sin(0.5 * np.pi * np.minimum(t / a, 1.0)) ** 2
    dec = s + (1 - s) * np.exp(-np.maximum(t - a, 0.0) / max(d / 3, 1e-3))
    on = np.where(t < a, att, dec)
    last = float(on[-1]) if n_on else 0.0
    tr = np.arange(n_tot - n_on) / sr
    return np.concatenate([on, last * np.exp(-tr / max(r / 4.6, 1e-3))])     # r초 뒤 약 -40dB


def _lp_sos(fc, q, sr):
    """공명 로우패스 바이쿼드(RBJ)."""
    w0 = 2 * np.pi * min(fc, 0.45 * sr) / sr
    alpha = np.sin(w0) / (2 * q)
    c = np.cos(w0)
    b = np.array([(1 - c) / 2, 1 - c, (1 - c) / 2])
    a = np.array([1 + alpha, -2 * c, 1 - alpha])
    return np.concatenate([b / a[0], a / a[0]])[None, :]


def _tv_lowpass(x, fc, q, sr):
    """컷오프가 시간에 따라 움직이는 로우패스: 로그 간격 필터 여러 개의 출력을 컷오프 곡선대로 섞는다."""
    from scipy.signal import sosfilt
    fc = np.clip(fc, 30.0, 0.45 * sr)
    lo, hi = float(fc.min()), float(fc.max())
    if hi / lo < 1.05:
        return sosfilt(_lp_sos(0.5 * (lo + hi), q, sr), x, axis=0)
    k = int(np.clip(np.ceil(np.log(hi / lo) / np.log(1.3)) + 1, 2, 16))
    levels = np.geomspace(lo, hi, k)
    outs = np.stack([sosfilt(_lp_sos(f, q, sr), x, axis=0) for f in levels])
    pos = np.log(fc / lo) / np.log(hi / lo) * (k - 1)
    i0 = np.clip(pos.astype(int), 0, k - 2)
    w = (pos - i0)[:, None]
    idx = np.arange(len(fc))
    return outs[i0, idx] * (1 - w) + outs[i0 + 1, idx] * w


def _render_note(p, pitch, vel, dur, sr, rng, soft):
    a, d, s, r = p["adsr"]
    if soft and a < 0.02 and p.get("soft_first"):            # 어택이 짧으면 프레이즈 첫 음을 부드럽게
        a, vel = p["soft_first"], vel * 0.85
    n_on = max(1, int(dur * sr))
    n = n_on + int(r * sr)
    f0 = 440.0 * 2 ** ((pitch - 69) / 12)
    oscs = list(p["oscs"])
    if p.get("sine_partner"):                                  # 사인파엔 배음이 없으니 디튠한 오실레이터를 더함
        kind, cents, g = p["sine_partner"]
        for k0, semi, _, _ in p["oscs"]:
            if k0 == "sine":
                oscs += [(kind, semi, cents, g), (kind, semi, -cents, g)]
    sig = np.zeros((n, 2), np.float32)
    m = len(oscs)
    for j, (kind, semi, cents, g) in enumerate(oscs):
        while p.get("max_pitch") and semi > 0 and pitch + semi > p["max_pitch"]:
            semi -= 12                                         # 너무 높아지는 음은 옥타브를 덜 올림
        f = f0 * 2 ** ((semi + cents / 100) / 12)
        if f >= 0.45 * sr:
            continue
        x = _osc(kind, f, n, sr, rng.random())
        pan = 0.0 if m == 1 else p["width"] * (2 * j / (m - 1) - 1)
        th = (pan + 1) * np.pi / 4
        sig[:, 0] += x * (g * np.cos(th))
        sig[:, 1] += x * (g * np.sin(th))
    fenv = _adsr(n_on, n, sr, *p["env_adsr"])                  # 필터 엔벨로프
    fc = p["cutoff"] * (f0 / 261.6) ** p.get("keytrack", 0.0) + p["env_amt"] * (0.55 + 0.45 * vel / 127) * fenv
    sig = _tv_lowpass(sig, np.minimum(fc, p.get("max_cutoff", 0.45 * sr)), p["q"], sr)
    amp = _adsr(n_on, n, sr, a, d, s, r) * (vel / 127) ** 1.3
    fade = min(n, int(0.005 * sr))
    amp[-fade:] *= np.linspace(1.0, 0.0, fade)
    return (sig * amp[:, None]).astype(np.float32)


def _formant(x, p, sr):
    """포먼트 올리기: 공명 봉우리(밴드패스)를 formant_shift배 높은 곳에 두고, 저음은 걷어 얇은 질감으로."""
    from scipy.signal import butter, sosfilt
    sh = p.get("formant_shift", 1.0)
    y = sosfilt(butter(2, p.get("highpass", 1500), "high", fs=sr, output="sos"), x, axis=0) * 0.35
    bw = p.get("formant_width", 0.1)                           # 넓을수록 휘파람 같은 순음이 덜함
    for f, g in zip(p["formant"], (0.7, 0.5, 0.3)):
        fc = min(f * sh, 0.38 * sr)
        y = y + g * sosfilt(butter(2, [fc * (1 - bw), fc * (1 + bw)], "band", fs=sr, output="sos"), x, axis=0)
    return y


def _haas(x, ms, sr):
    """한쪽 채널을 ms만큼 늦춤(양수 = 오른쪽). 짧은 시간차로 폭과 존재감이 생김."""
    k = int(abs(ms) * sr / 1000)
    if k == 0:
        return x
    y = x.copy()
    c = 1 if ms > 0 else 0
    y[k:, c] = x[:-k, c]
    y[:k, c] = 0
    return y


def _pingpong(x, sr, delay_s, feedback, offset_ms, taps):
    """핑퐁 딜레이: 반복음이 왼쪽/오른쪽을 번갈아 가며, 오른쪽 탭은 offset_ms만큼 더 밀림. 반복될수록 어두워짐."""
    from scipy.signal import butter, sosfilt
    n = len(x)
    out = np.zeros((n, 2), np.float32)
    tap = sosfilt(butter(2, 250, "high", fs=sr, output="sos"), x.mean(axis=1)) * 0.7
    lp = butter(1, 4200, "low", fs=sr, output="sos")
    off = int(offset_ms * sr / 1000)
    for k in range(1, taps + 1):
        if k > 1:
            tap = sosfilt(lp, tap) * feedback
        dly = int(round(k * delay_s * sr)) + (off if k % 2 == 0 else 0)
        if dly >= n:
            break
        out[dly:, 0 if k % 2 else 1] += tap[:n - dly].astype(np.float32)
    return out


def _reverb(x, sr, t60, predelay, seed):
    """합성한 잔향(감쇠하는 잡음, 고음이 더 빨리 사라짐)으로 컨볼루션 리버브. 좌우 잡음이 달라 넓게 퍼짐."""
    from scipy.signal import butter, oaconvolve, sosfilt
    rng = np.random.default_rng(seed)
    n_ir = int(t60 * sr)
    t = np.arange(n_ir) / sr
    pre = int(predelay * sr)
    src = sosfilt(butter(2, 200, "high", fs=sr, output="sos"), x.mean(axis=1)).astype(np.float32)
    out = np.zeros((len(x), 2), np.float32)
    for c in range(2):
        noise = rng.standard_normal(n_ir)
        low = sosfilt(butter(2, 2500, "low", fs=sr, output="sos"), noise)
        ir = low * np.exp(-6.91 * t / t60) + (noise - low) * np.exp(-6.91 * t / (0.45 * t60))
        ir *= np.minimum(t / 0.01, 1.0)
        ir = np.concatenate([np.zeros(pre), ir / np.sqrt((ir ** 2).sum())]).astype(np.float32)
        out[:, c] = oaconvolve(src, ir)[:len(x)]
    return out


def _duck_env(kicks, n, sr, depth, release=0.14, attack=0.004):
    """킥이 칠 때마다 depth만큼 내려갔다가 release초에 걸쳐 돌아오는 게인(사이드체인 덕킹)."""
    from scipy.signal import oaconvolve
    imp = np.zeros(n, np.float32)
    idx = (np.asarray(kicks, float) * sr).astype(int)
    imp[idx[(idx >= 0) & (idx < n)]] = 1.0
    t = np.arange(int(release * 5 * sr)) / sr
    ker = (np.minimum(t / attack, 1.0) * np.exp(-np.maximum(t - attack, 0.0) / release)).astype(np.float32)
    return (1.0 - depth * np.minimum(oaconvolve(imp, ker)[:n], 1.0)).astype(np.float32)


def _active_rms(x):
    m = np.abs(x).max(axis=1) if x.ndim == 2 else np.abs(x)
    act = x[m > 1e-4]
    return float(np.sqrt(np.mean(act ** 2))) if len(act) else 0.0


def _render_synth_track(inst, p, sr, n, rng):
    """신스 트랙 하나를 이펙트 없이(포먼트는 음색이라 포함) 합성한 (n, 2) 소리."""
    bus = np.zeros((n, 2), np.float32)
    prev_end = -1.0
    for nt in sorted(inst.notes, key=lambda x: x.start):
        soft = nt.start - prev_end > 0.25                        # 쉼 뒤 첫 음 = 프레이즈 첫 음
        prev_end = max(prev_end, nt.end)
        y = _render_note(p, nt.pitch, nt.velocity, nt.end - nt.start, sr, rng, soft)
        i = int(nt.start * sr)
        j = min(n, i + len(y))
        if j > i:
            bus[i:j] += y[:j - i]
    if p.get("formant"):
        bus = _formant(bus, p, sr).astype(np.float32)
    return bus


def synth_mix(pm, fs_mix, sr):
    """
    FluidSynth로 연주한 나머지 트랙(fs_mix, (n,2) float)에 신스 트랙(pad·lead·air)을 합성해 섞는다.
    각 신스 버스는 FluidSynth 믹스의 음량을 기준으로 mix_db만큼 맞춘다.
    """
    rng = np.random.default_rng(7)
    n = max(len(fs_mix), int((pm.get_end_time() + 4.0) * sr))
    mix = np.zeros((n, 2), np.float32)
    mix[:len(fs_mix)] = fs_mix
    ref = _active_rms(fs_mix) or 0.1
    kicks = [nt.start for i in pm.instruments if i.is_drum for nt in i.notes if nt.pitch in (35, 36)]
    _, tempi = pm.get_tempo_changes()
    beat = 60.0 / float(np.mean(tempi)) if len(tempi) else 0.5
    sends = {"delay": np.zeros((n, 2), np.float32), "plate": np.zeros((n, 2), np.float32),
             "hall": np.zeros((n, 2), np.float32)}
    hall_duck = 0.0
    made = []
    for inst in pm.instruments:
        p = SYNTH_PATCHES.get(inst.name)
        if p is None or not inst.notes:
            continue
        bus = _haas(_render_synth_track(inst, p, sr, n, rng), p["haas_ms"], sr)
        rms = _active_rms(bus)
        if rms <= 0:
            continue
        bus *= np.float32(ref * 10 ** (p["mix_db"] / 20) / rms)
        src = p.get("duck_src")                                  # 덕킹 기준: 기본은 킥, gapfill은 피아노·기타 화음
        trig = kicks if not src else sorted({round(nt.start, 3) for i in pm.instruments if i.name in src
                                             for nt in i.notes})
        bus *= _duck_env(trig, n, sr, p["duck"], release=p.get("duck_release", 0.14))[:, None]
        mix += bus
        for fx in ("delay", "plate", "hall"):
            if p.get("send_" + fx):
                sends[fx] += bus * np.float32(p["send_" + fx])
        if p.get("send_hall"):
            hall_duck = max(hall_duck, p["duck"] * 0.6)
        made.append(inst.name)
    if not made:
        return fs_mix
    d = SYNTH_DELAY
    mix += _pingpong(sends["delay"], sr, d["beats"] * beat, d["feedback"], d["offset_ms"], d["taps"]) \
        * _duck_env(kicks, n, sr, 0.3)[:, None]
    for i, fx in enumerate(("plate", "hall")):
        if np.abs(sends[fx]).max() > 0:
            ret = _reverb(sends[fx], sr, *SYNTH_REVERB[fx], seed=11 + i)
            if fx == "hall" and hall_duck:
                ret *= _duck_env(kicks, n, sr, hall_duck)[:, None]        # 패드 공간도 함께 펌핑
            mix += ret
    print(f"[신스] {', '.join(made)} 직접 합성(디튠 오실레이터, 필터 엔벨로프, 핑퐁 딜레이, 리버브, 덕킹)")
    last = np.nonzero(np.abs(mix).max(axis=1) > 1e-4)[0]
    return mix[:last[-1] + int(0.05 * sr)] if len(last) else mix


def render_audio(midi_path, mp3=True, keep_wav=False, genre=None):
    """
    MIDI를 사운드폰트로 연주해 소리 파일로 저장. 반환: 만든 파일 경로 목록.
    FluidSynth로 WAV를 만들고(장르별 리버브), 로파이는 테이프 질감을 입히고,
    최대 음량을 -1dB로 맞춘 뒤, lameenc가 있으면 MP3(192kbps)로 저장.
    """
    import subprocess
    import wave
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


# ----------------------------------------------------------------------------
# 6-4. DAW 내보내기 (--daw): 어느 DAW에서나 열 수 있게 트랙별 MIDI·WAV 스템·섹션 마커·안내문
# ----------------------------------------------------------------------------
SECTION_NAMES = {"intro": "Intro", "I": "Intro hook (full band)", "V": "A-melo", "A0": "A-melo (soft)",
                 "P": "B-melo", "chorus": "Sabi",
                 "K": "Interlude (guitar solo)", "D": "C-melo", "B": "Breakdown", "rest": "Rest", "outro": "Outro"}
SECTION_NAMES_KO = {"intro": "인트로", "I": "인트로 훅(전원)", "V": "A메로", "A0": "A메로(힘 뺌)", "P": "B메로",
                    "chorus": "サビ(후렴)",
                    "K": "간주(기타 솔로)", "D": "C메로", "B": "브레이크다운", "rest": "멈춤", "outro": "아웃트로"}
# 트랙 -> (설명, DAW에서 바꿔 끼울 만한 음원 예시)
TRACK_GUIDE = {
    "keys": ("피아노 반주(16분 당김음)", "어쿠스틱/업라이트 피아노 음원"),
    "melody": ("메인 멜로디(GM 전자 피아노)", "로즈·월리처 같은 일렉 피아노, 또는 보컬 가이드로 사용"),
    "lead": ("신스 리드: 후렴 옥타브 겹침·간주 리프", "톱니파 리드(Serum, Vital 등)"),
    "pad": ("패드(사인+디튠 톱니)", "따뜻한 신스 패드"),
    "air": ("에어: 멜로디 위 2옥타브 얇은 레이어", "패드 음원 + 포먼트 시프트/하이패스"),
    "gapfill": ("스탭 사이 패드: 피아노·기타 화음이 칠 때 눌리고 틈에서 올라옴(스템은 드라이라 덕킹 없음)",
                "부드러운 신스 패드 + 피아노·기타를 키로 한 사이드체인 컴프"),
    "gtr": ("클린 기타 코드 스탭 + 멜로디 틈 응답 릭", "클린 일렉 기타 음원"),
    "egtr": ("오버드라이브 파워코드(후렴)", "디스토션 기타 음원 또는 앰프 시뮬"),
    "gsolo": ("간주 기타 솔로", "리드 기타 음원(드라이브)"),
    "arp": ("후렴 16분 기타 아르페지오", "클린 기타/플럭"),
    "mute": ("뮤트 기타", "뮤트 기타"),
    "bass": ("베이스(16분 싱코페이션, 전위 화음은 전위 베이스)", "신스 베이스 또는 일렉 베이스"),
    "drums": ("드럼(GM 드럼 맵: 36 킥, 38 스네어, 42 닫힌 햇, 46 열린 햇, 49 크래시, 41~50 탐)",
              "GM 맵을 따르는 드럼 음원(EZdrummer, Addictive Drums, FL FPC, Logic Drum Kit 등)"),
    "drone": ("지속음", "패드"), "brass": ("브라스 스탭", "브라스"), "solo": ("솔로", "색소폰"),
}


def _write_wav(path, a, sr):
    import wave
    a = np.clip(a, -1.0, 1.0)
    with wave.open(path, "wb") as w:
        w.setnchannels(a.shape[1])
        w.setsampwidth(2)
        w.setframerate(sr)
        w.writeframes((a * 32767).astype(np.int16).tobytes())


def export_daw(midi_path, song, out_dir, genre):
    """
    out_dir에 DAW용 파일을 만든다.
      song_full.mid   : 전체 트랙 + 템포 맵 + 섹션 마커 + 조표(대부분의 DAW에 끌어다 놓으면 트랙이 나뉘어 열림)
      midi/NN_트랙.mid: 트랙별 MIDI(템포 맵 포함)
      stems/NN_트랙.wav: 트랙별 오디오(리버브·딜레이 없이 드라이, 모두 0초부터 같은 길이, 같은 게인)
      README.txt      : 조·템포 맵·섹션(마디·시각·코드)·트랙 설명·DAW 불러오기 방법
    """
    import subprocess
    import wave
    import mido
    import pretty_midi
    os.makedirs(os.path.join(out_dir, "midi"), exist_ok=True)
    os.makedirs(os.path.join(out_dir, "stems"), exist_ok=True)
    pm = pretty_midi.PrettyMIDI(midi_path)
    downbeats = list(pm.get_downbeats())
    times, tempi = pm.get_tempo_changes()

    pickup = int(song.get("pickup_bars") or 0)                # 드럼 카운트인 마디: 곡 마디 번호는 그 뒤부터

    def bar_time(b):
        b += pickup
        return downbeats[b] if b < len(downbeats) else pm.get_end_time()

    # 1) 전체 MIDI + 섹션 마커 + 조표
    full = os.path.join(out_dir, "song_full.mid")
    mf = mido.MidiFile(midi_path)
    events = []
    if pickup:
        events.append((0, mido.MetaMessage("marker", text=f"Drum count-in ({pickup} bars)")))
    for sec in song.get("sections") or []:
        label = "Sabi start" if sec["sabi"] else SECTION_NAMES.get(sec["kind"], sec["kind"])
        if sec["mod"]:
            label += f" (key +{MOD_STEP})"
        events.append((pm.time_to_tick(bar_time(sec["bar"])), mido.MetaMessage("marker", text=label)))
    key = song.get("key", "").split(" →")[0].split()
    if key:
        ks = key[0] + ("m" if len(key) > 1 and key[1] == "minor" else "")
        try:
            events.append((0, mido.MetaMessage("key_signature", key=ks)))
        except (ValueError, KeyError):
            pass
    t0 = mf.tracks[0]
    absolute, acc = [], 0
    for msg in t0:
        acc += msg.time
        absolute.append((acc, msg))
    merged = sorted(absolute + events, key=lambda x: x[0])
    t0.clear()
    last = 0
    for tick, msg in merged:
        t0.append(msg.copy(time=tick - last))
        last = tick
    mf.save(full)

    # 2) 트랙별 MIDI
    order = [i for i in pm.instruments if i.notes]
    names = []
    for idx, inst in enumerate(order, 1):
        nm = f"{idx:02d}_{inst.name}"
        names.append((nm, inst))
        one = pretty_midi.PrettyMIDI(midi_path)
        one.instruments = [i for i in one.instruments if i.name == inst.name]
        one.write(os.path.join(out_dir, "midi", nm + ".mid"))

    # 3) 트랙별 스템: 사운드폰트 트랙은 FluidSynth(리버브·코러스 끔), 신스 트랙은 신스 엔진(이펙트 없이)
    exe, sf2 = find_renderer()
    sr = 44100
    n = int((pm.get_end_time() + 3.0) * sr)
    stems = {}
    tmp_mid = os.path.join(out_dir, "_one.mid")
    tmp_wav = os.path.join(out_dir, "_one.wav")
    G = GENRES.get(genre) or {}
    for nm, inst in names:
        if G.get("synth") and inst.name in SYNTH_PATCHES:
            continue
        if not exe or not sf2:
            break
        one = pretty_midi.PrettyMIDI(midi_path)
        one.instruments = [i for i in one.instruments if i.name == inst.name]
        one.write(tmp_mid)
        if os.path.isfile(tmp_wav):
            os.remove(tmp_wav)                                 # 앞 트랙 결과를 잘못 쓰지 않게
        r = subprocess.run([exe, "-ni", "-q", "-g", "0.6", "-r", str(sr), "-O", "s16", "-T", "wav",
                            "-o", "synth.reverb.active=0", "-o", "synth.chorus.active=0",
                            "-F", tmp_wav, sf2, tmp_mid], capture_output=True, text=True)
        if not os.path.isfile(tmp_wav):
            print(f"[DAW] {nm} 스템 실패(FluidSynth): {(r.stderr or r.stdout).strip()[:160]}")
        else:
            with wave.open(tmp_wav, "rb") as w:
                a = np.frombuffer(w.readframes(w.getnframes()), np.int16).astype(np.float32)
                a = a.reshape(-1, w.getnchannels()) / 32768.0
            buf = np.zeros((n, 2), np.float32)
            buf[:min(n, len(a))] = a[:n]
            stems[nm] = buf
    for p_ in (tmp_mid, tmp_wav):
        if os.path.isfile(p_):
            os.remove(p_)
    if G.get("synth"):
        ref = _active_rms(sum(stems.values())) if stems else 0.1
        rng = np.random.default_rng(7)
        for nm, inst in names:
            p = SYNTH_PATCHES.get(inst.name)
            if p is None:
                continue
            bus = _render_synth_track(inst, p, sr, n, rng)
            rms = _active_rms(bus)
            if rms > 0:
                stems[nm] = bus * np.float32(ref * 10 ** (p["mix_db"] / 20) / rms)
    peak = max((float(np.abs(a).max()) for a in stems.values()), default=1.0)
    gain = 0.89 / max(peak * 1.0, 1e-9) if peak > 0.89 else 1.0      # 모든 스템에 같은 게인(균형 유지)
    for nm, a in stems.items():
        _write_wav(os.path.join(out_dir, "stems", nm + ".wav"), a * gain, sr)

    # 4) 안내문
    L = []
    L.append(f"걸음 데이터 작곡 - DAW용 파일 ({os.path.basename(midi_path)})")
    L.append("")
    L.append(f"조: {song.get('key')}   장르: {genre}   구성: {song.get('form_name') or '-'}")
    L.append(f"템포: {song.get('bpm')} -> 최고 {song.get('bpm_peak')} BPM (마디마다 조금씩 바뀌는 템포 맵), "
             f"4/4박, 길이 {song.get('song_length_sec')}초")
    L.append("")
    L.append("[템포 맵] 시각(초) -> BPM")
    L.append("  " + ", ".join(f"{t:.1f}s={b:.0f}" for t, b in zip(times, tempi)))
    L.append("")
    L.append("[섹션] 마디(DAW 마디 번호, 1부터) / 시작 시각 / 코드")
    chords = song.get("bar_chords") or []
    if pickup:
        L.append(f"  {1:>3}~{pickup:<3} {0.0:6.1f}s  드럼 카운트인(드럼 혼자, 코드 없음)")
    for sec in song.get("sections") or []:
        a_, b_ = sec["bar"], sec["bar"] + sec["bars"]
        nm_ = "サビ 시작" if sec["sabi"] else SECTION_NAMES_KO.get(sec["kind"], sec["kind"])
        mod = f" (転調 +{MOD_STEP})" if sec["mod"] else ""
        L.append(f"  {a_ + 1 + pickup:>3}~{b_ + pickup:<3} {bar_time(a_):6.1f}s  {nm_}{mod}: {' '.join(chords[a_:b_])}")
    L.append("")
    L.append("[트랙] 파일 이름 / 설명 / 바꿔 끼울 만한 음원")
    for nm, inst in names:
        desc, vst = TRACK_GUIDE.get(inst.name, (inst.name, "-"))
        src = "신스 엔진(직접 합성)" if (G.get("synth") and inst.name in SYNTH_PATCHES) else \
            ("드럼" if inst.is_drum else f"GM {inst.program}번")
        L.append(f"  {nm:<10} {desc}  [{src}]  -> {vst}")
    L.append("")
    L.append("[불러오기]")
    L.append("  - MIDI: song_full.mid를 DAW에 끌어다 놓으면 트랙이 나뉘어 열린다. Logic, Cubase, Studio One, Reaper,")
    L.append("    FL Studio는 템포 맵과 섹션 마커도 같이 읽는다. Ableton은 MIDI의 템포를 읽지 않으니 템포를")
    L.append("    시작 BPM으로 맞추고 필요하면 템포 오토메이션을 위 템포 맵대로 그린다.")
    L.append("  - 오디오: stems/의 WAV는 모두 0초에서 시작하고 길이가 같다. 프로젝트 맨 앞(1마디 1박)에 놓고")
    L.append("    워프/타임스트레치는 끈다. 리버브·딜레이·사이드체인은 빠진 드라이 소리라 DAW에서 다시 건다.")
    L.append(f"  - 사운드폰트: {os.path.basename(sf2) if sf2 else '-'}  (참고용 완성 믹스는 같은 폴더 위의 MP3)")
    with open(os.path.join(out_dir, "README.txt"), "w", encoding="utf-8-sig") as f:
        f.write("\n".join(L) + "\n")
    print(f"[DAW] {out_dir} 에 song_full.mid, 트랙별 MIDI {len(names)}개, 스템 {len(stems)}개, README.txt 저장")
    return out_dir


# ----------------------------------------------------------------------------
# 7. 지도와 그래프
# ----------------------------------------------------------------------------
SEG_COLORS = ["#e6194b", "#3cb44b", "#4363d8", "#f58231", "#911eb4",
              "#008080", "#9a6324", "#800000", "#808000", "#000075"]


def latlon_at(gps, t):
    return (float(np.interp(t, gps["t"], gps["lat"])), float(np.interp(t, gps["t"], gps["lon"])))


def make_map(gps, bounds, seg_df, stops, turns, out_path):
    try:
        import folium
    except ImportError:
        print("[지도] folium이 설치되지 않아 건너뜀: pip install folium")
        return False
    if gps is None or len(gps) < 2:
        print("[지도] GPS 점이 부족해 건너뜀")
        return False
    m = folium.Map(location=[gps["lat"].iloc[0], gps["lon"].iloc[0]], zoom_start=17)
    for k in range(len(bounds) - 1):
        g = gps[(gps["t"] >= bounds[k]) & (gps["t"] <= bounds[k + 1])]
        if len(g) < 2:
            continue
        info = seg_df.loc[k]
        tip = (f"구간 {k} ({info['kind']})  {info['duration']}초  걸음 {info['steps']}  "
               f"케이던스 {info['cadence']}  에너지 {info['energy']}  {info['dist_m']}m")
        folium.PolyLine(list(zip(g["lat"], g["lon"])), weight=6, opacity=0.85,
                        color=SEG_COLORS[k % len(SEG_COLORS)], tooltip=tip).add_to(m)
        folium.Marker(latlon_at(gps, bounds[k]), tooltip=f"구간 {k} 시작 ({bounds[k]:.0f}초)",
                      icon=folium.DivIcon(html=f'<div style="font:bold 12px sans-serif;'
                                               f'background:white;border:2px solid '
                                               f'{SEG_COLORS[k % len(SEG_COLORS)]};'
                                               f'border-radius:50%;width:20px;height:20px;'
                                               f'text-align:center;line-height:17px">{k}</div>')
                      ).add_to(m)
    folium.Marker([gps["lat"].iloc[0], gps["lon"].iloc[0]], tooltip="시작",
                  icon=folium.Icon(color="green")).add_to(m)
    folium.Marker([gps["lat"].iloc[-1], gps["lon"].iloc[-1]], tooltip="끝",
                  icon=folium.Icon(color="red")).add_to(m)
    for a, b in stops:                       # 멈춤 지점 (원 크기 = 멈춘 시간)
        folium.CircleMarker(latlon_at(gps, (a + b) / 2), radius=min(4 + (b - a) / 5, 15),
                            color="black", fill=True, fill_opacity=0.5,
                            tooltip=f"멈춤 {b - a:.0f}초 ({a:.0f}~{b:.0f}초)").add_to(m)
    for tr in turns:                         # 모퉁이
        folium.CircleMarker([tr["lat"], tr["lon"]], radius=6, color="orange", fill=True,
                            tooltip=f"모퉁이 {tr['angle']:.0f}도 ({tr['t']:.0f}초)").add_to(m)
    m.fit_bounds([[gps["lat"].min(), gps["lon"].min()], [gps["lat"].max(), gps["lon"].max()]])
    m.save(out_path)
    return True


def plot_steps(sig, steps, bounds, stops, gps, turns, info, out_path):
    """확인용 그래프: ① 걸음 감지(30초) ② 케이던스와 구간 경계 ③ 속도와 모퉁이."""
    try:
        import matplotlib
        matplotlib.use("Agg")
        import matplotlib.pyplot as plt
    except ImportError:
        print("[그래프] matplotlib이 없어 건너뜀")
        return
    t, smooth = sig
    fig, axes = plt.subplots(3, 1, figsize=(13, 9))

    ax = axes[0]
    t0 = float(steps["t"].iloc[0]) - 2 if len(steps) else float(t[0])
    m = (t >= t0) & (t <= t0 + 30)
    ax.plot(t[m], smooth[m], lw=1)
    s = steps[(steps["t"] >= t0) & (steps["t"] <= t0 + 30)]
    ax.plot(s["t"], s["amp"], "rv", ms=6)
    ax.set_title(f"1) step detection, 30 s from first step  (mode={info['mode']}, "
                 f"fs={info['fs']:.0f}Hz, prominence={info['prominence']})  "
                 "-> one red mark per footstep?")
    ax.set_xlabel("time (s)")

    ax = axes[1]
    ax.plot(steps["t"], steps["cadence"], ".", ms=3, alpha=0.5, label="cadence")
    ax.plot(steps["t"], steps["cadence"].rolling(9, center=True, min_periods=3).median(),
            lw=1.5, label="median")
    for a, b in stops:
        ax.axvspan(a, b, color="gray", alpha=0.3)
    for k, b in enumerate(bounds):
        ax.axvline(b, color="k", lw=1, ls="--")
        if k < len(bounds) - 1:
            ax.text((b + bounds[k + 1]) / 2, 0.97, str(k), transform=ax.get_xaxis_transform(),
                    ha="center", va="top", fontsize=10, fontweight="bold")
    ax.set_ylabel("steps/min")
    ax.set_title("2) cadence, segment boundaries (dashed), stops (gray)")
    ax.legend(loc="lower right", fontsize=8)

    ax = axes[2]
    if gps is not None:
        ax.plot(gps["t"], gps["speed"], lw=1)
        for tr in turns:
            ax.axvline(tr["t"], color="orange", lw=1.5)
        ax.set_title(f"3) speed (source={gps['speed_src'].iloc[0]}), turns (orange)")
    else:
        ax.set_title("3) no GPS data")
    for b in bounds:
        ax.axvline(b, color="k", lw=1, ls="--")
    ax.set_ylabel("m/s")
    ax.set_xlabel("time (s)")
    for a in axes[1:]:
        a.set_xlim(bounds[0], bounds[-1])
    fig.tight_layout()
    fig.savefig(out_path, dpi=110)
    plt.close(fig)


def plot_route(gps, bounds, stops, turns, out_path):
    """인터넷 없이 보는 경로 그림: 구간별 색, 구간 번호, 멈춤(검정), 모퉁이(주황)."""
    if gps is None or len(gps) < 2:
        return False
    try:
        import matplotlib
        matplotlib.use("Agg")
        import matplotlib.pyplot as plt
    except ImportError:
        return False
    lat0 = float(gps["lat"].mean())
    lon0 = float(gps["lon"].mean())

    def xy(la, lo):   # 위경도 -> 중심 기준 미터
        return ((np.asarray(lo) - lon0) * 111320.0 * math.cos(math.radians(lat0)),
                (np.asarray(la) - lat0) * 111320.0)
    fig, ax = plt.subplots(figsize=(8, 8))
    for k in range(len(bounds) - 1):
        g = gps[(gps["t"] >= bounds[k]) & (gps["t"] <= bounds[k + 1])]
        if len(g) < 2:
            continue
        x, y = xy(g["lat"], g["lon"])
        c = SEG_COLORS[k % len(SEG_COLORS)]
        ax.plot(x, y, color=c, lw=3)
        ax.annotate(str(k), (x[0], y[0]), fontsize=10, fontweight="bold", color=c,
                    bbox=dict(boxstyle="circle,pad=0.2", fc="white", ec=c))
    for a, b in stops:
        x, y = xy(*latlon_at(gps, (a + b) / 2))
        ax.plot(x, y, "o", color="black", ms=min(5 + (b - a) / 4, 16), alpha=0.6)
    for tr in turns:
        x, y = xy(tr["lat"], tr["lon"])
        ax.plot(x, y, "o", mfc="none", mec="orange", mew=2.5, ms=12)
    x, y = xy(gps["lat"].iloc[0], gps["lon"].iloc[0])
    ax.plot(x, y, "g^", ms=12, label="start")
    x, y = xy(gps["lat"].iloc[-1], gps["lon"].iloc[-1])
    ax.plot(x, y, "rs", ms=10, label="end")
    ax.set_aspect("equal")
    ax.set_xlabel("east (m)")
    ax.set_ylabel("north (m)")
    ax.set_title("route: segments (numbers), stops (black), turns (orange)")
    ax.legend(loc="best", fontsize=8)
    ax.grid(alpha=0.3)
    fig.tight_layout()
    fig.savefig(out_path, dpi=110)
    plt.close(fig)
    return True


# ----------------------------------------------------------------------------
# 8. 실행
# ----------------------------------------------------------------------------
def to_jsonable(o):
    if isinstance(o, np.bool_):
        return bool(o)
    if isinstance(o, np.integer):
        return int(o)
    if isinstance(o, np.floating):
        return None if np.isnan(o) else float(o)
    if isinstance(o, np.ndarray):
        return o.tolist()
    raise TypeError(type(o))


def run(data, out_dir, seed=None, check_only=False, true_steps=None, true_dist=None,
        audio="mp3", genre="lofi", cfg=CONFIG, form="auto", daw=False, intro_seed=None, intro="auto"):
    """불러온 데이터 한 건으로 전체 단계를 실행. 반환: summary dict.
    intro_seed: pop 시작 섹션 랜덤 진행의 시드(없으면 실행할 때마다 새로 뽑음).
    intro: pop 시작 방식(auto = 곡 구성의 기본값, normal / sabi / drums)."""
    cfg = dict(cfg, intro_seed=intro_seed, intro_mode=intro if intro in INTRO_KINDS else None)
    present = [k for k in ("acc", "loc", "grav", "ped") if data.get(k) is not None and len(data[k])]
    aligned, basis, origin = align_times([data[k] for k in present])
    frames = dict(zip(present, aligned))
    acc, loc, grav = frames["acc"], frames.get("loc"), frames.get("grav")
    ped = frames.get("ped")
    start_hour = start_hour_from(origin, cfg)
    print(f"\n===== {data['label']} =====")
    if data.get("files"):
        print(f"[파일] 사용: {data['files']}" +
              (f"  (전체 CSV: {data['all_files']})" if data.get("all_files") else ""))
    info_lines, warns = data_report(acc, loc, grav, basis, cfg)
    for line in info_lines:
        print("[점검]", line)
    for w in warns:
        print("[경고]", w)
    if origin is not None:
        tz = timezone(timedelta(hours=cfg["utc_offset_hours"]))
        print(f"[점검] 기록 시작 시각: {datetime.fromtimestamp(origin, tz):%Y-%m-%d %H:%M:%S}")
    if check_only:
        return {"label": data["label"], "check": info_lines, "warnings": warns}

    os.makedirs(out_dir, exist_ok=True)

    # 2) 걸음 감지
    steps, sig, sinfo = detect_steps(acc, grav, cfg)
    print(f"[걸음] {sinfo['mode_desc']}, 샘플링 {sinfo['fs_raw']}Hz, "
          f"감지된 걸음 {len(steps)}개 (외딴 피크 {sinfo['isolated_removed']}개 제거)")
    t_start, t_end = float(sig[0][0]), float(sig[0][-1])

    calib = None
    if ped is not None and ped["steps"].notna().sum() >= 2:
        p = ped[(ped["t"] >= t_start) & (ped["t"] <= t_end)]["steps"].dropna()
        if len(p) >= 2:
            phone = int(p.iloc[-1] - p.iloc[0])
            err = (len(steps) - phone) / max(phone, 1) * 100
            calib = {"phone_pedometer_steps": phone, "detected_steps": len(steps),
                     "error_vs_phone_pct": round(err, 1)}
            print(f"[검증] 폰 만보기 {phone}걸음 / 감지 {len(steps)}걸음 -> 차이 {err:+.1f}% "
                  "(폰 만보기도 오차가 있으니 참고값)")
    if true_steps:
        calib = calib or {}
        err = (len(steps) - true_steps) / true_steps * 100
        calib.update({"true_steps": true_steps, "detected_steps": len(steps),
                      "error_pct": round(err, 1)})
        print(f"[보정] 실제 {true_steps}걸음 / 감지 {len(steps)}걸음 -> 오차 {err:+.1f}%"
              + ("  (±5% 안이면 양호)" if abs(err) <= 5 else "  -> prominence_ratio 등 조정 필요"))

    if len(steps) < 10:
        plot_steps(sig, steps, [t_start, t_end], [], None, [], sinfo,
                   os.path.join(out_dir, "steps.png"))
        raise SystemExit("걸음이 너무 적게 감지됨: steps.png를 보고 CONFIG의 prominence_ratio, "
                         "min_prominence 등을 조정하세요.")

    # 3) GPS 정리 + 구간 분할
    gps = clean_gps(loc, steps, cfg)
    bounds, stops, turns = segment(steps, gps, t_start, t_end, cfg)
    print(f"[구간] GPS 점 {0 if gps is None else len(gps)}개, 멈춤 {len(stops)}번, "
          f"모퉁이 {len(turns)}개 -> 구간 {len(bounds) - 1}개")
    print(f"       경계 시각 {[round(b, 1) for b in bounds]}")

    # 4) 요약
    seg_df, steps, day = build_summaries(steps, gps, bounds, stops, start_hour, cfg)
    print("[요약]\n" + seg_df.to_string(index=False))
    print("[하루]", {k: v for k, v in day.items() if k != "mood"})
    print("[성격]", day["mood"])

    if true_steps and true_dist:
        calib["true_dist_m"] = true_dist
        calib["true_stride_m"] = round(true_dist / true_steps, 3)
        calib["gps_dist_m"] = day["total_dist_m"]
        print(f"[보정] 실제 보폭 {true_dist / true_steps:.2f}m, GPS 거리 {day['total_dist_m']}m "
              f"(실제 {true_dist}m) -> 기본 보폭(default_stride_m)을 이 값으로 바꿔도 됨")

    # 5) 진행 선택 + 스타일
    seed = seed if seed is not None else seed_from_day(day)
    prog, top3 = choose_progression(day["mood"], seed)
    style = pick_style(day["variability"], cfg)
    print(f"[선택] 스타일={style}, 후보={top3}, 선택={prog['name']} {prog['chords']}")

    # 6) 작곡
    genres = [g for g in GENRES] if genre == "all" else [genre]
    saved = ["summary.json", "steps.png"]
    songs = {}
    jobs = []                                                  # (장르, 곡 구성) 조합
    for g in genres:
        forms = list(FORMS) if (form == "all" and GENRES[g].get("forms")) else [form]
        jobs += [(g, f) for f in forms]
    for g, f in jobs:
        multi_g, multi_f = len(genres) > 1, sum(1 for x, _ in jobs if x == g) > 1
        name = "song" + (f"_{g}" if multi_g else "") + (f"_{f}" if multi_f else "")
        key = g + (f"_{f}" if multi_f else "")
        mid_path = os.path.join(out_dir, name + ".mid")
        songs[key] = compose(seg_df, steps, day, prog, style, seed, mid_path, cfg, genre=g, form=f)
        s_ = songs[key]
        print(f"[곡:{key}] 템포 {s_['bpm']}→{s_['bpm_peak']} BPM, {s_['key']}, {s_['song_length_sec']}초, 편곡 단계 {s_['levels']}")
        if s_.get("form"):
            print(f"[구성:{key}] {s_['form_name']} - {s_['form_why']}")
            print(f"[시작 방식:{key}] {INTRO_KINDS.get(s_.get('intro'), '-')} - {s_.get('intro_why')}")
        if s_.get("intro_random"):
            ir = s_["intro_random"]
            print(f"[시작:{key}] 시작 {ir['bars']}마디 랜덤 진행 {ir['name']}: {' '.join(ir['chords'][:8])} "
                  f"(시드 {ir['seed']} - 같은 진행으로 다시 만들려면 --intro-seed {ir['seed']})")
        if s_.get("harmony_lines"):
            print(f"[화성:{key}] 마디별 코드 (섹션 단위)")
            for line in s_["harmony_lines"]:
                print("       " + line)
        saved.append(name + ".mid")
        if audio:
            for p in render_audio(mid_path, mp3=(audio != "wav"), keep_wav=(audio == "wav"), genre=g):
                saved.append(os.path.basename(p))
        if daw:
            d_dir = os.path.join(out_dir, "daw" + ("" if name == "song" else "_" + name[len("song_"):]))
            export_daw(mid_path, s_, d_dir, g)
            saved.append(os.path.basename(d_dir) + "/")
    song = next(iter(songs.values()))
    print(f"[구조] {song['roles']}, 마디 {song['bars_per_segment']}")

    # 7) 지도, 그래프
    if make_map(gps, bounds, seg_df, stops, turns, os.path.join(out_dir, "route.html")):
        saved.insert(1, "route.html")
    plot_steps(sig, steps, bounds, stops, gps, turns, sinfo, os.path.join(out_dir, "steps.png"))
    if plot_route(gps, bounds, stops, turns, os.path.join(out_dir, "route.png")):
        saved.append("route.png")

    summary = {
        "label": data["label"], "files": data.get("files"),
        "check": info_lines, "warnings": warns, "step_detection": sinfo,
        "calibration": calib, "day": day, "song": song, "seed": int(seed),
        "songs_by_genre": songs if len(songs) > 1 else None,
        "segments": seg_df.to_dict("records"),
        "stops": [{"start": round(a, 1), "end": round(b, 1)} for a, b in stops],
        "turns": turns, "config": cfg,
    }
    with open(os.path.join(out_dir, "summary.json"), "w", encoding="utf-8") as f:
        json.dump(summary, f, ensure_ascii=False, indent=2, default=to_jsonable)
    print(f"완료: {out_dir} 에 {', '.join(saved)} 저장")
    return summary


def find_recordings(folder):
    """batch용: 폴더 안의 zip 파일과, CSV가 들어 있는 하위 폴더를 기록으로 본다."""
    recs = []
    for name in sorted(os.listdir(folder)):
        p = os.path.join(folder, name)
        if os.path.isfile(p) and name.lower().endswith(".zip"):
            recs.append(p)
        elif os.path.isdir(p) and any(f.lower().endswith(".csv") for _, _, fs in os.walk(p) for f in fs):
            recs.append(p)
    return recs


def main():
    for s in (sys.stdout, sys.stderr):
        try:
            s.reconfigure(encoding="utf-8")
        except Exception:
            pass

    ap = argparse.ArgumentParser(description="걸음 데이터 -> MIDI 곡 + 경로 지도")
    ap.add_argument("--dir", help="Sensor Logger 내보내기 zip 파일 또는 압축 푼 폴더")
    ap.add_argument("--acc", help="가속도 CSV 경로 (Accelerometer.csv 또는 TotalAcceleration.csv)")
    ap.add_argument("--loc", help="Location.csv 경로")
    ap.add_argument("--grav", help="Gravity.csv 경로(선택)")
    ap.add_argument("--synthetic", action="store_true", help="합성 데이터로 실행")
    ap.add_argument("--batch", help="이 폴더 안의 모든 기록(zip/폴더)을 차례로 처리")
    ap.add_argument("--make-sample", metavar="DIR", help="Sensor Logger 형식 가짜 CSV를 DIR에 저장")
    ap.add_argument("--check", action="store_true", help="데이터 점검만 하고 끝냄")
    ap.add_argument("--true-steps", type=int, help="보정용: 실제로 센 걸음 수")
    ap.add_argument("--true-dist", type=float, help="보정용: 실제 거리(m), 예: 100")
    ap.add_argument("--out", default=None, help="결과 폴더 (기본: output/<기록 이름>)")
    ap.add_argument("--seed", type=int, default=None, help="곡 선택 시드 고정(생략 시 데이터에서 자동)")
    ap.add_argument("--audio", choices=["mp3", "wav", "none"], default="mp3",
                    help="곡을 소리 파일로도 저장 (기본 mp3, tools/에 FluidSynth와 .sf2 필요)")
    ap.add_argument("--render", nargs="+", metavar="MID", help="이미 있는 .mid 파일을 MP3/WAV로 변환만 함")
    ap.add_argument("--genre", choices=list(GENRES) + ["all"], default="lofi",
                    help="곡 장르: lofi(기본), jazz, pop, all(세 가지 모두 만들어 비교)")
    ap.add_argument("--form", choices=["auto"] + list(FORMS) + ["all"], default="auto",
                    help="pop 곡 구성: auto(걸음 데이터로 고름), basic(기본), sabi(サビ 시작), "
                         "jpop(J-pop 정석: C메로·転調), rock(록·애니송형: 기타 솔로·転調), all(전부 만들어 비교)")
    ap.add_argument("--intro", choices=["auto"] + list(INTRO_KINDS), default="auto",
                    help="pop 시작 방식: auto(처음부터 달린 기록만 sabi, 나머지는 drums/guitar/piano 랜덤), "
                         "normal(화음 -> 하이햇), sabi(サビ 시작, 전원이 한 번에), drums(드럼 -> 기타 -> 전원), "
                         "guitar(기타 -> 드럼·베이스 -> 전원), piano(피아노 -> 드럼·베이스 -> 전원)")
    ap.add_argument("--intro-seed", type=int, default=None,
                    help="pop 시작 섹션 랜덤 진행의 시드(생략하면 실행할 때마다 새로 뽑음, 출력된 시드로 재현)")
    ap.add_argument("--daw", action="store_true",
                    help="DAW용 파일도 저장: 결과 폴더/daw/ 에 트랙별 MIDI·WAV 스템, 섹션 마커 MIDI, README")
    args = ap.parse_args()
    audio = None if args.audio == "none" else args.audio

    if args.render:
        g = args.genre if args.genre != "all" else None
        for mid in args.render:
            made = render_audio(mid, mp3=(args.audio != "wav"), keep_wav=(args.audio == "wav"), genre=g)
            print(f"[소리] {mid} -> {', '.join(made) if made else '실패'}")
        return

    if args.make_sample:
        write_sample(args.make_sample)
        return

    if args.batch:
        recs = find_recordings(args.batch)
        if not recs:
            raise SystemExit(f"{args.batch} 안에 zip 파일이나 CSV 폴더가 없습니다.")
        base = args.out or "output"
        rows = []
        for p in recs:
            try:
                data = load_recording(p)
                s = run(data, os.path.join(base, data["label"]), args.seed, args.check,
                        audio=audio, genre=args.genre, form=args.form, daw=args.daw, intro_seed=args.intro_seed,
                        intro=args.intro)
                if args.check:
                    rows.append({"기록": data["label"], "경고": len(s["warnings"])})
                else:
                    rows.append({"기록": data["label"], "분": round(s["day"]["duration_sec"] / 60, 1),
                                 "걸음": s["day"]["steps"], "케이던스": s["day"]["mean_cadence"],
                                 "변동성": s["day"]["variability"], "굴곡도": s["day"]["curviness"],
                                 "스타일": s["song"]["style"], "진행": s["song"]["progression"],
                                 "조": s["song"]["key"], "BPM": s["song"]["bpm"]})
            except (Exception, SystemExit) as e:
                print(f"[실패] {p}: {e}")
                rows.append({"기록": os.path.basename(p), "오류": str(e)[:80]})
        table = pd.DataFrame(rows)
        print("\n===== 기록 비교 =====\n" + table.to_string(index=False))
        os.makedirs(base, exist_ok=True)
        table.to_csv(os.path.join(base, "batch_summary.csv"), index=False, encoding="utf-8-sig")
        print(f"비교표 저장: {base}/batch_summary.csv")
        return

    if args.dir:
        data = load_recording(args.dir)
    elif args.acc:
        data = load_files(args.acc, args.loc, args.grav)
    else:
        if not args.synthetic:
            print("[안내] 입력이 없어 합성 데이터로 실행합니다. (--dir 또는 --acc/--loc 지정)")
        tot, _, loc = make_synthetic()
        data = {"acc": load_xyz(tot), "grav": None, "loc": load_location(loc),
                "label": "synthetic", "files": None}
    out = args.out or os.path.join("output", data["label"])
    run(data, out, args.seed, args.check, args.true_steps, args.true_dist, audio, args.genre, form=args.form,
        daw=args.daw, intro_seed=args.intro_seed, intro=args.intro)


if __name__ == "__main__":
    main()
