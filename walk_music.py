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
    """'bVII', 'ii7', 'Imaj7' -> (루트 반음 오프셋, 구성음 간격 리스트)."""
    m = re.match(r"^([b#]?)([ivIV]+)(maj7|m7|7)?$", rn)
    if not m:
        raise ValueError(f"알 수 없는 코드 표기: {rn}")
    acc, numeral, ext = m.groups()
    is_minor = numeral.islower()
    root = DEGREES[numeral.upper()] + (-1 if acc == "b" else 1 if acc == "#" else 0)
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
    },
    "pop": {
        "desc": "팝: 16분 당김음 피아노, 뮤트 기타 16분 커팅, 촘촘한 하이햇·고스트 스네어·싱코페이션 베이스, "
                "브레이크다운에서 악기가 하나씩 쌓여 화음 완성",
        "tempo_ratio": 1.05, "bpm_range": (108, 132), "bpm_max": 140, "tempo_push": 0.12,
        "swing": 0.5, "swing_unit": 16, "ext": "add9", "stack_build": True,
        "programs": {"keys": 0, "melody": 81, "bass": 38, "pad": 90, "arp": 27, "mute": 28, "drone": 90},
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
        skip = (numeral.upper() in ("III", "VII") and acc == "") or (mode == "minor" and numeral == "V")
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


def smoothstep(a, b, x):
    t = min(max((x - a) / max(b - a, 1e-9), 0.0), 1.0)
    return t * t * (3 - 2 * t)


def plan_bars(seg_df, roles, bars_per_seg, day, base_bpm, G):
    """
    마디마다 편곡 단계(0~4)와 템포를 정한다.
    단계는 노래 형식 틀을 따른다: 인트로 - 벌스 - 코러스 - 벌스 - 코러스 - 브레이크다운 - 마지막 코러스 - 아웃트로.
      벌스(V): 앞 절반 2, 뒤 절반 3(쌓아 올리기)   코러스(C): 4   브레이크다운(B): 앞 절반 1, 뒤 절반 2
    걸음 데이터는 여기에 얹힌다: 구간 에너지가 하루 평균보다 높으면 +1, 낮으면 -1(형식 범위 안에서),
    뛴 구간(chorus 역할)은 4, 멈춘 구간(rest)은 1.
    """
    plan = []
    for k, nb in enumerate(bars_per_seg):
        for b in range(nb):
            plan.append({"k": k, "b": b, "nb": nb, "role": roles[k]})
    total = len(plan)
    mean_e = float(day["energy"])
    mean_cad = float(day["mean_cadence"])

    # 형식 틀: 인트로/아웃트로 사이 마디에 섹션을 배치
    mid = [i for i, pl in enumerate(plan) if pl["role"] not in ("intro", "outro")]
    form = [("V", 1.2), ("C", 1.0), ("V", 1.0), ("C", 1.0), ("B", 0.8), ("C", 1.2)]
    if len(mid) < 24:
        form = [("V", 1.0), ("C", 1.0), ("B", 0.6), ("C", 1.0)]
    wsum = sum(w for _, w in form)
    edges = np.round(np.cumsum([0] + [w / wsum * len(mid) for _, w in form])).astype(int)
    section = {}
    for (name, _), a, c in zip(form, edges[:-1], edges[1:]):
        for j, i in enumerate(mid[a:c]):
            section[i] = (name, j, c - a)
    limits = {"V": (1, 3), "C": (3, 4), "B": (1, 2)}

    ema = None
    for i, pl in enumerate(plan):
        p = i / max(total - 1, 1)
        e = float(seg_df.loc[pl["k"], "energy"])
        role, b, nb = pl["role"], pl["b"], pl["nb"]
        if role == "intro":
            level = 0 if b < max(1, nb // 2) else 1
            pl["section"] = "intro"
        elif role == "outro":
            level = int(round(3 * (1 - b / max(nb, 1))))
            pl["section"] = "outro"
        else:
            name, j, n = section[i]
            base = {"V": 2 if j < n / 2 else 3, "C": 4, "B": 1 if j < n / 2 else 2}[name]
            off = 1 if e > mean_e + 0.12 else (-1 if e < mean_e - 0.12 else 0)
            lo, hi = limits[name]
            level = int(np.clip(base + off, lo, hi))
            if role == "chorus":
                level = 4
            elif role == "rest":
                level = 1
            pl["section"], pl["sec_j"], pl["sec_n"] = name, j, n
        pl["level"] = level

        target = base_bpm * (1 + G["tempo_push"] * smoothstep(0.05, 0.75, p))
        cad = seg_df.loc[pl["k"], "cadence"]
        if G["tempo_push"] > 0 and cad is not None and not pd.isna(cad):
            target *= (float(cad) / mean_cad) ** 0.3          # 빨리 걸은 구간은 조금 더 빠르게
        if role == "outro" and b >= nb - 2 and G["tempo_push"] > 0:
            target *= 0.94                                    # 마지막 두 마디는 살짝 늦춤
        ema = target if ema is None else ema + 0.35 * (target - ema)
        pl["bpm"] = float(np.clip(round(ema), G["bpm_range"][0], G["bpm_max"]))
    return plan


def compose_genre(seg_df, steps, day, prog, style, seed, out_path, genre, cfg=CONFIG):
    import pretty_midi
    G = GENRES[genre]
    P = G["programs"]
    rng = np.random.default_rng(seed + 1)

    # ---- 뼈대: 템포, 조, 음계, 구조 ----
    lo_bpm, hi_bpm = G["bpm_range"]
    base_bpm = float(np.clip(round(day["mean_cadence"] * G["tempo_ratio"]), lo_bpm, hi_bpm))
    est_bpm = base_bpm * (1 + 0.6 * G["tempo_push"])
    bars_per_seg, roles = plan_structure(seg_df, style, 240.0 / est_bpm, cfg)
    plan = plan_bars(seg_df, roles, bars_per_seg, day, base_bpm, G)

    tonic = int(np.random.default_rng(seed + 7).integers(12))
    mode = prog["mode"]
    scale_mode = prog.get("scale", mode)
    scale_pcs = {(tonic + x) % 12 for x in (MAJOR_SCALE if scale_mode == "major" else MINOR_SCALE)}
    chords = prog["chords"]

    insts = {}

    def get(name, program, drum=False):
        if name not in insts:
            insts[name] = pretty_midi.Instrument(program=program, is_drum=drum, name=name)
        return insts[name]

    def add(name, program, pitch, start, dur, vel, drum=False, jitter=0.008):
        st = max(0.0, start + (rng.normal(0, jitter) if jitter else 0.0))
        v = int(np.clip(vel + rng.normal(0, 4), 1, 127))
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
        rn = chords[0] if style == "vamp" else chords[gb % len(chords)]
        root_off, iv = chord_tones(rn, mode, G["ext"])
        root_pc = (tonic + root_off) % 12
        return rn, root_pc, [(root_pc + i) % 12 for i in iv], iv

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
    for extra, pan in (("pad", 40), ("arp", 88), ("brass", 80), ("mute", 30), ("solo", 72)):
        if extra in P:
            mix[extra] = (P[extra], 75, pan, 84)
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
    prev_bass = (blo + bhi) // 2
    prev_mel = None
    day_energy = float(day["energy"])
    bar_starts = []

    for gb, pl in enumerate(plan):
        k, b, nb, role, L = pl["k"], pl["b"], pl["nb"], pl["role"], pl["level"]
        bpm_i = pl["bpm"]
        beat = 60.0 / bpm_i
        s16 = beat / 4
        t0 = clock
        bar_starts.append((t0, bpm_i))
        seg_energy = float(seg_df.loc[k, "energy"])
        seg_steps = steps[steps["seg"] == k]
        nst = len(seg_steps)
        reg = float(np.clip((float(seg_df.loc[k, "stride"]) - 0.5) / 0.4, 0, 1))
        variant = (gb // 8) % 2
        nxt = plan[gb + 1] if gb + 1 < len(plan) else None
        prv = plan[gb - 1] if gb > 0 else None
        phrase_end = gb % 4 == 3
        big_end = gb % 8 == 7
        build = nxt is not None and nxt["level"] >= 3 and nxt["level"] > L
        level_up = prv is not None and L > prv["level"] and L >= 2
        fade = 1.0 - 0.5 * (b / max(nb - 1, 1)) if role == "outro" else 1.0
        prng = np.random.default_rng(seed * 7919 + (gb // 2) * 31 + L)   # 2마디마다 같은 패턴 -> 반복감
        solo_bar = ("solo" in P and L >= 4 and (gb // 4) % 2 == 0
                    and role not in ("intro", "outro", "rest"))

        # pop 브레이크다운: 악기가 하나씩 들어와 화음을 쌓는 구간(그동안 화음 고정)
        stack = (bool(G.get("stack_build")) and pl.get("section") == "B"
                 and role not in ("chorus", "intro", "outro"))
        if stack:
            sj, sn = pl["sec_j"], pl["sec_n"]
            rn, root_pc, cpcs, iv = chord_at(gb - sj)
            if sj < sn - 1:
                nroot_pc, ncpcs = root_pc, cpcs
            else:
                _, nroot_pc, ncpcs, _ = chord_at(gb + 1)
        else:
            rn, root_pc, cpcs, iv = chord_at(gb)
            _, nroot_pc, ncpcs, _ = chord_at(gb + 1)
        vc = voice_chord(upper_of(cpcs, root_pc), prev_voicing, klo, khi)
        prev_voicing = vc

        def nxt_vc():
            return voice_chord(upper_of(ncpcs, nroot_pc), vc, klo, khi)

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
                r = in_range(root_pc, blo, bhi, prev_bass)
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
                hit(nxt_vc() if p16 == 14 else vc, p16, d16, kv)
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
                hit(nxt_vc() if (p16 == 14 and L >= 3) else vc, p16, d16, kv + 6)
            if L >= 4 and not solo_bar:                    # 클라이맥스: 브라스 스탭(솔로와 번갈아)
                for p16 in ((6, 14) if variant == 0 else (2, 10)):
                    hit([p + 12 for p in (nxt_vc() if p16 == 14 else vc)], p16, 2, 76, name="brass",
                        program=P["brass"], roll=0.004)
        else:  # pop: 일정한 펄스 대신 16분 당김음 피아노 + 뮤트 기타 커팅
            lh = in_range(root_pc, 40, 51, 45)              # 피아노 왼손 근음
            if L == 0:
                pat = [(0, 16)]
            elif L == 1:
                pat = [[(0, 6), (10, 6)], [(0, 3), (6, 10)]][variant]
            else:
                pats = [[(0, 3), (3, 3), (6, 2), (10, 3), (13, 3)], [(0, 2), (3, 2), (6, 4), (11, 2), (14, 2)],
                        [(2, 2), (4, 3), (7, 3), (12, 4)], [(0, 3), (3, 3), (8, 2), (11, 3), (14, 2)]]
                pat = pats[int(prng.integers(len(pats)))]
            for p16, d16 in pat:
                notes = nxt_vc() if p16 == 14 else vc
                hit(notes, p16, d16 * (0.8 if L >= 2 else 1.0), kv + (8 if p16 % 4 == 0 else 0), roll=0.004)
                if L >= 4:
                    hit([notes[-1] + 12], p16, d16 * 0.8, kv - 6)
            for p16, d16 in (((0, 6), (10, 6)) if L >= 1 else ((0, 16),)):
                add("keys", P["keys"], lh, pos(t0, p16, s16), d16 * s16 * leg, (kv - 4) * fade)
            if L >= 3:                                      # 뮤트 기타 16분 커팅
                mask = ([1, 0, 1, 1, 0, 1, 1, 0, 1, 0, 1, 1, 0, 1, 1, 0],
                        [1, 1, 0, 1, 1, 0, 1, 1, 0, 1, 1, 0, 1, 1, 0, 1])[variant]
                for p in range(16):
                    if mask[p]:
                        for pitch in vc[-3:]:
                            add("mute", P["mute"], pitch, pos(t0, p, s16), s16 * 0.5,
                                (48 if p % 4 == 0 else 36) * fade, jitter=0.003)
                for pitch in vc:
                    add("pad", P["pad"], pitch + 12, t0, 16 * s16 * 0.99, (30 + 5 * L) * fade, jitter=0)
            if L >= 4:                                      # 기타 16분 아르페지오(3개씩 묶음)
                tones = sorted(vc + [vc[0] + 12])
                order = [0, 2, 4, 1, 3, 4, 0, 2, 4, 1, 3, 4, 2, 4, 3, 1]
                for q in range(16):
                    add("arp", P["arp"], tones[order[q] % len(tones)] + 12, pos(t0, q, s16), s16 * 0.9,
                        (44 if q % 3 == 0 else 34) * fade)

        # ================= 베이스 =================
        r = in_range(root_pc, blo, bhi, prev_bass)
        nr = in_range(nroot_pc, blo, bhi, r)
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
        if phrase_end and L >= 2 and not build:
            fill_from = 8 if big_end else 12
        if build:
            fill_from = 8
        if level_up:
            D(49, 0, 84)                                     # 단계가 오르면 크래시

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
                if L >= 3 and prng.random() < 0.4 and fill_from > 14:
                    D(36, 14, 60)                            # '폭탄' 킥
        elif genre == "pop" and L >= 1:
            # 박자 쪼개기: 당김 킥, 16분 하이햇, 고스트 스네어, 32분 하이햇 롤, 16분 뒷박 탬버린
            if L == 1:
                kicks, snares = [0, 10], []
            elif L == 2:
                kicks, snares = ([0, 6, 10] if variant else [0, 3, 8, 10]), [4, 12]
            elif L == 3:
                kicks, snares = ([0, 3, 6, 10] if variant == 0 else [0, 6, 8, 11, 14]), [4, 12]
            else:
                kicks, snares = ([0, 3, 6, 8, 10, 14] if variant == 0 else [0, 6, 8, 11, 13]), [4, 12]
            for p in kicks:
                if p < fill_from:
                    D(36, p, 84 if p % 4 == 0 else 70)
            for p in snares:
                if p < fill_from:
                    D(38, p, 78)
                    if L >= 3:
                        D(39, p, 56)
            if L >= 2:
                for p in ((7, 9, 15) if L >= 3 else (7, 15)):
                    if p < fill_from and prng.random() < 0.6:
                        D(38, p, 22)
            hstep = 2 if L == 1 else 1
            opens = (14,) if variant == 0 else (6, 14)
            for p in range(0, min(16, fill_from), hstep):
                base = 48 if p % 4 == 0 else (36 if p % 2 == 0 else 26)
                D(46 if (L >= 3 and p in opens) else 42, p, hat_vel(p, base))
            if L == 1:
                for p in range(16):
                    D(82, p, 16 + (6 if p % 2 == 0 else 0))  # 셰이커로 16분 느낌
            if L >= 3 and gb % 2 == 1 and fill_from >= 16:
                for p in (12.5, 13.5, 14.5, 15.5):           # 32분 하이햇 롤
                    D(42, p, 22 + 6 * (p - 12))
            if L >= 4:
                for p in range(1, min(16, fill_from), 2):
                    D(54, p, 26)                             # 16분 뒷박 탬버린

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
        if L >= 1 and role not in ("rest", "intro") and nst and not solo_bar:
            ph = gb % 4
            use_hook = L >= 4 or role == "chorus"
            if use_hook:
                cellset, cont0, reg_shift = hook, contour_h, 5
            else:
                cellset, cont0, reg_shift = verse["dense" if L >= 3 else "sparse"], contour_v, 0
            if L == 1 and ph in (1, 3):
                cell, shift, cont = [], 0, cont0
            elif ph == 0:
                cell, shift, cont = cellset[0], 0, cont0
            elif ph == 1:
                cell, shift, cont = cellset[0], (2 if seg_energy >= day_energy else -2), cont0
            elif ph == 2:
                cell, shift, cont = cellset[1], 1, [-c for c in cont0]
            else:
                cell = [(0, 4), (6, 10)] if L >= 2 and role != "outro" else []
                shift, cont = 0, [0, -1]
            allowed_pcs = set(cpcs) | {s for s in scale_pcs
                                       if all(min((s - c) % 12, (c - s) % 12) >= 2 for c in cpcs)}
            allowed = [p for p in range(mlo, mhi + 1) if p % 12 in allowed_pcs]
            ctones = [p for p in allowed if p % 12 in cpcs]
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
                add("melody", P["melody"], pitch, pos(t0, p16, s16), d16 * s16 * leg, vel * fade)

        clock += 16 * s16

    # ---- 마무리 화음 (2마디) ----
    last_bpm = plan[-1]["bpm"]
    beat = 60.0 / last_bpm
    final = prog.get("final", "i" if mode == "minor" else "I")
    root_off, iv = chord_tones(final, mode, G["ext"])
    root_pc = (tonic + root_off) % 12
    fpcs = [(root_pc + i) % 12 for i in iv]
    end_len = beat * 8
    vc = voice_chord(upper_of(fpcs, root_pc), prev_voicing, klo, khi)
    for j, pitch in enumerate(vc):
        add("keys", P["keys"], pitch, clock + j * 0.03, end_len, 58, jitter=0)
    add("bass", P["bass"], in_range(root_pc, blo, bhi, prev_bass), clock, end_len, 72, jitter=0)
    add("melody", P["melody"], in_range(root_pc, mlo, mhi, prev_mel or (mlo + mhi) // 2),
        clock + beat * 0.5, end_len - beat * 0.5, 62, jitter=0)
    add("drums", 0, 49, clock, 2.0, 70, True, 0)
    add("drums", 0, 36, clock, 0.1, 70, True, 0)
    bar_starts.append((clock, last_bpm))
    clock += end_len

    # ---- 지속음(drone·vamp 스타일) ----
    if style in ("drone", "vamp"):
        d = 36 + ((tonic - 36) % 12) + 12
        add("drone", P["drone"], d, 0.0, clock, 28, jitter=0)
        add("drone", P["drone"], d + 7, 0.0, clock, 20, jitter=0)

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
    for name in ("keys", "pad", "arp", "mute", "brass", "bass", "melody", "solo", "drone", "drums"):
        if name in insts and insts[name].notes:
            pm.instruments.append(insts[name])
    pm.write(out_path)

    names = ["C", "C#", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B"]
    bpms = [pl["bpm"] for pl in plan]
    return {
        "genre": genre, "bpm": int(bpms[0]), "bpm_peak": int(max(bpms)), "bpm_end": int(bpms[-1]),
        "key": names[tonic] + (" minor" if mode == "minor" else " major"),
        "key_pitch_class": int(tonic), "mode": mode, "style": style,
        "progression": prog["name"], "chords": chords, "roles": roles,
        "bars_per_segment": bars_per_seg, "song_length_sec": round(clock, 1),
        "levels": "".join(str(pl["level"]) for pl in plan),
    }


def compose(seg_df, steps, day, prog, style, seed, out_path, cfg=CONFIG, genre="lofi"):
    try:
        import pretty_midi  # noqa: F401
    except ImportError:
        raise SystemExit("pretty_midi가 없습니다: pip install -r requirements.txt")
    return compose_genre(seg_df, steps, day, prog, style, seed, out_path, genre, cfg)


TOOLS_DIR = os.path.join(os.path.dirname(os.path.abspath(__file__)), "tools")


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
    sf2 = sorted(glob.glob(os.path.join(TOOLS_DIR, "*.sf2")))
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
    r = subprocess.run([exe, "-ni", "-q", "-g", "0.6", "-r", "44100", "-O", "s16", "-T", "wav"] + opts +
                       ["-F", wav_path, sf2, midi_path], capture_output=True, text=True)
    if r.returncode != 0 or not os.path.isfile(wav_path):
        print(f"[소리] FluidSynth 실패: {(r.stderr or r.stdout).strip()[:200]}")
        return []
    with wave.open(wav_path, "rb") as w:
        ch, sr = w.getnchannels(), w.getframerate()
        a = np.frombuffer(w.readframes(w.getnframes()), np.int16).astype(np.float32)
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
        audio="mp3", genre="lofi", cfg=CONFIG):
    """불러온 데이터 한 건으로 전체 단계를 실행. 반환: summary dict."""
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
    for g in genres:
        name = "song" if len(genres) == 1 else f"song_{g}"
        mid_path = os.path.join(out_dir, name + ".mid")
        songs[g] = compose(seg_df, steps, day, prog, style, seed, mid_path, cfg, genre=g)
        s_ = songs[g]
        print(f"[곡:{g}] 템포 {s_['bpm']}→{s_['bpm_peak']} BPM, {s_['key']}, {s_['song_length_sec']}초, 편곡 단계 {s_['levels']}")
        saved.append(name + ".mid")
        if audio:
            for p in render_audio(mid_path, mp3=(audio != "wav"), keep_wav=(audio == "wav"), genre=g):
                saved.append(os.path.basename(p))
    song = songs[genres[0]]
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
                        audio=audio, genre=args.genre)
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
    run(data, out, args.seed, args.check, args.true_steps, args.true_dist, audio, args.genre)


if __name__ == "__main__":
    main()
