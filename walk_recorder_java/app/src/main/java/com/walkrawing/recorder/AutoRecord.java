package com.walkrawing.recorder;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 자동 걸음 기록 설정(켜짐·멈춤 기준). 앱을 다시 열어도 남도록 저장한다.
 * 실제 동작은 RecordingService(ACTION_AUTO_ON / ACTION_AUTO_OFF)가 한다.
 */
public final class AutoRecord {
    private AutoRecord() {}

    private static SharedPreferences p(Context ctx) {
        return ctx.getSharedPreferences("auto_record", Context.MODE_PRIVATE);
    }

    public static boolean isOn(Context ctx) { return p(ctx).getBoolean("on", false); }

    public static void setOn(Context ctx, boolean on) { p(ctx).edit().putBoolean("on", on).apply(); }

    /** 움직이지 않으면 멈추는 시간(분) */
    public static int idleMin(Context ctx) {
        int v = p(ctx).getInt("idle_min", RecorderConfig.AUTO_IDLE_DEFAULT_MIN);
        return RecorderConfig.AUTO_IDLE_CHOICES_MIN.contains(v) ? v : RecorderConfig.AUTO_IDLE_DEFAULT_MIN;
    }

    public static void setIdleMin(Context ctx, int min) { p(ctx).edit().putInt("idle_min", min).apply(); }

    /** 켜기: 설정을 저장하고 서비스를 기다림 상태로 띄운다. 권한은 부르는 쪽(화면)이 먼저 받는다 */
    public static void turnOn(Context ctx) { setOn(ctx, true); RecordingService.autoOn(ctx); }

    public static void turnOff(Context ctx) { setOn(ctx, false); RecordingService.autoOff(ctx); }
}
