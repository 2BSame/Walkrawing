package com.walkrawing.recorder

import android.content.Context

/**
 * 자동 걸음 기록 설정(켜짐·멈춤 기준). 앱을 다시 열어도 남도록 저장한다.
 * 실제 동작은 RecordingService(ACTION_AUTO_ON / ACTION_AUTO_OFF)가 한다.
 */
object AutoRecord {
    private fun p(ctx: Context) = ctx.getSharedPreferences("auto_record", Context.MODE_PRIVATE)

    fun isOn(ctx: Context) = p(ctx).getBoolean("on", false)
    fun setOn(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("on", on).apply()

    /** 움직이지 않으면 멈추는 시간(분) */
    fun idleMin(ctx: Context) = p(ctx).getInt("idle_min", RecorderConfig.AUTO_IDLE_DEFAULT_MIN)
        .let { if (it in RecorderConfig.AUTO_IDLE_CHOICES_MIN) it else RecorderConfig.AUTO_IDLE_DEFAULT_MIN }
    fun setIdleMin(ctx: Context, min: Int) = p(ctx).edit().putInt("idle_min", min).apply()

    /** 켜기: 설정을 저장하고 서비스를 기다림 상태로 띄운다. 권한은 부르는 쪽(화면)이 먼저 받는다 */
    fun turnOn(ctx: Context) { setOn(ctx, true); RecordingService.autoOn(ctx) }
    fun turnOff(ctx: Context) { setOn(ctx, false); RecordingService.autoOff(ctx) }
}
