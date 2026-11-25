package com.walkrawing.engine

import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * 걸음 3D 작품 그리기(ArtScene): 깊이 버퍼 방식으로 ARGB 배열에 직접 그린다(JVM에서도 돈다).
 *  - 좌대(mat 2) → 좌대 윗면에 부드러운 그림자 → 나머지(걸음 튜브·판·원판·선·점) 순서로 그린다. 그림자가 있어 떠 있는 판·조각이 공간 속 물체로 읽힌다
 *  - 삼각형: 걸음 튜브는 입체감 있게, 색면은 그림처럼 평평하게 칠한다. 카메라 바로 앞에서 걸치는 면은 잘라서 그린다(좌대 바닥이 사라지지 않게)
 *  - 선: 화면 굵기를 원근에 맞추고 가장자리를 부드럽게(안티에일리어싱). 공간에 그은 실처럼 보이게
 *  - 점(구): 작은 공
 *  - 벽 조명(위 → 아래 그러데이션) + 대기 원근(멀수록 바탕색으로)
 *  - 가림 대비: 카메라와 흰 공(숨긴 현재 위치) 사이를 막는 구조물·튜브 조각, 카메라 코앞의 것은 반투명으로 그린다
 *  - 걸음 진행: 아직 걷지 않은 튜브는 연필 밑그림처럼 옅게(fx.inkAmt)
 * 여러 스레드로 화면을 가로 띠로 나눠 그린다(threads). 한 장면을 이어서 그릴 때 가림 투명도는 부드럽게 바뀐다(dt).
 */
class ArtRenderer(val w: Int, val h: Int, threads: Int = 1) : AutoCloseable {
    /** fovDeg = 세로 화각 */
    class Cam(val eye: DoubleArray, val target: DoubleArray, val fovDeg: Double)

    /**
     * inkU = 걸은 곳까지(0~1, 흰 공의 진행도), inkAmt = 아직 안 걸은 곳을 옅게 할 정도(0~1),
     * viewGhost = 시선 가림 처리 세기(0~1, 따라가기 장면에서 1). 흰 공 둘레의 튜브(진행도 ±0.03)는 가림으로 보지 않는다
     */
    class Fx(val inkU: Double = 1.0, val inkAmt: Double = 0.0, val viewGhost: Double = 0.0)

    private val zb = FloatArray(w * h)
    private val tmp = IntArray(w * h)
    private val mask = FloatArray(w * h)
    private val mask2 = FloatArray(w * h)
    private val top = BooleanArray(w * h)
    private val pool: ExecutorService? = if (threads > 1) Executors.newFixedThreadPool(threads) { r -> Thread(r, "art-render").apply { isDaemon = true } } else null
    private val bands = if (threads > 1) threads * 2 else 1
    private val bgRow = IntArray(h)
    private val blurR = max(1, h / 200)

    // 장면별 준비 배열
    private var scene: ArtScene.Scene? = null
    private var gAlpha = FloatArray(0)
    private var first = true
    private var tsx = FloatArray(0); private var tsy = FloatArray(0); private var tiz = FloatArray(0)
    private var tcol = IntArray(0); private var talpha = FloatArray(0); private var tvis = ByteArray(0)
    // 카메라 바로 앞에서 잘린 삼각형(장면마다 새로)
    private var csx = FloatArray(256); private var csy = FloatArray(256); private var ciz = FloatArray(256)
    private var ccol = IntArray(86); private var calpha = FloatArray(86); private var cmat = ByteArray(86); private var ctop = BooleanArray(86); private var nClip = 0
    // 그림자(좌대 윗면에 드리운 삼각형·선)
    private var hsx = FloatArray(0); private var hsy = FloatArray(0); private var hvis = BooleanArray(0)
    private var gx0 = FloatArray(0); private var gy0 = FloatArray(0); private var gx1 = FloatArray(0); private var gy1 = FloatArray(0)
    private var gw0 = FloatArray(0); private var gw1 = FloatArray(0); private var gvis = BooleanArray(0)
    private var sx0 = FloatArray(0); private var sy0 = FloatArray(0); private var sz0 = FloatArray(0); private var sw0 = FloatArray(0)
    private var sx1 = FloatArray(0); private var sy1 = FloatArray(0); private var sz1 = FloatArray(0); private var sw1 = FloatArray(0)
    private var scol = IntArray(0); private var salpha = FloatArray(0); private var svis = BooleanArray(0)
    private var dmx = FloatArray(0); private var dmy = FloatArray(0); private var dmr = FloatArray(0); private var ddep = FloatArray(0)
    private var drad = FloatArray(0); private var dlin = FloatArray(0); private var dalpha = FloatArray(0); private var dfog = FloatArray(0); private var dvis = BooleanArray(0)
    // 공 그림자(좌대 위 원), 바닥 캔버스 그림(좌대 윗면에만 칠함)
    private var hdx = FloatArray(0); private var hdy = FloatArray(0); private var hdr = FloatArray(0); private var hdvis = BooleanArray(0)
    private var esx = FloatArray(0); private var esy = FloatArray(0); private var ecol = IntArray(0); private var evis = BooleanArray(0)
    private var fogR = 0; private var fogG = 0; private var fogB = 0
    private var shadowK = 0.25
    private val lc = FloatArray(3)          // 빛 방향(카메라 좌표)

    var triangles = 0; private set
    private var nSegAll = 0
    private val tv = DoubleArray(9); private val tn3 = DoubleArray(3); private val tc3 = DoubleArray(3)

    private fun setup(sc: ArtScene.Scene) {
        if (scene === sc) return
        scene = sc
        val nt = sc.nTri; val ns = sc.nSeg + ArtMotion.EXTRA_MAX; val nd = sc.nDot   // 선 = 장면의 선 + 움직임이 그 프레임에 더하는 선(물결·핀)
        tsx = FloatArray(nt * 3); tsy = FloatArray(nt * 3); tiz = FloatArray(nt * 3); tcol = IntArray(nt); talpha = FloatArray(nt); tvis = ByteArray(nt)
        hsx = FloatArray(nt * 3); hsy = FloatArray(nt * 3); hvis = BooleanArray(nt)
        gx0 = FloatArray(ns); gy0 = FloatArray(ns); gx1 = FloatArray(ns); gy1 = FloatArray(ns); gw0 = FloatArray(ns); gw1 = FloatArray(ns); gvis = BooleanArray(ns)
        sx0 = FloatArray(ns); sy0 = FloatArray(ns); sz0 = FloatArray(ns); sw0 = FloatArray(ns)
        sx1 = FloatArray(ns); sy1 = FloatArray(ns); sz1 = FloatArray(ns); sw1 = FloatArray(ns)
        scol = IntArray(ns); salpha = FloatArray(ns); svis = BooleanArray(ns)
        dmx = FloatArray(nd); dmy = FloatArray(nd); dmr = FloatArray(nd); ddep = FloatArray(nd); drad = FloatArray(nd)
        dlin = FloatArray(nd * 3); dalpha = FloatArray(nd); dfog = FloatArray(nd); dvis = BooleanArray(nd)
        hdx = FloatArray(nd); hdy = FloatArray(nd); hdr = FloatArray(nd); hdvis = BooleanArray(nd)
        val ne = sc.nDecal
        esx = FloatArray(ne * 3); esy = FloatArray(ne * 3); ecol = IntArray(ne); evis = BooleanArray(ne)
        for (d in 0 until nd) { val c = sc.dotRgb[d]; dlin[d * 3] = ArtScene.SRGB_TO_LIN[(c shr 16) and 255]; dlin[d * 3 + 1] = ArtScene.SRGB_TO_LIN[(c shr 8) and 255]; dlin[d * 3 + 2] = ArtScene.SRGB_TO_LIN[c and 255] }
        gAlpha = FloatArray(sc.groups.size) { 1f }
        first = true
        val p = sc.palette
        for (y in 0 until h) bgRow[y] = 0xFF000000.toInt() or ArtScene.mix(p.bg, p.bg2, y.toDouble() / max(1, h - 1))
        val fc = ArtScene.mix(p.bg, p.bg2, 0.5)
        fogR = (fc shr 16) and 255; fogG = (fc shr 8) and 255; fogB = fc and 255
        shadowK = p.shadow
    }

