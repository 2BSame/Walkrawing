package com.walkrawing.recorder

/** 기록 설정. 여기 숫자만 바꾸면 다음 기록부터 적용된다. */
object RecorderConfig {
    /**
     * 가속도 요청 간격(마이크로초). 10_000 = 100Hz로, Sensor Logger 기본값(10ms)과 같다.
     * 실제 빈도는 기종이 정한다(SM-A546S + Sensor Logger에서 약 60Hz). 음악 쪽은 45Hz 이상이면 된다.
     */
    const val ACC_SAMPLING_US = 10_000

    /**
     * 센서 배치 지연(마이크로초). 센서 칩이 이만큼 모았다가 한 번에 보낸다. CPU를 덜 깨운다.
     * 각 값의 시각은 센서가 잰 시각이라 배치해도 시간 정보는 그대로다.
     */
    const val SENSOR_BATCH_US = 1_000_000

    /** 중력(Gravity)도 기록할지. 자이로가 같이 켜져 배터리를 더 쓴다. 기존 기록(베스트 곡 포함)에도 없었다. */
    const val RECORD_GRAVITY = false

    /** GPS 요청 간격(ms). Sensor Logger 기록은 약 1초였다. */
    const val LOCATION_INTERVAL_MS = 1_000L

    /** 파일로 내려 쓰는 간격(ms). 앱이 강제로 죽으면 최대 이만큼 잃는다. */
    const val FLUSH_INTERVAL_MS = 2_000L

    /** 배터리·절전 상태를 Events.csv에 남기는 간격(ms). */
    const val BATTERY_LOG_INTERVAL_MS = 60_000L

    /** 알림 글자 갱신 간격(ms). */
    const val NOTIFICATION_UPDATE_MS = 5_000L

    /** 가속도 끊김 기준(ns). 음악 쪽 점검(data_report)의 "1초 넘게 끊긴 곳"과 같다. */
    const val ACC_GAP_WARN_NS = 1_000_000_000L

    /** GPS 끊김 기준(ns). 음악 쪽 점검의 "위치 기록이 10초 넘게 끊긴 곳"과 같다. */
    const val LOCATION_GAP_WARN_NS = 10_000_000_000L

    /** 최대 기록 시간(ms). 정지를 잊어도 이 시간이 지나면 저장하고 멈춘다. */
    const val MAX_RECORDING_MS = 6 * 60 * 60 * 1000L
}
