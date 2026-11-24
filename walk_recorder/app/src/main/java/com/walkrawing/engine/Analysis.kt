package com.walkrawing.engine

import com.walkrawing.engine.Signal.butterFilter
import com.walkrawing.engine.Signal.pyRound
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 걸음 분석: walkmusic의 steps.py · segments.py · summary.py와 period_music/collect.analyze의 순서.
 * 기록 zip → 걸음(시각·세기·간격·케이던스) → GPS 정리 → 구간 경계(멈춤·모퉁이) → 구간 표 + 하루 요약·성격 점수.
 * 숫자(CONFIG)는 music/walkmusic/config.py와 같다.
 */
object Config {
    const val GRAVITY_LOWPASS_HZ = 0.3
    const val HIGHPASS_HZ = 0.5
    const val LOWPASS_HZ = 4.0
    const val MIN_STEP_GAP_SEC = 0.3
    const val PROMINENCE_RATIO = 0.5
    const val MIN_PROMINENCE = 0.3
    const val ISOLATED_STEP_SEC = 2.0
    const val CADENCE_LO = 60.0
    const val CADENCE_HI = 180.0
    const val PCA_WINDOW_SEC = 10.0
    const val DEFAULT_STRIDE_M = 0.7
    const val MAX_GPS_ACCURACY_M = 25.0
    const val GPS_SMOOTH_POINTS = 5
    const val MOVING_STEP_SEC = 1.5
    const val STOP_GAP_SEC = 5.0
    const val TURN_ANGLE_DEG = 60.0
    const val TURN_WINDOW_M = 15.0
    const val MAX_SEGMENT_SEC = 90.0
    const val MIN_SEGMENT_SEC = 15.0
    const val VARIABILITY_NORM = 0.25
    const val CURVINESS_STEP_M = 20.0
    const val CURVINESS_DEADZONE_DEG = 5.0
    const val CURVINESS_NORM = 2.0
    const val UTC_OFFSET_HOURS = 9
}

class Steps(val t: DoubleArray, val amp: DoubleArray, val interval: DoubleArray, val cadence: DoubleArray) {
    val size get() = t.size
    var seg = IntArray(0)
    var stride = DoubleArray(0)
}

class StepInfo(val fsRaw: Double, val fs: Double, val mode: String, val prominence: Double, val isolatedRemoved: Int)

class Gps(val t: DoubleArray, val lat: DoubleArray, val lon: DoubleArray, val moving: BooleanArray,
          val dist: DoubleArray, val cum: DoubleArray, val speed: DoubleArray, val speedSrc: String) {
    val size get() = t.size
}

data class Turn(val t: Double, val lat: Double, val lon: Double, val angle: Double)

/** 구간 표 한 줄(seg_df). 숫자는 파이썬처럼 반올림한 값 */
data class SegRow(val seg: Int, val kind: String, val start: Double, val end: Double, val duration: Double, val steps: Int,
                  val cadence: Double?, val amp: Double, val energy: Double, val distM: Double, val stopRatio: Double, val stride: Double)

data class Day(val durationSec: Double, val steps: Int, val meanCadence: Double, val energy: Double, val variability: Double,
               val variabilityRaw: Double, val curviness: Double, val curvinessDegPerM: Double, val stopRatio: Double,
               val totalDistM: Double, val startHour: Int?, val mood: Map<String, Double>)

class WalkAnalysis(
    val label: String, val origin: Double?, val startHour: Int?, val start: String?, val info: StepInfo,
    val tStart: Double, val tEnd: Double, val steps: Steps, val gps: Gps?, val bounds: List<Double>,
    val stops: List<Pair<Double, Double>>, val turns: List<Turn>, val segments: List<SegRow>, val day: Day?,
    val smooth: DoubleArray,
)

object Analysis {
    /** collect.analyze와 같은 순서. 걸음이 10개 미만이면 구간·요약 없이 돌려준다. */
    fun analyze(file: File): WalkAnalysis = analyze(RecordingReader.load(file))