    /** 처음 그리는 것처럼(가림 투명도 상태를 지움) */
    fun reset() { first = true }

    override fun close() { pool?.shutdownNow() }

    /**
     * 장면 한 장을 out(ARGB, w*h)에 그린다. time = 초(조각이 도는 각도), dt = 앞 장면과의 시간 차(가림 투명도 변화).
     * mf = 움직임(ArtMotion.update 결과): 있으면 묶음마다 자세·색 물들임을 쓰고 물결 선을 더한다. 없으면 쉬는 자세(조각만 spin으로 돈다)
     */
    fun render(sc: ArtScene.Scene, cam: Cam, time: Double, dt: Double, fx: Fx, out: IntArray, mf: ArtMotion.Frame? = null) {
        setup(sc)
        nSegAll = sc.nSeg + (mf?.extraN ?: 0)
        prepare(sc, cam, time, dt, fx, mf)
        // 1 좌대 + 그림자 자리 → 2 그림자 가로 흐림 → 3 세로 흐림·좌대 어둡게 → 4 나머지 → 5 가장자리 다듬기
        phase { a, b -> base(sc, a, b, out) }
        phase { a, b -> blurH(a, b) }
        phase { a, b -> blurVShade(a, b, out) }
        phase { a, b -> objects(sc, a, b, out) }
        System.arraycopy(out, 0, tmp, 0, out.size)
        phase { a, b -> softenBand(out, a, b) }
    }

    private fun phase(f: (Int, Int) -> Unit) {
        val p = pool
        if (p == null) { f(0, h); return }
        val step = (h + bands - 1) / bands
        p.invokeAll(List(bands) { k -> Callable { f(k * step, min(h, (k + 1) * step)) } }).forEach { it.get() }
    }

