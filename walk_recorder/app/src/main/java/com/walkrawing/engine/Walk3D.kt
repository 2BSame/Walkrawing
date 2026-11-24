package com.walkrawing.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * 걸음 3D 영상(2-8): 걸음 3D 뷰어(walk3d.html)의 변환 로직과 따라가기 카메라를 Kotlin으로 옮기고,
 * 영상 한 장면을 깊이 버퍼 방식으로 그린다. three.js·OpenGL 없이 정수 배열(ARGB)에 직접 그리므로 JVM에서도 돌고,
 * 파이썬 기준 구현(tools/video/walk3d_ref.py)과 같은 값·같은 그림이 나오는지 Walk3DGoldenTest가 비교한다.
 * 안드로이드는 이 배열을 Bitmap으로 받아 MediaCodec에 넣기만 한다(VideoMaker).
 *
 * 좌표: X = 동, Y = 시간(높이), Z = -북. 입력은 [위도, 경도, 시간(ms)].
 */
object Walk3D {
    const val SIZE = 100.0
    const val HEIGHT_RATIO = 0.6
    const val SMOOTH_WINDOW = 7
    const val RESAMPLE_N = 300
    const val TUBE_SAMPLES = 900
    const val RADIUS_RATIO = 0.012
    const val FOV_DEG = 60.0
    const val NEAR = 0.1
    private const val FOG_NEAR = 120.0
    private const val FOG_FAR = 420.0
    private val BG = intArrayOf(0x0b, 0x0d, 0x14)
    private val LIGHT = run { val v = doubleArrayOf(60.0, 120.0, 40.0); val n = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]); doubleArrayOf(v[0] / n, v[1] / n, v[2] / n) }
    private const val LIGHT_I = 1.6
    private val SKY = doubleArrayOf(0xbf / 255.0, 0xd4 / 255.0, 1.0)
    private val GROUND = doubleArrayOf(0x20 / 255.0, 0x20 / 255.0, 0x2a / 255.0)

    class PathPoint(val lat: Double, val lon: Double, val tMs: Double)

    // ------------------------------------------------------------------ 변환(CORE)
    /** 위경도 → 첫 점 기준 동·북 미터, 시간순(안정 정렬). 각 원소 = [x, y, t] */
    fun toLocalMeters(pts: List<PathPoint>): List<DoubleArray> {
        require(pts.size >= 2) { "좌표가 2개 이상 필요해요" }
        val lat0 = pts[0].lat; val lon0 = pts[0].lon
        val k = cos(lat0 * PI / 180)
        return pts.map { doubleArrayOf((it.lon - lon0) * 111320 * k, (it.lat - lat0) * 110540, it.tMs) }.sortedBy { it[2] }
    }

    fun smooth(pts: List<DoubleArray>, w: Int): List<DoubleArray> {
        val h = w shr 1
        return pts.mapIndexed { i, p ->
            val lo = max(0, i - h); val hi = min(pts.size - 1, i + h)
            var sx = 0.0; var sy = 0.0
            for (j in lo..hi) { sx += pts[j][0]; sy += pts[j][1] }
            val n = hi - lo + 1
            doubleArrayOf(sx / n, sy / n, p[2])
        }
    }

    /** 시간 간격이 일정하게 n개로 다시 뽑기(멈춘 구간이 수직 기둥으로 남는다). 각 원소 = [x, y, 0~1] */
    fun resampleByTime(pts: List<DoubleArray>, n: Int): Pair<List<DoubleArray>, Double> {
        val s = pts.filterIndexed { i, p -> i == 0 || p[2] > pts[i - 1][2] }
        require(s.size >= 2) { "시간 값이 서로 다른 좌표가 2개 이상 필요해요" }
        val t0 = s.first()[2]; val t1 = s.last()[2]
        val out = ArrayList<DoubleArray>(n)
        var j = 0
        for (k in 0 until n) {
            val t = t0 + (t1 - t0) * k / (n - 1)
            while (j < s.size - 2 && s[j + 1][2] < t) j++
            val a = s[j]; val b = s[j + 1]
            val f = min(1.0, max(0.0, (t - a[2]) / (b[2] - a[2])))
            out += doubleArrayOf(a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f, k.toDouble() / (n - 1))
        }
        return out to (t1 - t0) / 1000
    }

    fun toScene(r: List<DoubleArray>, size: Double, heightRatio: Double): Array<DoubleArray> {
        var minX = Double.POSITIVE_INFINITY; var maxX = Double.NEGATIVE_INFINITY
        var minY = Double.POSITIVE_INFINITY; var maxY = Double.NEGATIVE_INFINITY
        for (p in r) { minX = min(minX, p[0]); maxX = max(maxX, p[0]); minY = min(minY, p[1]); maxY = max(maxY, p[1]) }
        val m = max(maxX - minX, maxY - minY)
        val s = if (m > 1e-6) size / m else 1.0
        val cx = (minX + maxX) / 2; val cy = (minY + maxY) / 2
        return Array(r.size) { doubleArrayOf((r[it][0] - cx) * s, r[it][2] * size * heightRatio, -(r[it][1] - cy) * s) }
    }

    /** three.js CatmullRomCurve3(centripetal, 열린 곡선)의 getPoint */
    class Curve(val p: Array<DoubleArray>) {
        private fun calc(x0: Double, x1: Double, x2: Double, x3: Double, dt0: Double, dt1: Double, dt2: Double, w: Double): Double {
            var t1 = (x1 - x0) / dt0 - (x2 - x0) / (dt0 + dt1) + (x2 - x1) / dt1
            var t2 = (x2 - x1) / dt1 - (x3 - x1) / (dt1 + dt2) + (x3 - x2) / dt2
            t1 *= dt1; t2 *= dt1
            val c2 = -3 * x1 + 3 * x2 - 2 * t1 - t2
            val c3 = 2 * x1 - 2 * x2 + t1 + t2
            return x1 + t1 * w + c2 * w * w + c3 * w * w * w
        }

        private fun d2(a: DoubleArray, b: DoubleArray) = (a[0] - b[0]).let { it * it } + (a[1] - b[1]).let { it * it } + (a[2] - b[2]).let { it * it }

        fun getPoint(t: Double): DoubleArray {
            val l = p.size
            val q = (l - 1) * t
            var ip = floor(q).toInt(); var w = q - ip
            if (w == 0.0 && ip == l - 1) { ip = l - 2; w = 1.0 }
            val p0 = if (ip > 0) p[ip - 1] else DoubleArray(3) { p[0][it] - p[1][it] + p[0][it] }
            val p1 = p[ip]; val p2 = p[ip + 1]
            val p3 = if (ip + 2 < l) p[ip + 2] else DoubleArray(3) { p[l - 1][it] - p[l - 2][it] + p[l - 1][it] }
            var dt0 = d2(p0, p1).pow(0.25); var dt1 = d2(p1, p2).pow(0.25); var dt2 = d2(p2, p3).pow(0.25)
            if (dt1 < 1e-4) dt1 = 1.0
            if (dt0 < 1e-4) dt0 = dt1
            if (dt2 < 1e-4) dt2 = dt1
            return DoubleArray(3) { calc(p0[it], p1[it], p2[it], p3[it], dt0, dt1, dt2, w) }
        }

        fun getPoints(m: Int) = Array(m + 1) { getPoint(it.toDouble() / m) }
    }

    /** 걸음 경로 → 곡선·이동 거리(m)·걸린 시간(초). */
    class Path(val curve: Curve, val vecs: Array<DoubleArray>, val distanceM: Double, val durationSec: Double)

    fun pathTo3D(raw: List<PathPoint>, heightRatio: Double = HEIGHT_RATIO): Path {
        val local = toLocalMeters(raw)
        val sm = smooth(local, SMOOTH_WINDOW)
        var dist = 0.0
        for (i in 1 until sm.size) dist += hypot(sm[i][0] - sm[i - 1][0], sm[i][1] - sm[i - 1][1])
        val (pts, dur) = resampleByTime(sm, RESAMPLE_N)
        val vecs = toScene(pts, SIZE, heightRatio)
        return Path(Curve(vecs), vecs, dist, dur)
    }

    /** 하루의 기록 여러 개를 이어 붙인다: 각 기록의 시간을 0부터로 옮기고, 기록 사이는 gapSec초 멈춘 것으로 본다(cover_studio period.mergeDay와 같은 규칙) */
    fun mergeDay(paths: List<List<PathPoint>>, gapSec: Double = 4.0): List<PathPoint> {
        val out = ArrayList<PathPoint>()
        var offset = 0.0
        for (p in paths.filter { it.size >= 2 }) {
            val s = p.sortedBy { it.tMs }
            val t0 = s.first().tMs
            for (q in s) out += PathPoint(q.lat, q.lon, offset + (q.tMs - t0))
            offset += s.last().tMs - t0 + gapSec * 1000
        }
        return out
    }

    // ------------------------------------------------------------------ 튜브 메시
    private fun cross(a: DoubleArray, b: DoubleArray) = doubleArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])
    private fun dot(a: DoubleArray, b: DoubleArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
    private fun norm(a: DoubleArray) = sqrt(dot(a, a))
    private fun unit(a: DoubleArray): DoubleArray { val n = norm(a); return doubleArrayOf(a[0] / n, a[1] / n, a[2] / n) }

    class Tube(val pos: DoubleArray, val col: DoubleArray, val idx: IntArray, val nrmJs: DoubleArray, val nrm: DoubleArray, val fn: DoubleArray)

    private fun hsl(h: Double, s: Double, l: Double): DoubleArray {
        fun hue(p: Double, q: Double, t0: Double): Double {
            var t = t0
            if (t < 0) t += 1; if (t > 1) t -= 1
            if (t < 1.0 / 6) return p + (q - p) * 6 * t
            if (t < 1.0 / 2) return q
            if (t < 2.0 / 3) return p + (q - p) * 6 * (2.0 / 3 - t)
            return p
        }
        val q = if (l <= 0.5) l * (1 + s) else l + s - l * s
        val p = 2 * l - q
        return doubleArrayOf(hue(p, q, h + 1.0 / 3), hue(p, q, h), hue(p, q, h - 1.0 / 3))
    }

    /** 곡선을 따라 단면(사각 'square' / 원 'circle')을 훑어 튜브를 만든다. 색은 진행도에 따라 파랑→빨강 */
    fun buildTube(curve: Curve, shape: String, radius: Double, m: Int): Tube {
        val P = curve.getPoints(m)
        val T = Array(m + 1) { i -> unit(DoubleArray(3) { P[min(m, i + 1)][it] - P[max(0, i - 1)][it] }) }
        // 평행 이동 프레임
        val N = ArrayList<DoubleArray>(); val B = ArrayList<DoubleArray>()
        val ref = if (abs(T[0][1]) < 0.9) doubleArrayOf(0.0, 1.0, 0.0) else doubleArrayOf(1.0, 0.0, 0.0)
        var n = unit(cross(T[0], ref))
        N += n.copyOf(); B += unit(cross(T[0], n))
        for (i in 1..m) {
            val a = T[i - 1]; val b = T[i]
            val axis = cross(a, b); val ln = norm(axis)
            if (ln > 1e-6) {
                val ax = doubleArrayOf(axis[0] / ln, axis[1] / ln, axis[2] / ln)
                val ang = acos(max(-1.0, min(1.0, dot(a, b))))
                val c = cos(ang); val s = sin(ang); val an = dot(ax, n); val cr = cross(ax, n)
                n = DoubleArray(3) { n[it] * c + cr[it] * s + ax[it] * an * (1 - c) }
            }
            val nb = dot(n, b)
            n = unit(DoubleArray(3) { n[it] - b[it] * nb })
            N += n.copyOf(); B += unit(cross(b, n))
        }
        val prof: List<DoubleArray>; val flat: Boolean
        if (shape == "circle") {
            val k = 14
            prof = List(k) { j -> val a = j.toDouble() / k * 2 * PI; doubleArrayOf(cos(a) * radius, sin(a) * radius) }; flat = false
        } else {
            val s = radius * 0.9
            prof = listOf(doubleArrayOf(-s, -s), doubleArrayOf(s, -s), doubleArrayOf(s, s), doubleArrayOf(-s, s)); flat = true
        }
        val k = prof.size
        val ring = if (flat) prof.indices.flatMap { j -> listOf(prof[j], prof[(j + 1) % k]) } else prof
        val rs = ring.size
        val nv = (m + 1) * rs
        val pos = DoubleArray(nv * 3); val col = DoubleArray(nv * 3)
        for (i in 0..m) {
            val c = hsl(0.58 + (0.0 - 0.58) * i / m, 0.8, 0.55)
            for (q in 0 until rs) {
                val (u, v) = ring[q].let { it[0] to it[1] }
                val o = (i * rs + q) * 3
                for (d in 0..2) { pos[o + d] = P[i][d] + N[i][d] * u + B[i][d] * v; col[o + d] = c[d] }
            }
        }
        val idx = ArrayList<Int>()
        for (i in 0 until m) for (j in 0 until k) {
            val a = if (flat) 2 * j else j
            val b = if (flat) 2 * j + 1 else (j + 1) % k
            val v00 = i * rs + a; val v01 = i * rs + b; val v10 = (i + 1) * rs + a; val v11 = (i + 1) * rs + b
            idx += listOf(v00, v10, v01, v01, v10, v11)
        }
        val ix = idx.toIntArray()
        val nt = ix.size / 3
        val fn = DoubleArray(nt * 3)
        val nrm = DoubleArray(nv * 3)
        for (t in 0 until nt) {
            val a = ix[3 * t]; val b = ix[3 * t + 1]; val c = ix[3 * t + 2]
            val cb = DoubleArray(3) { pos[c * 3 + it] - pos[b * 3 + it] }
            val ab = DoubleArray(3) { pos[a * 3 + it] - pos[b * 3 + it] }
            val f = cross(cb, ab)
            for (d in 0..2) { fn[t * 3 + d] = f[d]; nrm[a * 3 + d] += f[d]; nrm[b * 3 + d] += f[d]; nrm[c * 3 + d] += f[d] }
        }
        for (v in 0 until nv) {
            val l = sqrt(nrm[v * 3] * nrm[v * 3] + nrm[v * 3 + 1] * nrm[v * 3 + 1] + nrm[v * 3 + 2] * nrm[v * 3 + 2])
            if (l != 0.0) for (d in 0..2) nrm[v * 3 + d] /= l
        }
        // 영상용: 바깥쪽을 향하게 뒤집은 법선·면 법선(안쪽 면은 그리지 않는다)
        val out = nrm.copyOf()
        for (v in 0 until nv) {
            val i = v / rs
            var s = 0.0
            for (d in 0..2) s += nrm[v * 3 + d] * (pos[v * 3 + d] - P[i][d])
            if (s < 0) for (d in 0..2) out[v * 3 + d] = -nrm[v * 3 + d]
        }
        val fo = DoubleArray(nt * 3)
        for (t in 0 until nt) {
            val a = ix[3 * t]; val b = ix[3 * t + 1]; val c = ix[3 * t + 2]
            var s = 0.0
            for (d in 0..2) {
                val cen = (pos[a * 3 + d] + pos[b * 3 + d] + pos[c * 3 + d]) / 3 - P[a / rs][d]
                s += fn[t * 3 + d] * cen
            }
            val sg = if (s < 0) -1.0 else 1.0
            val l = max(sqrt(fn[t * 3] * fn[t * 3] + fn[t * 3 + 1] * fn[t * 3 + 1] + fn[t * 3 + 2] * fn[t * 3 + 2]), 1e-12)
            for (d in 0..2) fo[t * 3 + d] = sg * fn[t * 3 + d] / l
        }
        return Tube(pos, col, ix, nrm, out, fo)
    }

    // ------------------------------------------------------------------ 따라가기 카메라(updateFly)
    class FlyCamera(private val curve: Curve, private val size: Double = SIZE) {
        private var snap = true
        var pos = DoubleArray(3); private set
        var target = DoubleArray(3); private set

        /** u = 진행도(0~1), dt = 지난 시간(초). 영상은 dt = 1/fps 로 고정해 같은 결과가 나온다 */
        fun update(u: Double, dt: Double) {
            val cur = curve.getPoint(u)
            val a = curve.getPoint(min(1.0, u + 0.002)); val b = curve.getPoint(max(0.0, u - 0.002))
            val tan = unit(DoubleArray(3) { a[it] - b[it] })
            val ahead = curve.getPoint(min(1.0, u + 0.03))
            val desired = doubleArrayOf(cur[0] - tan[0] * size * 0.08, cur[1] - tan[1] * size * 0.08 + size * 0.04, cur[2] - tan[2] * size * 0.08)
            if (snap) { pos = desired.copyOf(); target = ahead.copyOf(); snap = false }
            else {
                val kp = 1 - exp(-dt * 4); val kt = 1 - exp(-dt * 6)
                pos = DoubleArray(3) { pos[it] + (desired[it] - pos[it]) * kp }
                target = DoubleArray(3) { target[it] + (ahead[it] - target[it]) * kt }
            }
        }
    }

    // ------------------------------------------------------------------ 그리기
    private fun srgbToLin(c: Double) = if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    private fun linToSrgb(c0: Double): Double { val c = min(1.0, max(0.0, c0)); return if (c <= 0.0031308) c * 12.92 else 1.055 * c.pow(1 / 2.4) - 0.055 }

    /** 장면 한 장을 out(ARGB, w*h)에 그린다. 반환값은 그린 삼각형 수. out은 배경으로 지우고 시작한다 */
    class Renderer(val w: Int, val h: Int) {
        private val zb = DoubleArray(w * h)
        var triangles = 0; private set

        fun render(tube: Tube, curve: Curve, eye: DoubleArray, target: DoubleArray, u: Double, out: IntArray) {
            java.util.Arrays.fill(out, 0xFF000000.toInt() or (BG[0] shl 16) or (BG[1] shl 8) or BG[2])
            java.util.Arrays.fill(zb, 0.0)
            // 카메라 기저(three.js lookAt)
            val z = unit(DoubleArray(3) { eye[it] - target[it] })
            var x = cross(doubleArrayOf(0.0, 1.0, 0.0), z)
            if (norm(x) < 1e-9) x = cross(doubleArrayOf(0.0, 0.0, 1.0), z)
            x = unit(x)
            val y = cross(z, x)
            val f = 1 / tan(Math.toRadians(FOV_DEG) / 2)
            val nv = tube.pos.size / 3
            val cx = DoubleArray(nv); val cy = DoubleArray(nv); val cz = DoubleArray(nv)
            for (v in 0 until nv) {
                val rx = tube.pos[v * 3] - eye[0]; val ry = tube.pos[v * 3 + 1] - eye[1]; val rz = tube.pos[v * 3 + 2] - eye[2]
                cx[v] = rx * x[0] + ry * x[1] + rz * x[2]
                cy[v] = rx * y[0] + ry * y[1] + rz * y[2]
                cz[v] = rx * z[0] + ry * z[1] + rz * z[2]
            }
            val nt = tube.idx.size / 3
            val sx = DoubleArray(3); val sy = DoubleArray(3); val iz = DoubleArray(3)
            var drawn = 0
            for (t in 0 until nt) {
                val a = tube.idx[3 * t]; val b = tube.idx[3 * t + 1]; val c = tube.idx[3 * t + 2]
                val d0 = -cz[a]; val d1 = -cz[b]; val d2 = -cz[c]
                if (!(d0 > NEAR && d1 > NEAR && d2 > NEAR)) continue
                var facing = 0.0; var dist2 = 0.0
                val cen = DoubleArray(3)
                for (d in 0..2) {
                    cen[d] = (tube.pos[a * 3 + d] + tube.pos[b * 3 + d] + tube.pos[c * 3 + d]) / 3
                    val tw = eye[d] - cen[d]
                    facing += tube.fn[t * 3 + d] * tw; dist2 += tw * tw
                }
                if (!(facing > 0)) continue
                val vs = intArrayOf(a, b, c); val ds = doubleArrayOf(d0, d1, d2)
                for (q in 0..2) {
                    sx[q] = cx[vs[q]] * f / ds[q] * (h / 2.0) + w / 2.0
                    sy[q] = h / 2.0 - cy[vs[q]] * f / ds[q] * (h / 2.0)
                    iz[q] = 1.0 / ds[q]
                }
                // 색
                val n = DoubleArray(3); val base = DoubleArray(3)
                for (d in 0..2) {
                    n[d] = (tube.nrm[a * 3 + d] + tube.nrm[b * 3 + d] + tube.nrm[c * 3 + d]) / 3
                    base[d] = (tube.col[a * 3 + d] + tube.col[b * 3 + d] + tube.col[c * 3 + d]) / 3
                }
                val nl = max(norm(n), 1e-12)
                for (d in 0..2) n[d] /= nl
                val ndl = max(0.0, dot(n, LIGHT))
                val dist = sqrt(dist2)
                val fog = min(1.0, max(0.0, (dist - FOG_NEAR) / (FOG_FAR - FOG_NEAR)))
                var rgb = 0
                for (d in 0..2) {
                    val diffuse = srgbToLin(base[d]) * (1 - 0.25)
                    val hemi = GROUND[d] + (SKY[d] - GROUND[d]) * (0.5 + 0.5 * n[1])
                    val lin = diffuse / PI * (hemi + LIGHT_I * ndl)
                    val s = linToSrgb(lin) * (1 - fog) + (BG[d] / 255.0) * fog
                    val v = min(255.0, max(0.0, Math.rint(s * 255))).toInt()
                    rgb = (rgb shl 8) or v
                }
                fill(sx, sy, iz, 0xFF000000.toInt() or rgb, out)
                drawn++
            }
            triangles = drawn
            // 위치 표시 구슬
            val p = curve.getPoint(u)
            val rx = p[0] - eye[0]; val ry = p[1] - eye[1]; val rz = p[2] - eye[2]
            val depth = -(rx * z[0] + ry * z[1] + rz * z[2])
            val big = SIZE * RADIUS_RATIO * 2.2
            if (depth > NEAR) {
                val mx = (rx * x[0] + ry * x[1] + rz * x[2]) * f / depth * (h / 2.0) + w / 2.0
                val my = h / 2.0 - (rx * y[0] + ry * y[1] + rz * y[2]) * f / depth * (h / 2.0)
                val mr = big * f / depth * (h / 2.0)
                val xa = max(0, floor(mx - mr).toInt()); val xb = min(w - 1, ceil(mx + mr).toInt())
                val ya = max(0, floor(my - mr).toInt()); val yb = min(h - 1, ceil(my + mr).toInt())
                for (yy in ya..yb) for (xx in xa..xb) {
                    val dx = xx + 0.5 - mx; val dy = yy + 0.5 - my
                    val q = dx * dx + dy * dy
                    if (q > mr * mr) continue
                    val nz = sqrt(1 - q / (mr * mr))
                    val zz = 1.0 / (depth - big * nz)
                    if (zz > zb[yy * w + xx]) {
                        zb[yy * w + xx] = zz
                        val v = Math.rint(255 * (0.6 + 0.4 * nz)).toInt()
                        out[yy * w + xx] = 0xFF000000.toInt() or (v shl 16) or (v shl 8) or v
                    }
                }
            }
        }

        private fun fill(sx: DoubleArray, sy: DoubleArray, iz: DoubleArray, color: Int, out: IntArray) {
            val x0 = sx[0]; val y0 = sy[0]; val x1 = sx[1]; val y1 = sy[1]; val x2 = sx[2]; val y2 = sy[2]
            val area = (x1 - x0) * (y2 - y0) - (x2 - x0) * (y1 - y0)
            if (abs(area) < 1e-12) return
            val xa = max(0, floor(min(x0, min(x1, x2)) - 0.5).toInt()); val xb = min(w - 1, ceil(max(x0, max(x1, x2)) - 0.5).toInt())
            val ya = max(0, floor(min(y0, min(y1, y2)) - 0.5).toInt()); val yb = min(h - 1, ceil(max(y0, max(y1, y2)) - 0.5).toInt())
            if (xa > xb || ya > yb) return
            for (yy in ya..yb) {
                val py = yy + 0.5
                for (xx in xa..xb) {
                    val px = xx + 0.5
                    val w0 = ((x1 - px) * (y2 - py) - (x2 - px) * (y1 - py)) / area
                    val w1 = ((x2 - px) * (y0 - py) - (x0 - px) * (y2 - py)) / area
                    val w2 = 1.0 - w0 - w1
                    if (w0 >= 0 && w1 >= 0 && w2 >= 0) {
                        val zz = w0 * iz[0] + w1 * iz[1] + w2 * iz[2]
                        val i = yy * w + xx
                        if (zz > zb[i]) { zb[i] = zz; out[i] = color }
                    }
                }
            }
        }
    }
}