    fun analyze(rec: RecordingReader.Loaded): WalkAnalysis {
        val present = listOfNotNull(rec.acc, rec.loc?.takeIf { it.n > 0 }, rec.grav?.takeIf { it.n > 0 }, rec.ped?.takeIf { it.n > 0 })
        val (aligned, origin) = RecordingReader.align(present)
        val acc = aligned[0]
        val loc = rec.loc?.let { l -> aligned.getOrNull(present.indexOf(l)) }
        val grav = rec.grav?.let { g -> aligned.getOrNull(present.indexOf(g)) }
        val startHour = origin?.let { Instant.ofEpochMilli((it * 1000).toLong()).atOffset(ZoneOffset.ofHours(Config.UTC_OFFSET_HOURS)).hour }
        val start = origin?.let {
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").format(Instant.ofEpochSecond(kotlin.math.floor(it).toLong()).atOffset(ZoneOffset.ofHours(Config.UTC_OFFSET_HOURS)))
        }
        val (steps, sig, info) = detectSteps(acc, grav)
        val tStart = sig.first.first(); val tEnd = sig.first.last()
        if (steps.size < 10) return WalkAnalysis(rec.label, origin, startHour, start, info, tStart, tEnd, steps, null, emptyList(), emptyList(), emptyList(), emptyList(), null, sig.second)
        val gps = cleanGps(loc, steps)
        val (bounds, stops, turns) = segment(steps, gps, tStart, tEnd)
        val (rows, day) = buildSummaries(steps, gps, bounds, stops, startHour)
        return WalkAnalysis(rec.label, origin, startHour, start, info, tStart, tEnd, steps, gps, bounds, stops, turns, rows, day, sig.second)
    }

    // ---------------------------------------------------------------- 걸음 감지(steps.py)
    fun detectSteps(acc: Frame, grav: Frame?): Triple<Steps, Pair<DoubleArray, DoubleArray>, StepInfo> {
        val t = acc.t
        require(t.size >= 200) { "가속도 행이 ${t.size}개뿐이라 걸음을 찾을 수 없습니다." }
        val dt = DoubleArray(t.size - 1) { t[it + 1] - t[it] }
        val fsRaw = 1.0 / Signal.median(dt)
        val fs = Math.rint(fsRaw).coerceIn(20.0, 200.0)              // 파이썬 round(): 동점은 짝수
        val n = Signal.arangeCount(t[0], t.last(), 1.0 / fs)
        val tu = Signal.arange(t[0], 1.0 / fs, n)
        val cols = listOf("x", "y", "z").map { Signal.interp(tu, t, acc[it]) }
        val (v, mode) = verticalSignal(tu, cols, fs, grav)
        val smooth = butterFilter(v, fs, Config.HIGHPASS_HZ, Config.LOWPASS_HZ)
        val prom = max(Config.PROMINENCE_RATIO * Signal.std(smooth), Config.MIN_PROMINENCE)
        val peaks = Signal.findPeaks(smooth, max(1, (fs * Config.MIN_STEP_GAP_SEC).toInt()), prom)
        val pk = peaks.filter { it > 0 && it < smooth.size - 1 }
        var stepT = DoubleArray(pk.size); var amp = DoubleArray(pk.size)
        pk.forEachIndexed { i, p ->
            val y0 = smooth[p - 1]; val y1 = smooth[p]; val y2 = smooth[p + 1]
            val den = y0 - 2 * y1 + y2
            var off = if (abs(den) > 1e-12) 0.5 * (y0 - y2) / (if (den == 0.0) 1.0 else den) else 0.0
            off = off.coerceIn(-0.5, 0.5)
            stepT[i] = tu[p] + off / fs
            amp[i] = y1 - 0.25 * (y0 - y2) * off
        }
        var removed = 0
        if (stepT.size >= 3) {                                     // 외딴 피크 제거
            val keep = BooleanArray(stepT.size) { i ->
                val gp = if (i == 0) Double.POSITIVE_INFINITY else stepT[i] - stepT[i - 1]
                val gn = if (i == stepT.size - 1) Double.POSITIVE_INFINITY else stepT[i + 1] - stepT[i]
                min(gp, gn) <= Config.ISOLATED_STEP_SEC
            }
            removed = keep.count { !it }
            stepT = stepT.filterIndexed { i, _ -> keep[i] }.toDoubleArray()
            amp = amp.filterIndexed { i, _ -> keep[i] }.toDoubleArray()
        }
        val interval = DoubleArray(stepT.size) { if (it == 0) Double.NaN else stepT[it] - stepT[it - 1] }
        val cadence = DoubleArray(stepT.size) {
            val c = 60.0 / interval[it]
            if (c >= Config.CADENCE_LO && c <= Config.CADENCE_HI) c else Double.NaN
        }
        val info = StepInfo(pyRound(fsRaw, 2), fs, mode, pyRound(prom, 3), removed)
        return Triple(Steps(stepT, amp, interval, cadence), tu to smooth, info)
    }

