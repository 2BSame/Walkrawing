package com.walkrawing.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * 걸음 3D 영상의 카메라 연출(2026-11-25 사용자 지시).
 *  - 처음 3초·끝 3초: 작품 전체가 화면에 다 들어오는 모습. 망원(좁은 화각)으로 축측도처럼 보이게(리시츠키의 프라운) 천천히 돈다.
 *    끝 장면은 반대쪽에서 조금 더 위에서(평면도 쪽으로) 본다.
 *  - 그 사이: 흰 공(걸음의 현재 위치, 그리지 않음)을 바라보며 그 둘레를 돈다. 공이 걸은 길을 따라가면 카메라도 따라간다.
 *    공은 3D 선(xy = 걸은 길, z = 시간 높이) 위를 같은 빠르기로 간다: 선 전체 길이를 노래 길이(처음·끝 3초 뺀 시간)에 맞춘다(ArcLength).
 *    방향은 걸어가는 방향의 뒤쪽을 기준으로 옆으로 천천히 흔들리고(70초 주기), 높이·거리도 천천히 바뀐다.
 *  - 가림 대비: 장면마다 카메라 → 공 시선을 막는 구조물·튜브 조각, 카메라가 구조물 안에 들어가는 경우, 바닥 아래를 재서
 *    막히면 둘레의 다른 자리(옆으로 돌기·위로 올리기·다가가기)를 고른다. 고른 값은 시간으로 부드럽게 이어서 튀지 않게 한다.
 *    그래도 남는 가림은 그리기(ArtRenderer)가 막는 것을 반투명하게 만들어 처리한다.
 *  - 전체 ↔ 따라가기 사이는 2.5초 동안 바라보는 곳·방향·거리(로그)·화각을 함께 바꿔 날아 들어간다.
 * 계산은 전부 미리 한다(영상의 모든 장면을 알고 있으므로 앞뒤를 보고 부드럽게 만든다).
 */
object ArtCamera {
    const val INTRO_SEC = 3.0
    const val OUTRO_SEC = 3.0
    const val TRANS_SEC = 2.5
    const val FOV_FOLLOW = 45.0
    const val FOV_OVER = 26.0
    const val FOV_VIEWER = 34.0

    /** 곡선의 3D 길이표: 지나온 길이의 비율(0~1) → 곡선 진행도 u. 점 3000개로 재고 그 사이는 직선으로 본다 */
    class ArcLength(curve: Walk3D.Curve, private val k: Int = 3000) {
        private val cum = DoubleArray(k + 1)
        val length: Double
        init {
            var prev = curve.getPoint(0.0)
            for (i in 1..k) {
                val p = curve.getPoint(i.toDouble() / k)
                cum[i] = cum[i - 1] + sqrt((p[0] - prev[0]) * (p[0] - prev[0]) + (p[1] - prev[1]) * (p[1] - prev[1]) + (p[2] - prev[2]) * (p[2] - prev[2]))
                prev = p
            }
            length = cum[k]
        }
        fun uAt(frac: Double): Double {
            if (length <= 0) return frac.coerceIn(0.0, 1.0)
            val s = frac.coerceIn(0.0, 1.0) * length
            var lo = 0; var hi = k
            while (hi - lo > 1) { val mid = (lo + hi) / 2; if (cum[mid] <= s) lo = mid else hi = mid }
            val seg = cum[hi] - cum[lo]
            val f = if (seg > 1e-12) (s - cum[lo]) / seg else 0.0
            return ((lo + f) / k).coerceIn(0.0, 1.0)
        }
    }

    /** overview = 전체 모습 비중(1 = 전체, 0 = 따라가기), u = 흰 공의 진행도(곡선 위 자리) */
    class Shot(val cam: ArtRenderer.Cam, val u: Double, val overview: Double, val time: Double)

    fun dirOf(az: Double, el: Double) = doubleArrayOf(cos(el) * cos(az), sin(el), cos(el) * sin(az))

    /** 처음·끝 전체 장면의 방향(az = 수평 각, el = 올려 본 각) */
    class Angles(val az0: Double, val el0: Double, val az1: Double, val el1: Double)

