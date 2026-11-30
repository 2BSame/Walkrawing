package com.walkrawing.engine

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 걸음 3D 작품(2026-11-25 사용자 지시): 걸음 튜브(Walk3D) 둘레에 기하학·추상미술의 문법으로 구조물을 더한 장면.
 * 영상(VideoMaker)과 보관함의 3D 작품 보기(Sculpture3DActivity)가 같은 장면을 쓴다.
 *
 * 참고한 작품과 옮겨 온 생각(무엇을 어디에 썼는지):
 *  - 말레비치(절대주의): 흰 바탕 = 끝없는 공간, 무게 없이 떠 있는 납작한 색면, 대각선 배치 → 팔레트 '흰 벽', 방향을 튼 곳의 떠 있는 판(기울임)
 *  - 리시츠키(프라운): 축측도로 그린 떠 있는 입체, 회화와 건축 사이 → 처음·끝 전체 장면을 망원(좁은 화각)으로 축측도처럼, 바닥 평면도
 *  - 솔 르윗(열린 정육면체·불완전한 열린 정육면체): 모서리 12개의 뼈대, 몇 개를 뺀 변주 → 출발점 옆 열린 정육면체
 *  - 프레드 샌드백: 실 몇 가닥으로 공간에 평면의 윤곽을 '제도' → 뒤쪽의 실선 평면(세 변만)
 *  - 나움 가보(공간 속 선 구성): 실을 걸어 만든 면, 빈 곳이 덩어리처럼 읽힘 → 가속도 궤적에 현을 건 '실 조각'
 *  - 게고(종이 없는 드로잉): 선만으로 공간에 그린 그림 → 모든 보조 구조를 면이 아닌 선으로
 *  - 칸딘스키(점·선·면, 원): 점과 원 → 멈춘 곳의 원(공중의 고리 + 바닥의 원판), 1분마다 바닥의 점, 시작·끝 점
 *  - 이우환(점으로부터·선으로부터): 붓에 한 번 묻혀 그은 획이 점점 옅어지는 반복 → 시간 기둥선이 다섯 개씩 옅어짐
 *  - 케네스 마틴(우연과 질서): 격자 교점을 우연으로 골라 차례로 잇기 → 바닥의 우연 드로잉(걸음 시드로 고름)
 *  - 모호이너지(빛-공간 변조기): 움직이는 구조 → 걸음 조각이 천천히 돈다
 *  - 브랑쿠시(끝없는 기둥) 계열의 쌓은 기둥 → 가속도를 층마다 판으로 쌓은 '걸음 기둥'
 *
 * 좌표는 Walk3D와 같다: X = 동, Y = 시간(높이 0~60), Z = -북, 바닥 = Y 0, 가로 크기 약 100.
 */
object ArtScene {
    /** 걸음 튜브 반지름. 원래 뷰어(1.2)보다 가늘게: 덩어리보다 '그은 선'으로 보이게 */
    const val TUBE_R = 0.9

    // ------------------------------------------------------------------ 팔레트
    /**
     * 색은 0xRRGGBB. bg → bg2 는 위 → 아래 벽 조명. dark = 어두운 바탕(글자를 밝게).
     * 2026-11-25 '전체를 봐도 작품처럼': 색의 위계를 둔다 — 구조물 대부분은 solid(석고·종이 같은 중성색), 강조색은 accents[0] 하나가 주인공,
     * accents[1]·[2]는 한두 군데만. plinth = 작품을 올린 좌대, shadow = 좌대 위 그림자 진하기.
     */
    class Palette(val id: String, val name: String, val bg: Int, val bg2: Int, val pathA: Int, val pathB: Int,
                  val line: Int, val accents: IntArray, val dark: Boolean, val text: Int, val muted: Int,
                  val solid: Int, val plinth: Int, val shadow: Double)

    val PALETTES = listOf(
        // 말레비치의 흰 바탕과 빨강·파랑·노랑·검정, 흰 석고 조각
        Palette("wall", "흰 벽", 0xEDE9E2, 0xDCD7CD, 0x1D1D1F, 0xC4362A, 0x1D1D1F,
            intArrayOf(0xC4362A, 0x1F3E8F, 0xE0AE1A, 0x1D1D1F), false, 0x1D1D1F, 0x6B665E, 0xF6F3EE, 0xF8F6F2, 0.2),
        // 바우하우스·칸딘스키의 크림 종이
        Palette("paper", "종이", 0xE6DCC6, 0xD3C6A9, 0x22418F, 0xD5482E, 0x2A2522,
            intArrayOf(0xD5482E, 0x22418F, 0xEFB22F, 0x2A2522), false, 0x2A2522, 0x6E6455, 0xF2EBDC, 0xF3ECDE, 0.19),
        // 구성주의의 밤(어두운 방, 밝은 조각에 조명)
        Palette("night", "밤", 0x12151C, 0x08090D, 0x9CC3E6, 0xE25B45, 0xE8E3D7,
            intArrayOf(0xE25B45, 0x5E92D6, 0xE6B640, 0xE8E3D7), true, 0xE8E3D7, 0x9A978F, 0xD8D3C6, 0x232833, 0.5),
        // 이우환·알베르스 쪽의 낮은 채도(돌·흙)
        Palette("stone", "돌", 0xD9D5CC, 0xC5C0B4, 0x34332F, 0x9E4B2E, 0x34332F,
            intArrayOf(0x9E4B2E, 0x56697A, 0xC6A465, 0x34332F), false, 0x2C2B28, 0x6C6A63, 0xECE8E0, 0xE8E4DC, 0.2),
    )