    private fun verticalSignal(t: DoubleArray, xyz: List<DoubleArray>, fs: Double, grav: Frame?): Pair<DoubleArray, String> {
        val n = t.size
        val mag = DoubleArray(n) { sqrt(xyz[0][it] * xyz[0][it] + xyz[1][it] * xyz[1][it] + xyz[2][it] * xyz[2][it]) }
        if (Signal.median(mag) > 5.0) {                            // 중력 포함: 저역 필터로 중력 방향 → 수직 성분
            val g = xyz.map { butterFilter(it, fs, null, Config.GRAVITY_LOWPASS_HZ) }
            return DoubleArray(n) { i ->
                val gn = max(sqrt(g[0][i] * g[0][i] + g[1][i] * g[1][i] + g[2][i] * g[2][i]), 1e-9)
                (xyz[0][i] - g[0][i]) * (g[0][i] / gn) + (xyz[1][i] - g[1][i]) * (g[1][i] / gn) + (xyz[2][i] - g[2][i]) * (g[2][i] / gn)
            } to "total"
        }
        if (grav != null && grav.t.size > 10) {                    // 중력 제외 + Gravity.csv
            val g = listOf("x", "y", "z").map { Signal.interp(t, grav.t, grav[it]) }
            return DoubleArray(n) { i ->
                val gn = max(sqrt(g[0][i] * g[0][i] + g[1][i] * g[1][i] + g[2][i] * g[2][i]), 1e-9)
                xyz[0][i] * (g[0][i] / gn) + xyz[1][i] * (g[1][i] / gn) + xyz[2][i] * (g[2][i] / gn)
            } to "linear+gravity"
        }
        return pcaProjection(xyz, fs, Config.PCA_WINDOW_SEC) to "linear-pca"
    }

    /**
     * 중력 정보가 없을 때: 창마다 가장 크게 흔들리는 축(공분산의 첫 고유벡터)에 투영.
     * 파이썬(np.linalg.svd)은 축의 부호를 LAPACK이 정해서 첫 창의 부호를 똑같이 맞출 수 없다.
     * 그래서 첫 축은 '가장 큰 성분이 양수'로 정한다(그 뒤 창은 파이썬처럼 앞 창과 같은 쪽).
     * 실제 기록(TotalAcceleration 있음)은 이 길로 오지 않는다.
     */
    private fun pcaProjection(xyz: List<DoubleArray>, fs: Double, winSec: Double): DoubleArray {
        val n = xyz[0].size
        val w = max((winSec * fs).toInt(), 20)
        val out = DoubleArray(n)
        var prev: DoubleArray? = null
        var s = 0
        while (s < n) {
            val e = min(n, s + w)
            val m = DoubleArray(3) { c -> Signal.mean(xyz[c].copyOfRange(s, e)) }
            var ax: DoubleArray = if (e - s >= 5) topEigen(xyz, s, e, m) else (prev ?: doubleArrayOf(0.0, 0.0, 1.0))
            if (prev == null && e - s >= 5) { val k = ax.indices.maxBy { abs(ax[it]) }; if (ax[k] < 0) ax = DoubleArray(3) { -ax[it] } }
            if (prev != null && ax[0] * prev[0] + ax[1] * prev[1] + ax[2] * prev[2] < 0) ax = DoubleArray(3) { -ax[it] }
            for (i in s until e) out[i] = (xyz[0][i] - m[0]) * ax[0] + (xyz[1][i] - m[1]) * ax[1] + (xyz[2][i] - m[2]) * ax[2]
            prev = ax
            s += w
        }
        return out
    }

