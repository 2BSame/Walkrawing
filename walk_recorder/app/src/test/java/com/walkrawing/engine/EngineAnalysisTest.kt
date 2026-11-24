package com.walkrawing.engine

import java.io.File
import kotlin.math.abs
import kotlin.math.max
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Kotlin 걸음 분석이 파이썬 엔진과 같은지(walk_recorder/tools/make_engine_golden.py가 만든 기준값과 비교).
 *  - 합성 기록 2개(저장소): golden 폴더의 synthetic_total(중력 포함), synthetic_linear(중력 제외·주성분) zip·json
 *  - 실제 기록(이 PC에만): app/build/golden_local 폴더에 json이 있으면 같이 비교
 * 걸음 수·구간 경계·구간 표·하루 요약은 같아야 하고, 실수는 부동소수 끝자리 차이만 허용한다.
 */
class EngineAnalysisTest {
    private fun res(name: String) = File(javaClass.classLoader!!.getResource("golden/$name")!!.toURI())

    private fun arr(a: JSONArray) = DoubleArray(a.length()) { if (a.isNull(it)) Double.NaN else a.getDouble(it) }
    private fun maxDiff(a: DoubleArray, b: DoubleArray): Double {
        var m = 0.0
        for (i in a.indices) if (!(a[i].isNaN() && b[i].isNaN())) m = max(m, abs(a[i] - b[i]))
        return m
    }

    /** 반올림한 값은 같거나 마지막 자리 하나(경계에서 끝자리 차이가 반올림을 넘긴 경우)까지 */
    private fun near(msg: String, want: Double, got: Double, unit: Double) =
        assertTrue("$msg: 파이썬 $want / Kotlin $got", abs(want - got) <= unit * 1.0001)