    /** 좌대 위 그림자를 만드는 빛(위쪽으로 향하는 단위 벡터). 높이의 약 0.4배만큼 옆으로 그림자가 진다 */
    val SHADOW_L = doubleArrayOf(0.32, 1.0, 0.22).let { v -> val n = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]); doubleArrayOf(v[0] / n, v[1] / n, v[2] / n) }

    /** 점 p가 좌대 윗면(y = 0)에 드리우는 그림자 자리 */
    fun floorShadow(x: Double, y: Double, z: Double, out: DoubleArray, o: Int) {
        val k = max(0.0, y) / SHADOW_L[1]
        out[o] = x - SHADOW_L[0] * k; out[o + 1] = z - SHADOW_L[2] * k
    }

    fun palette(id: String) = PALETTES.firstOrNull { it.id == id } ?: PALETTES[0]

    // ------------------------------------------------------------------ 입력(보관함에 저장하는 값)
    /**
     * 걸음 1~2초(한두 걸음)의 가속도 궤적. u = 걸음 경로의 진행도(0~1), pts = 중심 0·가장 먼 점 1로 맞춘 3D 점들(주축이 위),
     * energy = 가속도 크기 RMS(m/s²), seconds = 구간 길이
     */
    class Clip(val u: Double, val seconds: Double, val energy: Double, val pts: Array<DoubleArray>)

    /**
     * vecs = Walk3D.pathTo3D의 3D 점(300개). 이 값만 있으면 같은 장면이 다시 만들어진다(compose는 순수 함수).
     * tempo·clock(2026-11-25 인포그래픽): vecs와 같은 진행도 점마다 걸음 템포(분당 걸음, 멈춤 = 0)와 하루 중 시각(초). 없으면 null(예전 작품)
     */
    class Input(val vecs: Array<DoubleArray>, val clips: List<Clip>, val seed: Long, val palette: String, val shape: String,
                val durationSec: Double, val distanceM: Double, val tempo: DoubleArray? = null, val clock: DoubleArray? = null)

    fun toJson(i: Input): JSONObject = JSONObject()
        .put("v", 2).put("seed", i.seed).put("palette", i.palette).put("shape", i.shape)
        .put("duration_sec", i.durationSec).put("distance_m", i.distanceM)
        .put("vecs", JSONArray().apply { i.vecs.forEach { p -> p.forEach { put(r4(it)) } } })
        .put("clips", JSONArray().apply {
            i.clips.forEach { c ->
                put(JSONObject().put("u", r4(c.u)).put("seconds", r4(c.seconds)).put("energy", r4(c.energy))
                    .put("pts", JSONArray().apply { c.pts.forEach { p -> p.forEach { put(r4(it)) } } }))
            }
        })
        .apply { i.tempo?.let { t -> put("tempo", JSONArray().apply { t.forEach { put(Math.rint(it * 10) / 10) } }) } }
        .apply { i.clock?.let { t -> put("clock", JSONArray().apply { t.forEach { put(Math.rint(it)) } }) } }

    fun fromJson(o: JSONObject): Input {
        fun pts(a: JSONArray) = Array(a.length() / 3) { k -> DoubleArray(3) { a.getDouble(3 * k + it) } }
        fun arr(k: String) = o.optJSONArray(k)?.let { a -> DoubleArray(a.length()) { a.getDouble(it) } }
        val cl = o.optJSONArray("clips") ?: JSONArray()
        return Input(pts(o.getJSONArray("vecs")),
            List(cl.length()) { k -> cl.getJSONObject(k).let { c -> Clip(c.getDouble("u"), c.getDouble("seconds"), c.getDouble("energy"), pts(c.getJSONArray("pts"))) } },
            o.getLong("seed"), o.optString("palette", "wall"), o.optString("shape", "square"), o.optDouble("duration_sec", 0.0), o.optDouble("distance_m", 0.0),
            arr("tempo"), arr("clock"))
    }

    /** 진행도 u(0~1)에서 점 300개짜리 배열 값(선형 보간) */
    fun sample(a: DoubleArray, u: Double): Double {
        val q = u.coerceIn(0.0, 1.0) * (a.size - 1)
        val i = q.toInt().coerceIn(0, a.size - 2)
        return a[i] + (a[i + 1] - a[i]) * (q - i)
    }

    /** 템포(분당 걸음) → 0~1(느림·멈춤 0, 보통 걸음 0.5 근처, 빠른 걸음 1) */
    fun tempoNorm(spm: Double) = ((spm - 80) / 50).coerceIn(0.0, 1.0)

    /** 템포 색: 느림 = 보조색(파랑 쪽) → 보통 = 셋째 색(노랑 쪽) → 빠름 = 주인공 색(빨강) */
    fun tempoColor(p: Palette, norm: Double): Int {
        val n = norm.coerceIn(0.0, 1.0)
        return if (n < 0.5) mixOk(p.accents[1], p.accents[2], n * 2) else mixOk(p.accents[2], p.accents[0], (n - 0.5) * 2)
    }

    /** 하루 중 시각(초) → "10:14" */
    fun hhmm(sec: Double): String { val s = ((sec % 86400) + 86400) % 86400; return "%d:%02d".format((s / 3600).toInt(), ((s % 3600) / 60).toInt()) }

    /** 글자 붙임표(지시선 + 작은 글자): 구조물 옆에서 무엇을 나타내는지 알려 준다. 카메라가 가까이 올 때만 보인다 */
    class Label(val anchor: DoubleArray, val group: Int, val title: String, val value: String)

    private fun r4(x: Double) = Math.rint(x * 1e4) / 1e4

    // ------------------------------------------------------------------ 장면(그리기용)
    /**
     * 구조물 하나(묶음). 가림 처리에 쓴다:
     *  occluder = 카메라와 흰 공(숨긴 위치) 사이를 막을 수 있는 덩어리(판·원판·조각). 얇은 선(바닥 그림·큰 고리)은 아님.
     *  box가 있으면 상자(OBB)로, 없으면 구(cx, cy, cz, r)로 잰다. weight = 막았을 때 얼마나 나쁜지.
     *  spin = 세로축(pivotX, pivotZ) 둘레로 도는 빠르기(rad/s, 선·점만 돈다)
     *  움직임(ArtMotion, 2026-11-25): pivotY = 키우고 줄이는 기준 높이, index·value = 묶음마다의 순번·값(기둥의 층 번호, 막대의 템포 등),
     *  tint = 카메라가 가까이 올 때 템포 색으로 물들어도 되는 중성색 구조물인가
     */
    class Group(val kind: String, val cx: Double, val cy: Double, val cz: Double, val r: Double,
                val occluder: Boolean, val weight: Double, val box: Obb? = null,
                val spin: Double = 0.0, val pivotX: Double = cx, val pivotZ: Double = cz,
                val pivotY: Double = cy, val index: Int = 0, val value: Double = 0.0, val tint: Boolean = false)

    /** 돌린 상자: 중심 c, 단위 축 3개(ax[0..2]), 반 길이 half */
    class Obb(val c: DoubleArray, val ax: Array<DoubleArray>, val half: DoubleArray) {
        /** 점이 margin만큼 넓힌 상자 안에 있나 */
        fun contains(p: DoubleArray, margin: Double): Boolean {
            for (k in 0..2) {
                val d = (p[0] - c[0]) * ax[k][0] + (p[1] - c[1]) * ax[k][1] + (p[2] - c[2]) * ax[k][2]
                if (abs(d) > half[k] + margin) return false
            }
            return true
        }

        /** 선분 a→b 가 margin만큼 넓힌 상자를 지나나(슬랩 방법). t 범위 [t0, t1] 안에서만 */
        fun hits(a: DoubleArray, b: DoubleArray, margin: Double, t0: Double = 0.0, t1: Double = 1.0): Boolean {
            var lo = t0; var hi = t1
            for (k in 0..2) {
                val o = (a[0] - c[0]) * ax[k][0] + (a[1] - c[1]) * ax[k][1] + (a[2] - c[2]) * ax[k][2]
                val d = (b[0] - a[0]) * ax[k][0] + (b[1] - a[1]) * ax[k][1] + (b[2] - a[2]) * ax[k][2]
                val e = half[k] + margin
                if (abs(d) < 1e-12) { if (abs(o) > e) return false; continue }
                var ta = (-e - o) / d; var tb = (e - o) / d
                if (ta > tb) { val s = ta; ta = tb; tb = s }
                lo = max(lo, ta); hi = min(hi, tb)
                if (lo > hi) return false
            }
            return true
        }
    }

    /**
     * 그리기용 장면. 삼각형·선·점을 평평한 배열로 둔다(한 장마다 다시 만들지 않게).
     *  삼각형: pos 9개, nrm 3개(빛), cul 3개(바깥 법선, 뒷면 버리기), lin 3개(선형 RGB 색), mat(0 = 걸음 튜브, 1 = 색면, 2 = 좌대),
     *          prog(튜브 진행도, 아니면 -1), grp, floor = 좌대 윗면에 드리우는 그림자 (x, z) 3개(그림자를 안 만들면 NaN)
     *  선: pos 6개, rgb, w(세계 단위 굵기), a(불투명도), grp, cast(그림자를 만드나: 바닥에 붙은 선은 아님)
     *  점(구): pos 3개, r, rgb, grp
     *  cloud = 전체가 화면에 들어오게 맞출 때 쓰는 점들(축약, 좌대 모서리 포함)
     */
    class Scene(
        val palette: Palette, val curve: Walk3D.Curve, val vecs: Array<DoubleArray>, val groups: List<Group>,
        val triPos: DoubleArray, val triNrm: DoubleArray, val triCul: DoubleArray, val triLin: FloatArray, val triMat: ByteArray,
        val triProg: FloatArray, val triGrp: IntArray, val triFloor: DoubleArray,
        val segPos: DoubleArray, val segRgb: IntArray, val segW: FloatArray, val segA: FloatArray, val segGrp: IntArray, val segCast: BooleanArray,
        val dotPos: DoubleArray, val dotR: FloatArray, val dotRgb: IntArray, val dotGrp: IntArray,
        val cloud: Array<DoubleArray>, val center: DoubleArray, val mainAxis: Double,
        val tempo: DoubleArray? = null, val clock: DoubleArray? = null, val labels: List<Label> = emptyList(),
        val durationSec: Double = 0.0, val distanceM: Double = 0.0,
        /** 바닥 캔버스 그림: 삼각형마다 (x, z) 3개 + 색(그리는 순서 = 겹치는 순서) */
        val decal: DoubleArray = DoubleArray(0), val decalRgb: IntArray = IntArray(0),
    ) {
        val nDecal get() = decalRgb.size
        val nTri get() = triGrp.size
        val nSeg get() = segGrp.size
        val nDot get() = dotGrp.size
    }

    // ------------------------------------------------------------------ 만들기
    private class DBuf(cap: Int = 1024) {
        var a = DoubleArray(cap); var n = 0
        fun add(v: Double) { if (n == a.size) a = a.copyOf(a.size * 2); a[n++] = v }
        fun add3(x: Double, y: Double, z: Double) { add(x); add(y); add(z) }
        fun done() = a.copyOf(n)
    }

    private class IBuf(cap: Int = 256) {
        var a = IntArray(cap); var n = 0
        fun add(v: Int) { if (n == a.size) a = a.copyOf(a.size * 2); a[n++] = v }
        fun done() = a.copyOf(n)
    }

    private class FBuf(cap: Int = 256) {
        var a = FloatArray(cap); var n = 0
        fun add(v: Float) { if (n == a.size) a = a.copyOf(a.size * 2); a[n++] = v }
        fun done() = a.copyOf(n)
    }

    private class Builder(val pal: Palette) {
        val groups = ArrayList<Group>()
        val tp = DBuf(1 shl 16); val tn = DBuf(1 shl 14); val tc = DBuf(1 shl 14); val tl = FBuf(1 shl 14)
        val tm = IBuf(1 shl 12); val tpr = FBuf(1 shl 12); val tg = IBuf(1 shl 12)
        val sp = DBuf(1 shl 12); val sr = IBuf(); val sw = FBuf(); val sa = FBuf(); val sg = IBuf()
        val dp = DBuf(); val dr = FBuf(); val dc = IBuf(); val dg = IBuf()
        var g = -1

        fun group(gr: Group): Int { groups += gr; g = groups.size - 1; return g }

        fun tri(a: DoubleArray, b: DoubleArray, c: DoubleArray, n: DoubleArray, cul: DoubleArray, rgb: Int, mat: Int, prog: Double = -1.0) {
            for (p in arrayOf(a, b, c)) tp.add3(p[0], p[1], p[2])
            tn.add3(n[0], n[1], n[2]); tc.add3(cul[0], cul[1], cul[2])
            tl.add(lin(rgb shr 16)); tl.add(lin(rgb shr 8)); tl.add(lin(rgb))
            tm.add(mat); tpr.add(prog.toFloat()); tg.add(g)
        }

        fun seg(a: DoubleArray, b: DoubleArray, rgb: Int, w: Double, alpha: Double) {
            sp.add3(a[0], a[1], a[2]); sp.add3(b[0], b[1], b[2]); sr.add(rgb); sw.add(w.toFloat()); sa.add(alpha.toFloat()); sg.add(g)
        }

        fun polyline(p: List<DoubleArray>, rgb: Int, w: Double, alpha: Double, closed: Boolean = false) {
            for (i in 0 until p.size - 1) seg(p[i], p[i + 1], rgb, w, alpha)
            if (closed && p.size > 2) seg(p.last(), p[0], rgb, w, alpha)
        }

        fun dot(p: DoubleArray, r: Double, rgb: Int) { dp.add3(p[0], p[1], p[2]); dr.add(r.toFloat()); dc.add(rgb); dg.add(g) }

        /** 상자(중심, 축 3개, 반 길이). edges면 모서리 선도 */
        fun box(o: Obb, rgb: Int, edges: Int? = null, edgeW: Double = 0.12, mat: Int = 1, edgeA: Double = 0.9) {
            val c = o.c; val (ax, ay, az) = o.ax; val h = o.half
            fun corner(sx: Int, sy: Int, sz: Int) = DoubleArray(3) { c[it] + ax[it] * h[0] * sx + ay[it] * h[1] * sy + az[it] * h[2] * sz }
            val faces = listOf(
                Triple(ax, 1, intArrayOf(0)), Triple(ax, -1, intArrayOf(0)), Triple(ay, 1, intArrayOf(1)),
                Triple(ay, -1, intArrayOf(1)), Triple(az, 1, intArrayOf(2)), Triple(az, -1, intArrayOf(2)))
            for ((nrm, s, k) in faces) {
                val n = DoubleArray(3) { nrm[it] * s }
                // 면의 네 모서리: 축 k는 s로 고정, 나머지 두 축을 돈다
                val q = when (k[0]) {
                    0 -> listOf(corner(s, -1, -1), corner(s, 1, -1), corner(s, 1, 1), corner(s, -1, 1))
                    1 -> listOf(corner(-1, s, -1), corner(1, s, -1), corner(1, s, 1), corner(-1, s, 1))
                    else -> listOf(corner(-1, -1, s), corner(1, -1, s), corner(1, 1, s), corner(-1, 1, s))
                }
                tri(q[0], q[1], q[2], n, n, rgb, mat); tri(q[0], q[2], q[3], n, n, rgb, mat)
            }
            if (edges != null) for (e in CUBE_EDGES) {
                val a = corner(e[0], e[1], e[2]); val b = corner(e[3], e[4], e[5])
                seg(a, b, edges, edgeW, edgeA)
            }
        }

        /** 바닥에 놓인 얇은 원판(위면 + 옆면) */
        fun disc(cx: Double, cz: Double, r: Double, thick: Double, rgb: Int) {
            val n = 48
            val up = doubleArrayOf(0.0, 1.0, 0.0)
            val top = doubleArrayOf(cx, thick, cz)
            for (i in 0 until n) {
                val a0 = 2 * PI * i / n; val a1 = 2 * PI * (i + 1) / n
                val p0 = doubleArrayOf(cx + cos(a0) * r, thick, cz + sin(a0) * r)
                val p1 = doubleArrayOf(cx + cos(a1) * r, thick, cz + sin(a1) * r)
                tri(top, p1, p0, up, up, rgb, 1)
                val am = (a0 + a1) / 2
                val sn = doubleArrayOf(cos(am), 0.0, sin(am))
                val b0 = doubleArrayOf(p0[0], 0.0, p0[2]); val b1 = doubleArrayOf(p1[0], 0.0, p1[2])
                tri(b0, p0, p1, sn, sn, rgb, 1); tri(b0, p1, b1, sn, sn, rgb, 1)
            }
        }

        /** 세운 기둥(n각 기둥): 옆면 + 윗면. 밑면은 좌대에 닿아 안 보이므로 없음 */
        fun prism(cx: Double, cz: Double, r: Double, y0: Double, y1: Double, n: Int, rgb: Int) {
            val up = doubleArrayOf(0.0, 1.0, 0.0)
            val topC = doubleArrayOf(cx, y1, cz)
            for (i in 0 until n) {
                val a0 = 2 * PI * i / n; val a1 = 2 * PI * (i + 1) / n
                val p0 = doubleArrayOf(cx + cos(a0) * r, y0, cz + sin(a0) * r); val p1 = doubleArrayOf(cx + cos(a1) * r, y0, cz + sin(a1) * r)
                val q0 = doubleArrayOf(p0[0], y1, p0[2]); val q1 = doubleArrayOf(p1[0], y1, p1[2])
                val am = (a0 + a1) / 2; val sn = doubleArrayOf(cos(am), 0.0, sin(am))
                tri(p0, q0, q1, sn, sn, rgb, 1); tri(p0, q1, p1, sn, sn, rgb, 1)
                tri(topC, q1, q0, up, up, rgb, 1)
            }
        }

        /** 정사각 밑면 피라미드(옆면 넷) */
        fun pyramid(cx: Double, cz: Double, half: Double, h: Double, yaw: Double, rgb: Int) {
            val apex = doubleArrayOf(cx, h, cz)
            val cs = List(4) { k -> val a = yaw + PI / 4 + k * PI / 2; doubleArrayOf(cx + cos(a) * half * 1.4142, 0.0, cz + sin(a) * half * 1.4142) }
            for (k in 0 until 4) {
                val a = cs[k]; val b = cs[(k + 1) % 4]
                val e1 = DoubleArray(3) { b[it] - a[it] }; val e2 = DoubleArray(3) { apex[it] - a[it] }
                var nn = doubleArrayOf(e1[1] * e2[2] - e1[2] * e2[1], e1[2] * e2[0] - e1[0] * e2[2], e1[0] * e2[1] - e1[1] * e2[0])
                val mid = doubleArrayOf((a[0] + b[0]) / 2 - cx, 0.0, (a[2] + b[2]) / 2 - cz)
                if (nn[0] * mid[0] + nn[2] * mid[2] < 0) nn = doubleArrayOf(-nn[0], -nn[1], -nn[2])
                val l = sqrt(nn[0] * nn[0] + nn[1] * nn[1] + nn[2] * nn[2]); nn = doubleArrayOf(nn[0] / l, nn[1] / l, nn[2] / l)
                tri(a, b, apex, nn, nn, rgb, 1)
            }
        }

        // 바닥 캔버스 그림(좌대 윗면에 칠하는 납작한 색면). 위치는 (x, z) 3개씩. 카메라 앞에서 잘려도 구멍이 작게 잘게 나눈다
        val dcp = DBuf(1 shl 12); val dcc = IBuf(1 shl 10)
        fun decalTri(a: DoubleArray, b: DoubleArray, c: DoubleArray, rgb: Int, depth: Int = 0) {
            val ab = hypot(a[0] - b[0], a[1] - b[1]); val bc = hypot(b[0] - c[0], b[1] - c[1]); val ca = hypot(c[0] - a[0], c[1] - a[1])
            val m = max(ab, max(bc, ca))
            if (m > 6.0 && depth < 8) {
                when (m) {
                    ab -> { val mm = doubleArrayOf((a[0] + b[0]) / 2, (a[1] + b[1]) / 2); decalTri(a, mm, c, rgb, depth + 1); decalTri(mm, b, c, rgb, depth + 1) }
                    bc -> { val mm = doubleArrayOf((b[0] + c[0]) / 2, (b[1] + c[1]) / 2); decalTri(a, b, mm, rgb, depth + 1); decalTri(a, mm, c, rgb, depth + 1) }
                    else -> { val mm = doubleArrayOf((c[0] + a[0]) / 2, (c[1] + a[1]) / 2); decalTri(a, b, mm, rgb, depth + 1); decalTri(mm, b, c, rgb, depth + 1) }
                }
                return
            }
            for (p in arrayOf(a, b, c)) { dcp.add(p[0]); dcp.add(p[1]) }
            dcc.add(rgb)
        }
        /** 볼록 다각형(꼭짓점 (x, z)) */
        fun decalPoly(pts: List<DoubleArray>, rgb: Int) { for (i in 1 until pts.size - 1) decalTri(pts[0], pts[i], pts[i + 1], rgb) }

        fun ring(c: DoubleArray, u: DoubleArray, v: DoubleArray, r: Double, rgb: Int, w: Double, alpha: Double, n: Int = 96) {
            val p = List(n) { i -> val a = 2 * PI * i / n; DoubleArray(3) { c[it] + (u[it] * cos(a) + v[it] * sin(a)) * r } }
            polyline(p, rgb, w, alpha, closed = true)
        }
    }

    /** 정육면체 모서리 12개(양 끝 꼭짓점의 부호) */
    private val CUBE_EDGES = arrayOf(
        intArrayOf(-1, -1, -1, 1, -1, -1), intArrayOf(-1, 1, -1, 1, 1, -1), intArrayOf(-1, -1, 1, 1, -1, 1), intArrayOf(-1, 1, 1, 1, 1, 1),
        intArrayOf(-1, -1, -1, -1, 1, -1), intArrayOf(1, -1, -1, 1, 1, -1), intArrayOf(-1, -1, 1, -1, 1, 1), intArrayOf(1, -1, 1, 1, 1, 1),
        intArrayOf(-1, -1, -1, -1, -1, 1), intArrayOf(1, -1, -1, 1, -1, 1), intArrayOf(-1, 1, -1, -1, 1, 1), intArrayOf(1, 1, -1, 1, 1, 1))

    private fun lin(c8: Int): Float = SRGB_TO_LIN[c8 and 0xFF]
    internal val SRGB_TO_LIN = FloatArray(256) { val c = it / 255.0; (if (c <= 0.04045) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)).toFloat() }

    fun mix(a: Int, b: Int, t: Double): Int {
        fun ch(s: Int) = (((a shr s) and 0xFF) * (1 - t) + ((b shr s) and 0xFF) * t).roundToInt().coerceIn(0, 255)
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** 걸음 튜브 색: 진행도 0 → pathA, 1 → pathB. OKLab에서 섞어 가운데가 탁해지지 않게 */
    fun pathColor(p: Palette, t: Double): Int = mixOk(p.pathA, p.pathB, t)

    /** 두 색을 OKLab에서 섞기 */
    fun mixOk(c0: Int, c1: Int, t: Double): Int {
        val a = oklab(c0); val b = oklab(c1); val k = t.coerceIn(0.0, 1.0)
        return fromOklab(DoubleArray(3) { a[it] + (b[it] - a[it]) * k })
    }

    private fun oklab(c: Int): DoubleArray {
        val r = SRGB_TO_LIN[(c shr 16) and 255].toDouble(); val g = SRGB_TO_LIN[(c shr 8) and 255].toDouble(); val b = SRGB_TO_LIN[c and 255].toDouble()
        val l = Math.cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        val m = Math.cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val s = Math.cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        return doubleArrayOf(0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s, 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
            0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s)
    }

    private fun fromOklab(o: DoubleArray): Int {
        val l = (o[0] + 0.3963377774 * o[1] + 0.2158037573 * o[2]).let { it * it * it }
        val m = (o[0] - 0.1055613458 * o[1] - 0.0638541728 * o[2]).let { it * it * it }
        val s = (o[0] - 0.0894841775 * o[1] - 1.2914855480 * o[2]).let { it * it * it }
        val lin = doubleArrayOf(4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s, -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
            -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s)
        fun ch(v: Double): Int { val c = v.coerceIn(0.0, 1.0); return Math.rint(255 * (if (c <= 0.0031308) c * 12.92 else 1.055 * Math.pow(c, 1 / 2.4) - 0.055)).toInt().coerceIn(0, 255) }
        return (ch(lin[0]) shl 16) or (ch(lin[1]) shl 8) or ch(lin[2])
    }

    private fun hyp(a: DoubleArray, b: DoubleArray) = sqrt((a[0] - b[0]) * (a[0] - b[0]) + (a[1] - b[1]) * (a[1] - b[1]) + (a[2] - b[2]) * (a[2] - b[2]))
    private fun v3(x: Double, y: Double, z: Double) = doubleArrayOf(x, y, z)

    /** 걸음 경로에서 멈춘 곳(수평으로 거의 안 움직인 구간) [i0, i1] */
    fun stops(v: Array<DoubleArray>): List<IntArray> {
        val n = v.size
        val hs = DoubleArray(n - 1) { hypot(v[it + 1][0] - v[it][0], v[it + 1][2] - v[it][2]) }
        val moving = hs.filter { it > 1e-9 }.sorted()
        if (moving.isEmpty()) return emptyList()
        val thr = moving[moving.size / 2] * 0.15
        val out = ArrayList<IntArray>()
        var i = 0
        while (i < hs.size) {
            if (hs[i] < thr) {
                var j = i
                while (j + 1 < hs.size && (hs[j + 1] < thr || (j + 2 < hs.size && hs[j + 2] < thr))) j++
                if (j - i + 1 >= 5) out += intArrayOf(i, j + 1)
                i = j + 1
            } else i++
        }
        return out
    }

    /** 크게 방향을 튼 곳: (번호, 튼 각도 rad) */
    fun turns(v: Array<DoubleArray>, stops: List<IntArray>): List<Pair<Int, Double>> {
        val n = v.size; val k = 6
        fun dir(a: Int, b: Int): DoubleArray? {
            val dx = v[b][0] - v[a][0]; val dz = v[b][2] - v[a][2]; val l = hypot(dx, dz)
            return if (l < 1.5) null else doubleArrayOf(dx / l, dz / l)
        }
        val ang = DoubleArray(n)
        for (i in k until n - k) {
            if (stops.any { i in it[0] - 2..it[1] + 2 }) continue
            val a = dir(i - k, i) ?: continue; val b = dir(i, i + k) ?: continue
            ang[i] = Math.acos((a[0] * b[0] + a[1] * b[1]).coerceIn(-1.0, 1.0))
        }
        val cand = (k until n - k).filter { ang[it] > 0.8 && ang[it] >= ang[it - 1] && ang[it] >= ang[it + 1] }.sortedByDescending { ang[it] }
        val pick = ArrayList<Int>()
        for (c in cand) if (pick.none { abs(it - c) < 14 }) pick += c
        return pick.map { it to ang[it] }
    }

    /**
     * 입력 → 장면. 같은 입력이면 늘 같은 장면(seed로만 고른다).
     * 구조물은 걸음 튜브와 겹치지 않게 밀어내고, 서로도 겹치지 않게 놓는다.
     */
    fun compose(inp: Input): Scene {
        val pal = palette(inp.palette)
        val rng = java.util.Random(inp.seed xor 0x5DEECE66DL)
        val b = Builder(pal)
        val v = inp.vecs
        val n = v.size
        val curve = Walk3D.Curve(v)
        val acc = pal.accents
        fun accent(i: Int) = acc[((i % acc.size) + acc.size) % acc.size]

        // 1) 걸음 튜브(주인공)
        b.group(Group("path", 0.0, 30.0, 0.0, 80.0, occluder = false, weight = 0.0))
        val m = Walk3D.TUBE_SAMPLES
        val tube = Walk3D.buildTube(curve, inp.shape, TUBE_R, m)
        val rs = tube.pos.size / 3 / (m + 1)
        for (t in 0 until tube.idx.size / 3) {
            val ia = tube.idx[3 * t]; val ib = tube.idx[3 * t + 1]; val ic = tube.idx[3 * t + 2]
            fun p(i: Int) = doubleArrayOf(tube.pos[i * 3], tube.pos[i * 3 + 1], tube.pos[i * 3 + 2])
            val nrm = DoubleArray(3) { (tube.nrm[ia * 3 + it] + tube.nrm[ib * 3 + it] + tube.nrm[ic * 3 + it]) / 3 }
            val nl = max(sqrt(nrm[0] * nrm[0] + nrm[1] * nrm[1] + nrm[2] * nrm[2]), 1e-12)
            for (d in 0..2) nrm[d] /= nl
            val cul = doubleArrayOf(tube.fn[t * 3], tube.fn[t * 3 + 1], tube.fn[t * 3 + 2])
            val prog = (ia / rs).toDouble() / m
            b.tri(p(ia), p(ib), p(ic), nrm, cul, pathColor(pal, prog), 0, prog)
        }

        // 장면 크기
        var minX = 1e9; var maxX = -1e9; var minZ = 1e9; var maxZ = -1e9; var maxY = 0.0
        for (p in v) { minX = min(minX, p[0]); maxX = max(maxX, p[0]); minZ = min(minZ, p[2]); maxZ = max(maxZ, p[2]); maxY = max(maxY, p[1]) }
        val cx = (minX + maxX) / 2; val cz = (minZ + maxZ) / 2
        val ext = max(maxX - minX, maxZ - minZ).coerceAtLeast(20.0)
        // 걸은 길의 주축(PCA, 수평)
        var sxx = 0.0; var szz = 0.0; var sxz = 0.0
        for (p in v) { val dx = p[0] - cx; val dz = p[2] - cz; sxx += dx * dx; szz += dz * dz; sxz += dx * dz }
        val mainAxis = 0.5 * atan2(2 * sxz, sxx - szz)

        // 놓은 덩어리(겹치지 않게)
        val placed = ArrayList<DoubleArray>()          // [x, y, z, r]
        fun pathClear(p: DoubleArray, r: Double): Double {
            var best = 1e9
            for (q in v) best = min(best, hyp(p, q))
            return best - r - TUBE_R
        }
        fun free(p: DoubleArray, r: Double) = pathClear(p, r) > 2.5 && placed.all { hyp(p, it) > r + it[3] + 1.5 }
        /** 바닥부터 top까지 선 기둥(반지름 r)이 걸음 튜브·다른 덩어리와 안 겹치나 */
        fun columnFree(p: DoubleArray, r: Double, top: Double): Boolean =
            v.none { q -> q[1] < top + 2 && hypot(q[0] - p[0], q[2] - p[2]) < r + 3.0 } &&
                placed.all { hypot(p[0] - it[0], p[2] - it[2]) > r + it[3] + 1.5 || it[1] - it[3] > top + 1.5 }
        /** 걸음 경로 점 base에서 수평 방향 dir로 dist만큼 떨어진 곳 중 비어 있는 곳(못 찾으면 null) */
        fun findSpot(base: DoubleArray, dirAng: Double, dist: Double, y: Double, r: Double, ok: ((DoubleArray) -> Boolean)? = null): DoubleArray? {
            for (k in 0 until 14) {
                val turn = (if (k % 2 == 0) 1 else -1) * (k + 1) / 2 * 0.45
                val dd = dist + (k / 4) * 3.0
                val p = v3(base[0] + cos(dirAng + turn) * dd, y, base[2] + sin(dirAng + turn) * dd)
                if (if (ok != null) ok(p) else free(p, r)) return p
            }
            return null
        }

        // 색의 위계(2026-11-25 '전체를 봐도 작품처럼'): 주인공 강조색 하나(빨강), 보조색은 한두 군데, 나머지는 중성색(석고)과 선 색
        val hero = accent(0); val second = accent(1); val third = accent(2)
        val startCol = if (pal.dark) third else pal.line

        // 2) 바닥 평면도(리시츠키·지도): 좌대 위에 가는 선으로. 시작점(점)·끝점(빨간 점 + 끝에서 내려오는 실 한 가닥)
        b.group(Group("plan", cx, 0.0, cz, ext, occluder = false, weight = 0.0))
        for (i in 0 until n - 1) b.seg(v3(v[i][0], 0.25, v[i][2]), v3(v[i + 1][0], 0.25, v[i + 1][2]), pal.line, 0.16, 0.32)
        b.dot(v3(v[0][0], 0.8, v[0][2]), 1.2, startCol)
        b.dot(v3(v[n - 1][0], 1.0, v[n - 1][2]), 1.6, hero)
        b.seg(v3(v[n - 1][0], v[n - 1][1] - 1.2, v[n - 1][2]), v3(v[n - 1][0], 1.0, v[n - 1][2]), pal.line, 0.08, 0.55)
        val stopList = stops(v)

        // 글자 붙임표(인포그래픽): 시각이 있으면 "10:14"를 붙인다
        val labels = ArrayList<Label>()
        fun at(u: Double): String = inp.clock?.let { " · " + hhmm(sample(it, u)) } ?: ""
        fun secs(sec: Double): String = if (sec >= 60) "${(sec / 60).toInt()}분 ${(sec % 60).toInt()}초" else "${sec.toInt()}초"
        val perSample = if (n > 1) inp.durationSec / (n - 1) else 0.0
        labels += Label(v3(v[0][0], 0.8, v[0][2]), b.g, "출발", (inp.clock?.let { hhmm(it[0]) } ?: "") )
        labels += Label(v3(v[n - 1][0], v[n - 1][1], v[n - 1][2]), b.g, "도착",
            (inp.clock?.let { hhmm(it[it.size - 1]) + " · " } ?: "") + "%.2f km".format(inp.distanceM / 1000))

        // 3) 멈춘 곳 → 칸딘스키의 원: 기둥을 두른 고리(선) + 좌대 위 원판(첫 원판만 보조색, 나머지는 중성색)
        val bigStops = stopList.sortedByDescending { it[1] - it[0] }.take(3)
        bigStops.forEachIndexed { k, s ->
            var sx = 0.0; var sz = 0.0
            for (i in s[0]..s[1]) { sx += v[i][0]; sz += v[i][2] }
            val cnt = s[1] - s[0] + 1; sx /= cnt; sz /= cnt
            val y0 = v[s[0]][1]; val y1 = v[s[1]][1]
            val r = min(13.0, 3.0 + 1.1 * sqrt(cnt.toDouble()))
            b.group(Group("stop", sx, (y0 + y1) / 2, sz, r, occluder = false, weight = 0.0, index = k, tint = true))
            b.ring(v3(sx, (y0 + y1) / 2, sz), v3(1.0, 0.0, 0.0), v3(0.0, 0.0, 1.0), r, pal.line, 0.22, 0.9)
            // 원은 둘: 기둥 꼭대기 쪽에 작은 고리 하나 더(조금 기울여)
            b.ring(v3(sx, y1 + 2.5, sz), v3(1.0, 0.0, 0.0), v3(0.0, sin(0.35), cos(0.35)), r * 0.55, if (k == 0) hero else pal.line, 0.16, 0.85)
            labels += Label(v3(sx + r, (y0 + y1) / 2, sz), b.g, "멈춤", secs((s[1] - s[0]) * perSample) + at(s[0].toDouble() / (n - 1)))
            b.group(Group("disc", sx, 0.15, sz, r * 0.8, occluder = true, weight = 0.6,
                box = Obb(v3(sx, 0.15, sz), arrayOf(v3(1.0, 0.0, 0.0), v3(0.0, 1.0, 0.0), v3(0.0, 0.0, 1.0)), v3(r * 0.8, 0.15, r * 0.8)),
                pivotY = 0.0, index = k, tint = k != 0))
            b.disc(sx, sz, r * 0.8, 0.3, if (k == 0) third else pal.solid)
            placed += doubleArrayOf(sx, 0.2, sz, r * 0.8)
        }

        // 4) 방향을 튼 곳 → 말레비치의 떠 있는 판(대각선으로 기울임). 가장 크게 튼 곳 = 빨강(주인공), 둘째 = 선 색(검은 판), 나머지 = 석고(모서리 선)
        val turnList = turns(v, stopList).take(2 + rng.nextInt(4))
        var slabNo = 0
        turnList.forEach { (i, ang) ->
            val a = v[max(0, i - 6)]; val c = v[min(n - 1, i + 6)]; val p = v[i]
            val inX = (p[0] - a[0]) + (p[0] - c[0]); val inZ = (p[2] - a[2]) + (p[2] - c[2])   // 바깥쪽
            val outAng = if (hypot(inX, inZ) < 1e-6) rng.nextDouble() * 2 * PI else atan2(inZ, inX)
            val big = slabNo == 0
            val wHalf = (if (big) 7.0 else 3.5 + 3.5 * rng.nextDouble()) * (0.8 + 0.4 * ang / PI)
            val dHalf = if (big) 3.2 else 1.4 + 2.0 * rng.nextDouble()
            val hHalf = 0.3 + 0.2 * rng.nextDouble()
            val r = sqrt(wHalf * wHalf + dHalf * dHalf + hHalf * hHalf)
            val y = (p[1] + (rng.nextDouble() - 0.4) * 10).coerceAtLeast(r * 0.6 + 2)
            val spot = findSpot(p, outAng, 6.0 + r, y, r) ?: return@forEach
            val yaw = outAng + PI / 2 + (rng.nextDouble() - 0.5) * 0.9
            val roll = (rng.nextDouble() - 0.5) * 1.1
            val ax = v3(cos(yaw), 0.0, sin(yaw))
            val up0 = v3(0.0, 1.0, 0.0)
            val az0 = v3(-sin(yaw), 0.0, cos(yaw))
            // ax 둘레로 roll 만큼 기울이기
            val ay = DoubleArray(3) { up0[it] * cos(roll) + az0[it] * sin(roll) }
            val az = DoubleArray(3) { az0[it] * cos(roll) - up0[it] * sin(roll) }
            val o = Obb(spot, arrayOf(ax, ay, az), v3(wHalf, hHalf, dHalf))
            b.group(Group("slab", spot[0], spot[1], spot[2], r, occluder = true, weight = 2.0, box = o, index = slabNo, tint = slabNo >= 2))
            labels += Label(spot.copyOf(), b.g, "방향 전환", "${Math.round(Math.toDegrees(ang))}°" + at(i.toDouble() / (n - 1)))
            when (slabNo) {
                0 -> b.box(o, hero)
                1 -> b.box(o, pal.line)
                else -> b.box(o, pal.solid, pal.line, 0.07, edgeA = 0.55)
            }
            slabNo++
            placed += doubleArrayOf(spot[0], spot[1], spot[2], r)
        }

        // 5) 걸음 1~2초의 가속도 궤적 → 걸음 조각(매듭·실 조각·쌓은 기둥). 가장 세게 흔들린 순간의 조각만 보조색, 나머지는 선 색·석고
        val types = listOf("knot", "strings", "totem").shuffled(rng).let { it + it + it }
        val clips = inp.clips.take(5)
        val energies = clips.map { it.energy }.sorted()
        val loudest = clips.maxByOrNull { it.energy }
        clips.forEachIndexed { k, clip ->
            val rank = if (energies.size > 1) energies.indexOf(clip.energy).toDouble() / (energies.size - 1) else 0.5
            val s = 6.0 + 4.0 * rank                                   // 조각 크기(반지름)
            val p = curve.getPoint(clip.u.coerceIn(0.0, 1.0))
            val a = curve.getPoint(min(1.0, clip.u + 0.01)); val c = curve.getPoint(max(0.0, clip.u - 0.01))
            val head = if (hypot(a[0] - c[0], a[2] - c[2]) < 1e-6) rng.nextDouble() * 2 * PI else atan2(a[2] - c[2], a[0] - c[0])
            val side = if (rng.nextBoolean()) 1 else -1
            val y = max(p[1] + s * 0.15, s * 1.1 + 2.0)
            var type = types[k % types.size]
            var spot: DoubleArray? = null
            if (type == "totem") {
                val cw = s * 0.8
                spot = findSpot(p, head + side * PI / 2, s + 7.0, y, s) { q -> columnFree(q, cw, q[1] + s) }
                if (spot == null) type = "knot"                         // 기둥이 설 자리가 없으면 매듭으로
            }
            if (spot == null) spot = findSpot(p, head + side * PI / 2, s + 7.0, y, s)
            if (spot == null) return@forEachIndexed
            val lineCol = if (clip === loudest) second else pal.line
            val spin = if (type == "totem") 0.0 else (if (rng.nextBoolean()) 1 else -1) * (0.12 + 0.1 * rng.nextDouble())
            if (type == "totem") {
                val top = spot[1] + s
                // 가림 재기용 묶음(그림은 없음). 층은 아래에서 층마다 따로 묶는다(층마다 물결처럼 움직이게)
                b.group(Group(type, spot[0], top / 2, spot[2], max(s, top / 2), occluder = true, weight = 1.6,
                    box = Obb(v3(spot[0], top / 2, spot[2]), arrayOf(v3(1.0, 0.0, 0.0), v3(0.0, 1.0, 0.0), v3(0.0, 0.0, 1.0)), v3(s * 0.8, top / 2, s * 0.8))))
            } else b.group(Group(type, spot[0], spot[1], spot[2], s * 1.05, occluder = true, weight = 0.8,
                spin = spin, pivotX = spot[0], pivotZ = spot[2], index = k, value = clip.energy, tint = clip !== loudest))
            labels += Label(v3(spot[0], spot[1] + s * 0.6, spot[2]), b.g, "걸음 한 보폭",
                "%.2f초 · %.1f m/s²".format(clip.seconds, clip.energy) + at(clip.u))
            val q = clip.pts.map { pt -> v3(spot[0] + pt[0] * s, spot[1] + pt[1] * s, spot[2] + pt[2] * s) }
            when (type) {
                "knot" -> b.polyline(q, lineCol, 0.32, 1.0, closed = true)
                "strings" -> {
                    b.polyline(q, lineCol, 0.22, 1.0, closed = true)
                    val h = q.size / 2; val off = 1 + rng.nextInt(max(1, q.size / 8))
                    for (i in q.indices step 2) b.seg(q[i], q[(i + h + off) % q.size], pal.line, 0.05, 0.5)
                }
                else -> {
                    // 쌓은 기둥: 층마다 그 순간 가속도의 수평 크기·방향으로 판을 돌려 쌓는다. 좌대에서 선다.
                    // 석고 기둥에 가장 세게 흔들린 층 하나만 빨강
                    val layers = 18
                    val top = spot[1] + s
                    val step = top / layers
                    val pick = List(layers) { j -> clip.pts[(j * (clip.pts.size - 1)) / (layers - 1)] }
                    val mags = DoubleArray(layers) { j -> hypot(pick[j][0], pick[j][2]) }
                    val peak = mags.indices.maxByOrNull { mags[it] } ?: 0
                    // 방향은 이어 붙여(감기) 부드럽게, 너비도 살짝 다듬어 천천히 비틀린 기둥으로
                    val yawRaw = DoubleArray(layers) { j -> atan2(pick[j][2], pick[j][0]) }
                    for (j in 1 until layers) { while (yawRaw[j] - yawRaw[j - 1] > PI) yawRaw[j] -= 2 * PI; while (yawRaw[j] - yawRaw[j - 1] < -PI) yawRaw[j] += 2 * PI }
                    fun avg(a: DoubleArray, j: Int, r: Int): Double { var sum = 0.0; var c = 0; for (q in max(0, j - r)..min(layers - 1, j + r)) { sum += a[q]; c++ }; return sum / c }
                    for (j in 0 until layers) {
                        val mag = avg(mags, j, 1).coerceIn(0.0, 1.0)
                        val wh = s * (0.3 + 0.5 * mag); val dh = wh * 0.34
                        val yaw = avg(yawRaw, j, 2)
                        val ly = step * (j + 0.5)
                        b.group(Group("slice", spot[0], ly, spot[2], wh, occluder = false, weight = 0.0,
                            pivotX = spot[0], pivotZ = spot[2], pivotY = ly, index = j, value = mag, tint = j != peak))
                        val o = Obb(v3(spot[0], ly, spot[2]), arrayOf(v3(cos(yaw), 0.0, sin(yaw)), v3(0.0, 1.0, 0.0), v3(-sin(yaw), 0.0, cos(yaw))),
                            v3(wh, step * 0.36, dh))
                        if (j == peak) b.box(o, hero) else b.box(o, pal.solid, pal.line, 0.05, edgeA = 0.35)
                    }
                }
            }
            placed += if (type == "totem") doubleArrayOf(spot[0], (spot[1] + s) / 2, spot[2], max(s, (spot[1] + s) / 2)) else doubleArrayOf(spot[0], spot[1], spot[2], s)
        }

        // 6) 솔 르윗의 불완전한 열린 정육면체: 출발점 바깥쪽, 좌대 위에(작품마다 있거나 없거나)
        if (rng.nextDouble() < 0.65) run {
            val half = 3.5 + 2.0 * rng.nextDouble()
            val out = atan2(v[0][2] - cz, v[0][0] - cx)
            val spot = findSpot(v[0], out, half * 1.8 + 5, half, half * 1.75) ?: return@run
            val yaw = rng.nextDouble() * PI / 2
            val o = Obb(spot, arrayOf(v3(cos(yaw), 0.0, sin(yaw)), v3(0.0, 1.0, 0.0), v3(-sin(yaw), 0.0, cos(yaw))), v3(half, half, half))
            b.group(Group("cube", spot[0], spot[1], spot[2], half * 1.75, occluder = false, weight = 0.0, tint = true))
            // 모서리 12개 중 7~11개(세 방향이 다 남게)
            val keep = (0 until 12).shuffled(rng).take(7 + rng.nextInt(5)).toMutableSet()
            for (axis in 0..2) if ((axis * 4 until axis * 4 + 4).none { it in keep }) keep += axis * 4 + rng.nextInt(4)
            val (ax, ay, az) = o.ax
            fun corner(sx: Int, sy: Int, sz: Int) = DoubleArray(3) { spot[it] + ax[it] * half * sx + ay[it] * half * sy + az[it] * half * sz }
            // CUBE_EDGES 순서: 0~3 = x 방향, 4~7 = y 방향, 8~11 = z 방향
            for (e in keep) CUBE_EDGES[e].let { b.seg(corner(it[0], it[1], it[2]), corner(it[3], it[4], it[5]), pal.line, 0.3, 1.0) }
            placed += doubleArrayOf(spot[0], spot[1], spot[2], half * 1.75)
        }

        // 7) 원과 직선(2026-11-25 사용자 지시: "원은 하나보다 둘, 직선도 넣어 다채롭게, 너무 정석적이고 덜 채워져 있다")
        //  - 칸딘스키 '여러 개의 원'처럼 큰 고리 둘(가끔 셋): 크기·기울기·색이 다르게, 작은 고리는 가파르게 세우거나 한쪽으로 치우쳐
        //  - 직선 다발(케네스 마틴·리시츠키): 나란한 긴 선 3~7가닥 묶음 둘~셋이 공간을 비스듬히 가로지른다
        //  - 실 부채(가보): 높은 한 점에서 걸은 길로 내려오는 실 여러 가닥
        //  - 세운 막대(샌드백): 좌대에서 솟은 가는 세로선 몇 개
        //  - 리시츠키의 긴 축 / 샌드백의 실선 평면 중 하나
        // 가장 크게 두른 원은 둘(2026-11-25 사용자 지시): 크기·높이·기울기 방향·색이 서로 달라 겹쳐 보이게. 작은 원은 1~2개 더
        val nRings = 2 + rng.nextInt(3)
        val ta0 = rng.nextDouble() * 2 * PI
        for (k in 0 until nRings) {
            val big = k < 2
            val rad = when (k) {
                0 -> ext * (0.56 + 0.1 * rng.nextDouble())
                1 -> ext * (0.4 + 0.08 * rng.nextDouble())
                else -> ext * (0.14 + 0.16 * rng.nextDouble())
            }
            val tilt = when (k) { 0 -> 0.08 + 0.12 * rng.nextDouble(); 1 -> 0.22 + 0.18 * rng.nextDouble(); else -> 0.5 + 0.9 * rng.nextDouble() }
            val ta = when (k) { 0 -> ta0; 1 -> ta0 + PI / 2 + (rng.nextDouble() - 0.5) * 0.6; else -> rng.nextDouble() * 2 * PI }
            val off = if (big) (if (k == 1) ext * 0.06 else 0.0) else ext * (0.15 + 0.25 * rng.nextDouble())
            val oa = rng.nextDouble() * 2 * PI
            val cy0 = when (k) { 0 -> maxY * 0.58; 1 -> maxY * 0.3; else -> rad * sin(tilt) + 2 + rng.nextDouble() * maxY * 0.5 }
            val c = v3(cx + cos(oa) * off, cy0, cz + sin(oa) * off)
            val u = v3(cos(ta), 0.0, sin(ta))
            val w0 = v3(-sin(ta), 0.0, cos(ta))
            val w = v3(w0[0] * cos(tilt), sin(tilt), w0[2] * cos(tilt))
            b.group(Group("ring", c[0], c[1], c[2], rad, occluder = false, weight = 0.0, index = k))
            b.ring(c, u, w, rad, when (k) { 0 -> second; 1 -> hero; 2 -> third; else -> pal.line }, if (big) 0.26 else 0.22, 0.88, n = if (big) 180 else 120)
        }
        // 직선 다발
        val nBundles = 1 + rng.nextInt(4)
        for (k in 0 until nBundles) {
            val ang = mainAxis + (rng.nextDouble() - 0.5) * 2.2
            val L = ext * (0.55 + 0.45 * rng.nextDouble())
            val nL = 3 + rng.nextInt(5)
            val gap = 0.7 + 0.9 * rng.nextDouble()
            val h0 = 1.5 + rng.nextDouble() * maxY * 0.5; val h1 = 1.5 + rng.nextDouble() * maxY * 0.9
            val ox = cx + (rng.nextDouble() - 0.5) * ext * 0.5; val oz = cz + (rng.nextDouble() - 0.5) * ext * 0.5
            val dx = cos(ang); val dz = sin(ang); val px = -dz; val pz = dx
            b.group(Group("bundle", ox, (h0 + h1) / 2, oz, L / 2, occluder = false, weight = 0.0, index = k))
            val col = when (k) { 0 -> pal.line; 1 -> if (rng.nextBoolean()) hero else second; else -> third }
            for (j in 0 until nL) {
                val o = (j - (nL - 1) / 2.0) * gap
                b.seg(v3(ox - dx * L / 2 + px * o, h0, oz - dz * L / 2 + pz * o), v3(ox + dx * L / 2 + px * o, h1, oz + dz * L / 2 + pz * o),
                    col, if (j == 0) 0.2 else 0.11, if (j == 0) 0.95 else 0.75)
            }
        }
        // 실 부채: 걸은 길 바깥 높은 한 점 → 길 위 점들(작품마다 있거나 없거나)
        if (rng.nextDouble() < 0.7) run {
            val ang = rng.nextDouble() * 2 * PI
            val apex = v3(cx + cos(ang) * ext * 0.55, maxY * (0.75 + 0.35 * rng.nextDouble()), cz + sin(ang) * ext * 0.55)
            b.group(Group("fan", apex[0], apex[1] / 2, apex[2], ext * 0.6, occluder = false, weight = 0.0))
            val nF = 18 + rng.nextInt(12)
            val i0 = rng.nextInt(n / 3); val i1 = min(n - 1, i0 + n / 3 + rng.nextInt(n / 3))
            val col = if (rng.nextBoolean()) pal.line else second
            for (q in 0 until nF) {
                val i = i0 + (i1 - i0) * q / max(1, nF - 1)
                b.seg(apex, v[i], col, 0.05, 0.38)
            }
            b.dot(apex, 0.7, hero)
        }
        // 세운 막대
        repeat(2 + rng.nextInt(7)) { k ->
            val ang = rng.nextDouble() * 2 * PI; val rr = ext * (0.2 + 0.4 * rng.nextDouble())
            val p0 = v3(cx + cos(ang) * rr, 0.0, cz + sin(ang) * rr)
            val top = 6 + rng.nextDouble() * maxY * 0.9
            if (v.any { hypot(it[0] - p0[0], it[2] - p0[2]) < 2.2 && it[1] < top + 1 }) return@repeat
            b.group(Group("pole", p0[0], top / 2, p0[2], top / 2, occluder = false, weight = 0.0, index = k))
            b.seg(p0, v3(p0[0], top, p0[2]), if (k == 0) hero else pal.line, 0.16, 0.9)
            b.dot(v3(p0[0], top, p0[2]), 0.45, if (k == 0) hero else pal.line)
        }
        // 긴 축 또는 실선 평면
        val gestures = listOf("axes", "plane").shuffled(rng).take(if (rng.nextDouble() < 0.4) 2 else 1)
        for (gname in gestures) when (gname) {
            "axes" -> {
                b.group(Group("axes", cx, maxY / 2, cz, ext, occluder = false, weight = 0.0))
                val a0 = mainAxis + (rng.nextDouble() - 0.5) * 0.6
                val l = ext * 0.5
                b.seg(v3(cx - cos(a0) * l, 1.0, cz - sin(a0) * l), v3(cx + cos(a0) * l, maxY * 0.9, cz + sin(a0) * l), pal.line, 0.22, 0.9)
            }
            else -> {
                // 걸은 길 주축과 나란한, 장면 뒤쪽의 세로 평면 윤곽(세 변). 샌드백처럼 좌대에서 시작
                val back = mainAxis + PI / 2 * (if (rng.nextBoolean()) 1 else -1)
                val dist = ext * 0.42
                val px = cx + cos(back) * dist; val pz = cz + sin(back) * dist
                val hw = ext * 0.26; val hh = maxY * 0.7 + 6
                val ux = cos(mainAxis); val uz = sin(mainAxis)
                b.group(Group("plane", px, hh / 2, pz, hw + hh / 2, occluder = false, weight = 0.0))
                val p0 = v3(px - ux * hw, 0.0, pz - uz * hw); val p1 = v3(px - ux * hw, hh, pz - uz * hw)
                val p2 = v3(px + ux * hw, hh, pz + uz * hw); val p3 = v3(px + ux * hw, 0.0, pz + uz * hw)
                b.seg(p0, p1, third, 0.2, 0.95); b.seg(p1, p2, third, 0.2, 0.95); b.seg(p2, p3, third, 0.2, 0.95)
            }
        }

        // 7-2) 템포 막대(인포그래픽, 2026-11-25): 걸은 길 옆 좌대 위에 1분쯤마다 그때의 분당 걸음을 막대로 세운다(멈춤 = 낮은 판).
        //      OCN 아이덴트처럼 같은 모양이 줄지어 반복되고, 카메라가 가까이 오면 박자에 맞춰 물결치며 템포 색으로 물든다(ArtMotion).
        //      쉴 때의 색은 중성색에 템포 색을 조금만(35%) 섞어 데이터가 은은하게 읽히게
        inp.tempo?.let { tp ->
            val nb = (inp.durationSec / 60).roundToInt().coerceIn(12, 48)
            val sideB = if (rng.nextBoolean()) 1 else -1
            for (j in 0 until nb) {
                val u0 = j.toDouble() / nb; val u1 = (j + 1.0) / nb; val um = (u0 + u1) / 2
                var sum = 0.0; var cnt = 0
                for (k in (u0 * (n - 1)).toInt()..min(n - 1, (u1 * (n - 1)).toInt())) { sum += tp[k]; cnt++ }
                val cad = sum / max(1, cnt)
                val p = curve.getPoint(um)
                val a = curve.getPoint(min(1.0, um + 0.006)); val c = curve.getPoint(max(0.0, um - 0.006))
                val hl = hypot(a[0] - c[0], a[2] - c[2])
                val tx = if (hl > 1e-6) (a[0] - c[0]) / hl else 1.0; val tz = if (hl > 1e-6) (a[2] - c[2]) / hl else 0.0
                val bx = p[0] - tz * 3.4 * sideB; val bz = p[2] + tx * 3.4 * sideB
                val norm = tempoNorm(cad)
                val hgt = if (cad < 1) 0.35 else 0.9 + 8.5 * norm
                val half = 0.55
                b.group(Group("bar", bx, hgt / 2, bz, max(hgt / 2, half), occluder = false, weight = 0.0, pivotY = 0.0, index = j, value = cad, tint = true))
                b.box(Obb(v3(bx, hgt / 2, bz), arrayOf(v3(tx, 0.0, tz), v3(0.0, 1.0, 0.0), v3(-tz, 0.0, tx)), v3(half, hgt / 2, half)),
                    mixOk(pal.solid, tempoColor(pal, norm), 0.35))
                placed += doubleArrayOf(bx, hgt / 2, bz, max(1.0, hgt / 2))
            }
        }

        // 7-3) 캔버스를 채우는 조각들(2026-11-25 "조형물 수가 부족하고 너무 정석적, 덜 채워져 있다"):
        //  빈 곳을 고르게 채우되 서로 거리를 두고, 크기는 큰 것 몇·작은 것 여럿, 바닥에 놓인 것과 떠 있는 것을 섞는다.
        //  공(seven 아이덴트), 덩어리·계단 판(말레비치), 기둥(콜로네이드), 피라미드, 열린 사각 틀(샌드백·르윗), 아치(반원), 핀 숲(게고·OCN 배열)
        val axes0 = arrayOf(v3(1.0, 0.0, 0.0), v3(0.0, 1.0, 0.0), v3(0.0, 0.0, 1.0))
        fun tilted(c: DoubleArray, yaw: Double, roll: Double, half: DoubleArray): Obb {
            val ax = v3(cos(yaw), 0.0, sin(yaw)); val up0 = v3(0.0, 1.0, 0.0); val az0 = v3(-sin(yaw), 0.0, cos(yaw))
            val ay = DoubleArray(3) { up0[it] * cos(roll) + az0[it] * sin(roll) }
            val az = DoubleArray(3) { az0[it] * cos(roll) - up0[it] * sin(roll) }
            return Obb(c, arrayOf(ax, ay, az), half)
        }
        fun pickCol(): Int { val x = rng.nextDouble(); return when { x < 0.32 -> pal.solid; x < 0.5 -> pal.line; x < 0.62 -> hero; x < 0.81 -> second; else -> third } }
        // 2026-11-26 사용자 지시 "노래마다 조형물 배치·위치·모양을 다 랜덤하게": 작품마다 조각 수(12~33)·종류 비율·크기·떠 있는 비율을 새로 뽑는다
        val fillTarget = 12 + rng.nextInt(22)
        val typeNames = listOf("sphere", "block", "column", "pyramid", "frame", "arc", "plates", "pins")
        val typeW = DoubleArray(typeNames.size) { -ln(1 - rng.nextDouble() * 0.999) }.let { w -> val t = w.sum(); DoubleArray(w.size) { w[it] / t } }
        val sizeScale = 0.7 + 0.7 * rng.nextDouble()
        val floatP = 0.3 + 0.5 * rng.nextDouble()
        val span = ext * 0.62
        var made = 0; var tries = 0; var pinsMade = 0; var fi = 0
        while (made < fillTarget && tries++ < 600) {
            val px = cx + (rng.nextDouble() * 2 - 1) * span; val pz = cz + (rng.nextDouble() * 2 - 1) * span
            val sz = (1.4 + 4.6 * rng.nextDouble().let { it * it }) * sizeScale
            var tR = rng.nextDouble(); var ti = 0
            while (ti < typeW.size - 1 && tR > typeW[ti]) { tR -= typeW[ti]; ti++ }
            val type = typeNames[ti].let { if (it == "pins" && pinsMade >= 2) "sphere" else it }
            val floating = type in setOf("sphere", "block", "frame", "plates") && rng.nextDouble() < floatP
            val col = pickCol(); val neutral = col == pal.solid
            val lineCol = if (neutral) pal.line else col
            fi++
            when (type) {
                "sphere" -> {
                    val r = sz * 0.6
                    val y = if (floating) r + 3 + rng.nextDouble() * maxY * 0.8 else r
                    val p = v3(px, y, pz)
                    if (!free(p, r)) continue
                    b.group(Group("sphere", px, y, pz, r, occluder = true, weight = 0.6, index = fi, tint = neutral))
                    b.dot(p, r, col)
                    placed += doubleArrayOf(px, y, pz, r)
                }
                "block" -> {
                    val hx = sz * (0.5 + 0.5 * rng.nextDouble()); val hy = sz * (0.25 + 0.6 * rng.nextDouble()); val hz = sz * (0.35 + 0.5 * rng.nextDouble())
                    val r = sqrt(hx * hx + hy * hy + hz * hz)
                    val y = if (floating) r + 3 + rng.nextDouble() * maxY * 0.8 else hy
                    val p = v3(px, y, pz)
                    if (if (floating) !free(p, r) else !columnFree(p, r, y + hy)) continue
                    val o = tilted(p, rng.nextDouble() * PI, if (floating) (rng.nextDouble() - 0.5) * 1.2 else 0.0, v3(hx, hy, hz))
                    b.group(Group("block", px, y, pz, r, occluder = true, weight = 1.2, box = o, index = fi, tint = neutral))
                    b.box(o, col, if (neutral) pal.line else null, 0.06, edgeA = 0.5)
                    placed += doubleArrayOf(px, y, pz, r)
                }
                "column" -> {
                    val rr = 0.5 + sz * 0.25; val hgt = 4 + rng.nextDouble() * min(30.0, maxY * 0.7)
                    val p = v3(px, hgt / 2, pz)
                    if (!columnFree(p, rr + 0.5, hgt)) continue
                    b.group(Group("column", px, hgt / 2, pz, max(rr, hgt / 2), occluder = true, weight = 1.0,
                        box = Obb(p, axes0, v3(rr, hgt / 2, rr)), pivotY = 0.0, index = fi, tint = neutral))
                    b.prism(px, pz, rr, 0.0, hgt, 14, col)
                    placed += doubleArrayOf(px, hgt / 2, pz, max(rr + 0.5, hgt / 2))
                }
                "pyramid" -> {
                    val half = sz * 0.75; val hgt = sz * 1.6
                    val p = v3(px, hgt / 2, pz)
                    if (!columnFree(p, half * 1.45, hgt)) continue
                    b.group(Group("block", px, hgt / 2, pz, max(half * 1.4, hgt / 2), occluder = true, weight = 0.8,
                        box = Obb(p, axes0, v3(half * 1.4, hgt / 2, half * 1.4)), pivotY = 0.0, index = fi, tint = neutral))
                    b.pyramid(px, pz, half, hgt, rng.nextDouble() * PI / 2, col)
                    placed += doubleArrayOf(px, hgt / 2, pz, max(half * 1.45, hgt / 2))
                }
                "frame" -> {
                    val half = sz * (0.9 + 0.7 * rng.nextDouble())
                    val y = if (floating) half + 2 + rng.nextDouble() * maxY * 0.6 else half
                    val p = v3(px, y, pz)
                    if (!free(p, half * 0.8)) continue
                    val yaw = rng.nextDouble() * PI; val ux = cos(yaw); val uz = sin(yaw)
                    b.group(Group("frame", px, y, pz, half * 1.42, occluder = false, weight = 0.0, index = fi, tint = true))
                    val q = listOf(v3(px - ux * half, y - half, pz - uz * half), v3(px + ux * half, y - half, pz + uz * half),
                        v3(px + ux * half, y + half, pz + uz * half), v3(px - ux * half, y + half, pz - uz * half))
                    b.polyline(q, lineCol, 0.2, 0.95, closed = true)
                    placed += doubleArrayOf(px, y, pz, half)
                }
                "arc" -> {
                    val r = sz * (1.0 + 0.6 * rng.nextDouble())
                    val p = v3(px, r / 2, pz)
                    if (!columnFree(p, r, r)) continue
                    val yaw = rng.nextDouble() * PI; val ux = cos(yaw); val uz = sin(yaw)
                    b.group(Group("frame", px, r / 2, pz, r, occluder = false, weight = 0.0, index = fi, tint = true, pivotY = 0.0))
                    b.polyline(List(33) { k -> val a = PI * k / 32; v3(px + ux * cos(a) * r, sin(a) * r, pz + uz * cos(a) * r) }, lineCol, 0.24, 0.95)
                    placed += doubleArrayOf(px, r / 2, pz, r)
                }
                "plates" -> {
                    val nP = 3 + rng.nextInt(3); val w0 = sz * 0.9; val step = 0.9 + rng.nextDouble() * 0.8
                    val baseY = if (floating) 3 + rng.nextDouble() * maxY * 0.6 else 0.25
                    val yaw = rng.nextDouble() * PI; val dx = cos(yaw); val dz = sin(yaw)
                    val r = w0 + nP * 0.8
                    val p = v3(px, baseY + nP * step / 2, pz)
                    if (!free(p, r)) continue
                    b.group(Group("block", p[0], p[1], p[2], r, occluder = true, weight = 1.0,
                        box = Obb(p, axes0, v3(r, nP * step / 2 + 0.3, r)), index = fi, tint = neutral))
                    for (q in 0 until nP) {
                        val o = tilted(v3(px + dx * q * w0 * 0.45, baseY + q * step, pz + dz * q * w0 * 0.45), yaw, 0.0,
                            v3(w0 * (1 - q * 0.12), 0.18, w0 * 0.6 * (1 - q * 0.1)))
                        b.box(o, if (q % 2 == 0) col else pal.solid, if (q % 2 == 0 && !neutral) null else pal.line, 0.05, edgeA = 0.45)
                    }
                    placed += doubleArrayOf(p[0], p[1], p[2], r)
                }
                else -> {
                    // 핀 숲: k×k 가는 막대, 높이는 물결 모양(가까이 오면 박에 맞춰 물결친다)
                    val k = 3 + rng.nextInt(3); val gap = 1.3
                    val half = (k - 1) * gap / 2 + 0.5
                    val p = v3(px, 3.0, pz)
                    if (!columnFree(p, half * 1.42, 6.0)) continue
                    pinsMade++
                    val yaw = rng.nextDouble() * PI; val ux = cos(yaw); val uz = sin(yaw)
                    val ph = rng.nextDouble() * 6
                    for (i in 0 until k) for (j in 0 until k) {
                        val oi = (i - (k - 1) / 2.0) * gap; val oj = (j - (k - 1) / 2.0) * gap
                        val x = px + ux * oi - uz * oj; val z = pz + uz * oi + ux * oj
                        val hgt = 1.2 + 2.8 * (0.5 + 0.5 * sin(i * 0.9 + j * 0.6 + ph))
                        b.group(Group("pin", x, hgt / 2, z, hgt / 2, occluder = false, weight = 0.0, pivotY = 0.0, index = i + j, tint = true))
                        b.seg(v3(x, 0.0, z), v3(x, hgt, z), lineCol, 0.14, 0.95)
                        b.dot(v3(x, hgt, z), 0.28, if (neutral) hero else col)
                    }
                    placed += doubleArrayOf(px, 2.0, pz, half * 1.42)
                }
            }
            made++
        }

        // 7-4) 바닥 캔버스의 그림(2026-11-25 "아래 바닥이 캔버스인데 그림 작품을 못 본다"): 좌대 윗면에 납작한 색면을 칠한다.
        //  말레비치처럼 큰 직사각 + 원 + 부채꼴 띠 + 작은 색면들 + 삼각형 + 가는 줄무늬 묶음 + 검은 막대 + 작은 빨간 사각.
        //  위에서 내려다보면 한 장의 추상화가 되고, 걸은 길의 평면도·그림자·원판이 그 위에 겹친다
        run {
            val base0 = mainAxis + (if (rng.nextBoolean()) PI / 4 else -PI / 5) + (rng.nextDouble() - 0.5) * 0.4
            fun tone(c: Int, k: Double) = mixOk(pal.plinth, c, k)
            fun rect(x: Double, z: Double, w: Double, h: Double, ang: Double, col: Int) {
                val ca = cos(ang); val sa = sin(ang)
                b.decalPoly(listOf(doubleArrayOf(-w, -h), doubleArrayOf(w, -h), doubleArrayOf(w, h), doubleArrayOf(-w, h)).map { q ->
                    doubleArrayOf(x + q[0] * ca - q[1] * sa, z + q[0] * sa + q[1] * ca) }, col)
            }
            fun circle(x: Double, z: Double, r: Double, col: Int) = b.decalPoly(List(48) { k -> val a = 2 * PI * k / 48; doubleArrayOf(x + cos(a) * r, z + sin(a) * r) }, col)
            fun jit(k: Double) = (rng.nextDouble() * 2 - 1) * ext * k
            // 큰 직사각(바탕 색면)
            rect(cx + jit(0.12), cz + jit(0.12), ext * (0.25 + 0.12 * rng.nextDouble()), ext * (0.08 + 0.06 * rng.nextDouble()), base0, tone(second, 0.5))
            // 원
            val ca = rng.nextDouble() * 2 * PI
            circle(cx + cos(ca) * ext * 0.24, cz + sin(ca) * ext * 0.24, ext * (0.1 + 0.07 * rng.nextDouble()), tone(third, 0.8))
            // 부채꼴 띠(원호)
            run {
                val ax = cx + jit(0.3); val az = cz + jit(0.3)
                val r0 = ext * (0.12 + 0.08 * rng.nextDouble()); val r1 = r0 + ext * 0.025
                val a0 = rng.nextDouble() * 2 * PI; val sweep = PI * (0.5 + 0.4 * rng.nextDouble())
                val nA = 24
                for (k in 0 until nA) {
                    val t0 = a0 + sweep * k / nA; val t1 = a0 + sweep * (k + 1) / nA
                    val p0 = doubleArrayOf(ax + cos(t0) * r0, az + sin(t0) * r0); val p1 = doubleArrayOf(ax + cos(t0) * r1, az + sin(t0) * r1)
                    val p2 = doubleArrayOf(ax + cos(t1) * r1, az + sin(t1) * r1); val p3 = doubleArrayOf(ax + cos(t1) * r0, az + sin(t1) * r0)
                    b.decalPoly(listOf(p0, p1, p2, p3), tone(pal.line, 0.75))
                }
            }
            // 작은 색면들
            repeat(3 + rng.nextInt(3)) { k ->
                val c = when (k % 4) { 0 -> tone(hero, 0.55); 1 -> tone(pal.line, 0.3); 2 -> tone(second, 0.85); else -> tone(third, 0.6) }
                rect(cx + jit(0.42), cz + jit(0.42), ext * (0.03 + 0.07 * rng.nextDouble()), ext * (0.015 + 0.04 * rng.nextDouble()), base0 + (rng.nextDouble() - 0.5) * 1.6, c)
            }
            // 삼각형
            run {
                val tx = cx + jit(0.35); val tz = cz + jit(0.35); val r = ext * (0.06 + 0.05 * rng.nextDouble()); val ta = rng.nextDouble() * 2 * PI
                b.decalPoly(List(3) { k -> doubleArrayOf(tx + cos(ta + k * 2 * PI / 3) * r, tz + sin(ta + k * 2 * PI / 3) * r) }, tone(hero, 0.75))
            }
            // 가는 줄무늬 묶음
            run {
                val sx = cx + jit(0.3); val sz = cz + jit(0.3); val ang = base0 + PI / 2
                val nS = 5 + rng.nextInt(4); val len = ext * (0.1 + 0.08 * rng.nextDouble())
                for (k in 0 until nS) {
                    val o = (k - (nS - 1) / 2.0) * ext * 0.022
                    rect(sx - sin(ang) * o, sz + cos(ang) * o, len, ext * 0.004, ang, tone(pal.line, 0.55))
                }
            }
            // 검은 막대(가장 위에)와 작은 빨간 사각
            rect(cx + jit(0.1), cz + jit(0.1), ext * (0.22 + 0.08 * rng.nextDouble()), ext * 0.012, base0 + 0.6 + rng.nextDouble() * 0.5, tone(pal.line, 0.92))
            rect(cx + jit(0.3), cz + jit(0.3), ext * 0.035, ext * 0.035, base0 + rng.nextDouble(), hero)
        }

        // 8) 좌대: 작품과 그 그림자가 다 올라가는 얇은 받침(윗면 y = 0). 작품을 '놓인 물체'로 보이게 한다
        val foot = ArrayList<DoubleArray>()
        for (p in v) foot += p
        val nsAll = b.sp.n / 6
        for (i in 0 until nsAll) for (e in 0..1) foot += v3(b.sp.a[i * 6 + e * 3], b.sp.a[i * 6 + e * 3 + 1], b.sp.a[i * 6 + e * 3 + 2])
        for (gr in b.groups) if (gr.occluder) foot += v3(gr.cx, gr.cy, gr.cz)
        for (k in 0 until b.dcp.n / 2) foot += v3(b.dcp.a[k * 2], 0.0, b.dcp.a[k * 2 + 1])
        for (k in 0 until b.dp.n / 3) foot += v3(b.dp.a[k * 3], b.dp.a[k * 3 + 1], b.dp.a[k * 3 + 2])
        var fx0 = 1e9; var fx1 = -1e9; var fz0 = 1e9; var fz1 = -1e9
        val sh = DoubleArray(2)
        for (p in foot) {
            fx0 = min(fx0, p[0]); fx1 = max(fx1, p[0]); fz0 = min(fz0, p[2]); fz1 = max(fz1, p[2])
            floorShadow(p[0], p[1], p[2], sh, 0)
            fx0 = min(fx0, sh[0]); fx1 = max(fx1, sh[0]); fz0 = min(fz0, sh[1]); fz1 = max(fz1, sh[1])
        }
        // 큰 고리는 좌대 밖으로 나가도 된다(공중에 뜬 원). 나머지는 좌대 안
        val margin = 6.0
        fx0 -= margin; fx1 += margin; fz0 -= margin; fz1 += margin
        val plinthH = 3.0
        b.group(Group("plinth", (fx0 + fx1) / 2, -plinthH / 2, (fz0 + fz1) / 2, hypot(fx1 - fx0, fz1 - fz0) / 2, occluder = false, weight = 0.0))
        run {
            // 윗면은 잘게 나눈다(멀고 가까운 곳의 대기 원근이 고르게, 카메라 바로 앞에서 잘려도 구멍이 작게)
            val up = v3(0.0, 1.0, 0.0)
            val gx = 12; val gz = 12
            for (i in 0 until gx) for (j in 0 until gz) {
                val x0 = fx0 + (fx1 - fx0) * i / gx; val x1 = fx0 + (fx1 - fx0) * (i + 1) / gx
                val z0 = fz0 + (fz1 - fz0) * j / gz; val z1 = fz0 + (fz1 - fz0) * (j + 1) / gz
                b.tri(v3(x0, 0.0, z0), v3(x1, 0.0, z0), v3(x1, 0.0, z1), up, up, pal.plinth, 2)
                b.tri(v3(x0, 0.0, z0), v3(x1, 0.0, z1), v3(x0, 0.0, z1), up, up, pal.plinth, 2)
            }
            // 옆면 넷 + 밑면
            val sides = listOf(
                Triple(v3(1.0, 0.0, 0.0), listOf(v3(fx1, 0.0, fz0), v3(fx1, 0.0, fz1), v3(fx1, -plinthH, fz1), v3(fx1, -plinthH, fz0)), 0),
                Triple(v3(-1.0, 0.0, 0.0), listOf(v3(fx0, 0.0, fz1), v3(fx0, 0.0, fz0), v3(fx0, -plinthH, fz0), v3(fx0, -plinthH, fz1)), 0),
                Triple(v3(0.0, 0.0, 1.0), listOf(v3(fx1, 0.0, fz1), v3(fx0, 0.0, fz1), v3(fx0, -plinthH, fz1), v3(fx1, -plinthH, fz1)), 0),
                Triple(v3(0.0, 0.0, -1.0), listOf(v3(fx0, 0.0, fz0), v3(fx1, 0.0, fz0), v3(fx1, -plinthH, fz0), v3(fx0, -plinthH, fz0)), 0),
                Triple(v3(0.0, -1.0, 0.0), listOf(v3(fx0, -plinthH, fz0), v3(fx1, -plinthH, fz0), v3(fx1, -plinthH, fz1), v3(fx0, -plinthH, fz1)), 0))
            for ((nrm, q, _) in sides) { b.tri(q[0], q[1], q[2], nrm, nrm, pal.plinth, 2); b.tri(q[0], q[2], q[3], nrm, nrm, pal.plinth, 2) }
        }

        // 8-2) 엄청 긴 직선 하나(2026-11-25 사용자 지시): 좌대의 대각선을 따라 작품 전체를 가로질러, 좌대 모서리 밖 낮은 곳에서
        //      가장 높은 곳보다 더 위까지 비스듬히 솟는 굵은 선(리시츠키의 축). 좌대를 정한 뒤에 넣어 좌대가 커지지 않게 하고, 전체 장면에는 다 들어오게
        val longEnds = run {
            val diag = atan2(fz1 - fz0, fx1 - fx0) * (if (rng.nextBoolean()) 1 else -1) + (rng.nextDouble() - 0.5) * 0.35
            val len = hypot(fx1 - fx0, fz1 - fz0) * 1.12
            val mx = (fx0 + fx1) / 2 + (rng.nextDouble() - 0.5) * (fx1 - fx0) * 0.15
            val mz = (fz0 + fz1) / 2 + (rng.nextDouble() - 0.5) * (fz1 - fz0) * 0.15
            val a = v3(mx - cos(diag) * len / 2, 0.8, mz - sin(diag) * len / 2)
            val e = v3(mx + cos(diag) * len / 2, maxY * 1.12 + 4, mz + sin(diag) * len / 2)
            b.group(Group("longline", mx, e[1] / 2, mz, len / 2, occluder = false, weight = 0.0))
            b.seg(a, e, pal.line, 0.5, 1.0)
            listOf(a, e)
        }

        // 화면 맞추기용 점들(전체 모습): 걸음 경로, 선(줄여서), 덩어리, 좌대 모서리, 긴 직선의 두 끝
        val cloud = ArrayList<DoubleArray>()
        for (p in v) cloud += p
        cloud += longEnds
        val ns = b.sp.n / 6
        val stepS = max(1, ns / 1500)
        for (i in 0 until ns step stepS) for (e in 0..1) cloud += v3(b.sp.a[i * 6 + e * 3], b.sp.a[i * 6 + e * 3 + 1], b.sp.a[i * 6 + e * 3 + 2])
        for (gr in b.groups) if (gr.occluder) for (k in 0 until 6) {
            val d = if (k < 2) v3(if (k == 0) 1.0 else -1.0, 0.0, 0.0) else if (k < 4) v3(0.0, if (k == 2) 1.0 else -1.0, 0.0) else v3(0.0, 0.0, if (k == 4) 1.0 else -1.0)
            cloud += v3(gr.cx + d[0] * gr.r, max(0.0, gr.cy + d[1] * gr.r), gr.cz + d[2] * gr.r)
        }
        for (x in doubleArrayOf(fx0, fx1)) for (z in doubleArrayOf(fz0, fz1)) for (y in doubleArrayOf(0.0, -plinthH)) cloud += v3(x, y, z)
        var bx0 = 1e9; var bx1 = -1e9; var by0 = 1e9; var by1 = -1e9; var bz0 = 1e9; var bz1 = -1e9
        for (p in cloud) { bx0 = min(bx0, p[0]); bx1 = max(bx1, p[0]); by0 = min(by0, p[1]); by1 = max(by1, p[1]); bz0 = min(bz0, p[2]); bz1 = max(bz1, p[2]) }

        // 그림자(좌대 윗면): 좌대 말고 모든 삼각형, 좌대에 붙은 선(평면도)은 빼고
        val nt = b.tg.n
        val tp = b.tp.a
        val triFloor = DoubleArray(nt * 6)
        for (t in 0 until nt) {
            if (b.tm.a[t] == 2) { for (k in 0 until 6) triFloor[t * 6 + k] = Double.NaN; continue }
            for (q in 0..2) floorShadow(tp[t * 9 + q * 3], tp[t * 9 + q * 3 + 1], tp[t * 9 + q * 3 + 2], triFloor, t * 6 + q * 2)
        }
        val segCast = BooleanArray(ns) { s -> max(b.sp.a[s * 6 + 1], b.sp.a[s * 6 + 4]) > 0.6 }

        return Scene(pal, curve, v, b.groups,
            b.tp.done(), b.tn.done(), b.tc.done(), b.tl.done(), ByteArray(b.tm.n) { b.tm.a[it].toByte() }, b.tpr.done(), b.tg.done(), triFloor,
            b.sp.done(), b.sr.done(), b.sw.done(), b.sa.done(), b.sg.done(), segCast,
            b.dp.done(), b.dr.done(), b.dc.done(), b.dg.done(),
            cloud.toTypedArray(), v3((bx0 + bx1) / 2, (by0 + by1) / 2, (bz0 + bz1) / 2), mainAxis,
            inp.tempo, inp.clock, labels, inp.durationSec, inp.distanceM, b.dcp.done(), b.dcc.done())
    }
}