    // ------------------------------------------------------------------ 준비(한 스레드)
    private fun prepare(sc: ArtScene.Scene, cam: Cam, time: Double, dt: Double, fx: Fx, mf: ArtMotion.Frame?) {
        val eye = cam.eye; val tg = cam.target
        val zx = eye[0] - tg[0]; val zy = eye[1] - tg[1]; val zz = eye[2] - tg[2]
        val zl = sqrt(zx * zx + zy * zy + zz * zz).coerceAtLeast(1e-9)
        val z0 = zx / zl; val z1 = zy / zl; val z2 = zz / zl
        // x = up × z
        var x0 = z2; var x1 = 0.0; var x2 = -z0
        var xl = sqrt(x0 * x0 + x2 * x2)
        if (xl < 1e-9) { x0 = 1.0; x1 = 0.0; x2 = 0.0; xl = 1.0 }
        x0 /= xl; x1 /= xl; x2 /= xl
        val y0 = z1 * x2 - z2 * x1; val y1 = z2 * x0 - z0 * x2; val y2 = z0 * x1 - z1 * x0
        val f = 1 / tan(Math.toRadians(cam.fovDeg) / 2)
        val S = f * h / 2.0
        val hw = w / 2.0; val hh = h / 2.0
        val focus = zl
        val fogNear = focus * 0.85 + 8; val fogFar = fogNear + focus * 2.2 + 140; val fogMax = 0.7
        // 빛(위·왼쪽·앞)
        val L0 = 0.42; val L1 = 0.80; val L2 = 0.43
        lc[0] = (L0 * x0 + L1 * x1 + L2 * x2).toFloat(); lc[1] = (L0 * y0 + L1 * y1 + L2 * y2).toFloat(); lc[2] = (L0 * z0 + L1 * z1 + L2 * z2).toFloat()
        val pal = sc.palette
        val bgLr = ArtScene.SRGB_TO_LIN[(pal.bg shr 16) and 255]; val bgLg = ArtScene.SRGB_TO_LIN[(pal.bg shr 8) and 255]; val bgLb = ArtScene.SRGB_TO_LIN[pal.bg and 255]

        // 시선(카메라 → 흰 공): 흰 공 바로 앞 3 만큼은 빼고
        val vlen = zl
        val vdx = -z0; val vdy = -z1; val vdz = -z2
        val vEnd = max(0.0, vlen - 3.0)
        val vg = fx.viewGhost

        // 묶음 투명도(가림)
        val k = if (first || dt <= 0) 1.0 else 1 - exp(-dt * 7)
        val endP = doubleArrayOf(eye[0] + vdx * vEnd, eye[1] + vdy * vEnd, eye[2] + vdz * vEnd)
        for ((gi, g) in sc.groups.withIndex()) {
            var target = 1.0
            if (g.occluder) {
                val inside = g.box?.contains(eye, 1.2) ?: (dist3(eye, g.cx, g.cy, g.cz) < g.r + 1.2)
                val blocked = vEnd > 0 && (g.box?.hits(eye, endP, 0.4) ?: (segPointDist(eye, endP, g.cx, g.cy, g.cz) < g.r * 0.85))
                val ghost = if (inside) 0.12 else if (blocked) 0.22 else 1.0
                val amt = if (inside) 1.0 else vg
                target = 1 + (ghost - 1) * amt
            }
            gAlpha[gi] = (gAlpha[gi] + (target - gAlpha[gi]) * k).toFloat()
        }
        first = false

        // 카메라 좌표로 옮기고 화면에 찍기
        fun proj(px: Double, py: Double, pz: Double, o: DoubleArray) {
            val rx = px - eye[0]; val ry = py - eye[1]; val rz = pz - eye[2]
            o[0] = rx * x0 + ry * x1 + rz * x2; o[1] = rx * y0 + ry * y1 + rz * y2; o[2] = -(rx * z0 + ry * z1 + rz * z2)
        }
        val cv = Array(3) { DoubleArray(3) }

        // 삼각형
        val P = sc.triPos; val N = sc.triNrm; val C = sc.triCul; val Lin = sc.triLin
        var vis = 0
        nClip = 0
        for (t in 0 until sc.nTri) {
            tvis[t] = 0
            val o = t * 9
            val pose = mf?.poses?.get(sc.triGrp[t])
            // 움직이는 묶음이면 꼭짓점·법선을 자세대로 옮긴다
            if (pose != null) {
                for (q in 0..2) pose.apply(P[o + q * 3], P[o + q * 3 + 1], P[o + q * 3 + 2], tv, q * 3)
                pose.dir(N[t * 3], N[t * 3 + 1], N[t * 3 + 2], tn3); pose.dir(C[t * 3], C[t * 3 + 1], C[t * 3 + 2], tc3)
            } else {
                System.arraycopy(P, o, tv, 0, 9)
                tn3[0] = N[t * 3]; tn3[1] = N[t * 3 + 1]; tn3[2] = N[t * 3 + 2]; tc3[0] = C[t * 3]; tc3[1] = C[t * 3 + 1]; tc3[2] = C[t * 3 + 2]
            }
            var nearCnt = 0
            var cxs = 0.0; var cys = 0.0; var czs = 0.0
            for (q in 0..2) {
                val px = tv[q * 3]; val py = tv[q * 3 + 1]; val pz = tv[q * 3 + 2]
                proj(px, py, pz, cv[q])
                if (cv[q][2] <= NEAR) nearCnt++
                cxs += px - eye[0]; cys += py - eye[1]; czs += pz - eye[2]
            }
            if (nearCnt == 3) continue
            cxs /= 3; cys /= 3; czs /= 3                      // 무게중심 - 눈
            val facing = -(tc3[0] * cxs + tc3[1] * cys + tc3[2] * czs)
            if (facing <= 0) continue
            val mat = sc.triMat[t].toInt()
            if (nearCnt == 0) {
                for (q in 0..2) {
                    tsx[t * 3 + q] = (cv[q][0] * S / cv[q][2] + hw).toFloat(); tsy[t * 3 + q] = (hh - cv[q][1] * S / cv[q][2]).toFloat(); tiz[t * 3 + q] = (1 / cv[q][2]).toFloat()
                }
                val ax = tsx[t * 3]; val bx = tsx[t * 3 + 1]; val cxp = tsx[t * 3 + 2]
                val ay = tsy[t * 3]; val by = tsy[t * 3 + 1]; val cyp = tsy[t * 3 + 2]
                if (max(ax, max(bx, cxp)) < 0 || min(ax, min(bx, cxp)) > w || max(ay, max(by, cyp)) < 0 || min(ay, min(by, cyp)) > h) continue
            }
            val dist = sqrt(cxs * cxs + cys * cys + czs * czs)
            var a = if (mat == 2) 1.0 else gAlpha[sc.triGrp[t]].toDouble()
            if (mat != 2 && dist < 4.0) a *= smooth(1.2, 4.0, dist)
            if (mat == 0 && vg > 0 && abs(sc.triProg[t] - fx.inkU) > 0.03) {
                // 흰 공과 멀리 떨어진 튜브 조각이 시선을 막을 때만(튜브 반지름 + 조금)
                val s = cxs * vdx + cys * vdy + czs * vdz
                if (s > 0 && s < vEnd) {
                    val ex = cxs - vdx * s; val ey = cys - vdy * s; val ez = czs - vdz * s
                    val d = sqrt(ex * ex + ey * ey + ez * ez)
                    if (d < 2.0) a *= 1 + (0.2 + 0.8 * smooth(1.0, 2.0, d) - 1) * vg
                }
            }
            if (a < 0.03) continue
            // 색(움직이는 묶음은 템포 색으로 물들임)
            val nx = tn3[0]; val ny = tn3[1]; val nz = tn3[2]
            val ndl = max(0.0, nx * L0 + ny * L1 + nz * L2)
            val kk = if (mat == 0) 0.40 + 0.66 * ndl + 0.10 * ny else 0.62 + 0.44 * ndl + 0.04 * ny
            var br = Lin[t * 3].toDouble(); var bg = Lin[t * 3 + 1].toDouble(); var bb = Lin[t * 3 + 2].toDouble()
            if (pose != null && pose.tintAmt > 0.003) {
                val tc = pose.tint; val k2 = pose.tintAmt.coerceIn(0.0, 1.0)
                br += (ArtScene.SRGB_TO_LIN[(tc shr 16) and 255] - br) * k2; bg += (ArtScene.SRGB_TO_LIN[(tc shr 8) and 255] - bg) * k2; bb += (ArtScene.SRGB_TO_LIN[tc and 255] - bb) * k2
            }
            var lr = br * kk; var lg = bg * kk; var lb = bb * kk
            val prog = sc.triProg[t]
            if (prog >= 0 && fx.inkAmt > 0) {
                val e = smooth(fx.inkU, fx.inkU + 0.004, prog.toDouble()) * fx.inkAmt
                if (e > 0) {
                    val grey = 0.2126 * lr + 0.7152 * lg + 0.0722 * lb
                    lr += (grey * 0.3 + bgLr * 0.7 - lr) * e; lg += (grey * 0.3 + bgLg * 0.7 - lg) * e; lb += (grey * 0.3 + bgLb * 0.7 - lb) * e
                }
            }
            val fog = fogMax * smooth(fogNear, fogFar, dist)
            val col = fogged(toSrgb(lr), toSrgb(lg), toSrgb(lb), fog)
            val alpha = if (a > 0.985) 1f else a.toFloat()
            val isTop = mat == 2 && ny > 0.9
            if (nearCnt == 0) {
                tcol[t] = col; talpha[t] = alpha
                tvis[t] = if (alpha >= 1f) 1 else 2
            } else clipNear(cv, S, hw, hh, col, alpha, mat, isTop)
            vis++
        }
        triangles = vis

        // 그림자: 좌대 윗면(y = 0)에 드리운 삼각형
        val FL = sc.triFloor
        val sp = DoubleArray(3)
        val fl = DoubleArray(6)
        for (t in 0 until sc.nTri) {
            hvis[t] = false
            if (FL[t * 6].isNaN() || gAlpha[sc.triGrp[t]] < 0.5f) continue
            val pose = mf?.poses?.get(sc.triGrp[t])
            if (pose != null) {
                // 움직이는 묶음은 옮긴 자리에서 그림자를 다시
                for (q in 0..2) { pose.apply(P[t * 9 + q * 3], P[t * 9 + q * 3 + 1], P[t * 9 + q * 3 + 2], tv, 0); ArtScene.floorShadow(tv[0], tv[1], tv[2], fl, q * 2) }
            } else System.arraycopy(FL, t * 6, fl, 0, 6)
            var ok = true
            for (q in 0..2) {
                proj(fl[q * 2], 0.0, fl[q * 2 + 1], sp)
                if (sp[2] <= NEAR) { ok = false; break }
                hsx[t * 3 + q] = (sp[0] * S / sp[2] + hw).toFloat(); hsy[t * 3 + q] = (hh - sp[1] * S / sp[2]).toFloat()
            }
            if (!ok) continue
            val ax = hsx[t * 3]; val bx = hsx[t * 3 + 1]; val cxp = hsx[t * 3 + 2]
            val ay = hsy[t * 3]; val by = hsy[t * 3 + 1]; val cyp = hsy[t * 3 + 2]
            if (max(ax, max(bx, cxp)) < 0 || min(ax, min(bx, cxp)) > w || max(ay, max(by, cyp)) < 0 || min(ay, min(by, cyp)) > h) continue
            hvis[t] = true
        }

        // 바닥 캔버스 그림: 좌대 윗면(y = 0)의 납작한 색면. 대기 원근만 받는다
        val DC = sc.decal
        for (t in 0 until sc.nDecal) {
            evis[t] = false
            var ok = true
            for (q in 0..2) {
                proj(DC[t * 6 + q * 2], 0.0, DC[t * 6 + q * 2 + 1], sp)
                if (sp[2] <= NEAR) { ok = false; break }
                esx[t * 3 + q] = (sp[0] * S / sp[2] + hw).toFloat(); esy[t * 3 + q] = (hh - sp[1] * S / sp[2]).toFloat()
            }
            if (!ok) continue
            val ax = esx[t * 3]; val bx = esx[t * 3 + 1]; val cxp = esx[t * 3 + 2]
            val ay = esy[t * 3]; val by = esy[t * 3 + 1]; val cyp = esy[t * 3 + 2]
            if (max(ax, max(bx, cxp)) < 0 || min(ax, min(bx, cxp)) > w || max(ay, max(by, cyp)) < 0 || min(ay, min(by, cyp)) > h) continue
            val mx = (DC[t * 6] + DC[t * 6 + 2] + DC[t * 6 + 4]) / 3 - eye[0]; val mz = (DC[t * 6 + 1] + DC[t * 6 + 3] + DC[t * 6 + 5]) / 3 - eye[2]
            val dist = sqrt(mx * mx + eye[1] * eye[1] + mz * mz)
            val c = sc.decalRgb[t]
            ecol[t] = fogged((c shr 16) and 255, (c shr 8) and 255, c and 255, fogMax * smooth(fogNear, fogFar, dist))
            evis[t] = true
        }

        // 선(움직이는 묶음은 자세대로, 움직임이 없으면 조각만 spin으로 돌려서) + 그 그림자. sc.nSeg 뒤는 이번 프레임의 물결·핀 선
        val SP = sc.segPos
        var lastG = -1; var cs = 1.0; var sn = 0.0; var px = 0.0; var pz = 0.0
        var segPose: ArtMotion.Pose? = null
        val fa = DoubleArray(2); val fb = DoubleArray(2)
        val e6 = DoubleArray(6)
        for (s in 0 until nSegAll) {
            svis[s] = false; gvis[s] = false
            val extra = s >= sc.nSeg
            var ax: Double; var ay: Double; var az: Double; var bx: Double; var by: Double; var bz: Double
            val gi: Int; val wW: Double; var baseRgb: Int; val baseA: Double; val cast: Boolean
            if (extra) {
                val k = s - sc.nSeg; val o = k * 6
                ax = mf!!.extraPos[o]; ay = mf.extraPos[o + 1]; az = mf.extraPos[o + 2]; bx = mf.extraPos[o + 3]; by = mf.extraPos[o + 4]; bz = mf.extraPos[o + 5]
                gi = -1; wW = mf.extraW[k].toDouble(); baseRgb = mf.extraRgb[k]; baseA = mf.extraA[k].toDouble(); cast = false
            } else {
                gi = sc.segGrp[s]
                if (gi != lastG) {
                    lastG = gi; val g = sc.groups[gi]
                    segPose = mf?.poses?.get(gi)
                    if (mf == null && g.spin != 0.0) { cs = kotlin.math.cos(g.spin * time); sn = kotlin.math.sin(g.spin * time) } else { cs = 1.0; sn = 0.0 }
                    px = g.pivotX; pz = g.pivotZ
                }
                val o = s * 6
                ax = SP[o]; ay = SP[o + 1]; az = SP[o + 2]; bx = SP[o + 3]; by = SP[o + 4]; bz = SP[o + 5]
                val sp2 = segPose
                if (sp2 != null) {
                    sp2.apply(ax, ay, az, e6, 0); sp2.apply(bx, by, bz, e6, 3)
                    ax = e6[0]; ay = e6[1]; az = e6[2]; bx = e6[3]; by = e6[4]; bz = e6[5]
                } else if (sn != 0.0) {
                    val ax2 = px + (ax - px) * cs - (az - pz) * sn; az = pz + (ax - px) * sn + (az - pz) * cs; ax = ax2
                    val bx2 = px + (bx - px) * cs - (bz - pz) * sn; bz = pz + (bx - px) * sn + (bz - pz) * cs; bx = bx2
                }
                wW = sc.segW[s].toDouble(); baseRgb = sc.segRgb[s]; baseA = sc.segA[s] * gAlpha[gi].toDouble(); cast = sc.segCast[s] && gAlpha[gi] >= 0.5f
                if (sp2 != null && sp2.tintAmt > 0.003) baseRgb = ArtScene.mix(baseRgb, sp2.tint, sp2.tintAmt.coerceIn(0.0, 1.0))
            }
            if (cast) {
                ArtScene.floorShadow(ax, ay, az, fa, 0); ArtScene.floorShadow(bx, by, bz, fb, 0)
                proj(fa[0], 0.0, fa[1], cv[0]); proj(fb[0], 0.0, fb[1], cv[1])
                if (cv[0][2] > NEAR && cv[1][2] > NEAR) {
                    gx0[s] = (cv[0][0] * S / cv[0][2] + hw).toFloat(); gy0[s] = (hh - cv[0][1] * S / cv[0][2]).toFloat()
                    gx1[s] = (cv[1][0] * S / cv[1][2] + hw).toFloat(); gy1[s] = (hh - cv[1][1] * S / cv[1][2]).toFloat()
                    gw0[s] = min(20.0, max(0.8, wW * 1.4 * S / cv[0][2])).toFloat(); gw1[s] = min(20.0, max(0.8, wW * 1.4 * S / cv[1][2])).toFloat()
                    gvis[s] = true
                }
            }
            // 카메라 좌표
            var arx = ax - eye[0]; var ary = ay - eye[1]; var arz = az - eye[2]
            var brx = bx - eye[0]; var bry = by - eye[1]; var brz = bz - eye[2]
            var da = -(arx * z0 + ary * z1 + arz * z2); var db = -(brx * z0 + bry * z1 + brz * z2)
            if (da <= NEAR && db <= NEAR) continue
            // 눈에서 선분까지 가장 가까운 거리(코앞의 실은 옅게)
            val ex = brx - arx; val ey = bry - ary; val ez = brz - arz
            val el2 = ex * ex + ey * ey + ez * ez
            val tt = if (el2 > 1e-12) ((-arx * ex - ary * ey - arz * ez) / el2).coerceIn(0.0, 1.0) else 0.0
            val qx = arx + ex * tt; val qy = ary + ey * tt; val qz = arz + ez * tt
            val near = sqrt(qx * qx + qy * qy + qz * qz)
            var a = baseA
            if (near < 3.0) a *= smooth(0.6, 3.0, near)
            if (a < 0.02) continue
            if (da <= NEAR) { val r = (NEAR + 1e-3 - da) / (db - da); arx += (brx - arx) * r; ary += (bry - ary) * r; arz += (brz - arz) * r; da = NEAR + 1e-3 }
            else if (db <= NEAR) { val r = (NEAR + 1e-3 - db) / (da - db); brx += (arx - brx) * r; bry += (ary - bry) * r; brz += (arz - brz) * r; db = NEAR + 1e-3 }
            sx0[s] = ((arx * x0 + ary * x1 + arz * x2) * S / da + hw).toFloat(); sy0[s] = (hh - (arx * y0 + ary * y1 + arz * y2) * S / da).toFloat()
            sx1[s] = ((brx * x0 + bry * x1 + brz * x2) * S / db + hw).toFloat(); sy1[s] = (hh - (brx * y0 + bry * y1 + brz * y2) * S / db).toFloat()
            sz0[s] = (1 / da).toFloat(); sz1[s] = (1 / db).toFloat()
            sw0[s] = min(30.0, max(0.8, wW * S / da)).toFloat(); sw1[s] = min(30.0, max(0.8, wW * S / db)).toFloat()
            val mid = sqrt(((arx + brx) / 2).let { it * it } + ((ary + bry) / 2).let { it * it } + ((arz + brz) / 2).let { it * it })
            val c = baseRgb
            scol[s] = fogged((c shr 16) and 255, (c shr 8) and 255, c and 255, fogMax * smooth(fogNear, fogFar, mid))
            salpha[s] = a.toFloat()
            svis[s] = true
        }

        // 점
        val DP = sc.dotPos
        lastG = -1
        for (d in 0 until sc.nDot) {
            dvis[d] = false
            val gi = sc.dotGrp[d]
            if (gi != lastG) {
                lastG = gi; val g = sc.groups[gi]
                segPose = mf?.poses?.get(gi)
                if (mf == null && g.spin != 0.0) { cs = kotlin.math.cos(g.spin * time); sn = kotlin.math.sin(g.spin * time) } else { cs = 1.0; sn = 0.0 }
                px = g.pivotX; pz = g.pivotZ
            }
            var qx = DP[d * 3]; var qy = DP[d * 3 + 1]; var qz = DP[d * 3 + 2]
            val dp2 = segPose
            if (dp2 != null) { dp2.apply(qx, qy, qz, e6, 0); qx = e6[0]; qy = e6[1]; qz = e6[2] }
            else if (sn != 0.0) { val q2 = px + (qx - px) * cs - (qz - pz) * sn; qz = pz + (qx - px) * sn + (qz - pz) * cs; qx = q2 }
            // 공의 그림자(좌대 위 둥근 그림자)
            hdvis[d] = false
            if (qy > 0.6 && gAlpha[gi] >= 0.5f) {
                ArtScene.floorShadow(qx, qy, qz, fa, 0)
                proj(fa[0], 0.0, fa[1], sp)
                if (sp[2] > NEAR) {
                    hdx[d] = (sp[0] * S / sp[2] + hw).toFloat(); hdy[d] = (hh - sp[1] * S / sp[2]).toFloat()
                    hdr[d] = max(0.8, sc.dotR[d] * S / sp[2]).toFloat()
                    hdvis[d] = hdx[d] + hdr[d] > 0 && hdx[d] - hdr[d] < w && hdy[d] + hdr[d] > 0 && hdy[d] - hdr[d] < h
                }
            }
            val rx = qx - eye[0]; val ry = qy - eye[1]; val rz = qz - eye[2]
            val r = sc.dotR[d].toDouble()
            val dep = -(rx * z0 + ry * z1 + rz * z2)
            if (dep <= NEAR + r) continue
            val dist = sqrt(rx * rx + ry * ry + rz * rz)
            var a = gAlpha[gi].toDouble()
            if (dist < 4.0) a *= smooth(1.2, 4.0, dist)
            if (a < 0.03) continue
            dmx[d] = ((rx * x0 + ry * x1 + rz * x2) * S / dep + hw).toFloat()
            dmy[d] = (hh - (rx * y0 + ry * y1 + rz * y2) * S / dep).toFloat()
            dmr[d] = max(0.8, r * S / dep).toFloat()
            ddep[d] = dep.toFloat(); drad[d] = r.toFloat()
            dalpha[d] = a.toFloat(); dfog[d] = (fogMax * smooth(fogNear, fogFar, dist)).toFloat()
            dvis[d] = true
        }
    }

