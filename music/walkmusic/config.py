"""설정값: CONFIG(걸음 감지·구간·곡 길이 숫자), 성격(MOODS), Sensor Logger 파일 이름

(walk_music.py를 역할별로 나눈 모듈. 다른 모듈에서 쓰는 이름은 아래 import에 모여 있다.)
"""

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
