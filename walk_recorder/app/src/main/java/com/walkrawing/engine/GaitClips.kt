package com.walkrawing.engine

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 걸음 조각의 재료(2026-11-25): 걸음 1~2초(한 보폭 = 두 걸음, 짧으면 네 걸음) 동안의 가속도가 그리는 3D 궤적.
 * 가속도 (x, y, z)를 점으로 찍어 이으면 한 보폭마다 고리 모양이 된다(사람마다·순간마다 모양이 다르다).
 * 중심을 빼고, 가장 크게 흔들린 축을 위로 세우고(주성분), 가장 먼 점이 1이 되게 맞춘다. ArtScene이 이것으로 매듭·실 조각·쌓은 기둥을 만든다.
 */
object GaitClips {
    const val POINTS = 72

    /** 걸음 시각(초) → 1~2초 창 후보 [t0, t1] */
    fun windows(stepT: DoubleArray): List<DoubleArray> {
        val out = ArrayList<DoubleArray>()
        var i = 0
        while (i + 2 < stepT.size) {
            val d2 = stepT[i + 2] - stepT[i]
            when {
                d2 in 1.0..2.0 -> { out += doubleArrayOf(stepT[i], stepT[i + 2]); i += 2 }
                d2 < 1.0 && i + 4 < stepT.size && stepT[i + 4] - stepT[i] in 1.0..2.0 -> { out += doubleArrayOf(stepT[i], stepT[i + 4]); i += 4 }
                else -> i++
            }
        }
        return out
    }

    /** 고른 창의 가속도 → (정규화한 점 POINTS개, 흔들림 RMS). 표본이 모자라거나 거의 안 흔들렸으면 null */
    fun shape(t: DoubleArray, x: DoubleArray, y: DoubleArray, z: DoubleArray, t0: Double, t1: Double): Pair<Array<DoubleArray>, Double>? {
        var lo = java.util.Arrays.binarySearch(t, t0).let { if (it < 0) -it - 1 else it }
        var hi = java.util.Arrays.binarySearch(t, t1).let { if (it < 0) -it - 2 else it }
        lo = lo.coerceIn(0, t.size - 1); hi = hi.coerceIn(0, t.size - 1)
        val m = hi - lo + 1
        if (m < 16) return null
        val dt = (t[hi] - t[lo]) / (m - 1)
        val k = max(1, (0.03 / max(dt, 1e-4)).roundToInt())          // 약 0.06초 이동평균(잔떨림만 지운다)
        val raw = Array(m) { doubleArrayOf(x[lo + it], y[lo + it], z[lo + it]) }
        val sm = Array(m) { i ->
            val a = max(0, i - k); val b = min(m - 1, i + k)
            DoubleArray(3) { d -> var s = 0.0; for (j in a..b) s += raw[j][d]; s / (b - a + 1) }
        }
        val mean = DoubleArray(3) { d -> sm.sumOf { it[d] } / m }
        for (p in sm) for (d in 0..2) p[d] -= mean[d]
        var e2 = 0.0
        for (p in sm) e2 += p[0] * p[0] + p[1] * p[1] + p[2] * p[2]
        val energy = sqrt(e2 / m)
        if (energy < 0.05) return null
        // 주성분: 가장 크게 흔들린 축 → 위(Y), 둘째 → X, 셋째 → Z
        val cov = Array(3) { a -> DoubleArray(3) { b -> sm.sumOf { it[a] * it[b] } / m } }
        val (vals, vecs) = eigen3(cov)
        val order = (0..2).sortedByDescending { vals[it] }
        val ey = vecs[order[0]]; val ex = vecs[order[1]]; val ez = vecs[order[2]]
        val rot = Array(m) { i -> val p = sm[i]; doubleArrayOf(dot(p, ex), dot(p, ey), dot(p, ez)) }
        var r = 0.0
        for (p in rot) r = max(r, sqrt(p[0] * p[0] + p[1] * p[1] + p[2] * p[2]))
        if (r < 1e-9) return null
        val ts = DoubleArray(m) { t[lo + it] }
        val out = Array(POINTS) { q ->
            val tq = ts[0] + (ts[m - 1] - ts[0]) * q / (POINTS - 1)
            var j = java.util.Arrays.binarySearch(ts, tq).let { if (it < 0) -it - 2 else it }.coerceIn(0, m - 2)
            val f = ((tq - ts[j]) / max(ts[j + 1] - ts[j], 1e-9)).coerceIn(0.0, 1.0)
            DoubleArray(3) { d -> (rot[j][d] + (rot[j + 1][d] - rot[j][d]) * f) / r }
        }
        return out to energy
    }

    private fun dot(a: DoubleArray, b: DoubleArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]

    /** 3×3 대칭 행렬의 고윳값·고유벡터(야코비 회전) */
    fun eigen3(a0: Array<DoubleArray>): Pair<DoubleArray, Array<DoubleArray>> {
        val a = Array(3) { a0[it].copyOf() }
        val v = Array(3) { i -> DoubleArray(3) { if (it == i) 1.0 else 0.0 } }
        repeat(50) {
            var p = 0; var q = 1; var big = abs(a[0][1])
            if (abs(a[0][2]) > big) { p = 0; q = 2; big = abs(a[0][2]) }
            if (abs(a[1][2]) > big) { p = 1; q = 2; big = abs(a[1][2]) }
            if (big < 1e-14) return@repeat
            val th = 0.5 * Math.atan2(2 * a[p][q], a[q][q] - a[p][p])
            val c = Math.cos(th); val s = Math.sin(th)
            for (k in 0..2) { val akp = a[k][p]; val akq = a[k][q]; a[k][p] = c * akp - s * akq; a[k][q] = s * akp + c * akq }
            for (k in 0..2) { val apk = a[p][k]; val aqk = a[q][k]; a[p][k] = c * apk - s * aqk; a[q][k] = s * apk + c * aqk }
            for (k in 0..2) { val vkp = v[k][p]; val vkq = v[k][q]; v[k][p] = c * vkp - s * vkq; v[k][q] = s * vkp + c * vkq }
        }
        // v의 열이 고유벡터
        return DoubleArray(3) { a[it][it] } to Array(3) { j -> DoubleArray(3) { v[it][j] } }
    }