    /** 3×3 공분산의 가장 큰 고유값의 벡터(야코비 회전) */
    private fun topEigen(xyz: List<DoubleArray>, s: Int, e: Int, m: DoubleArray): DoubleArray {
        val c = Array(3) { DoubleArray(3) }
        for (i in s until e) for (a in 0..2) for (b in 0..2) c[a][b] += (xyz[a][i] - m[a]) * (xyz[b][i] - m[b])
        val v = Array(3) { i -> DoubleArray(3) { j -> if (i == j) 1.0 else 0.0 } }
        repeat(50) {
            var p = 0; var q = 1
            for (a in 0..2) for (b in a + 1..2) if (abs(c[a][b]) > abs(c[p][q])) { p = a; q = b }
            if (abs(c[p][q]) < 1e-15) return@repeat
            val th = 0.5 * atan2(2 * c[p][q], c[q][q] - c[p][p])
            val cs = cos(th); val sn = sin(th)
            for (k in 0..2) { val a = c[k][p]; val b = c[k][q]; c[k][p] = cs * a - sn * b; c[k][q] = sn * a + cs * b }
            for (k in 0..2) { val a = c[p][k]; val b = c[q][k]; c[p][k] = cs * a - sn * b; c[q][k] = sn * a + cs * b }
            for (k in 0..2) { val a = v[k][p]; val b = v[k][q]; v[k][p] = cs * a - sn * b; v[k][q] = sn * a + cs * b }
        }
        val top = (0..2).maxBy { c[it][it] }
        return DoubleArray(3) { v[it][top] }
    }