    private fun compare(g: JSONObject, a: WalkAnalysis, strictSteps: Boolean) {
        val name = g.getString("label")
        val info = g.getJSONObject("info")
        assertEquals("$name fs", info.getDouble("fs"), a.info.fs, 0.0)
        assertEquals("$name 방식", info.getString("mode"), a.info.mode)
        assertEquals("$name 신호 길이", g.getInt("n_signal"), a.smooth.size)
        val smoothDiff = maxDiff(arr(g.getJSONArray("smooth")), a.smooth)
        val wantT = arr(g.getJSONArray("step_t"))
        println("[$name] 방식 ${a.info.mode}, 걸음 파이썬 ${wantT.size} / Kotlin ${a.steps.size}, 필터 신호 최대 차이 $smoothDiff")
        if (!strictSteps) {                     // 주성분 축 부호를 LAPACK과 같게 못 맞추는 경우(중력 제외만 있는 기록)
            assertTrue("$name 걸음 수", abs(wantT.size - a.steps.size) <= max(3, wantT.size / 50))
            return
        }
        assertTrue("$name 필터 신호 차이 $smoothDiff", smoothDiff < 1e-8)
        assertEquals("$name 걸음 수", wantT.size, a.steps.size)
        val tDiff = maxDiff(wantT, a.steps.t)
        val ampDiff = maxDiff(arr(g.getJSONArray("step_amp")), a.steps.amp)
        println("  걸음 시각 최대 차이 $tDiff, 세기 $ampDiff")
        assertTrue("$name 걸음 시각", tDiff < 1e-8)
        assertTrue("$name 걸음 세기", ampDiff < 1e-8)
        if (!g.has("bounds")) return

        val wb = arr(g.getJSONArray("bounds"))
        assertEquals("$name 구간 수", wb.size, a.bounds.size)
        assertTrue("$name 구간 경계", maxDiff(wb, a.bounds.toDoubleArray()) < 1e-6)
        assertEquals("$name 멈춤 수", g.getJSONArray("stops").length(), a.stops.size)
        assertEquals("$name 모퉁이 수", g.getJSONArray("turns").length(), a.turns.size)
        if (g.has("gps")) {
            val gp = g.getJSONObject("gps")
            assertEquals("$name GPS 점", gp.getJSONArray("t").length(), a.gps!!.size)
            val cumDiff = maxDiff(arr(gp.getJSONArray("cum")), a.gps.cum)
            println("  GPS 점 ${a.gps.size}, 누적 거리 최대 차이 ${cumDiff}m, 속도 ${gp.getString("speed_src")}/${a.gps.speedSrc}")
            assertTrue("$name 누적 거리", cumDiff < 1e-6)
            assertEquals("$name 속도 출처", gp.getString("speed_src"), a.gps.speedSrc)
        }
        val segs = g.getJSONArray("segments")
        assertEquals("$name 구간 표", segs.length(), a.segments.size)
        for (i in 0 until segs.length()) {
            val w = segs.getJSONObject(i); val r = a.segments[i]
            val tag = "$name 구간 $i"
            assertEquals("$tag 종류", w.getString("kind"), r.kind)
            assertEquals("$tag 걸음", w.getInt("steps"), r.steps)
            near("$tag 시작", w.getDouble("start"), r.start, 0.1)
            near("$tag 끝", w.getDouble("end"), r.end, 0.1)
            if (w.isNull("cadence")) assertEquals("$tag 케이던스", null, r.cadence) else near("$tag 케이던스", w.getDouble("cadence"), r.cadence!!, 0.1)
            near("$tag 세기", w.getDouble("amp"), r.amp, 0.001)
            near("$tag 에너지", w.getDouble("energy"), r.energy, 0.001)
            near("$tag 거리", w.getDouble("dist_m"), r.distM, 0.1)
            near("$tag 멈춤 비율", w.getDouble("stop_ratio"), r.stopRatio, 0.01)
            near("$tag 보폭", w.getDouble("stride"), r.stride, 0.01)
        }
        val gs = g.getJSONArray("step_seg")
        for (i in 0 until gs.length()) assertEquals("$name 걸음 $i 구간", gs.getInt(i), a.steps.seg[i])
        val d = g.getJSONObject("day"); val k = a.day!!
        near("$name 하루 길이", d.getDouble("duration_sec"), k.durationSec, 0.1)
        assertEquals("$name 하루 걸음", d.getInt("steps"), k.steps)
        near("$name 하루 케이던스", d.getDouble("mean_cadence"), k.meanCadence, 0.1)
        near("$name 하루 에너지", d.getDouble("energy"), k.energy, 0.001)
        near("$name 변동성", d.getDouble("variability"), k.variability, 0.001)
        near("$name 굴곡도", d.getDouble("curviness"), k.curviness, 0.001)
        near("$name 멈춤 비율", d.getDouble("stop_ratio"), k.stopRatio, 0.001)
        near("$name 총 거리", d.getDouble("total_dist_m"), k.totalDistM, 0.1)
        if (d.isNull("start_hour")) assertEquals(null, k.startHour) else assertEquals("$name 시작 시", d.getInt("start_hour"), k.startHour)
        val mood = d.getJSONObject("mood")
        for (key in mood.keys()) near("$name 성격 $key", mood.getDouble(key), k.mood.getValue(key), 0.001)
        println("  구간 ${a.segments.size}개, 하루 에너지 ${k.energy}, 성격 ${k.mood}")
    }

    @Test fun syntheticTotal() {
        val g = JSONObject(res("synthetic_total.json").readText())
        compare(g, Analysis.analyze(res("synthetic_total.zip")), strictSteps = true)
    }

    @Test fun syntheticLinear() {
        val g = JSONObject(res("synthetic_linear.json").readText())
        compare(g, Analysis.analyze(res("synthetic_linear.zip")), strictSteps = false)
    }

    /** 실제 기록(GPS가 있어 저장소에 없음). make_engine_golden.py --local 을 돌린 PC에서만 */
    @Test fun realRecordings() {
        val dir = File("build/golden_local")
        val files = dir.listFiles { f -> f.name.endsWith(".json") && !f.name.startsWith("skeleton_") }?.sortedBy { it.name } ?: emptyList()
        if (files.isEmpty()) { println("[실제 기록] build/golden_local 없음 → 건너뜀"); return }
        for (f in files) {
            val g = JSONObject(f.readText())
            val zip = File(g.getString("zip"))
            if (!zip.isFile) { println("[실제 기록] ${zip.name} 없음 → 건너뜀"); continue }
            compare(g, Analysis.analyze(zip), strictSteps = true)
        }
    }
}