    /**
     * 전체 장면 구도 고르기(2026-11-25 '전체를 봐도 작품처럼'): 둘레 12방향 × 높이 4가지 중 작품(좌대 포함)이 화면을 가장 잘 채우는 방향.
     * 처음 장면은 잘 채우는 것들 가운데 seed로 하나.
     * 끝 장면은 위에서 거의 곧게 내려다본다(2026-11-25 "바닥이 캔버스인데 그림을 못 본다"): 바닥 그림·평면도·그림자가 한 장의 그림으로 보이게.
     */
    fun angles(sc: ArtScene.Scene, seed: Long, aspect: Double = 1.0): Angles {
        val rng = java.util.Random(seed xor 0x3C6EF372L)
        class C(val az: Double, val el: Double, val fill: Double)
        val cs = ArrayList<C>()
        for (k in 0 until 12) for (el in doubleArrayOf(0.5, 0.62, 0.75, 1.32)) {
            val az = sc.mainAxis + k * PI / 6
            cs += C(az, el, fill(sc, az, el, FOV_OVER, aspect))
        }
        val introC = cs.filter { it.el <= 0.75 }
        val best = introC.maxOf { it.fill }
        val good = introC.filter { it.fill >= best * 0.93 }
        val a = good[rng.nextInt(good.size)]
        fun apart(x: Double, y: Double): Double { var d = abs(x - y) % (2 * PI); if (d > PI) d = 2 * PI - d; return d }
        val outroC = cs.filter { it.el >= 1.3 && apart(it.az, a.az) >= 1.0 }
        val b = outroC.maxByOrNull { it.fill } ?: C(a.az + PI * 0.72, 1.32, 0.0)
        return Angles(a.az, a.el, b.az, b.el)
    }

    /** 그 방향에서 맞춘 전체 모습이 화면을 얼마나 채우나(0~1, 화면에 비친 작품 상자의 넓이 비율) */
    fun fill(sc: ArtScene.Scene, az: Double, el: Double, fovDeg: Double, aspect: Double): Double {
        val (tgt, d) = frame(sc, az, el, fovDeg, aspect)
        val z = dirOf(az, el)
        var x0 = z[2]; var x2 = -z[0]
        val xl = max(hypot(x0, x2), 1e-9); x0 /= xl; x2 /= xl
        val y0 = z[1] * x2; val y1 = z[2] * x0 - z[0] * x2; val y2 = -z[1] * x0
        val tv = tan(Math.toRadians(fovDeg) / 2); val th = tv * aspect
        val ex = tgt[0] + z[0] * d; val ey = tgt[1] + z[1] * d; val ez = tgt[2] + z[2] * d
        var mnx = 1e9; var mxx = -1e9; var mny = 1e9; var mxy = -1e9
        for (p in sc.cloud) {
            val rx = p[0] - ex; val ry = p[1] - ey; val rz = p[2] - ez
            val dep = -(rx * z[0] + ry * z[1] + rz * z[2])
            if (dep <= 0.1) continue
            val sx = (rx * x0 + rz * x2) / dep / th; val sy = (rx * y0 + ry * y1 + rz * y2) / dep / tv
            mnx = min(mnx, sx); mxx = max(mxx, sx); mny = min(mny, sy); mxy = max(mxy, sy)
        }
        return if (mnx > mxx) 0.0 else (mxx - mnx) / 2 * (mxy - mny) / 2
    }

    /**
     * target을 바라보는 (az, el) 방향의 카메라가 장면 전체(sc.cloud)를 화면 margin 안에 담으려면 얼마나 떨어져야 하나.
     * aspect = 가로/세로. 세로 화각 fovDeg.
     */
    fun fitDistance(sc: ArtScene.Scene, target: DoubleArray, az: Double, el: Double, fovDeg: Double, aspect: Double, margin: Double = 0.84): Double {
        val z = dirOf(az, el)
        var x0 = z[2]; var x2 = -z[0]
        val xl = max(hypot(x0, x2), 1e-9); x0 /= xl; x2 /= xl
        val y0 = z[1] * x2; val y1 = z[2] * x0 - z[0] * x2; val y2 = -z[1] * x0
        val tv = tan(Math.toRadians(fovDeg) / 2) * margin
        val th = tv * aspect
        var d = 1.0
        for (p in sc.cloud) {
            val rx = p[0] - target[0]; val ry = p[1] - target[1]; val rz = p[2] - target[2]
            val cx = rx * x0 + rz * x2; val cy = rx * y0 + ry * y1 + rz * y2; val cz = rx * z[0] + ry * z[1] + rz * z[2]
            d = max(d, max(cz + abs(cx) / th, cz + abs(cy) / tv))
            d = max(d, cz + 2.0)
        }
        return d
    }

