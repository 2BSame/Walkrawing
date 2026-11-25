package com.walkrawing.engine

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * 인포그래픽 겹침(2026-11-25 "인포그래픽 느낌을 추상미술과 결합"): 3D 그림 위에 얇은 선과 작은 글자로 데이터를 붙인다.
 *  - 붙임표: 카메라가 가까이 간 구조물에 지시선 + 제목(작게) + 값("멈춤 1분 20초 · 10:21", "방향 전환 112°", "걸음 한 보폭 1.08초 · 3.5 m/s²")
 *  - 데이터 패널(왼쪽 위, 따라가기 동안): 그 순간의 시각, 분당 걸음(템포 색 점), 하루 템포 곡선과 지금 위치, 지나온 거리, 곡 BPM·움직임 성격
 * 글자 그림은 플랫폼이 만든다(TextPainter: 안드로이드 = Canvas, JVM 시험 = AWT). 같은 글자는 다시 만들지 않는다(캐시).
 */
class ArtInfo(private val sc: ArtScene.Scene, private val w: Int, private val h: Int, private val painter: TextPainter,
              private val bpm: Double = 0.0, private val styleName: String = "") {
    class TextImg(val px: IntArray, val w: Int, val h: Int)
    fun interface TextPainter { fun paint(text: String, sizePx: Float, rgb: Int, bold: Boolean): TextImg? }

    private val s = min(w, h).toDouble()
    private val cache = object : LinkedHashMap<String, TextImg?>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, TextImg?>) = size > 160
    }
    private val pal = sc.palette
    private val cumDist: DoubleArray = run {
        // 경로 점마다 지나온 수평 길이 비율(지나온 거리 = 비율 × 전체 거리)
        val v = sc.vecs; val c = DoubleArray(v.size)
        for (i in 1 until v.size) c[i] = c[i - 1] + kotlin.math.hypot(v[i][0] - v[i - 1][0], v[i][2] - v[i - 1][2])
        val tot = c.last().takeIf { it > 0 } ?: 1.0
        DoubleArray(v.size) { c[it] / tot }
    }

    private fun text(t: String, size: Double, rgb: Int, bold: Boolean): TextImg? {
        val key = "$t|${size.toInt()}|$rgb|$bold"
        return cache.getOrPut(key) { painter.paint(t, size.toFloat(), rgb, bold) }
    }

    /** focus = 따라가기 비중(전체 모습에서는 0 → 아무것도 안 그림), mf = 움직임(가까움·템포 색) */
    fun draw(out: IntArray, cam: ArtRenderer.Cam, u: Double, focus: Double, mf: ArtMotion.Frame?) {
        if (focus < 0.02) return
        val card = panel(out, u, focus, mf)
        labels(out, cam, focus, mf, card)
    }

    // ------------------------------------------------------------------ 붙임표
    private fun labels(out: IntArray, cam: ArtRenderer.Cam, focus: Double, mf: ArtMotion.Frame?, avoid: IntArray?) {
        val placed = ArrayList<IntArray>()
        if (avoid != null) placed += avoid
        val P = Projector(cam, w, h)
        val sp = DoubleArray(3)
        for (lb in sc.labels.sortedBy { dist2(it.anchor, cam.eye) }) {
            val near = mf?.near?.getOrNull(lb.group) ?: 0.0
            val a = ArtRenderer.smooth(0.3, 0.75, near) * focus
            if (a < 0.03) continue
            if (!P.project(lb.anchor, sp)) continue
            val ax = sp[0]; val ay = sp[1]
            if (ax < -50 || ax > w + 50 || ay < -50 || ay > h + 50) continue
            val t1 = text(lb.title, s / 50, pal.muted, false) ?: continue
            val t2 = text(lb.value, s / 38, pal.text, true) ?: continue
            val bw = max(t1.w, t2.w) + 6
            val bh = t1.h + t2.h + 4
            // 오른쪽 위로 꺾는 지시선, 자리가 없거나 겹치면 왼쪽으로
            var dx = s * 0.07; val dy = s * 0.08
            var lx = ax + dx; val ly = ay - dy
            var rect = intArrayOf((lx).toInt(), (ly - bh).toInt(), (lx + bw).toInt(), ly.toInt())
            if (rect[2] > w - 8 || placed.any { overlap(it, rect) }) {
                dx = -dx; lx = ax + dx - bw
                rect = intArrayOf(lx.toInt(), (ly - bh).toInt(), (lx + bw).toInt(), ly.toInt())
                if (rect[0] < 8 || placed.any { overlap(it, rect) }) continue
            }
            placed += rect
            val lineCol = pal.line
            dot2d(out, ax, ay, max(1.6, s / 380), lineCol, a)
            line2d(out, ax, ay, ax + dx, ly, lineCol, 0.8 * a, max(1.0, s / 900))
            line2d(out, rect[0].toDouble(), ly, rect[2].toDouble(), ly, lineCol, 0.8 * a, max(1.0, s / 900))
            ArtRenderer.overlay(out, w, h, t1.px, t1.w, t1.h, rect[0] + 3, ly.toInt() - bh, a)
            ArtRenderer.overlay(out, w, h, t2.px, t2.w, t2.h, rect[0] + 3, ly.toInt() - t2.h - 2, a)
        }
    }

    // ------------------------------------------------------------------ 데이터 패널(왼쪽 위). 돌려주는 값 = 패널 자리(붙임표가 피한다)
    private fun panel(out: IntArray, u: Double, focus: Double, mf: ArtMotion.Frame?): IntArray? {
        val a = 0.95 * ArtRenderer.smooth(0.4, 0.9, focus)
        if (a < 0.03) return null
        val x0 = (s * 0.06).toInt()
        var y = (s * 0.06).toInt()
        // 뒤에 바탕색 카드(반투명 + 가는 테두리): 지나가는 구조물 위에서도 글자가 읽히게
        val pad = (s * 0.018).toInt()
        val cardW = (s * 0.34).toInt()
        val cardH = ((s / 20) * 1.35 + (s / 34) * 1.45 + s * 0.012 + s * 0.055 + s * 0.012 + (s / 44) * 1.45 + (if (bpm > 0 || styleName.isNotEmpty()) (s / 48) * 1.45 else 0.0)).toInt()
        val card = intArrayOf(x0 - pad, y - pad, x0 + cardW + pad, y + cardH + pad)
        fillRect(out, card, pal.bg, 0.62 * a)
        line2d(out, card[0].toDouble(), card[1].toDouble(), card[2].toDouble(), card[1].toDouble(), pal.line, 0.18 * a, 1.0)
        line2d(out, card[0].toDouble(), card[3].toDouble(), card[2].toDouble(), card[3].toDouble(), pal.line, 0.18 * a, 1.0)
        line2d(out, card[0].toDouble(), card[1].toDouble(), card[0].toDouble(), card[3].toDouble(), pal.line, 0.45 * a, max(1.5, s / 500))
        sc.clock?.let { c ->
            val t = text(ArtScene.hhmm(ArtScene.sample(c, u)), s / 20, pal.text, true)
            if (t != null) { ArtRenderer.overlay(out, w, h, t.px, t.w, t.h, x0, y, a); y += t.h + (s * 0.004).toInt() }
        }
        val tempo = sc.tempo
        if (tempo != null) {
            val spm = ArtScene.sample(tempo, u)
            val col = mf?.tempoColor ?: ArtScene.tempoColor(pal, ArtScene.tempoNorm(spm))
            val t = text(if (spm < 40) "멈춤" else "${Math.round(spm)} 걸음/분", s / 34, pal.text, false)
            val r = s / 110
            val pulse = 1 + 0.35 * (mf?.pulse ?: 0.0)
            if (t != null) {
                dot2d(out, x0 + r, y + t.h / 2.0, r * pulse, col, a)
                ArtRenderer.overlay(out, w, h, t.px, t.w, t.h, (x0 + r * 3).toInt(), y, a)
                y += t.h + (s * 0.012).toInt()
            }
            // 하루 템포 곡선(스파크라인) + 지금 위치
            val gw = s * 0.3; val gh = s * 0.055
            val gy = y + gh
            val mx = max(120.0, tempo.maxOrNull() ?: 120.0)
            var px = x0.toDouble(); var py = gy - gh * (tempo[0] / mx)
            val step = max(1, tempo.size / 100)
            var k = step
            while (k < tempo.size) {
                val nx = x0 + gw * k / (tempo.size - 1); val ny = gy - gh * (tempo[k] / mx)
                line2d(out, px, py, nx, ny, pal.line, 0.55 * a, max(1.0, s / 700))
                px = nx; py = ny; k += step
            }
            line2d(out, x0.toDouble(), gy, x0 + gw, gy, pal.line, 0.25 * a, 1.0)
            val cx = x0 + gw * u.coerceIn(0.0, 1.0); val cy = gy - gh * (spm / mx)
            line2d(out, cx, gy - gh, cx, gy, col, 0.6 * a, 1.0)
            dot2d(out, cx, cy, max(2.0, s / 260), col, a)
            y = (gy + s * 0.012).toInt()
        }
        val dist = sc.distanceM * ArtScene.sample(cumDist, u)
        val t3 = text("%.2f / %.2f km".format(dist / 1000, sc.distanceM / 1000), s / 44, pal.muted, false)
        if (t3 != null) { ArtRenderer.overlay(out, w, h, t3.px, t3.w, t3.h, x0, y, a); y += t3.h + 2 }
        if (bpm > 0 || styleName.isNotEmpty()) {
            val t4 = text(listOfNotNull(if (bpm > 0) "♪ ${Math.round(bpm)} BPM" else null, styleName.ifEmpty { null }).joinToString(" · "), s / 48, pal.muted, false)
            if (t4 != null) ArtRenderer.overlay(out, w, h, t4.px, t4.w, t4.h, x0, y, a)
        }
        return card
    }

    private fun fillRect(out: IntArray, r: IntArray, rgb: Int, alpha: Double) {
        for (yy in max(0, r[1]) until min(h, r[3])) for (xx in max(0, r[0]) until min(w, r[2])) out[yy * w + xx] = ArtRenderer.blendPx(out[yy * w + xx], rgb, alpha)
    }

    private fun overlap(a: IntArray, b: IntArray) = a[0] < b[2] + 6 && b[0] < a[2] + 6 && a[1] < b[3] + 6 && b[1] < a[3] + 6
    private fun dist2(p: DoubleArray, q: DoubleArray) = (p[0] - q[0]) * (p[0] - q[0]) + (p[1] - q[1]) * (p[1] - q[1]) + (p[2] - q[2]) * (p[2] - q[2])

    // ------------------------------------------------------------------ 2D 그리기(부드러운 가장자리)
    private fun line2d(out: IntArray, x0: Double, y0: Double, x1: Double, y1: Double, rgb: Int, alpha: Double, width: Double) {
        if (alpha < 0.01) return
        val hw = width / 2
        val xa = max(0, floor(min(x0, x1) - hw - 1).toInt()); val xb = min(w - 1, ceil(max(x0, x1) + hw + 1).toInt())
        val ya = max(0, floor(min(y0, y1) - hw - 1).toInt()); val yb = min(h - 1, ceil(max(y0, y1) + hw + 1).toInt())
        val dx = x1 - x0; val dy = y1 - y0; val l2 = dx * dx + dy * dy
        for (yy in ya..yb) for (xx in xa..xb) {
            val px = xx + 0.5 - x0; val py = yy + 0.5 - y0
            val t = if (l2 > 1e-9) ((px * dx + py * dy) / l2).coerceIn(0.0, 1.0) else 0.0
            val ex = px - dx * t; val ey = py - dy * t
            val d = sqrt(ex * ex + ey * ey)
            val cov = (hw + 0.5 - d).coerceIn(0.0, 1.0)
            if (cov > 0.01) out[yy * w + xx] = ArtRenderer.blendPx(out[yy * w + xx], rgb, cov * alpha)
        }
    }

    private fun dot2d(out: IntArray, cx: Double, cy: Double, r: Double, rgb: Int, alpha: Double) {
        val xa = max(0, floor(cx - r - 1).toInt()); val xb = min(w - 1, ceil(cx + r + 1).toInt())
        val ya = max(0, floor(cy - r - 1).toInt()); val yb = min(h - 1, ceil(cy + r + 1).toInt())
        for (yy in ya..yb) for (xx in xa..xb) {
            val d = sqrt((xx + 0.5 - cx) * (xx + 0.5 - cx) + (yy + 0.5 - cy) * (yy + 0.5 - cy))
            val cov = (r + 0.5 - d).coerceIn(0.0, 1.0)
            if (cov > 0.01) out[yy * w + xx] = ArtRenderer.blendPx(out[yy * w + xx], rgb, cov * alpha)
        }
    }

    /** 3D 점 → 화면(ArtRenderer와 같은 카메라 계산) */
    class Projector(cam: ArtRenderer.Cam, private val w: Int, private val h: Int) {
        private val e = cam.eye
        private val z: DoubleArray; private val x: DoubleArray; private val y: DoubleArray
        private val S: Double
        init {
            val zx = e[0] - cam.target[0]; val zy = e[1] - cam.target[1]; val zz = e[2] - cam.target[2]
            val zl = sqrt(zx * zx + zy * zy + zz * zz).coerceAtLeast(1e-9)
            z = doubleArrayOf(zx / zl, zy / zl, zz / zl)
            var xx = doubleArrayOf(z[2], 0.0, -z[0]); val xl = sqrt(xx[0] * xx[0] + xx[2] * xx[2])
            xx = if (xl < 1e-9) doubleArrayOf(1.0, 0.0, 0.0) else doubleArrayOf(xx[0] / xl, 0.0, xx[2] / xl)
            x = xx
            y = doubleArrayOf(z[1] * x[2] - z[2] * x[1], z[2] * x[0] - z[0] * x[2], z[0] * x[1] - z[1] * x[0])
            S = 1 / tan(Math.toRadians(cam.fovDeg) / 2) * h / 2.0
        }
        fun project(p: DoubleArray, o: DoubleArray): Boolean {
            val rx = p[0] - e[0]; val ry = p[1] - e[1]; val rz = p[2] - e[2]
            val dep = -(rx * z[0] + ry * z[1] + rz * z[2])
            if (dep <= 0.5) return false
            o[0] = (rx * x[0] + ry * x[1] + rz * x[2]) * S / dep + w / 2.0
            o[1] = h / 2.0 - (rx * y[0] + ry * y[1] + rz * y[2]) * S / dep
            o[2] = dep
            return abs(o[0]) < 1e6 && abs(o[1]) < 1e6
        }
    }
}