    /**
     * 하루 기록들 → 걸음 조각 재료 count개. recs = (불러온 기록, 그 기록의 GPS 경로)를 Walk3D.mergeDay에 넣는 순서 그대로.
     * 시간은 Analysis.analyze와 같은 기준(align)으로 맞춰, 조각이 걸음 경로의 그 순간(u) 옆에 놓이게 한다.
     */
    fun forDay(recs: List<Pair<RecordingReader.Loaded, List<Walk3D.PathPoint>>>, count: Int, gapSec: Double = 4.0): List<ArtScene.Clip> =
        forDayLazy(recs.map { (l, p) -> ({ l } as () -> RecordingReader.Loaded?) to p }, count, gapSec)

    /**
     * 메모리를 아끼는 판(2026-11-26 "기록 9개면 램 부족"): 기록을 한 번에 다 열어 두지 않고, 하나씩 열어 쓰고 바로 놓는다.
     *  1) 기록마다 열어 걸음을 찾고 1~2초 창 후보만 남긴다(가속도 원본은 놓음)
     *  2) 걸음 전체에 고르게 고른 창(+ 못 쓰면 대신할 옆 창들)이 든 기록만 다시 열어 모양을 뽑는다
     * load가 null을 돌려주거나 실패한 기록은 건너뛴다(진행도 계산은 경로로 하므로 다른 기록의 자리는 맞다).
     */
    fun forDayLazy(recs: List<Pair<() -> RecordingReader.Loaded?, List<Walk3D.PathPoint>>>, count: Int, gapSec: Double = 4.0): List<ArtScene.Clip> {
        class Acc(val t: DoubleArray, val x: DoubleArray, val y: DoubleArray, val z: DoubleArray, val steps: DoubleArray)
        fun accOf(rec: RecordingReader.Loaded): Acc {
            val present = listOfNotNull(rec.acc, rec.loc?.takeIf { it.n > 0 }, rec.grav?.takeIf { it.n > 0 }, rec.ped?.takeIf { it.n > 0 })
            val (aligned, _) = RecordingReader.align(present)
            val acc = aligned[0]
            val grav = rec.grav?.let { g -> aligned.getOrNull(present.indexOf(g)) }
            return Acc(acc.t, acc["x"], acc["y"], acc["z"], Analysis.detectSteps(acc, grav).first.t)
        }
        class Cand(val u: Double, val rec: Int, val w: DoubleArray)
        val use = recs.filter { it.second.size >= 2 }
        val offsets = DoubleArray(use.size); val t0s = DoubleArray(use.size)
        var offset = 0.0; var lastMs = 0.0
        for ((k, pr) in use.withIndex()) {
            val s = pr.second.sortedBy { it.tMs }
            offsets[k] = offset; t0s[k] = s.first().tMs
            lastMs = offset + (s.last().tMs - s.first().tMs)
            offset += s.last().tMs - s.first().tMs + gapSec * 1000
        }
        if (lastMs <= 0) return emptyList()
        // 1) 후보
        val cands = ArrayList<Cand>()
        for ((k, pr) in use.withIndex()) {
            runCatching {
                val rec = pr.first() ?: return@runCatching
                val a = accOf(rec)
                for (w in windows(a.steps)) {
                    val u = (offsets[k] + ((w[0] + w[1]) / 2 * 1000 - t0s[k])) / lastMs
                    if (u in 0.02..0.98) cands += Cand(u, k, w)
                }
            }
            System.gc()
        }
        if (cands.isEmpty()) return emptyList()
        val sorted = cands.sortedBy { it.u }
        val picks = spread(sorted.map { it.u to it }, count).map { (_, c) -> val i = sorted.indexOf(c); sorted.subList(i, min(sorted.size, i + 12)) }
        // 2) 고른 창이 든 기록만 다시 열어 모양 뽑기
        val shapes = HashMap<Cand, Pair<Array<DoubleArray>, Double>?>()
        for (k in picks.flatten().map { it.rec }.distinct().sorted()) {
            runCatching {
                val rec = use[k].first() ?: return@runCatching
                val a = accOf(rec)
                for (c in picks.flatten()) if (c.rec == k && c !in shapes) shapes[c] = shape(a.t, a.x, a.y, a.z, c.w[0], c.w[1])
            }
            System.gc()
        }
        val out = ArrayList<ArtScene.Clip>()
        for (alts in picks) {
            val c = alts.firstOrNull { shapes[it] != null } ?: continue
            val (pts, e) = shapes[c]!!
            out += ArtScene.Clip(c.u, c.w[1] - c.w[0], e, pts)
        }
        return out.distinctBy { it.u }
    }

    /** 후보(진행도 u, 창) 중 count개를 걸음 전체에 고르게(진행도 분위수) 고른다 */
    fun <T> spread(cands: List<Pair<Double, T>>, count: Int): List<Pair<Double, T>> {
        if (cands.isEmpty() || count <= 0) return emptyList()
        val s = cands.sortedBy { it.first }
        val out = ArrayList<Pair<Double, T>>()
        for (k in 0 until count) {
            val want = (k + 0.5) / count
            val best = s.minByOrNull { abs(it.first - want) } ?: continue
            if (out.none { it === best }) out += best
        }
        return out
    }
}