    /** 전체 모습 구도: 바라보는 곳을 화면에 비친 작품의 가운데로 옮겨(위아래 빈 곳이 고르게) 다시 거리를 맞춘다 */
    fun frame(sc: ArtScene.Scene, az: Double, el: Double, fovDeg: Double, aspect: Double, margin: Double = 0.86): Pair<DoubleArray, Double> {
        val tgt = sc.center.copyOf()
        var d = fitDistance(sc, tgt, az, el, fovDeg, aspect, margin)
        val z = dirOf(az, el)
        var x0 = z[2]; var x2 = -z[0]
        val xl = max(hypot(x0, x2), 1e-9); x0 /= xl; x2 /= xl
        val y0 = z[1] * x2; val y1 = z[2] * x0 - z[0] * x2; val y2 = -z[1] * x0
        val tv = tan(Math.toRadians(fovDeg) / 2); val th = tv * aspect
        repeat(2) {
            val ex = tgt[0] + z[0] * d; val ey = tgt[1] + z[1] * d; val ez = tgt[2] + z[2] * d
            var mnx = 1e9; var mxx = -1e9; var mny = 1e9; var mxy = -1e9
            for (p in sc.cloud) {
                val rx = p[0] - ex; val ry = p[1] - ey; val rz = p[2] - ez
                val dep = -(rx * z[0] + ry * z[1] + rz * z[2])
                if (dep <= 0.1) continue
                val sx = (rx * x0 + rz * x2) / dep / th; val sy = (rx * y0 + ry * y1 + rz * y2) / dep / tv
                mnx = min(mnx, sx); mxx = max(mxx, sx); mny = min(mny, sy); mxy = max(mxy, sy)
            }
            if (mnx > mxx) return tgt to d
            val mx = (mnx + mxx) / 2 * th * d; val my = (mny + mxy) / 2 * tv * d
            tgt[0] += x0 * mx + y0 * my; tgt[1] += y1 * my; tgt[2] += x2 * mx + y2 * my
            d = fitDistance(sc, tgt, az, el, fovDeg, aspect, margin)
        }
        return tgt to d
    }

    /** 보관함 3D 보기: 작품 가운데를 (az, el)에서 바라보고, zoom = 1이면 전체가 꼭 들어오는 거리 */
    fun orbit(sc: ArtScene.Scene, az: Double, el: Double, zoom: Double, aspect: Double, pan: DoubleArray? = null): ArtRenderer.Cam {
        // 화면 가운데에 오게(frame: 비친 작품의 가운데로 바라보는 곳을 옮김) + 두 손가락으로 옮긴 만큼
        val (c, d0) = frame(sc, az, el, FOV_VIEWER, aspect, 0.9)
        if (pan != null) for (k in 0..2) c[k] += pan[k]
        val d = d0 * zoom
        val dir = dirOf(az, el)
        return ArtRenderer.Cam(DoubleArray(3) { c[it] + dir[it] * d }, c, FOV_VIEWER)
    }

    private fun smoother(t: Double): Double { val x = t.coerceIn(0.0, 1.0); return x * x * x * (x * (x * 6 - 15) + 10) }
    private fun lerpAngle(a: Double, b: Double, t: Double): Double {
        var d = (b - a) % (2 * PI)
        if (d > PI) d -= 2 * PI; if (d < -PI) d += 2 * PI
        return a + d * t
    }

    /** 0이 아닌 σ(프레임)로 앞뒤를 같이 보는 가우스 다듬기(끝은 반사) */
    fun gaussian(a: DoubleArray, sigma: Double): DoubleArray {
        if (sigma < 0.5 || a.size < 3) return a.copyOf()
        val r = (sigma * 3).toInt()
        val k = DoubleArray(2 * r + 1) { val x = (it - r) / sigma; exp(-0.5 * x * x) }
        val ks = k.sum()
        val n = a.size
        return DoubleArray(n) { i ->
            var s = 0.0
            for (j in -r..r) {
                var q = i + j
                if (q < 0) q = -q; if (q >= n) q = 2 * (n - 1) - q
                s += a[q.coerceIn(0, n - 1)] * k[j + r]
            }
            s / ks
        }
    }