    /** 카메라 바로 앞(가까운 면)에 걸친 삼각형을 잘라 1~2개로 */
    private fun clipNear(cv: Array<DoubleArray>, S: Double, hw: Double, hh: Double, col: Int, alpha: Float, mat: Int, isTop: Boolean) {
        val poly = ArrayList<DoubleArray>(4)
        val lim = NEAR + 1e-3
        for (i in 0..2) {
            val a = cv[i]; val b = cv[(i + 1) % 3]
            if (a[2] > lim) poly += a
            if ((a[2] > lim) != (b[2] > lim)) {
                val t = (lim - a[2]) / (b[2] - a[2])
                poly += DoubleArray(3) { a[it] + (b[it] - a[it]) * t }
            }
        }
        if (poly.size < 3) return
        for (k in 1 until poly.size - 1) {
            if (nClip * 3 + 3 > csx.size) {
                csx = csx.copyOf(csx.size * 2); csy = csy.copyOf(csy.size * 2); ciz = ciz.copyOf(ciz.size * 2)
                ccol = ccol.copyOf(csx.size / 3 + 1); calpha = calpha.copyOf(csx.size / 3 + 1); cmat = cmat.copyOf(csx.size / 3 + 1); ctop = ctop.copyOf(csx.size / 3 + 1)
            }
            for ((q, v) in listOf(poly[0], poly[k], poly[k + 1]).withIndex()) {
                csx[nClip * 3 + q] = (v[0] * S / v[2] + hw).toFloat(); csy[nClip * 3 + q] = (hh - v[1] * S / v[2]).toFloat(); ciz[nClip * 3 + q] = (1 / v[2]).toFloat()
            }
            ccol[nClip] = col; calpha[nClip] = alpha; cmat[nClip] = mat.toByte(); ctop[nClip] = isTop
            nClip++
        }
    }

