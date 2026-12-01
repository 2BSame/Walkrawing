package com.walkrawing.engine

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.imageio.ImageIO

/**
 * Walk3D(걸음 3D 영상)가 파이썬 기준 구현(tools/video/walk3d_ref.py)과 같은 값·같은 그림을 내는지.
 * 기준값은 tools/video/make_golden.py. 파이썬 기준 구현은 원본 walk3d.html(three.js)과 compare_js.py로 따로 맞춰 두었다.
 */
class Walk3DGoldenTest {
    private val g = JSONObject(javaClass.classLoader!!.getResource("golden/walk3d.json")!!.readText())
    private fun arr(a: JSONArray) = DoubleArray(a.length()) { a.getDouble(it) }
    private val pts = g.getJSONArray("points").let { a -> List(a.length()) { a.getJSONArray(it).let { p -> Walk3D.PathPoint(p.getDouble(0), p.getDouble(1), p.getDouble(2)) } } }
    private val path = Walk3D.pathTo3D(pts)
    private val r = Walk3D.SIZE * Walk3D.RADIUS_RATIO

    private fun near(msg: String, exp: DoubleArray, got: DoubleArray, n: Int, tol: Double) {
        for (i in 0 until n) assertEquals("$msg[$i]", exp[i], got[i], tol)
    }

    @Test fun pathAndCurve() {
        assertEquals(g.getDouble("distanceM"), path.distanceM, 1e-9)
        assertEquals(g.getDouble("durationSec"), path.durationSec, 0.0)
        val v = g.getJSONArray("vecs")
        for (i in 0 until v.length()) near("vec$i", arr(v.getJSONArray(i)), path.vecs[i * 30], 3, 1e-9)
        val c = g.getJSONArray("curve")
        for (i in 0 until c.length()) near("curve$i", arr(c.getJSONArray(i)), path.curve.getPoint(i / 20.0), 3, 1e-9)
    }

    @Test fun tube() {
        for (shape in listOf("square", "circle")) {
            val e = g.getJSONObject(shape)
            val t = Walk3D.buildTube(path.curve, shape, r, 60)
            assertEquals(e.getInt("nverts"), t.pos.size / 3)
            assertEquals(e.getInt("ntris"), t.idx.size / 3)
            near("$shape pos", arr(e.getJSONArray("pos")), t.pos, 300, 1e-9)
            near("$shape col", arr(e.getJSONArray("col")), t.col, 12, 1e-9)
            near("$shape nrm", arr(e.getJSONArray("nrm")), t.nrmJs, 300, 1e-9)
            near("$shape nrmOut", arr(e.getJSONArray("nrmOut")), t.nrm, 300, 1e-9)
            near("$shape fn", arr(e.getJSONArray("fn")), t.fn, 150, 1e-9)
            val idx = e.getJSONArray("idx"); for (i in 0 until idx.length()) assertEquals(idx.getInt(i), t.idx[i])
        }
    }

    @Test fun cameraAndFrames() {
        val size = g.getJSONArray("size"); val w = size.getInt(0); val h = size.getInt(1)
        val cams = g.getJSONArray("cams")
        val cam = Walk3D.FlyCamera(path.curve)
        val square = Walk3D.buildTube(path.curve, "square", r, Walk3D.TUBE_SAMPLES)
        val circle = Walk3D.buildTube(path.curve, "circle", r, Walk3D.TUBE_SAMPLES)
        val rd = Walk3D.Renderer(w, h)
        val out = IntArray(w * h)
        val frames = g.getJSONObject("frames")
        for (i in 0 until cams.length()) {
            val c = cams.getJSONObject(i)
            val u = c.getDouble("u")
            cam.update(u, 1.0 / 30)
            near("eye$i", arr(c.getJSONArray("eye")), cam.pos, 3, 1e-8)
            near("target$i", arr(c.getJSONArray("target")), cam.target, 3, 1e-8)
            for ((key, tube) in listOf(i.toString() to square, "circle$i" to circle)) {
                val f = frames.optJSONObject(key) ?: continue
                rd.render(tube, path.curve, cam.pos, cam.target, u, out)
                val png = ImageIO.read(javaClass.classLoader!!.getResource("golden/" + f.getString("png")))
                assertEquals(w, png.width); assertEquals(h, png.height)
                var diff = 0
                for (y in 0 until h) for (x in 0 until w) if ((png.getRGB(x, y) and 0xFFFFFF) != (out[y * w + x] and 0xFFFFFF)) diff++
                println("[walk3d 프레임 $key] 삼각형 파이썬 ${f.getInt("tris")} / Kotlin ${rd.triangles}, 다른 화소 $diff / ${w * h}")
                assertEquals("$key 삼각형 수", f.getInt("tris"), rd.triangles)
                assertTrue("$key 화소 불일치 $diff", diff <= w * h * 0.002)
            }
        }
    }

    @Test fun mergeDay() {
        val a = listOf(Walk3D.PathPoint(1.0, 1.0, 5000.0), Walk3D.PathPoint(1.0, 1.001, 15000.0))
        val b = listOf(Walk3D.PathPoint(1.0, 1.002, 100000.0), Walk3D.PathPoint(1.0, 1.003, 110000.0))
        val m = Walk3D.mergeDay(listOf(a, b))
        assertEquals(listOf(0.0, 10000.0, 14000.0, 24000.0), m.map { it.tMs })
    }
}