    /**
     * 카메라 eye → 흰 공 target 시선이 얼마나 막혔나(0 = 깨끗). ballIdx = 공이 있는 경로 점 번호(그 둘레 튜브는 빼고 잰다).
     * 구조물(판·원판·조각) 시선 가림, 카메라가 구조물 안, 튜브 조각 가림, 카메라 코앞의 튜브, 바닥 아래.
     */
    fun occlusion(sc: ArtScene.Scene, eye: DoubleArray, target: DoubleArray, ballIdx: Int): Double {
        var c = 0.0
        if (eye[1] < 1.5) c += 3 + (1.5 - eye[1])
        val L = sqrt((target[0] - eye[0]).let { it * it } + (target[1] - eye[1]).let { it * it } + (target[2] - eye[2]).let { it * it })
        if (L < 1e-6) return 10.0
        val dx = (target[0] - eye[0]) / L; val dy = (target[1] - eye[1]) / L; val dz = (target[2] - eye[2]) / L
        val end = doubleArrayOf(eye[0] + dx * max(0.0, L - 2.5), eye[1] + dy * max(0.0, L - 2.5), eye[2] + dz * max(0.0, L - 2.5))
        for (g in sc.groups) {
            if (!g.occluder) continue
            val b = g.box
            if (b != null) {
                if (b.contains(eye, 1.5)) c += 6
                else if (b.hits(eye, end, 0.5)) c += g.weight
            } else {
                val de = sqrt((eye[0] - g.cx).let { it * it } + (eye[1] - g.cy).let { it * it } + (eye[2] - g.cz).let { it * it })
                if (de < g.r + 1.5) c += 6
                else if (ArtRenderer.segPointDist(eye, end, g.cx, g.cy, g.cz) < g.r * 0.85) c += g.weight
            }
        }
        var tube = 0.0
        val v = sc.vecs
        val lim = L - 3.0
        for (i in v.indices) {
            val p = v[i]
            val rx = p[0] - eye[0]; val ry = p[1] - eye[1]; val rz = p[2] - eye[2]
            val de = sqrt(rx * rx + ry * ry + rz * rz)
            if (de < 2.5) { tube += 2.0; continue }
            if (abs(i - ballIdx) <= 10) continue
            val s = rx * dx + ry * dy + rz * dz
            if (s <= 0 || s >= lim) continue
            val ex = rx - dx * s; val ey = ry - dy * s; val ez = rz - dz * s
            val d = sqrt(ex * ex + ey * ey + ez * ez)
            if (d < 2.2) tube += 0.35 * (1 - d / 2.2)
        }
        return c + min(tube, 4.0)
    }