    // ------------------------------------------------------------------ 띠마다 그리기
    /** 1: 바탕·좌대(윗면 표시) + 그림자 자리(mask) */
    private fun base(sc: ArtScene.Scene, ya: Int, yb: Int, out: IntArray) {
        if (ya >= yb) return
        for (y in ya until yb) {
            java.util.Arrays.fill(out, y * w, (y + 1) * w, bgRow[y]); java.util.Arrays.fill(zb, y * w, (y + 1) * w, 0f)
            java.util.Arrays.fill(mask, y * w, (y + 1) * w, 0f); java.util.Arrays.fill(top, y * w, (y + 1) * w, false)
        }
        for (t in 0 until sc.nTri) if (tvis[t].toInt() != 0 && sc.triMat[t].toInt() == 2)
            fillTri(tsx, tsy, tiz, t * 3, tcol[t], 1f, ya, yb, out, if (sc.triNrm[t * 3 + 1] > 0.9) 1 else 0)
        for (k in 0 until nClip) if (cmat[k].toInt() == 2) fillTri(csx, csy, ciz, k * 3, ccol[k], 1f, ya, yb, out, if (ctop[k]) 1 else 0)
        for (t in 0 until sc.nDecal) if (evis[t]) fillDecal(t, ya, yb, out)
        for (t in 0 until sc.nTri) if (hvis[t]) maskTri(t, ya, yb)
        for (d in 0 until sc.nDot) if (hdvis[d]) maskDot(d, ya, yb)
        for (s in 0 until nSegAll) if (gvis[s]) maskLine(s, ya, yb)
    }

    /** 2: 그림자 가로 흐림(mask → mask2) */
    private fun blurH(ya: Int, yb: Int) {
        val r = blurR; val inv = 1f / (2 * r + 1)
        for (y in ya until yb) {
            val o = y * w
            var acc = 0f
            for (x in -r..r) acc += mask[o + x.coerceIn(0, w - 1)]
            for (x in 0 until w) {
                mask2[o + x] = acc * inv
                acc += mask[o + min(w - 1, x + r + 1)] - mask[o + max(0, x - r)]
            }
        }
    }

