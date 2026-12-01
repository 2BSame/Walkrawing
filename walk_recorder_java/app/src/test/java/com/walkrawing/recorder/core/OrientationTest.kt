package com.walkrawing.recorder.core

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class OrientationTest {

    private val eps = 1e-5f

    @Test
    fun identityIsZeroAngles() {
        val o = Orientation.fromRotationVector(floatArrayOf(0f, 0f, 0f, 1f))
        assertEquals(0f, o.roll, eps)
        assertEquals(0f, o.pitch, eps)
        assertEquals(0f, o.yaw, eps)
        assertEquals(1f, o.qw, eps)
    }

    @Test
    fun matchesSensorLoggerRecording() {
        // 실제 Sensor Logger 기록(10:11) Orientation.csv 첫 줄: qz,qy,qx,qw,roll,pitch,yaw
        val o = Orientation.fromRotationVector(floatArrayOf(
            0.2050347626209259f, 0.07878395915031433f, 0.11122635006904602f, 0.9692174792289734f))
        assertEquals(0.11799512058496475f, o.roll, eps)
        assertEquals(-0.42791229486465454f, o.pitch, eps)
        assertEquals(-0.2028515785932541f, o.yaw, eps)
    }

    @Test
    fun missingWIsComputed() {
        // 안드로이드 4.2 이전처럼 x, y, z만 오는 경우: w = sqrt(1 - x² - y² - z²)
        val four = Orientation.fromRotationVector(floatArrayOf(0.2050347f, 0.0787840f, 0.1112264f, 0.9692175f))
        val three = Orientation.fromRotationVector(floatArrayOf(0.2050347f, 0.0787840f, 0.1112264f))
        assertEquals(four.qw, three.qw, 1e-4f)
        assertEquals(four.yaw, three.yaw, 1e-4f)
    }

    @Test
    fun turningAroundVerticalAxisChangesYawOnly() {
        // 폰을 바닥에 놓고 z축(위쪽)으로 90도 돌린 것. 안드로이드 방위각은 이 방향이 -90도다.
        val half = PI / 4
        val o = Orientation.fromRotationVector(floatArrayOf(0f, 0f, sin(half).toFloat(), cos(half).toFloat(), 0f))
        assertEquals(0f, o.roll, eps)
        assertEquals(0f, o.pitch, eps)
        assertEquals((-PI / 2).toFloat(), o.yaw, eps)
    }
}