    /**
     * 영상 전체의 카메라. frames = 장면 수, aspect = 가로/세로.
     * 반환: 장면마다 카메라·흰 공 진행도·전체 모습 비중.
     */
    fun plan(sc: ArtScene.Scene, frames: Int, fps: Int, aspect: Double, seed: Long): Array<Shot> {
        val n = max(1, frames)
        val T = (n - 1).toDouble() / fps
        val rng = java.util.Random(seed xor 0x1B873593L)
        val intro = min(INTRO_SEC, T / 2); val outro = min(OUTRO_SEC, T / 2)
        val tr = ((T - intro - outro) / 4).coerceIn(0.0, TRANS_SEC)
        val a = intro; val b = a + tr; val d = T - outro; val c = d - tr
        val follow = d - a > 1.0

        // 흰 공 진행도: 처음 3초 0 → (속도를 천천히 올려) → 끝 3초 전에 1
        val total = if (tr > 0) (d - a) - tr else (d - a)
        fun uAt(t: Double): Double {
            if (!follow) return if (T > 0) t / T else 0.0
            if (t <= a) return 0.0
            if (t >= d) return 1.0
            val f = if (tr <= 0) t - a else when {
                t < b -> (t - a) * (t - a) / (2 * tr)
                t < c -> tr / 2 + (t - b)
                else -> tr / 2 + (c - b) + (tr / 2 - (d - t) * (d - t) / (2 * tr))
            }
            return (f / total).coerceIn(0.0, 1.0)
        }
        fun overAt(t: Double): Double = when {
            !follow -> 1.0
            t <= a -> 1.0
            t < b -> 1 - smoother((t - a) / tr)
            t <= c -> 0.0
            t < d -> smoother((t - c) / tr)
            else -> 1.0
        }

        val ts = DoubleArray(n) { it.toDouble() / fps }
        // 3D 길이 기준 등속(2026-11-25 사용자 지시: "xy로 길을 만들고 z(시간)로 높이를 준 3D 선의 길이를 재서 노래에 대입").
        // 곡선의 진행도 u는 걸은 시간에 비례해서, 멈춘 곳(세로 기둥)에서는 공이 걷는 곳보다 몇 배 느리게 기어갔다.
        // 그래서 uAt(시간 진행 0~1)을 '3D 선 위에서 지나온 길이의 비율'로 보고, 그 길이에 닿는 u를 찾는다 → 공이 선 위를 같은 빠르기로 간다
        val arc = ArcLength(sc.curve)
        val us = DoubleArray(n) { arc.uAt(uAt(ts[it])) }
        val os = DoubleArray(n) { overAt(ts[it]) }
        val balls = Array(n) { sc.curve.getPoint(us[it]) }

        // 걸어가는 방향(수평), 멈춘 곳(세로 기둥)에서는 앞의 방향을 이어 쓴다
        val head = DoubleArray(n) { Double.NaN }
        for (i in 0 until n) {
            val p = sc.curve.getPoint(min(1.0, us[i] + 0.004)); val q = sc.curve.getPoint(max(0.0, us[i] - 0.004))
            if (hypot(p[0] - q[0], p[2] - q[2]) > 0.05) head[i] = atan2(p[2] - q[2], p[0] - q[0])
        }
        val firstOk = head.indexOfFirst { !it.isNaN() }
        if (firstOk < 0) java.util.Arrays.fill(head, sc.mainAxis)
        else {
            for (i in 0 until firstOk) head[i] = head[firstOk]
            for (i in firstOk + 1 until n) if (head[i].isNaN()) head[i] = head[i - 1]
        }
        for (i in 1 until n) { while (head[i] - head[i - 1] > PI) head[i] -= 2 * PI; while (head[i] - head[i - 1] < -PI) head[i] += 2 * PI }
        val headS = gaussian(head, 1.2 * fps)

        // 따라가기 기본 자리: 뒤쪽 + 옆으로 흔들림, 높이·거리도 천천히
        val p1 = rng.nextDouble() * 2 * PI; val p2 = rng.nextDouble() * 2 * PI; val p3 = rng.nextDouble() * 2 * PI
        val azB = DoubleArray(n) { headS[it] + PI + 0.95 * sin(2 * PI * ts[it] / 70 + p1) }
        val elB = DoubleArray(n) { 0.45 + 0.18 * sin(2 * PI * ts[it] / 53 + p2) }
        val dB = DoubleArray(n) { 30 + 7 * sin(2 * PI * ts[it] / 41 + p3) }
        // 위에서 내려다보기(2026-11-25 "바닥이 캔버스인데 그림을 못 본다"): 따라가는 동안 25~35초마다 6초쯤
        // 카메라가 높이 올라 거의 곧게 내려다본다(바닥 그림·평면도·그림자·막대그래프가 한 장으로 보이게). 1.6초 동안 오르고 내린다
        if (follow) {
            var tk = b + 12 + rng.nextDouble() * 6
            while (tk + 8.5 < c) {
                val hold = 3.2 + rng.nextDouble() * 1.5
                val up = 55 + rng.nextDouble() * 25
                for (i in 0 until n) {
                    val t = ts[i]
                    if (t < tk || t > tk + hold + 5.2) continue
                    val e = smoother((t - tk) / 2.6) * (1 - smoother((t - tk - hold - 2.6) / 2.6))
                    elB[i] = elB[i] + (1.42 - elB[i]) * e
                    dB[i] = exp(ln(dB[i]) + (ln(up) - ln(dB[i])) * e)
                }
                tk += 25 + rng.nextDouble() * 10
            }
        }

        // 가림 피하기: 둘레 후보 중 덜 막히고 기본 자리에서 덜 벗어난 곳
        val cand = ArrayList<DoubleArray>()          // [dAz, dEl, dScale]
        for (dz in doubleArrayOf(0.0, 0.45, -0.45, 0.9, -0.9, 1.4, -1.4, PI)) for (de in doubleArrayOf(0.0, 0.28, 0.55)) for (ds in doubleArrayOf(1.0, 0.72))
            cand += doubleArrayOf(dz, de, ds)
        val dAz = DoubleArray(n); val dEl = DoubleArray(n); val dS = DoubleArray(n) { 1.0 }
        val nv = sc.vecs.size
        var prev = 0
        val eye = DoubleArray(3)
        fun eyeFor(i: Int, cd: DoubleArray): DoubleArray {
            val dir = dirOf(azB[i] + cd[0], (elB[i] + cd[1]).coerceIn(-0.15, 1.48))
            val dist = dB[i] * cd[2]
            for (k in 0..2) eye[k] = balls[i][k] + dir[k] * dist
            return eye
        }
        for (i in 0 until n) {
            if (os[i] >= 0.999) { prev = 0; continue }
            val ball = balls[i]
            val bi = (us[i] * (nv - 1)).roundToInt()
            fun score(k: Int): Double {
                val cd = cand[k]
                val occ = occlusion(sc, eyeFor(i, cd), ball, bi)
                return occ * 4 + abs(cd[0]) * 0.5 + cd[1] * 0.6 + (1 - cd[2]) * 0.8 + (if (k != prev) 0.6 else 0.0)
            }
            val base = score(0)
            var best = 0; var bestS = base
            if (base > 0.6 || prev != 0) {
                for (k in 1 until cand.size) { val s = score(k); if (s < bestS) { bestS = s; best = k } }
            }
            prev = best
            dAz[i] = cand[best][0]; dEl[i] = cand[best][1]; dS[i] = cand[best][2]
        }
        val dAzS = gaussian(dAz, 0.7 * fps); val dElS = gaussian(dEl, 0.7 * fps); val dSS = gaussian(dS, 0.7 * fps)
        // 따라가기 자리의 빠르기 제한(2026-11-26 "뛰어갈 때 카메라가 못 따라간다"): 방향 0.9 rad/s, 높이 0.55 rad/s, 거리는 초당 35%까지.
        // 앞에서 뒤로, 뒤에서 앞으로 한 번씩 묶어 늦어지지 않게(앞을 내다보고 미리 돈다)
        val azL = DoubleArray(n) { azB[it] + dAzS[it] }; val elL = DoubleArray(n) { (elB[it] + dElS[it]).coerceIn(-0.15, 1.48) }
        val dL = DoubleArray(n) { ln(dB[it] * dSS[it]) }
        fun limit(a: DoubleArray, perSec: Double) {
            val m = perSec / fps
            for (i in 1 until n) a[i] = a[i].coerceIn(a[i - 1] - m, a[i - 1] + m)
            for (i in n - 2 downTo 0) a[i] = a[i].coerceIn(a[i + 1] - m, a[i + 1] + m)
        }
        limit(azL, 0.9); limit(elL, 0.55); limit(dL, 0.35)

        // 전체 모습
        val ang = angles(sc, seed, aspect)
        val center = sc.center
        val omega = 0.06                                   // 전체 장면에서 도는 빠르기(rad/s)
        return Array(n) { i ->
            val t = ts[i]; val o = os[i]
            // 따라가기
            val azF = azL[i]; val elF = elL[i]; val dF = exp(dL[i])
            if (o <= 1e-4) {
                val dir = dirOf(azF, elF)
                val e = DoubleArray(3) { balls[i][it] + dir[it] * dF }
                e[1] = max(e[1], 1.2)
                return@Array Shot(ArtRenderer.Cam(e, balls[i].copyOf(), FOV_FOLLOW), us[i], 0.0, t)
            }
            val outroSide = follow && t > (a + d) / 2 || (!follow && t > T / 2)
            val azO = if (outroSide) ang.az1 + omega * (t - c) else ang.az0 + omega * t
            val elO = if (outroSide) ang.el1 else ang.el0
            val (cO, dO) = frame(sc, azO, elO, FOV_OVER, aspect)
            val tw = 1 - o * o                               // 바라보는 곳은 공 쪽으로 먼저 옮겨 간다
            val target = DoubleArray(3) { cO[it] + (balls[i][it] - cO[it]) * tw }
            val az = lerpAngle(azO, azF, 1 - o)
            val el = elO + (elF - elO) * (1 - o)
            val dist = exp(ln(dO) + (ln(dF) - ln(dO)) * (1 - o))
            val fov = FOV_OVER + (FOV_FOLLOW - FOV_OVER) * (1 - o)
            val dir = dirOf(az, el)
            val e = DoubleArray(3) { target[it] + dir[it] * dist }
            e[1] = max(e[1], 1.2)
            Shot(ArtRenderer.Cam(e, target, fov), us[i], o, t)
        }
    }
}
