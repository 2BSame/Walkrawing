package com.walkrawing.engine

import kotlin.math.max
import kotlin.math.min

/**
 * 걸음 3D 작품의 시간 정보(2026-11-25 인포그래픽): 걸음 경로 진행도 점(Walk3D.RESAMPLE_N개)마다
 *  - 걸음 템포(분당 걸음): 그 순간이 든 구간(SegRow)의 템포. 멈춘 구간·기록 사이 = 0
 *  - 하루 중 시각(초): 기록 시작 시각 + 기록 안의 시간
 * 시간축은 Walk3D.mergeDay·resampleByTime과 같다(기록을 이어 붙이고 사이는 gapSec초).
 */
object ArtTimeline {
    fun build(recs: List<Period.Record>, n: Int = Walk3D.RESAMPLE_N, gapSec: Double = 4.0): Pair<DoubleArray, DoubleArray>? {
        class R(val rec: Period.Record, val offsetMs: Double, val t0Ms: Double, val durMs: Double, val startSec: Double)
        val rs = ArrayList<R>()
        var offset = 0.0
        for (r in recs.filter { it.path.size >= 2 }) {
            val s = r.path.sortedBy { it.tMs }
            val t0 = s.first().tMs; val dur = s.last().tMs - t0
            val hms = runCatching { r.start.substring(11, 19).split(":").map { it.toInt() } }.getOrNull() ?: listOf(0, 0, 0)
            rs += R(r, offset, t0, dur, hms[0] * 3600.0 + hms[1] * 60 + hms[2])
            offset += dur + gapSec * 1000
        }
        if (rs.isEmpty()) return null
        val last = rs.last().offsetMs + rs.last().durMs
        if (last <= 0) return null
        val tempo = DoubleArray(n); val clock = DoubleArray(n)
        for (k in 0 until n) {
            val tm = last * k / (n - 1)
            val r = rs.lastOrNull { it.offsetMs <= tm + 1e-6 } ?: rs.first()
            val inGap = tm > r.offsetMs + r.durMs
            val tSec = (r.t0Ms + min(tm - r.offsetMs, r.durMs)) / 1000
            clock[k] = r.startSec + tSec
            tempo[k] = if (inGap) 0.0 else {
                val seg = r.rec.segments.firstOrNull { tSec >= it.start && tSec < it.end } ?: r.rec.segments.lastOrNull { tSec >= it.start }
                if (seg == null || seg.kind == "stop") 0.0 else (seg.cadence ?: 0.0)
            }
        }
        // 구간 경계가 계단처럼 튀지 않게 살짝 다듬기(5점 이동평균)
        val sm = DoubleArray(n) { i -> var s = 0.0; var c = 0; for (j in max(0, i - 2)..min(n - 1, i + 2)) { s += tempo[j]; c++ }; s / c }
        return sm to clock
    }
}
