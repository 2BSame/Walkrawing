package com.walkrawing.recorder.core

import kotlin.math.abs

/**
 * 센서·GPS 시각(부팅 뒤 경과 나노초, SystemClock.elapsedRealtimeNanos 기준)을
 * epoch 나노초와 "기록 시작 뒤 경과"로 바꾼다.
 *
 * 벽시계와 경과 시계는 기록을 시작할 때 한 번만 맞춘다. 그래서 기록 중에 폰 시계가
 * 네트워크 시간으로 바뀌어도 가속도·GPS·만보기 사이의 시간이 어긋나지 않는다.
 */
class TimeBase(val startElapsedNs: Long, val startEpochMs: Long) {
    private val startEpochNs = startEpochMs * 1_000_000L

    fun epochNs(elapsedNs: Long): Long = startEpochNs + (elapsedNs - startElapsedNs)

    fun sinceStartNs(elapsedNs: Long): Long = elapsedNs - startElapsedNs
}

/**
 * SensorEvent.timestamp 보정. 요즘 기종은 거의 elapsedRealtimeNanos 기준이지만, 일부 기종은
 * 다른 기준(부팅 뒤 깨어 있던 시간 등)을 쓴다. 첫 이벤트가 지금 시각과 maxSkewNs 넘게 차이 나면
 * 그 차이를 보정값으로 두고 이후 모든 이벤트에 더한다. 배치 전송(최대 1초 지연)은 차이로 보지 않는다.
 */
class SensorClock(private val maxSkewNs: Long = 10_000_000_000L) {
    var offsetNs: Long = 0L
        private set
    var decided: Boolean = false
        private set

    fun correct(eventNs: Long, nowElapsedNs: Long): Long {
        if (!decided) {
            decided = true
            val skew = nowElapsedNs - eventNs
            if (abs(skew) > maxSkewNs) offsetNs = skew
        }
        return eventNs + offsetNs
    }
}