    /** 3: 그림자 세로 흐림 + 좌대 윗면 어둡게 */
    private fun blurVShade(ya: Int, yb: Int, out: IntArray) {
        if (ya >= yb) return
        val r = blurR; val inv = 1f / (2 * r + 1)
        val k = shadowK.toFloat()
        // 열마다 누적합을 한 줄씩 밀어 세로 흐림(줄 수만큼만 읽는다). 한 줄 전체를 같이 밀어 메모리를 차례로 읽는다
        val acc = FloatArray(w)
        for (d in -r..r) { val o = (ya + d).coerceIn(0, h - 1) * w; for (x in 0 until w) acc[x] += mask2[o + x] }
        for (y in ya until yb) {
            val o = y * w
            for (x in 0 until w) {
                val i = o + x
                if (!top[i]) continue
                val m = acc[x] * inv
                if (m <= 0.003f) continue
                val f = 1f - k * m
                val c = out[i]
                out[i] = 0xFF000000.toInt() or (((((c shr 16) and 255) * f).toInt()) shl 16) or (((((c shr 8) and 255) * f).toInt()) shl 8) or (((c and 255) * f).toInt())
            }
            val add = (y + r + 1).coerceIn(0, h - 1) * w; val sub = (y - r).coerceIn(0, h - 1) * w
            for (x in 0 until w) acc[x] += mask2[add + x] - mask2[sub + x]
        }
    }

    /** 4: 좌대 말고 나머지 */
    private fun objects(sc: ArtScene.Scene, ya: Int, yb: Int, out: IntArray) {
        if (ya >= yb) return
        for (t in 0 until sc.nTri) if (tvis[t].toInt() == 1 && sc.triMat[t].toInt() != 2) fillTri(tsx, tsy, tiz, t * 3, tcol[t], 1f, ya, yb, out, -1)
        for (k in 0 until nClip) if (cmat[k].toInt() != 2 && calpha[k] >= 1f) fillTri(csx, csy, ciz, k * 3, ccol[k], 1f, ya, yb, out, -1)
        for (d in 0 until sc.nDot) if (dvis[d]) drawDot(d, ya, yb, out)
        for (s in 0 until nSegAll) if (svis[s]) drawLine(s, ya, yb, out)
        for (t in 0 until sc.nTri) if (tvis[t].toInt() == 2) fillTri(tsx, tsy, tiz, t * 3, tcol[t], talpha[t], ya, yb, out, -1)
        for (k in 0 until nClip) if (cmat[k].toInt() != 2 && calpha[k] < 1f) fillTri(csx, csy, ciz, k * 3, ccol[k], calpha[k], ya, yb, out, -1)
    }

    /** setTop: 1 = 좌대 윗면으로 표시, 0 = 좌대 옆면(표시 지움), -1 = 그대로 */
    private fun fillTri(xs: FloatArray, ys: FloatArray, izs: FloatArray, o: Int, col: Int, alpha: Float, ya: Int, yb: Int, out: IntArray, setTop: Int) {
        val x0 = xs[o].toDouble(); val y0 = ys[o].toDouble(); val x1 = xs[o + 1].toDouble(); val y1 = ys[o + 1].toDouble()
        val x2 = xs[o + 2].toDouble(); val y2 = ys[o + 2].toDouble()
        val area = (x1 - x0) * (y2 - y0) - (x2 - x0) * (y1 - y0)
        if (abs(area) < 1e-9) return
        val xa = max(0, floor(min(x0, min(x1, x2)) - 0.5).toInt()); val xb = min(w - 1, ceil(max(x0, max(x1, x2)) - 0.5).toInt())
        val y0i = max(ya, floor(min(y0, min(y1, y2)) - 0.5).toInt()); val y1i = min(yb - 1, ceil(max(y0, max(y1, y2)) - 0.5).toInt())
        if (xa > xb || y0i > y1i) return
        val A0 = (y1 - y2) / area; val B0 = (x2 - x1) / area; val C0 = (x1 * y2 - x2 * y1) / area
        val A1 = (y2 - y0) / area; val B1 = (x0 - x2) / area; val C1 = (x2 * y0 - x0 * y2) / area
        val iz0 = izs[o].toDouble(); val iz1 = izs[o + 1].toDouble(); val iz2 = izs[o + 2].toDouble()
        val blend = alpha < 0.985f
        val cr = (col shr 16) and 255; val cg = (col shr 8) and 255; val cb = col and 255
        val ai = (alpha * 256).toInt()
        for (yy in y0i..y1i) {
            val py = yy + 0.5
            val px0 = xa + 0.5
            var w0 = A0 * px0 + B0 * py + C0
            var w1 = A1 * px0 + B1 * py + C1
            var i = yy * w + xa
            for (xx in xa..xb) {
                val w2 = 1.0 - w0 - w1
                if (w0 >= 0 && w1 >= 0 && w2 >= 0) {
                    val zz = (w0 * iz0 + w1 * iz1 + w2 * iz2).toFloat()
                    if (zz > zb[i]) {
                        if (!blend) {
                            zb[i] = zz; out[i] = col
                            if (setTop >= 0) top[i] = setTop == 1
                        } else {
                            val o2 = out[i]
                            val r = ((o2 shr 16) and 255) + ((cr - ((o2 shr 16) and 255)) * ai shr 8)
                            val g = ((o2 shr 8) and 255) + ((cg - ((o2 shr 8) and 255)) * ai shr 8)
                            val b = (o2 and 255) + ((cb - (o2 and 255)) * ai shr 8)
                            out[i] = 0xFF000000.toInt() or (r shl 16) or (g shl 8) or b
                        }
                    }
                }
                w0 += A0; w1 += A1; i++
            }
        }
    }

    /** 바닥 캔버스 그림 한 조각: 좌대 윗면으로 표시된 화소에만 칠한다(구조물 뒤·좌대 밖은 저절로 가려짐) */
    private fun fillDecal(t: Int, ya: Int, yb: Int, out: IntArray) {
        val o = t * 3
        val x0 = esx[o].toDouble(); val y0 = esy[o].toDouble(); val x1 = esx[o + 1].toDouble(); val y1 = esy[o + 1].toDouble()
        val x2 = esx[o + 2].toDouble(); val y2 = esy[o + 2].toDouble()
        val area = (x1 - x0) * (y2 - y0) - (x2 - x0) * (y1 - y0)
        if (abs(area) < 1e-9) return
        val xa = max(0, floor(min(x0, min(x1, x2)) - 0.5).toInt()); val xb = min(w - 1, ceil(max(x0, max(x1, x2)) - 0.5).toInt())
        val y0i = max(ya, floor(min(y0, min(y1, y2)) - 0.5).toInt()); val y1i = min(yb - 1, ceil(max(y0, max(y1, y2)) - 0.5).toInt())
        if (xa > xb || y0i > y1i) return
        val A0 = (y1 - y2) / area; val B0 = (x2 - x1) / area; val C0 = (x1 * y2 - x2 * y1) / area
        val A1 = (y2 - y0) / area; val B1 = (x0 - x2) / area; val C1 = (x2 * y0 - x0 * y2) / area
        val col = ecol[t]
        for (yy in y0i..y1i) {
            val py = yy + 0.5
            var w0 = A0 * (xa + 0.5) + B0 * py + C0
            var w1 = A1 * (xa + 0.5) + B1 * py + C1
            var i = yy * w + xa
            for (xx in xa..xb) {
                if (w0 >= 0 && w1 >= 0 && 1.0 - w0 - w1 >= 0 && top[i]) out[i] = col
                w0 += A0; w1 += A1; i++
            }
        }
    }

