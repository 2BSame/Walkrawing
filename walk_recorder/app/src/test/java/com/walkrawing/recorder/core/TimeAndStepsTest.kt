package com.walkrawing.recorder.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TimeAndStepsTest {

    @Test
    fun timeBaseMapsElapsedToEpochAndSinceStart() {
        val tb = TimeBase(startElapsedNs = 5_000_000_000L, startEpochMs = 1_794_877_890_901L)
        assertEquals(1_794_877_890_901_000_000L, tb.epochNs(5_000_000_000L))
        assertEquals(1_794_877_891_901_000_000L, tb.epochNs(6_000_000_000L))
        assertEquals(1_000_000_000L, tb.sinceStartNs(6_000_000_000L))
        assertEquals(-2_000_000_000L, tb.sinceStartNs(3_000_000_000L))   // 시작 전에 잡힌 GPS 점
    }

    @Test
    fun sensorClockKeepsNormalTimestamps() {
        val c = SensorClock()
        // 배치 전송으로 0.8초 늦게 도착해도 보정하지 않는다
        assertEquals(100_000_000_000L, c.correct(100_000_000_000L, 100_800_000_000L))
        assertEquals(0L, c.offsetNs)
    }

    @Test
    fun sensorClockFixesOtherTimeBase() {
        val c = SensorClock()
        // 센서 시각이 부팅 뒤 깨어 있던 시간 기준이라 1시간 뒤처진 기종
        val first = c.correct(eventNs = 1_000_000_000_000L, nowElapsedNs = 4_600_000_000_000L)
        assertEquals(4_600_000_000_000L, first)
        assertEquals(4_600_020_000_000L, c.correct(1_000_020_000_000L, 4_600_030_000_000L))
    }

    @Test
    fun applyDoesNotDecideOffset() {
        val c = SensorClock()
        // 만보기 첫 값: 2시간 전 마지막 걸음 시각. 이것으로 보정값을 정하면 안 된다.
        assertEquals(100_000_000_000L, c.apply(100_000_000_000L))
        assertEquals(false, c.decided)
        // 그다음 가속도 값으로 정한다(정상 기종이라 보정 없음)
        assertEquals(7_300_000_000_000L, c.correct(7_300_000_000_000L, 7_300_500_000_000L))
        assertEquals(0L, c.offsetNs)
        assertEquals(7_301_000_000_000L, c.apply(7_301_000_000_000L))
    }

    @Test
    fun stepBaselineStartsAtZeroAndSurvivesReset() {
        val s = StepBaseline()
        assertEquals(0L, s.toSession(12_345))
        assertEquals(6L, s.toSession(12_351))
        assertEquals(50L, s.toSession(12_395))
        // 센서가 0으로 리셋된 뒤 3걸음
        assertEquals(53L, s.toSession(3))
        assertEquals(60L, s.toSession(10))
    }

    @Test
    fun streamStatsFindsGapsAndRate() {
        val st = StreamStats(gapWarnNs = 1_000_000_000L, rateWindowNs = 5_000_000_000L)
        val periodNs = 16_666_667L                       // 60Hz
        var t = 0L
        repeat(600) { assertEquals(0L, st.onEvent(t)); t += periodNs }   // 10초
        val gapEnd = t + 3_000_000_000L                  // 3초 끊김(화면 꺼짐에서 흔한 증상)
        val gap = st.onEvent(gapEnd)
        assertEquals(gapEnd - (t - periodNs), gap)
        t = gapEnd + periodNs
        repeat(600) { st.onEvent(t); t += periodNs }
        assertEquals(1, st.gapsOverWarn)
        assertEquals(1201L, st.rows)
        assertTrue("최대 끊김 ${st.maxGapNs}", st.maxGapNs in 3_000_000_000L..3_020_000_000L)
        assertEquals(60.0, st.recentRateHz, 0.5)
        assertTrue(st.meanRateHz() < 60.0)               // 평균에는 끊김이 섞인다
    }
}
