package com.walkrawing.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class VideoPlanTest {
    @Test fun frameCountAndProgress() {
        val p = VideoPlan.plan(44100 * 120, 24)
        assertEquals(2880, p.frames); assertEquals(120.0, p.seconds, 1e-9)
        assertEquals(0.0, VideoPlan.progress(0, p.frames), 0.0)
        assertEquals(1.0, VideoPlan.progress(p.frames - 1, p.frames), 0.0)
        // 곡이 프레임 길이로 나누어떨어지지 않아도 마지막 프레임까지 소리가 전부 들어간다
        val q = VideoPlan.plan(44100 * 10 + 123, 24)
        assertEquals(241, q.frames)
        assertEquals(44100 * 10 + 123, VideoPlan.audioUpTo(q.frames - 1, q.frames, 24, 44100 * 10 + 123))
        var prev = 0
        for (i in 0 until q.frames) { val a = VideoPlan.audioUpTo(i, q.frames, 24, 44100 * 10 + 123); assertTrue(a >= prev); prev = a }
        assertEquals(41_666L, VideoPlan.ptsUs(1, 24))
    }

    @Test fun infoText() = assertEquals("419 m · 5분 48초", VideoPlan.info(419.26, 348.0))

    private fun planes(w: Int, h: Int): Triple<VideoPlan.Plane, VideoPlan.Plane, VideoPlan.Plane> {
        // I420: Y(w*h) → U(w/2*h/2) → V(...)  한 버퍼
        val buf = ByteBuffer.allocate(w * h * 3 / 2)
        val y = VideoPlan.Plane(buf.duplicate().also { it.position(0) }.slice(), w, 1)
        val u = VideoPlan.Plane(buf.duplicate().also { it.position(w * h) }.slice(), w / 2, 1)
        val v = VideoPlan.Plane(buf.duplicate().also { it.position(w * h + w * h / 4) }.slice(), w / 2, 1)
        return Triple(y, u, v)
    }

    @Test fun yuvKnownColors() {
        val w = 4; val h = 4
        fun yuv(argb: Int): Triple<Int, Int, Int> {
            val (y, u, v) = planes(w, h)
            VideoPlan.argbToYuv(IntArray(w * h) { argb }, w, h, y, u, v)
            return Triple(y.buf.get(0).toInt() and 255, u.buf.get(0).toInt() and 255, v.buf.get(0).toInt() and 255)
        }
        assertEquals(Triple(235, 128, 128), yuv(0xFFFFFFFF.toInt()))   // 흰색
        assertEquals(Triple(16, 128, 128), yuv(0xFF000000.toInt()))    // 검정
        assertEquals(Triple(82, 90, 240), yuv(0xFFFF0000.toInt()))     // 빨강(BT.601)
        assertEquals(Triple(41, 240, 110), yuv(0xFF0000FF.toInt()))    // 파랑
    }

    @Test fun yuvSemiPlanarStride() {
        // NV12: U·V가 한 버퍼에서 번갈아(화소 간격 2), 줄 간격이 가로보다 클 수 있다
        val w = 4; val h = 4; val stride = 8
        val yb = ByteBuffer.allocate(stride * h); val uvb = ByteBuffer.allocate(stride * h / 2)
        val v = VideoPlan.Plane(uvb.duplicate().also { it.position(1) }.slice(), stride, 2)
        val u = VideoPlan.Plane(uvb, stride, 2)
        VideoPlan.argbToYuv(IntArray(w * h) { 0xFFFF0000.toInt() }, w, h, VideoPlan.Plane(yb, stride, 1), u, v)
        assertEquals(82, yb.get(stride * 3 + 3).toInt() and 255)
        assertEquals(90, uvb.get(0).toInt() and 255); assertEquals(240, uvb.get(1).toInt() and 255)
        assertEquals(90, uvb.get(stride + 2).toInt() and 255); assertEquals(240, uvb.get(stride + 3).toInt() and 255)
    }
}
