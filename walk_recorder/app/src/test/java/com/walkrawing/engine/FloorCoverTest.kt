package com.walkrawing.engine

import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 3D 작품 → 앨범 표지(2026-11-30): 바로 위에서 내려다본 좌대(바닥)가 정사각 표지에 딱 맞는지.
 * Sculpture3DActivity.snapshotFloor와 같은 카메라로 그려, 네 모서리·네 변 가운데가 모두 바닥(배경색이 아님)인지 본다.
 * 그림은 build/art_preview/floor_cover_*.png.
 */
class FloorCoverTest {
    private fun demoPath(): Walk3D.Path {
        val way = listOf(0 to 0, 100 to 0, 100 to 60, 40 to 60, 40 to 140, 160 to 140, 160 to 40)
        val lat0 = 36.5684; val lon0 = 128.7294
        val pts = ArrayList<Walk3D.PathPoint>(); var t = 0.0
        fun push(x: Double, y: Double) { pts += Walk3D.PathPoint(lat0 + y / 110540, lon0 + x / (111320 * cos(lat0 * PI / 180)), t); t += 1000 }
        for (i in 0 until way.size - 1) {
            val (x0, y0) = way[i]; val (x1, y1) = way[i + 1]
            val n = Math.round(Math.hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()) / 1.3).toInt()
            for (s in 0 until n) push(x0 + (x1 - x0) * s.toDouble() / n, y0 + (y1 - y0) * s.toDouble() / n)
            if (i == 1 || i == 3) repeat(40) { push(x1.toDouble(), y1.toDouble()) }
        }
        push(way.last().first.toDouble(), way.last().second.toDouble())
        return Walk3D.pathTo3D(pts)
    }

    private fun clips() = List(5) { k ->
        ArtScene.Clip((k + 0.5) / 5, 1.1, 1.0 + k * 0.3, Array(GaitClips.POINTS) { i ->
            val a = 2 * PI * i / GaitClips.POINTS; doubleArrayOf(0.6 * sin(2 * a + k), cos(a), 0.4 * sin(3 * a + 0.5 * k))
        })
    }

    /** snapshotFloor와 같은 카메라: 좌대 윗면의 짧은 변이 화면에 딱 맞게, 바로 위에서 */
    private fun floorCam(sc: ArtScene.Scene): ArtRenderer.Cam {
        var x0 = Double.MAX_VALUE; var x1 = -Double.MAX_VALUE; var z0 = Double.MAX_VALUE; var z1 = -Double.MAX_VALUE
        val p = sc.triPos
        for (t in 0 until sc.nTri) {
            if (sc.triMat[t].toInt() != 2) continue
            for (v in 0..2) { val o = t * 9 + v * 3; if (kotlin.math.abs(p[o + 1]) > 1e-6) continue
                x0 = minOf(x0, p[o]); x1 = maxOf(x1, p[o]); z0 = minOf(z0, p[o + 2]); z1 = maxOf(z1, p[o + 2]) }
        }
        val half = minOf(x1 - x0, z1 - z0) / 2; val fov = 24.0
        val h = half / tan(Math.toRadians(fov) / 2)
        return ArtRenderer.Cam(doubleArrayOf((x0 + x1) / 2, h, (z0 + z1) / 2), doubleArrayOf((x0 + x1) / 2, 0.0, (z0 + z1) / 2), fov)
    }

    @Test fun floorFillsCover() {
        val out = File("build/art_preview").apply { mkdirs() }
        val n = 400
        for ((pal, seed) in listOf("wall" to 7L, "night" to 11L, "paper" to 3L)) {
            val p = demoPath()
            val sc = ArtScene.compose(ArtScene.Input(p.vecs, clips(), seed, pal, "square", p.durationSec, p.distanceM))
            val px = IntArray(n * n)
            ArtRenderer(n, n, threads = 4).use { it.render(sc, floorCam(sc), 0.0, 0.0, ArtRenderer.Fx(), px) }
            val img = BufferedImage(n, n, BufferedImage.TYPE_INT_RGB).apply { setRGB(0, 0, n, n, px, 0, n) }
            ImageIO.write(img, "png", File(out, "floor_cover_$pal.png"))
            val bg = sc.palette.bg and 0xFFFFFF
            for ((x, y) in listOf(1 to 1, n - 2 to 1, 1 to n - 2, n - 2 to n - 2, n / 2 to 1, n / 2 to n - 2, 1 to n / 2, n - 2 to n / 2)) {
                val c = px[y * n + x] and 0xFFFFFF
                val d = listOf(16, 8, 0).sumOf { s -> kotlin.math.abs(((c shr s) and 255) - ((bg shr s) and 255)) }
                assertTrue("$pal ($x,$y): 바닥이 아니라 배경이 보임", d > 12)
            }
        }
    }
}