    private fun maskDot(d: Int, ya: Int, yb: Int) {
        val cx = hdx[d].toDouble(); val cy = hdy[d].toDouble(); val r = hdr[d].toDouble()
        val xa = max(0, floor(cx - r - 1).toInt()); val xb = min(w - 1, ceil(cx + r + 1).toInt())
        val y0 = max(ya, floor(cy - r - 1).toInt()); val y1 = min(yb - 1, ceil(cy + r + 1).toInt())
        for (yy in y0..y1) for (xx in xa..xb) {
            val dd = sqrt((xx + 0.5 - cx) * (xx + 0.5 - cx) + (yy + 0.5 - cy) * (yy + 0.5 - cy))
            val cov = (r + 0.5 - dd).coerceIn(0.0, 1.0).toFloat()
            val i = yy * w + xx
            if (cov > mask[i]) mask[i] = cov
        }
    }

    private fun maskTri(t: Int, ya: Int, yb: Int) {
        val o = t * 3
        val x0 = hsx[o].toDouble(); val y0 = hsy[o].toDouble(); val x1 = hsx[o + 1].toDouble(); val y1 = hsy[o + 1].toDouble()
        val x2 = hsx[o + 2].toDouble(); val y2 = hsy[o + 2].toDouble()
        val area = (x1 - x0) * (y2 - y0) - (x2 - x0) * (y1 - y0)
        if (abs(area) < 1e-9) return
        val xa = max(0, floor(min(x0, min(x1, x2)) - 0.5).toInt()); val xb = min(w - 1, ceil(max(x0, max(x1, x2)) - 0.5).toInt())
        val y0i = max(ya, floor(min(y0, min(y1, y2)) - 0.5).toInt()); val y1i = min(yb - 1, ceil(max(y0, max(y1, y2)) - 0.5).toInt())
        if (xa > xb || y0i > y1i) return
        val A0 = (y1 - y2) / area; val B0 = (x2 - x1) / area; val C0 = (x1 * y2 - x2 * y1) / area
        val A1 = (y2 - y0) / area; val B1 = (x0 - x2) / area; val C1 = (x2 * y0 - x0 * y2) / area
        for (yy in y0i..y1i) {
            val py = yy + 0.5
            var w0 = A0 * (xa + 0.5) + B0 * py + C0
            var w1 = A1 * (xa + 0.5) + B1 * py + C1
            var i = yy * w + xa
            for (xx in xa..xb) {
                if (w0 >= 0 && w1 >= 0 && 1.0 - w0 - w1 >= 0) mask[i] = 1f
                w0 += A0; w1 += A1; i++
            }
        }
    }

    private fun maskLine(s: Int, ya: Int, yb: Int) {
        val x0 = gx0[s].toDouble(); val y0 = gy0[s].toDouble(); val x1 = gx1[s].toDouble(); val y1 = gy1[s].toDouble()
        val hw0 = gw0[s] / 2.0; val hw1 = gw1[s] / 2.0
        val pad = max(hw0, hw1) + 1.5
        val xs = max(0, floor(min(x0, x1) - pad).toInt()); val xe = min(w - 1, ceil(max(x0, x1) + pad).toInt())
        val ys = max(ya, floor(min(y0, y1) - pad).toInt()); val ye = min(yb - 1, ceil(max(y0, y1) + pad).toInt())
        if (xs > xe || ys > ye) return
        val dx = x1 - x0; val dy = y1 - y0
        val l2 = dx * dx + dy * dy
        if (l2 < 0.25) return
        // 짧은 선분만 화면 상자 안에서 다 훑는다(그림자 선은 대개 짧다). 너무 길면 건너뛴다
        if ((xe - xs + 1).toLong() * (ye - ys + 1) > 400_000L) return
        for (yy in ys..ye) for (xx in xs..xe) {
            val px = xx + 0.5 - x0; val py = yy + 0.5 - y0
            val t = ((px * dx + py * dy) / l2).coerceIn(0.0, 1.0)
            val ex = px - dx * t; val ey = py - dy * t
            val d = sqrt(ex * ex + ey * ey)
            val hwv = hw0 + (hw1 - hw0) * t
            val cov = (hwv + 0.5 - d).coerceIn(0.0, 1.0).toFloat()
            val i = yy * w + xx
            if (cov > mask[i]) mask[i] = cov
        }
    }

    private fun drawDot(d: Int, ya: Int, yb: Int, out: IntArray) {
        val mx = dmx[d].toDouble(); val my = dmy[d].toDouble(); val mr = dmr[d].toDouble()
        val xa = max(0, floor(mx - mr - 1).toInt()); val xb = min(w - 1, ceil(mx + mr + 1).toInt())
        val y0 = max(ya, floor(my - mr - 1).toInt()); val y1 = min(yb - 1, ceil(my + mr + 1).toInt())
        if (xa > xb || y0 > y1) return
        val dep = ddep[d].toDouble(); val big = drad[d].toDouble()
        val lr = dlin[d * 3]; val lg = dlin[d * 3 + 1]; val lb = dlin[d * 3 + 2]
        val fog = dfog[d].toDouble(); val a0 = dalpha[d]
        for (yy in y0..y1) for (xx in xa..xb) {
            val dx = xx + 0.5 - mx; val dy = yy + 0.5 - my
            val q = sqrt(dx * dx + dy * dy)
            val cov = (mr - q + 0.5).coerceIn(0.0, 1.0)
            if (cov <= 0) continue
            val qq = min(1.0, q / mr)
            val nz = sqrt(1 - qq * qq)
            val zz = (1.0 / (dep - big * nz)).toFloat()
            val i = yy * w + xx
            if (zz <= zb[i]) continue
            val ndl = max(0.0, (dx / mr) * lc[0] - (dy / mr) * lc[1] + nz * lc[2])
            val k = 0.5 + 0.6 * ndl
            val col = fogged(toSrgb(lr * k), toSrgb(lg * k), toSrgb(lb * k), fog)
            val a = cov * a0
            if (a > 0.985) { out[i] = col; zb[i] = zz } else { out[i] = blendPx(out[i], col, a); if (a > 0.6) zb[i] = zz }
        }
    }

    /** 굵기가 있는 부드러운 선(긴 축을 따라 한 칸씩) */
    private fun drawLine(s: Int, ya: Int, yb: Int, out: IntArray) {
        val x0 = sx0[s].toDouble(); val y0 = sy0[s].toDouble(); val x1 = sx1[s].toDouble(); val y1 = sy1[s].toDouble()
        val wa = sw0[s].toDouble(); val wb = sw1[s].toDouble()
        val pad = max(wa, wb) / 2 + 2
        if (max(y0, y1) + pad < ya || min(y0, y1) - pad > yb || max(x0, x1) + pad < 0 || min(x0, x1) - pad > w) return
        val dx = x1 - x0; val dy = y1 - y0
        val len = sqrt(dx * dx + dy * dy)
        val za = sz0[s].toDouble(); val zbv = sz1[s].toDouble()
        val col = scol[s]; val a0 = salpha[s].toDouble()
        if (len < 0.5) return
        val ux = dx / len; val uy = dy / len
        if (abs(dx) >= abs(dy)) {
            val cosA = abs(dx) / len
            val xs = max(0, floor(min(x0, x1) - pad).toInt()); val xe = min(w - 1, ceil(max(x0, x1) + pad).toInt())
            for (xx in xs..xe) {
                val px = xx + 0.5
                val t = ((px - x0) / dx).coerceIn(0.0, 1.0)
                val yc = y0 + dy * t
                val hw = (wa + (wb - wa) * t) / 2
                val ext = hw / cosA + 1.5
                val ys = max(ya, floor(yc - ext).toInt()); val ye = min(yb - 1, floor(yc + ext).toInt())
                if (ys > ye) continue
                val zz = (za + (zbv - za) * t).toFloat()
                for (yy in ys..ye) {
                    val rx = px - x0; val ry = yy + 0.5 - y0
                    plot(out, yy * w + xx, abs(-rx * uy + ry * ux), rx * ux + ry * uy, len, hw, zz, col, a0)
                }
            }
        } else {
            val sinA = abs(dy) / len
            val ys = max(ya, floor(min(y0, y1) - pad).toInt()); val ye = min(yb - 1, ceil(max(y0, y1) + pad).toInt())
            for (yy in ys..ye) {
                val py = yy + 0.5
                val t = ((py - y0) / dy).coerceIn(0.0, 1.0)
                val xc = x0 + dx * t
                val hw = (wa + (wb - wa) * t) / 2
                val ext = hw / sinA + 1.5
                val xs = max(0, floor(xc - ext).toInt()); val xe = min(w - 1, floor(xc + ext).toInt())
                if (xs > xe) continue
                val zz = (za + (zbv - za) * t).toFloat()
                for (xx in xs..xe) {
                    val rx = xx + 0.5 - x0; val ry = py - y0
                    plot(out, yy * w + xx, abs(-rx * uy + ry * ux), rx * ux + ry * uy, len, hw, zz, col, a0)
                }
            }
        }
    }

