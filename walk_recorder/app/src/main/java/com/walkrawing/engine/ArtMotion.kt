package com.walkrawing.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 카메라 둘레 구조물의 움직임(2026-11-25 사용자 지시: "움직이는 게 카메라뿐 → 둘레의 원·구조체도 움직이게, 다 움직이면 오래 걸리니 카메라 둘레만,
 * 그날의 움직임 템포에 따라 색을 바꾸고 음악에 맞게, 인포그래픽 느낌을 추상미술과 결합". 참고 영상: OCN 아이덴트(반복 형태의 물결), seven 아이덴트(굴러가는 공·미끄러지는 고리·그림자)).
 *
 *  - 가까움: 흰 공(숨긴 현재 위치)에서 14 안쪽은 다 움직이고 40 바깥은 멈춘다(사이는 부드럽게). 먼 구조물은 계산도 하지 않는다.
 *  - 박자: 곡 소리에서 뽑은 타격(hit)·음량(level) + BPM으로 센 박(beatPos). 곡이 없으면(보관함 3D 보기) 걸음 템포를 박으로 쓴다.
 *  - 색: 가까이 온 중성색 구조물은 그 순간의 걸음 템포 색(느림 파랑 → 보통 노랑 → 빠름 빨강)으로 물든다. 템포 막대는 자기 템포 색, 지금 막대는 빨강.
 *  - 장르마다 움직임 성격(Style): 앰비언트 = 숨 쉬듯 느리게, DnB = 짧고 딱딱 끊어, 보사노바 = 흔들흔들 …
 *  - 위치 알림: 흰 공 바로 아래 좌대에 박마다 퍼지는 물결(템포 색) + 가는 핀 선. 공은 그리지 않는다.
 * 계산은 장면 순서대로(update를 프레임마다 한 번) 한다. 결과(Frame)는 ArtRenderer·ArtInfo가 쓴다.
 */
class ArtMotion(private val sc: ArtScene.Scene, val style: Style, private val audio: Audio? = null, private val bpm: Double = 0.0,
                private val allNear: Boolean = false) {
    /** amp = 움직임 크기, decay = 박 뒤 사그라드는 빠르기(클수록 짧고 딱딱), sway = 좌우 흔들림, snap = 각도를 끊어 움직임, wave = 물결 촘촘함 */
    class Style(val name: String, val amp: Double, val decay: Double, val sway: Double, val snap: Boolean, val wave: Double)

    /** 프레임마다 곡의 음량(0~1)과 타격(0~1) */
    class Audio(val level: FloatArray, val hit: FloatArray)

    /** 묶음 하나의 자세: p' = pivot + M·(p - pivot) + t, 색 = 원래 색과 tint를 tintAmt만큼 섞음 */
    class Pose {
        val pivot = DoubleArray(3); val m = DoubleArray(9); val t = DoubleArray(3)
        var tint = 0; var tintAmt = 0.0
        fun identity() { for (k in 0 until 9) m[k] = if (k % 4 == 0) 1.0 else 0.0; t.fill(0.0); tintAmt = 0.0 }
        fun apply(x: Double, y: Double, z: Double, o: DoubleArray, off: Int = 0) {
            val dx = x - pivot[0]; val dy = y - pivot[1]; val dz = z - pivot[2]
            o[off] = pivot[0] + m[0] * dx + m[1] * dy + m[2] * dz + t[0]
            o[off + 1] = pivot[1] + m[3] * dx + m[4] * dy + m[5] * dz + t[1]
            o[off + 2] = pivot[2] + m[6] * dx + m[7] * dy + m[8] * dz + t[2]
        }
        /** 방향(법선) 돌리기(길이 1로) */
        fun dir(x: Double, y: Double, z: Double, o: DoubleArray, off: Int = 0) {
            val a = m[0] * x + m[1] * y + m[2] * z; val b = m[3] * x + m[4] * y + m[5] * z; val c = m[6] * x + m[7] * y + m[8] * z
            val l = max(sqrt(a * a + b * b + c * c), 1e-12)
            o[off] = a / l; o[off + 1] = b / l; o[off + 2] = c / l
        }
    }

    /**
     * 한 프레임의 결과. poses[g] = null이면 그 묶음은 쉬는 자세(움직임 없음).
     * extra* = 이번 프레임에만 있는 선(물결·핀), near[g] = 묶음의 가까움(0~1, 붙임표가 쓴다)
     */
    class Frame(n: Int) {
        val poses = arrayOfNulls<Pose>(n)
        val near = DoubleArray(n)
        var extraN = 0
        val extraPos = DoubleArray(EXTRA_MAX * 6); val extraRgb = IntArray(EXTRA_MAX); val extraW = FloatArray(EXTRA_MAX); val extraA = FloatArray(EXTRA_MAX)
        var tempo = 0.0; var tempoNorm = 0.0; var tempoColor = 0; var pulse = 0.0; var level = 0.0; var beatPos = 0.0
        fun addLine(a: DoubleArray, b: DoubleArray, rgb: Int, w: Double, alpha: Double) {
            if (extraN >= EXTRA_MAX) return
            val o = extraN * 6
            for (k in 0..2) { extraPos[o + k] = a[k]; extraPos[o + 3 + k] = b[k] }
            extraRgb[extraN] = rgb; extraW[extraN] = w.toFloat(); extraA[extraN] = alpha.toFloat(); extraN++
        }
    }

    private val frame = Frame(sc.groups.size)
    private val pool = Array(sc.groups.size) { Pose() }
    private val spinAngle = DoubleArray(sc.groups.size)
    private var beatPos = 0.0
    private var lastBeat = -1
    private var env = 0.0
    private var lastHitT = -10.0
    private val ripples = ArrayList<DoubleArray>()          // [생긴 시각, x, z, 최대 반지름, 색]
    private val nBars = sc.groups.count { it.kind == "bar" }
    private val meanTempo = sc.tempo?.filter { it > 1 }?.average()?.takeIf { !it.isNaN() } ?: 105.0

    /** i = 프레임 번호(곡 분석 값), t = 초, dt = 프레임 간격, u = 흰 공 진행도, focus = 따라가기 비중(1 - 전체 모습 비중) */
    fun update(i: Int, t: Double, dt: Double, u: Double, focus: Double): Frame {
        val f = frame
        val pal = sc.palette
        val spm = sc.tempo?.let { ArtScene.sample(it, u) } ?: meanTempo
        f.tempo = spm; f.tempoNorm = ArtScene.tempoNorm(spm); f.tempoColor = ArtScene.tempoColor(pal, f.tempoNorm)
        // 박: 곡 BPM(없으면 걸음 템포, 멈춰 있으면 느리게)
        val bpmNow = if (bpm > 0) bpm else max(56.0, if (sc.tempo != null) spm else meanTempo)
        beatPos += dt * bpmNow / 60
        val beatNo = floor(beatPos).toInt()
        var hit = 0.0
        val a = audio
        if (a != null && i in a.hit.indices) {
            hit = a.hit[i].toDouble(); f.level = a.level[i].toDouble()
        } else {
            if (beatNo != lastBeat) hit = if (beatNo % 4 == 0) 1.0 else 0.6
            f.level = 0.6
        }
        lastBeat = beatNo
        env = max(hit, env * exp(-style.decay * dt))
        f.pulse = env; f.beatPos = beatPos
        val ball = sc.curve.getPoint(u.coerceIn(0.0, 1.0))
        val jCur = if (nBars > 0) min(nBars - 1, (u * nBars).toInt()) else -1

        // 묶음마다
        for ((g, gr) in sc.groups.withIndex()) {
            val d = sqrt((gr.cx - ball[0]) * (gr.cx - ball[0]) + (gr.cy - ball[1]) * (gr.cy - ball[1]) + (gr.cz - ball[2]) * (gr.cz - ball[2]))
            val w = (if (allNear) 0.75 else ArtRenderer.smooth(40.0, 14.0, d)) * focus
            f.near[g] = w
            val spinning = gr.kind == "knot" || gr.kind == "strings"
            if (spinning) {
                // 매듭·실 조각: 늘 돈다. 가까우면 템포가 빠를수록 더 빨리
                spinAngle[g] += dt * (gr.spin + (if (gr.spin >= 0) 1 else -1) * w * style.amp * (0.4 + 2.2 * f.tempoNorm))
            }
            if (w < 0.01 && !spinning) { f.poses[g] = null; continue }
            val p = pool[g]; p.identity()
            p.pivot[0] = gr.pivotX; p.pivot[1] = gr.pivotY; p.pivot[2] = gr.pivotZ
            val A = style.amp * w
            val tintAmt = if (gr.tint) w else 0.0
            p.tint = f.tempoColor
            when (gr.kind) {
                "stop" -> {
                    // 고리: 기울며 돌고 박에 맞춰 커졌다 작아짐(칸딘스키의 원이 숨 쉼)
                    val tilt = 0.45 * A * sin(2 * PI * beatPos / 8 + gr.index)
                    val yaw = 0.5 * A * sin(2 * PI * beatPos / 16 + gr.index * 2.0)
                    rot(p.m, yaw, tilt, 1 + 0.18 * A * env)
                    p.tintAmt = 0.8 * tintAmt
                }
                "disc" -> {
                    val s = 1 + 0.25 * A * env
                    p.m[0] = s; p.m[8] = s
                    p.tintAmt = 0.85 * tintAmt
                }
                "slab" -> {
                    // 떠 있는 판: 위아래로 떠오르고 살짝 돈다. snap이면 15°씩 끊어서
                    p.t[1] = 1.3 * A * sin(2 * PI * beatPos / 4 + gr.index * 1.3) + 0.4 * A * env
                    var yaw = 0.35 * A * sin(2 * PI * beatPos / 8 + gr.index) + style.sway * 0.2 * A * sin(2 * PI * beatPos / 2)
                    if (style.snap) yaw = Math.rint(yaw / (PI / 12)) * (PI / 12)
                    rot(p.m, yaw, 0.0, 1.0)
                    p.tintAmt = 0.85 * tintAmt
                }
                "knot", "strings" -> {
                    rot(p.m, spinAngle[g], 0.0, 1 + 0.12 * A * env)
                    p.tintAmt = 0.7 * tintAmt
                }
                "slice" -> {
                    // 쌓은 기둥: 층마다 박을 따라 올라가는 물결(OCN 아이덴트의 반복 형태처럼)
                    val ph = 2 * PI * beatPos / 4 - gr.index * 0.45 * style.wave
                    var yaw = 0.7 * A * sin(ph)
                    if (style.snap) yaw = Math.rint(yaw / (PI / 12)) * (PI / 12)
                    rot(p.m, yaw, 0.0, 1 + 0.08 * A * env * (0.5 + 0.5 * cos(ph)))
                    p.tintAmt = tintAmt * 0.85 * (0.5 + 0.5 * sin(ph))
                }
                "cube" -> {
                    // 열린 정육면체: 마디(4박)마다 딸깍 반대쪽으로 45° 돈다
                    val bar = floor(beatPos / 4).toInt(); val fr = beatPos / 4 - bar
                    val e = easeOutBack(min(1.0, fr * 3))
                    val from = if (bar % 2 == 0) -1.0 else 1.0
                    rot(p.m, w * (PI / 4) * (from + (-from - from) * e), 0.0, 1.0)
                    p.tintAmt = 0.8 * tintAmt
                }
                "bar" -> {
                    // 템포 막대: 지금 막대에서 퍼지는 물결로 박에 맞춰 솟는다. 자기 템포 색으로 물들고 지금 막대는 빨강
                    val dj = abs(gr.index - jCur).toDouble()
                    val wave = 0.5 + 0.5 * cos(2 * PI * beatPos / 2 - dj * 0.8 * style.wave)
                    val sy = 1 + A * (0.5 * env * exp(-dj * 0.35) + 0.22 * wave)
                    p.m[4] = sy
                    val cur = gr.index == jCur
                    p.tint = if (cur) pal.accents[0] else ArtScene.tempoColor(pal, ArtScene.tempoNorm(gr.value))
                    p.tintAmt = if (cur) w else 0.9 * w
                }
                "sphere" -> {
                    // 공: 박마다 통통 튄다(seven 아이덴트의 공)
                    p.t[1] = 1.6 * A * abs(sin(PI * beatPos / 2 + gr.index))
                    val s = 1 + 0.1 * A * env
                    p.m[0] = s; p.m[4] = s; p.m[8] = s
                    p.tintAmt = 0.8 * tintAmt
                }
                "block" -> {
                    p.t[1] = 0.8 * A * sin(2 * PI * beatPos / 4 + gr.index * 1.7)
                    var yaw = 0.4 * A * sin(2 * PI * beatPos / 8 + gr.index)
                    if (style.snap) yaw = Math.rint(yaw / (PI / 12)) * (PI / 12)
                    rot(p.m, yaw, 0.0, 1.0)
                    p.tintAmt = 0.85 * tintAmt
                }
                "column" -> {
                    p.m[4] = 1 + A * (0.25 * env + 0.12 * sin(2 * PI * beatPos / 2 + gr.index))
                    p.tintAmt = 0.85 * tintAmt
                }
                "frame" -> {
                    var yaw = 0.9 * A * sin(2 * PI * beatPos / 8 + gr.index)
                    if (style.snap) yaw = Math.rint(yaw / (PI / 8)) * (PI / 8)
                    rot(p.m, yaw, 0.0, 1.0)
                    p.tintAmt = 0.8 * tintAmt
                }
                "pin" -> {
                    val ph = 2 * PI * beatPos / 2 - gr.index * 0.6 * style.wave
                    p.m[4] = 1 + A * 0.8 * (0.5 + 0.5 * sin(ph))
                    p.tintAmt = tintAmt * (0.5 + 0.5 * sin(ph))
                }
                else -> { f.poses[g] = null; continue }
            }
            f.poses[g] = p
        }

        // 위치 알림: 흰 공 아래 좌대에 퍼지는 물결 + 가는 핀 선(보관함 3D 보기는 흰 공이 없으므로 없음)
        f.extraN = 0
        if (allNear) return f
        if (hit > 0.45 && t - lastHitT > 0.28 && focus > 0.5) {
            lastHitT = t
            ripples += doubleArrayOf(t, ball[0], ball[2], 2.5 + 5.0 * f.tempoNorm + 2.0 * hit, f.tempoColor.toDouble())
        }
        val life = 1.6
        ripples.removeAll { t - it[0] > life }
        for (r in ripples) {
            val age = (t - r[0]) / life
            val rad = r[3] * (1 - (1 - age) * (1 - age))
            val al = 0.85 * (1 - age) * (1 - age) * focus
            ring(f, r[1], 0.32, r[2], max(0.2, rad), r[4].toInt(), 0.16, al)
        }
        if (focus > 0.02) {
            f.addLine(doubleArrayOf(ball[0], ball[1] - 1.0, ball[2]), doubleArrayOf(ball[0], 0.32, ball[2]), pal.line, 0.05, 0.35 * focus)
            ring(f, ball[0], 0.32, ball[2], 0.9, f.tempoColor, 0.14, 0.8 * focus, 24)
        }
        return f
    }

    private fun ring(f: Frame, cx: Double, y: Double, cz: Double, r: Double, rgb: Int, w: Double, alpha: Double, n: Int = 48) {
        if (alpha < 0.01) return
        var px = cx + r; var pz = cz
        for (k in 1..n) {
            val a = 2 * PI * k / n
            val nx = cx + cos(a) * r; val nz = cz + sin(a) * r
            f.addLine(doubleArrayOf(px, y, pz), doubleArrayOf(nx, y, nz), rgb, w, alpha)
            px = nx; pz = nz
        }
    }

    companion object {
        const val EXTRA_MAX = 600

        /** 장르 → 움직임 성격 */
        fun style(genre: String?): Style = when (genre) {
            "ambient" -> Style("숨 쉬듯", 0.55, 2.5, 0.0, false, 0.6)
            "lofi" -> Style("느긋하게", 0.7, 4.0, 0.2, false, 0.8)
            "jazz" -> Style("엇박으로", 0.8, 5.0, 0.4, false, 1.0)
            "bossa" -> Style("흔들흔들", 0.75, 4.0, 0.8, false, 0.9)
            "citypop" -> Style("통통 튀게", 0.95, 6.0, 0.3, false, 1.0)
            "dnb" -> Style("딱딱 끊어", 1.15, 12.0, 0.0, true, 1.4)
            "pungak" -> Style("장단 따라", 1.0, 5.5, 0.5, true, 1.1)
            else -> Style("통통 튀게", 1.0, 7.0, 0.2, false, 1.0)
        }

        /** y축으로 yaw, x축으로 tilt 돌리고 s배 */
        fun rot(m: DoubleArray, yaw: Double, tilt: Double, s: Double) {
            val cy = cos(yaw); val sy = sin(yaw); val ct = cos(tilt); val st = sin(tilt)
            // Ry * Rx
            m[0] = cy * s; m[1] = sy * st * s; m[2] = sy * ct * s
            m[3] = 0.0; m[4] = ct * s; m[5] = -st * s
            m[6] = -sy * s; m[7] = cy * st * s; m[8] = cy * ct * s
        }

        private fun easeOutBack(x: Double): Double { val c1 = 1.70158; val c3 = c1 + 1; return 1 + c3 * (x - 1) * (x - 1) * (x - 1) + c1 * (x - 1) * (x - 1) }

        /**
         * 곡 소리(스테레오 16비트) → 프레임마다 음량·타격. 타격 = 저음(약 150Hz 아래) 세기가 갑자기 커지는 정도 + 전체 음량 상승(절반 비중).
         * 둘 다 곡 안의 95% 값으로 나눠 0~1로 맞춘다.
         */
        fun analyzeAudio(pcm: ShortArray, rate: Int, fps: Int, frames: Int): Audio {
            val total = pcm.size / 2
            val spf = rate.toDouble() / fps
            val lvl = DoubleArray(frames); val bass = DoubleArray(frames)
            var lp = 0.0; val k = 1 - exp(-2 * PI * 150 / rate)
            for (fi in 0 until frames) {
                val s0 = min(total, (fi * spf).toInt()); val s1 = min(total, ((fi + 1) * spf).toInt())
                var a2 = 0.0; var b2 = 0.0
                for (s in s0 until s1) {
                    val m = (pcm[2 * s] + pcm[2 * s + 1]) / 65536.0
                    lp += k * (m - lp)
                    a2 += m * m; b2 += lp * lp
                }
                val c = max(1, s1 - s0)
                lvl[fi] = sqrt(a2 / c); bass[fi] = sqrt(b2 / c)
            }
            val flux = DoubleArray(frames) { fi ->
                var pb = 0.0; var pl = 0.0; var c = 0
                for (q in max(0, fi - 4) until fi) { pb += bass[q]; pl += lvl[q]; c++ }
                if (c == 0) 0.0 else max(0.0, bass[fi] - pb / c) + 0.5 * max(0.0, lvl[fi] - pl / c)
            }
            fun p95(a: DoubleArray) = a.sorted().let { s -> if (s.isEmpty()) 1.0 else max(1e-6, s[(s.size * 0.95).toInt().coerceAtMost(s.size - 1)]) }
            val fl = p95(flux); val lv = p95(lvl)
            val hit = FloatArray(frames) { fi -> val h = (flux[fi] / fl).coerceIn(0.0, 1.0); (if (h < 0.3) 0.0 else h).toFloat() }
            // 음량은 빨리 오르고 천천히 내리게
            val level = FloatArray(frames)
            var e = 0.0
            for (fi in 0 until frames) { val x = (lvl[fi] / lv).coerceIn(0.0, 1.0); e = if (x > e) e + (x - e) * 0.5 else e + (x - e) * 0.08; level[fi] = e.toFloat() }
            return Audio(level, hit)
        }
    }
}