    // ---------------------------------------------------------------- GPS 정리(segments.py clean_gps)
    private fun rad(d: Double) = d * PI / 180.0
    fun haversine(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = rad(lat1); val p2 = rad(lat2)
        val dphi = p2 - p1; val dl = rad(lon2 - lon1)
        val a = sin(dphi / 2).let { it * it } + cos(p1) * cos(p2) * sin(dl / 2).let { it * it }
        return 2 * 6371000.0 * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }
    fun bearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = rad(lat1); val p2 = rad(lat2); val dl = rad(lon2 - lon1)
        val y = sin(dl) * cos(p2)
        val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
        return mod360(Math.toDegrees(atan2(y, x)) + 360)
    }
    /** numpy의 x % 360(결과는 0 이상) */
    private fun mod360(x: Double): Double { val r = x % 360.0; return if (r < 0) r + 360.0 else r }
    fun angleDiff(a: Double, b: Double): Double = abs(mod360(a - b + 180) - 180)

    /** 각 시각 앞뒤 within초 안에 걸음이 있나 */
    private fun nearStep(times: DoubleArray, stepT: DoubleArray, within: Double): BooleanArray {
        if (stepT.isEmpty()) return BooleanArray(times.size)
        return BooleanArray(times.size) { i ->
            val x = times[i]
            val idx = searchLeft(stepT, x)
            val left = abs(x - stepT[(idx - 1).coerceIn(0, stepT.size - 1)])
            val right = abs(stepT[idx.coerceIn(0, stepT.size - 1)] - x)
            min(left, right) <= within
        }
    }
    /** np.searchsorted(a, v, side='left') */
    fun searchLeft(a: DoubleArray, v: Double): Int { var lo = 0; var hi = a.size; while (lo < hi) { val m = (lo + hi) ushr 1; if (a[m] < v) lo = m + 1 else hi = m }; return lo }
    /** np.searchsorted(a, v, side='right') */
    fun searchRight(a: DoubleArray, v: Double): Int { var lo = 0; var hi = a.size; while (lo < hi) { val m = (lo + hi) ushr 1; if (a[m] <= v) lo = m + 1 else hi = m }; return lo }

    fun cleanGps(loc: Frame?, steps: Steps): Gps? {
        if (loc == null || loc.t.size < 2) return null
        var idx = (0 until loc.t.size).toList()
        val accm = loc["acc"]
        if (idx.any { !accm[it].isNaN() }) idx = idx.filter { accm[it].isNaN() || accm[it] <= Config.MAX_GPS_ACCURACY_M }
        val la = loc["lat"]; val lo = loc["lon"]
        idx = idx.filter { !la[it].isNaN() && !lo[it].isNaN() }
        idx = idx.filter { abs(la[it]) > 1e-6 || abs(lo[it]) > 1e-6 }
        val uniq = ArrayList<Int>()                                  // drop_duplicates(t) 뒤 정렬(이미 정렬됨)
        val seen = HashSet<Double>()
        for (k in idx) if (seen.add(loc.t[k])) uniq += k
        uniq.sortBy { loc.t[it] }
        if (uniq.size < 2) return null
        val n = uniq.size
        val t = DoubleArray(n) { loc.t[uniq[it]] }
        fun smooth(src: DoubleArray): DoubleArray {
            val raw = DoubleArray(n) { src[uniq[it]] }
            val med = DoubleArray(n) { i -> Signal.median(raw.copyOfRange(max(0, i - 1), min(n, i + 2))) }   // rolling(3, center).median
            val k = Config.GPS_SMOOTH_POINTS
            return DoubleArray(n) { i -> rollingMean(med, max(0, i - k / 2), min(n, i + k / 2 + 1)) }       // rolling(5, center).mean
        }
        val lat = smooth(la); val lon = smooth(lo)
        val moving = nearStep(t, steps.t, Config.MOVING_STEP_SEC)
        val dist = DoubleArray(n) { i -> if (i == 0) 0.0 else haversine(lat[i - 1], lon[i - 1], lat[i], lon[i]) * (if (moving[i - 1] && moving[i]) 1.0 else 0.0) }
        val cum = DoubleArray(n); var acc = 0.0
        for (i in 0 until n) { acc += dist[i]; cum[i] = acc }
        val gs = DoubleArray(n) { loc["gps_speed"][uniq[it]].let { v -> if (v < 0) Double.NaN else v } }
        val finiteRatio = gs.count { it.isFinite() }.toDouble() / n
        val speed: DoubleArray
        val src: String
        if (finiteRatio > 0.5) {
            val okI = gs.indices.filter { gs[it].isFinite() }
            val xp = DoubleArray(okI.size) { okI[it].toDouble() }; val fp = DoubleArray(okI.size) { gs[okI[it]] }
            val filled = DoubleArray(n) { if (gs[it].isFinite()) gs[it] else Signal.interp(it.toDouble(), xp, fp) }   // interpolate(limit_direction='both')
            speed = DoubleArray(n) { i -> Signal.median(filled.copyOfRange(max(0, i - 1), min(n, i + 2))) }
            src = "gps"
        } else {
            speed = DoubleArray(n) { i ->
                val i0 = (i - 2).coerceIn(0, n - 1); val i1 = (i + 2).coerceIn(0, n - 1)
                (cum[i1] - cum[i0]) / max(t[i1] - t[i0], 1e-6)
            }
            src = "position"
        }
        return Gps(t, lat, lon, moving, dist, cum, DoubleArray(n) { if (moving[it]) speed[it] else 0.0 }, src)
    }

    /** pandas rolling mean(합을 한 칸씩 더하고 빼는 방식과 같은 결과가 되도록 창마다 새로 더한다) */
    private fun rollingMean(v: DoubleArray, a: Int, b: Int): Double { var s = 0.0; for (i in a until b) s += v[i]; return s / (b - a) }

    // ---------------------------------------------------------------- 구간 나누기
    fun detectTurns(gps: Gps?): List<Turn> {
        if (gps == null || gps.size < 5) return emptyList()
        val n = gps.size; val L = Config.TURN_WINDOW_M
        val ang = DoubleArray(n)
        for (i in 0 until n) {
            if (!gps.moving[i]) continue
            val j = searchRight(gps.cum, gps.cum[i] - L) - 1
            val k = searchLeft(gps.cum, gps.cum[i] + L)
            if (j < 0 || k >= n) continue
            val h1 = bearing(gps.lat[j], gps.lon[j], gps.lat[i], gps.lon[i])
            val h2 = bearing(gps.lat[i], gps.lon[i], gps.lat[k], gps.lon[k])
            ang[i] = angleDiff(h1, h2)
        }
        val turns = ArrayList<Turn>(); var group = ArrayList<Int>()
        fun flush() { if (group.isNotEmpty()) { val b = group.maxBy { ang[it] }; turns += Turn(gps.t[b], gps.lat[b], gps.lon[b], pyRound(ang[b], 1)) } }
        for (i in 0 until n) if (ang[i] > Config.TURN_ANGLE_DEG) {
            if (group.isNotEmpty() && gps.cum[i] - gps.cum[group.last()] > L) { flush(); group = ArrayList() }
            group += i
        }
        flush()
        return turns
    }

    fun findStops(steps: Steps, tStart: Double, tEnd: Double): List<Pair<Double, Double>> {
        val e = doubleArrayOf(tStart) + steps.t + doubleArrayOf(tEnd)
        return (0 until e.size - 1).filter { e[it + 1] - e[it] >= Config.STOP_GAP_SEC }.map { e[it] to e[it + 1] }
    }

    fun overlap(a: Double, b: Double, spans: List<Pair<Double, Double>>): Double {
        var s = 0.0
        for ((x, y) in spans) s += max(0.0, min(b, y) - max(a, x))
        return s
    }

    private fun mergeShort(bounds: List<Double>, minLen: Double): MutableList<Double> {
        val b = bounds.toMutableList()
        while (b.size > 2) {
            val lens = DoubleArray(b.size - 1) { b[it + 1] - b[it] }
            var i = 0
            for (k in lens.indices) if (lens[k] < lens[i]) i = k
            if (lens[i] >= minLen) break
            when {
                i == 0 -> b.removeAt(1)
                i == lens.size - 1 -> b.removeAt(b.size - 2)
                lens[i - 1] <= lens[i + 1] -> b.removeAt(i)
                else -> b.removeAt(i + 1)
            }
        }
        return b
    }

    private fun splitLong(bounds: List<Double>, maxLen: Double, stops: List<Pair<Double, Double>>): List<Double> {
        val out = arrayListOf(bounds[0])
        for (i in 0 until bounds.size - 1) {
            val a = bounds[i]; val c = bounds[i + 1]
            if (overlap(a, c, stops) < 0.8 * (c - a)) {
                val n = ceil((c - a) / maxLen).toInt()
                for (j in 1 until n) out += a + (c - a) * j / n
            }
            out += c
        }
        return out
    }

    fun segment(steps: Steps, gps: Gps?, tStart: Double, tEnd: Double): Triple<List<Double>, List<Pair<Double, Double>>, List<Turn>> {
        val stops = findStops(steps, tStart, tEnd)
        val turns = detectTurns(gps)
        val cands = ArrayList<Double>()
        for ((a, b) in stops) if (b - a >= Config.MIN_SEGMENT_SEC) { cands += a; cands += b } else cands += (a + b) / 2
        cands += turns.map { it.t }
        val sorted = cands.filter { it > tStart + 1e-6 && it < tEnd - 1e-6 }.toSortedSet().toList()
        val merged = mergeShort(listOf(tStart) + sorted + listOf(tEnd), Config.MIN_SEGMENT_SEC)
        return Triple(splitLong(merged, Config.MAX_SEGMENT_SEC, stops), stops, turns)
    }

    // ---------------------------------------------------------------- 요약(summary.py)
    private fun clip01(x: Double) = x.coerceIn(0.0, 1.0)

    private fun robustCadence(interval: DoubleArray, cadence: DoubleArray, idx: List<Int>): Double {
        val iv = idx.filter { !cadence[it].isNaN() }.map { interval[it] }
        if (iv.isEmpty()) return Double.NaN
        return 60.0 / Signal.median(iv.toDoubleArray())
    }

    private fun curviness(gps: Gps?): Double {
        if (gps == null) return 0.0
        val cum = gps.cum; val step = Config.CURVINESS_STEP_M
        if (cum.last() < 3 * step) return 0.0
        val firstIdx = ArrayList<Int>()                              // np.unique(cum, return_index=True)
        for (i in cum.indices) if (firstIdx.isEmpty() || cum[i] != cum[firstIdx.last()]) firstIdx += i
        val cu = DoubleArray(firstIdx.size) { cum[firstIdx[it]] }
        val nm = Signal.arangeCount(0.0, cu.last(), step)
        val marks = Signal.arange(0.0, step, nm)
        val la = Signal.interp(marks, cu, DoubleArray(cu.size) { gps.lat[firstIdx[it]] })
        val lo = Signal.interp(marks, cu, DoubleArray(cu.size) { gps.lon[firstIdx[it]] })
        val brg = DoubleArray(nm - 1) { bearing(la[it], lo[it], la[it + 1], lo[it + 1]) }
        val turns = DoubleArray(max(0, brg.size - 1)) { max(angleDiff(brg[it], brg[it + 1]) - Config.CURVINESS_DEADZONE_DEG, 0.0) }
        return Signal.pairwiseSum(turns, 0, turns.size) / cum.last()
    }

    fun buildSummaries(steps: Steps, gps: Gps?, bounds: List<Double>, stops: List<Pair<Double, Double>>, startHour: Int?): Pair<List<SegRow>, Day> {
        val inner = bounds.subList(1, bounds.size - 1).toDoubleArray()
        steps.seg = IntArray(steps.size) { searchRight(inner, steps.t[it]) }
        val absAmp = DoubleArray(steps.size) { abs(steps.amp[it]) }
        var ampRef = if (steps.size > 0) Signal.nanPercentile(absAmp, 90.0) else 1.0
        if (ampRef == 0.0) ampRef = 1.0
        val rows = ArrayList<SegRow>()
        val stridePerSeg = HashMap<Int, Double>()
        for (k in 0 until bounds.size - 1) {
            val a = bounds[k]; val b = bounds[k + 1]
            val idx = (0 until steps.size).filter { steps.seg[it] == k }
            val dur = b - a
            val n = idx.size
            val cad = robustCadence(steps.interval, steps.cadence, idx)
            val amp = if (n > 0) Signal.mean(DoubleArray(n) { absAmp[idx[it]] }) else 0.0
            val stopRatio = overlap(a, b, stops) / max(dur, 1e-6)
            val cadN = clip01(((if (!cad.isNaN()) cad else 70.0) - 70) / 60.0)
            val ampN = clip01(amp / ampRef)
            val energy = (0.7 * cadN + 0.3 * ampN) * (1 - 0.5 * stopRatio)
            val dist = if (gps != null) {
                val sel = (0 until gps.size).filter { gps.t[it] > a && gps.t[it] <= b }
                Signal.pairwiseSum(DoubleArray(sel.size) { gps.dist[sel[it]] }, 0, sel.size)
            } else 0.0
            var stride = if (n >= 10 && dist > 0) dist / n else Double.NaN
            if (stride.isNaN() || stride < 0.3 || stride > 1.4) stride = Config.DEFAULT_STRIDE_M
            stridePerSeg[k] = stride
            rows += SegRow(k, if (stopRatio >= 0.7) "stop" else "walk", pyRound(a, 1), pyRound(b, 1), pyRound(dur, 1), n,
                if (cad.isNaN()) null else pyRound(cad, 1), pyRound(amp, 3), pyRound(energy, 3), pyRound(dist, 1),
                pyRound(stopRatio, 2), pyRound(stride, 2))
        }
        steps.stride = DoubleArray(steps.size) { stridePerSeg.getValue(steps.seg[it]) }

        val energies = rows.map { it.energy }.toDoubleArray()
        val total = bounds.last() - bounds.first()
        var cadAll = robustCadence(steps.interval, steps.cadence, (0 until steps.size).toList())
        if (cadAll.isNaN()) cadAll = 100.0
        val varRaw = if (energies.size > 1) Signal.std(energies) else 0.0
        val curvRaw = curviness(gps)
        val stopTotal = overlap(bounds.first(), bounds.last(), stops) / max(total, 1e-6)
        val energy = pyRound(Signal.mean(energies), 3)
        val variability = pyRound(clip01(varRaw / Config.VARIABILITY_NORM), 3)
        val curv = pyRound(clip01(curvRaw / Config.CURVINESS_NORM), 3)
        val daytime: Double; val night: Double
        if (startHour == null) { daytime = 0.5; night = 0.5 } else {
            daytime = if (startHour in 9..16) 1.0 else 0.3
            night = if (startHour >= 19 || startHour < 5) 1.0 else 0.2
        }
        val mood = linkedMapOf(
            "bright" to clip01(0.6 * energy + 0.4 * daytime),
            "calm" to clip01(0.5 * (1 - energy) + 0.5 * stopTotal * 3),
            "sad" to clip01(0.5 * night + 0.5 * (1 - energy)),
            "dreamy" to clip01(0.6 * curv + 0.4 * (1 - variability)),
            "tense" to clip01(0.5 * variability + 0.5 * energy),
        ).mapValues { pyRound(it.value, 3) }
        val day = Day(pyRound(total, 1), steps.size, pyRound(cadAll, 1), energy, variability, pyRound(varRaw, 3), curv,
            pyRound(curvRaw, 3), pyRound(stopTotal, 3),
            if (gps != null) pyRound(Signal.pairwiseSum(gps.dist, 0, gps.size), 1) else 0.0, startHour, mood)
        return rows to day
    }
}
