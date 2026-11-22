package com.walkrawing.recorder.core

/**
 * 센서 하나의 기록 상태: 행 수, 최근 빈도, 가장 긴 끊김, 기준보다 긴 끊김 횟수.
 * 시각은 센서가 잰 시각(나노초)이다. 화면이 꺼졌을 때 데이터가 비는지 보는 데 쓴다.
 *
 * @param gapWarnNs 이보다 긴 간격을 "끊김"으로 센다. 가속도는 1초(음악 쪽 점검과 같은 기준), GPS는 10초.
 * @param rateWindowNs 최근 빈도를 계산하는 창 길이.
 */
class StreamStats(
    private val gapWarnNs: Long = 1_000_000_000L,
    private val rateWindowNs: Long = 5_000_000_000L,
) {
    var rows: Long = 0L
        private set
    var firstNs: Long = 0L
        private set
    var lastNs: Long = 0L
        private set
    var maxGapNs: Long = 0L
        private set
    var gapsOverWarn: Int = 0
        private set
    /** 최근 창(기본 5초)에서 잰 빈도(Hz). 아직 창이 안 찼으면 0. */
    var recentRateHz: Double = 0.0
        private set

    private var windowStartNs = 0L
    private var windowRows = 0L

    /** 이벤트 하나를 센다. 끊김(gapWarnNs 초과)이었으면 그 길이(나노초)를, 아니면 0을 돌려준다. */
    fun onEvent(tNs: Long): Long {
        var gap = 0L
        if (rows == 0L) {
            firstNs = tNs
            windowStartNs = tNs
        } else {
            val dt = tNs - lastNs
            if (dt > maxGapNs) maxGapNs = dt
            if (dt > gapWarnNs) {
                gapsOverWarn++
                gap = dt
                windowStartNs = tNs      // 끊김을 빈도 창에 섞지 않는다
                windowRows = 0
            }
        }
        if (tNs > lastNs || rows == 0L) lastNs = tNs
        rows++
        windowRows++
        val span = tNs - windowStartNs
        if (span >= rateWindowNs) {
            recentRateHz = (windowRows - 1) * 1e9 / span
            windowStartNs = tNs
            windowRows = 1
        }
        return gap
    }

    /** 처음부터 지금까지 평균 빈도(Hz). */
    fun meanRateHz(): Double =
        if (rows > 1 && lastNs > firstNs) (rows - 1) * 1e9 / (lastNs - firstNs) else 0.0
}
