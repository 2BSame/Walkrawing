package com.walkrawing.recorder.core

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * 폰의 방향 한 시점: 사원수(qx, qy, qz, qw)와 roll·pitch·yaw(라디안).
 *
 * 각도는 안드로이드 SensorManager.getRotationMatrixFromVector + getOrientation과 같은 공식이다.
 *  - yaw   = getOrientation()[0] (방위각, 회전 벡터 센서면 자북 기준)
 *  - pitch = getOrientation()[1]
 *  - roll  = getOrientation()[2]
 * Sensor Logger Orientation.csv의 roll·pitch·yaw와 같다(실제 기록 10:11의 값과 소수 넷째 자리까지 맞춰 봄).
 * 안드로이드 API를 쓰지 않고 직접 계산해서 JVM 단위 테스트로 확인할 수 있다.
 */
data class Orientation(
    val qx: Float,
    val qy: Float,
    val qz: Float,
    val qw: Float,
    val roll: Float,
    val pitch: Float,
    val yaw: Float,
) {
    companion object {
        /** 회전 벡터 센서 값(x, y, z[, w[, 정확도]])에서 만든다. w가 없으면 단위 사원수가 되게 계산한다. */
        fun fromRotationVector(values: FloatArray): Orientation {
            val x = values[0].toDouble()
            val y = values[1].toDouble()
            val z = values[2].toDouble()
            val w = if (values.size >= 4) {
                values[3].toDouble()
            } else {
                val t = 1.0 - x * x - y * y - z * z
                if (t > 0.0) sqrt(t) else 0.0
            }
            // 회전 행렬 중 각도 계산에 필요한 칸만 (getRotationMatrixFromVector의 R[1], R[4], R[6], R[7], R[8])
            val r1 = 2 * x * y - 2 * z * w
            val r4 = 1 - 2 * x * x - 2 * z * z
            val r6 = 2 * x * z - 2 * y * w
            val r7 = 2 * y * z + 2 * x * w
            val r8 = 1 - 2 * x * x - 2 * y * y
            return Orientation(
                qx = x.toFloat(), qy = y.toFloat(), qz = z.toFloat(), qw = w.toFloat(),
                roll = atan2(-r6, r8).toFloat(),
                pitch = asin((-r7).coerceIn(-1.0, 1.0)).toFloat(),
                yaw = atan2(r1, r4).toFloat(),
            )
        }
    }
}
