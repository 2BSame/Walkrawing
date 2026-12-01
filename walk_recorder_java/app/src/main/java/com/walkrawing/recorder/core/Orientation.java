package com.walkrawing.recorder.core;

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
public final class Orientation {
    private final float qx, qy, qz, qw, roll, pitch, yaw;

    public Orientation(float qx, float qy, float qz, float qw, float roll, float pitch, float yaw) {
        this.qx = qx; this.qy = qy; this.qz = qz; this.qw = qw;
        this.roll = roll; this.pitch = pitch; this.yaw = yaw;
    }

    public float getQx() { return qx; }
    public float getQy() { return qy; }
    public float getQz() { return qz; }
    public float getQw() { return qw; }
    public float getRoll() { return roll; }
    public float getPitch() { return pitch; }
    public float getYaw() { return yaw; }

    /** 회전 벡터 센서 값(x, y, z[, w[, 정확도]])에서 만든다. w가 없으면 단위 사원수가 되게 계산한다. */
    public static Orientation fromRotationVector(float[] values) {
        double x = values[0];
        double y = values[1];
        double z = values[2];
        double w;
        if (values.length >= 4) {
            w = values[3];
        } else {
            double t = 1.0 - x * x - y * y - z * z;
            w = t > 0.0 ? Math.sqrt(t) : 0.0;
        }
        // 회전 행렬 중 각도 계산에 필요한 칸만 (getRotationMatrixFromVector의 R[1], R[4], R[6], R[7], R[8])
        double r1 = 2 * x * y - 2 * z * w;
        double r4 = 1 - 2 * x * x - 2 * z * z;
        double r6 = 2 * x * z - 2 * y * w;
        double r7 = 2 * y * z + 2 * x * w;
        double r8 = 1 - 2 * x * x - 2 * y * y;
        return new Orientation((float) x, (float) y, (float) z, (float) w,
            (float) Math.atan2(-r6, r8),
            (float) Math.asin(Math.max(-1.0, Math.min(1.0, -r7))),
            (float) Math.atan2(r1, r4));
    }
}