    private fun plot(out: IntArray, i: Int, perp: Double, along: Double, len: Double, hw: Double, zz: Float, col: Int, a0: Double) {
        var cov = if (hw >= 0.5) (hw + 0.5 - perp).coerceIn(0.0, 1.0) else (1 - perp).coerceIn(0.0, 1.0) * hw * 2
        cov *= (along + 0.5).coerceIn(0.0, 1.0) * (len - along + 0.5).coerceIn(0.0, 1.0)
        if (cov <= 0.004) return
        if (zz < zb[i] * 0.9995f) return
        val a = cov * a0
        if (a > 0.985) out[i] = col else out[i] = blendPx(out[i], col, a)
        if (a > 0.6) zb[i] = max(zb[i], zz)
    }

    // ------------------------------------------------------------------ 가장자리 다듬기(계단 줄이기). tmp = 다듬기 전 그림
    private fun softenBand(out: IntArray, ya: Int, yb: Int) {
        val src = tmp
        for (y in max(1, ya) until min(h - 1, yb)) {
            var i = y * w + 1
            for (x in 1 until w - 1) {
                val c = src[i]; val n = src[i - w]; val s = src[i + w]; val e = src[i + 1]; val wv = src[i - 1]
                val lc0 = luma(c); val ln = luma(n); val ls = luma(s); val le = luma(e); val lw = luma(wv)
                val mx = max(lc0, max(max(ln, ls), max(le, lw))); val mn = min(lc0, min(min(ln, ls), min(le, lw)))
                if (mx - mn > 26) {
                    val r = (((c shr 16) and 255) * 4 + ((n shr 16) and 255) + ((s shr 16) and 255) + ((e shr 16) and 255) + ((wv shr 16) and 255)) shr 3
                    val g = (((c shr 8) and 255) * 4 + ((n shr 8) and 255) + ((s shr 8) and 255) + ((e shr 8) and 255) + ((wv shr 8) and 255)) shr 3
                    val b = ((c and 255) * 4 + (n and 255) + (s and 255) + (e and 255) + (wv and 255)) shr 3
                    out[i] = 0xFF000000.toInt() or (r shl 16) or (g shl 8) or b
                }
                i++
            }
        }
    }

    private fun luma(c: Int) = (((c shr 16) and 255) * 2 + ((c shr 8) and 255) * 5 + (c and 255)) shr 3

    private fun fogged(r: Int, g: Int, b: Int, fog: Double): Int {
        val rr = (r + (fogR - r) * fog).toInt(); val gg = (g + (fogG - g) * fog).toInt(); val bb = (b + (fogB - b) * fog).toInt()
        return 0xFF000000.toInt() or (rr shl 16) or (gg shl 8) or bb
    }

    companion object {
        const val NEAR = 0.1
        private val LIN_TO_SRGB = IntArray(4097) { val c = it / 4096.0; Math.rint(255 * (if (c <= 0.0031308) c * 12.92 else 1.055 * Math.pow(c, 1 / 2.4) - 0.055)).toInt().coerceIn(0, 255) }
        internal fun toSrgb(l: Double): Int = LIN_TO_SRGB[(l.coerceIn(0.0, 1.0) * 4096).toInt()]
        internal fun toSrgb(l: Float): Int = LIN_TO_SRGB[(l.coerceIn(0f, 1f) * 4096).toInt()]
        fun smooth(a: Double, b: Double, x: Double): Double { val t = ((x - a) / (b - a)).coerceIn(0.0, 1.0); return t * t * (3 - 2 * t) }
        private fun dist3(p: DoubleArray, x: Double, y: Double, z: Double) = sqrt((p[0] - x) * (p[0] - x) + (p[1] - y) * (p[1] - y) + (p[2] - z) * (p[2] - z))

        /** 선분 a→b 와 점의 거리 */
        fun segPointDist(a: DoubleArray, b: DoubleArray, x: Double, y: Double, z: Double): Double {
            val ex = b[0] - a[0]; val ey = b[1] - a[1]; val ez = b[2] - a[2]
            val l2 = ex * ex + ey * ey + ez * ez
            val t = if (l2 > 1e-12) (((x - a[0]) * ex + (y - a[1]) * ey + (z - a[2]) * ez) / l2).coerceIn(0.0, 1.0) else 0.0
            val qx = a[0] + ex * t - x; val qy = a[1] + ey * t - y; val qz = a[2] + ez * t - z
            return sqrt(qx * qx + qy * qy + qz * qz)
        }

        fun blendPx(o: Int, c: Int, a: Double): Int {
            val ai = (a * 256).toInt().coerceIn(0, 256)
            val r = ((o shr 16) and 255) + ((((c shr 16) and 255) - ((o shr 16) and 255)) * ai shr 8)
            val g = ((o shr 8) and 255) + ((((c shr 8) and 255) - ((o shr 8) and 255)) * ai shr 8)
            val b = (o and 255) + (((c and 255) - (o and 255)) * ai shr 8)
            return 0xFF000000.toInt() or (r shl 16) or (g shl 8) or b
        }

        /** 글자 그림(ARGB, 알파 포함)을 out의 (ox, oy)에 alpha만큼 얹는다 */
        fun overlay(out: IntArray, w: Int, h: Int, ov: IntArray, ow: Int, oh: Int, ox: Int, oy: Int, alpha: Double) {
            if (alpha <= 0.004) return
            for (y in 0 until oh) {
                val yy = oy + y
                if (yy < 0 || yy >= h) continue
                for (x in 0 until ow) {
                    val xx = ox + x
                    if (xx < 0 || xx >= w) continue
                    val c = ov[y * ow + x]
                    val a = ((c ushr 24) / 255.0) * alpha
                    if (a > 0.004) out[yy * w + xx] = blendPx(out[yy * w + xx], c, a)
                }
            }
        }

        /** 맨 아래 가는 진행 선 */
        fun hairline(out: IntArray, w: Int, h: Int, u: Double, rgb: Int, alpha: Double, thick: Int = 2) {
            if (alpha <= 0.004) return
            val xe = (w * u.coerceIn(0.0, 1.0)).toInt()
            for (y in h - thick until h) for (x in 0 until xe) out[y * w + x] = blendPx(out[y * w + x], rgb, alpha)
        }
    }
}
