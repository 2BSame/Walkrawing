package com.walkrawing.engine

import java.nio.ByteBuffer
import kotlin.math.ceil

/**
 * 영상 만들기의 계산 부분(안드로이드 없이 JVM에서 시험한다): 프레임 수·진행도·소리 나눔, 화면 글자, ARGB → YUV420 변환.
 * 소리(곡)가 영상 길이를 정한다: 영상 길이 = 곡 길이, 따라가기 카메라가 걸음 경로 전체를 그 시간에 지난다.
 */
object VideoPlan {
    const val AUDIO_RATE = 44100

    class Plan(val fps: Int, val frames: Int, val seconds: Double)

    /** 곡 표본 수(채널당)와 fps로 프레임 수. 마지막 프레임까지 소리가 다 들어가게 올림 */
    fun plan(samplesPerChannel: Int, fps: Int): Plan {
        val sec = samplesPerChannel.toDouble() / AUDIO_RATE
        return Plan(fps, maxOf(2, ceil(sec * fps).toInt()), sec)
    }

    /** i번째 프레임의 경로 진행도(0~1): 첫 프레임 0, 마지막 프레임 1 */
    fun progress(i: Int, frames: Int): Double = if (frames > 1) i.toDouble() / (frames - 1) else 0.0

    fun ptsUs(i: Int, fps: Int): Long = i * 1_000_000L / fps

    /** i번째 프레임을 넣을 때까지 인코더에 넣어 둘 소리 표본 수(채널당). 마지막 프레임에서는 전부 */
    fun audioUpTo(i: Int, frames: Int, fps: Int, total: Int): Int =
        if (i >= frames - 1) total else minOf(total.toLong(), (i + 1) * AUDIO_RATE.toLong() / fps).toInt()

    /** 화면 왼쪽 위 글자: "419 m · 5분 48초" */
    fun info(distanceM: Double, durationSec: Double): String {
        val mm = (durationSec / 60).toInt(); val ss = Math.round(durationSec % 60).toInt()
        return "${Math.round(distanceM)} m · ${mm}분 ${"%02d".format(ss)}초"
    }

    /**
     * ARGB(w*h) → YUV420(BT.601, 제한 범위). 평면은 안드로이드 Image 의 plane 처럼 (버퍼, 줄 간격, 화소 간격)으로 받는다
     * (planar I420 이면 화소 간격 1, semi-planar NV12 이면 U·V 가 같은 버퍼에서 2칸 간격).
     */
    class Plane(val buf: ByteBuffer, val rowStride: Int, val pixelStride: Int)

    fun argbToYuv(argb: IntArray, w: Int, h: Int, y: Plane, u: Plane, v: Plane) {
        for (j in 0 until h) for (i in 0 until w) {
            val c = argb[j * w + i]
            val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
            y.buf.put(j * y.rowStride + i * y.pixelStride, (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).toByte())
        }
        for (j in 0 until h / 2) for (i in 0 until w / 2) {
            var r = 0; var g = 0; var b = 0
            for (dy in 0..1) for (dx in 0..1) {
                val c = argb[(2 * j + dy) * w + 2 * i + dx]
                r += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; b += c and 0xFF
            }
            r = (r + 2) shr 2; g = (g + 2) shr 2; b = (b + 2) shr 2
            u.buf.put(j * u.rowStride + i * u.pixelStride, (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).toByte())
            v.buf.put(j * v.rowStride + i * v.pixelStride, (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).toByte())
        }
    }
}
