package com.walkrawing.recorder;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** 기록 설정. 여기 숫자만 바꾸면 다음 기록부터 적용된다. */
public final class RecorderConfig {
    private RecorderConfig() {}

    /**
     * 움직임 센서(가속도·중력 제외 가속도·자이로·방향) 요청 간격(마이크로초).
     * 10_000 = 100Hz로, Sensor Logger 기본값(10ms)과 같다. 실제 빈도는 기종이 정한다
     * (SM-A546S + Sensor Logger에서 약 60Hz). 음악 쪽은 가속도가 45Hz 이상이면 된다.
     */
    public static final int ACC_SAMPLING_US = 10_000;

    // 기록할 센서. Sensor Logger로 기록하던 구성(Accelerometer, Gyroscope, Orientation, Location, Pedometer)과 같다.
    // TotalAcceleration(중력 포함 가속도)과 Location, Pedometer는 항상 기록한다. 음악 쪽은 TotalAcceleration으로 걸음을 찾는다.

    /** 중력을 뺀 가속도(Accelerometer.csv, TYPE_LINEAR_ACCELERATION). Sensor Logger의 Accelerometer와 같은 뜻이다. */
    public static final boolean RECORD_LINEAR_ACC = true;

    /** 자이로(Gyroscope.csv, rad/s, TYPE_GYROSCOPE). */
    public static final boolean RECORD_GYROSCOPE = true;

    /** 방향(Orientation.csv: 사원수 + roll·pitch·yaw 라디안, TYPE_ROTATION_VECTOR). 지자기 센서도 같이 켜진다. */
    public static final boolean RECORD_ORIENTATION = true;

    /**
     * 센서 배치 지연(마이크로초). 센서 칩이 이만큼 모았다가 한 번에 보낸다. CPU를 덜 깨운다.
     * 각 값의 시각은 센서가 잰 시각이라 배치해도 시간 정보는 그대로다.
     */
    public static final int SENSOR_BATCH_US = 1_000_000;

    /** 중력 벡터(Gravity.csv)도 기록할지. Sensor Logger 기록(베스트 곡 포함)에도 없었다. 켜면 음악 쪽이 수직 방향 계산에 쓴다. */
    public static final boolean RECORD_GRAVITY = false;

    /** GPS 요청 간격(ms). Sensor Logger 기록은 약 1초였다. */
    public static final long LOCATION_INTERVAL_MS = 1_000L;

    /** 파일로 내려 쓰는 간격(ms). 앱이 강제로 죽으면 최대 이만큼 잃는다. */
    public static final long FLUSH_INTERVAL_MS = 2_000L;

    /** 배터리·절전 상태를 Events.csv에 남기는 간격(ms). */
    public static final long BATTERY_LOG_INTERVAL_MS = 60_000L;

    /** 알림 글자 갱신 간격(ms). */
    public static final long NOTIFICATION_UPDATE_MS = 5_000L;

    /** 가속도 끊김 기준(ns). 음악 쪽 점검(data_report)의 "1초 넘게 끊긴 곳"과 같다. */
    public static final long ACC_GAP_WARN_NS = 1_000_000_000L;

    /** GPS 끊김 기준(ns). 음악 쪽 점검의 "위치 기록이 10초 넘게 끊긴 곳"과 같다. */
    public static final long LOCATION_GAP_WARN_NS = 10_000_000_000L;

    /** 최대 기록 시간(ms). 정지를 잊어도 이 시간이 지나면 저장하고 멈춘다. */
    public static final long MAX_RECORDING_MS = 6 * 60 * 60 * 1000L;

    // ---- 자동 걸음 기록(2026-11-24 사용자 지시) ----
    // 켜 두면 백그라운드에서 기다리다가, 폰을 들고 밖에 나가 걸으면 기록을 시작한다.
    // 1시간 기록하고, 그때도 걷고 있으면 1시간씩 늘린다(최대 MAX_RECORDING_MS). 정해 둔 시간 동안 움직이지 않으면 멈춘다.

    /** 걷기 시작으로 볼 걸음 수: AUTO_START_WINDOW_MS 안에 이만큼 걸으면 밖인지 확인한다. */
    public static final int AUTO_START_STEPS = 40;
    public static final long AUTO_START_WINDOW_MS = 2 * 60 * 1000L;

    /** 밖인지 확인: GPS가 이 정확도(m) 안으로 잡히면 밖이다(실내에서는 GPS가 거의 안 잡힌다). */
    public static final float AUTO_OUTDOOR_ACCURACY_M = 30f;
    /** GPS를 기다리는 시간. 그 안에 안 잡히면 실내로 보고, AUTO_RETRY_COOLDOWN_MS 뒤에 다시 본다. */
    public static final long AUTO_GPS_WAIT_MS = 90 * 1000L;
    public static final long AUTO_RETRY_COOLDOWN_MS = 3 * 60 * 1000L;

    /** 자동 기록 한 번의 길이와 늘리는 단위(1시간). 끝날 때 AUTO_MOVING_RECENT_MS 안에 움직였으면 늘린다. */
    public static final long AUTO_SESSION_MS = 60 * 60 * 1000L;
    public static final long AUTO_EXTEND_MS = 60 * 60 * 1000L;
    public static final long AUTO_MOVING_RECENT_MS = 2 * 60 * 1000L;

    /** 움직이지 않으면 멈추는 시간(분). 설정에서 고른다(기본 7분, 사용자 지시 "5~10분"). */
    public static final List<Integer> AUTO_IDLE_CHOICES_MIN = Collections.unmodifiableList(Arrays.asList(5, 7, 10));
    public static final int AUTO_IDLE_DEFAULT_MIN = 7;

    /** 가속도로 움직임 판단(만보기가 없을 때 보조): |가속도 크기 - 9.81|의 지수평균이 이보다 크면 움직이는 중. */
    public static final double AUTO_MOVE_ACC_THRESHOLD = 0.6;

    /** 기다리는 동안 만보기 값을 모아 보내는 최대 지연(마이크로초). 길수록 배터리를 덜 쓴다. */
    public static final int AUTO_STEP_LATENCY_US = 20_000_000;
}
