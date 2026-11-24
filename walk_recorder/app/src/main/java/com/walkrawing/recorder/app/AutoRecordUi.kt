package com.walkrawing.recorder.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.Spinner
import androidx.core.content.ContextCompat
import com.walkrawing.recorder.AutoRecord
import com.walkrawing.recorder.RecorderConfig
import com.walkrawing.recorder.RecorderStatus

/**
 * 자동 걸음 기록 켜기/끄기 상자(설정 화면, 만들기 > 걸음 기록). 2026-11-24 사용자 지시:
 * 켜 두면 백그라운드에서 기다리다가 폰을 들고 밖에서 걸으면 1시간 기록, 그때도 걸으면 1시간 더,
 * 정해 둔 시간(5·7·10분) 움직이지 않으면 멈춘다.
 */
fun autoRecordBox(act: AppActivity): View = vbox(act, padDp = 16, gapDp = 10) {
    background = round(C.PANEL, 14f, act, C.LINE)
    add(text(act, "자동 걸음 기록", 15f, C.ACCENT2, bold = true))
    add(hint(act, "켜 두면 앱을 닫아도 뒤에서 기다리다가, 폰을 들고 밖에 나가 걷기 시작하면 저절로 기록합니다. " +
        "1시간 기록하고, 그때도 걷고 있으면 1시간씩 더 기록합니다. 정해 둔 시간 동안 움직이지 않으면 멈추고 다시 기다립니다. " +
        "켜져 있는 동안 알림이 떠 있습니다."))
    val on = AutoRecord.isOn(act)
    add(CheckBox(act).apply {
        text = "자동 걸음 기록 켜기"; setTextColor(C.TEXT); isChecked = on
        setOnCheckedChangeListener { _, v ->
            if (v) {
                val missing = autoPermissions().filter { ContextCompat.checkSelfPermission(act, it) != PackageManager.PERMISSION_GRANTED }
                if (missing.isEmpty()) { AutoRecord.turnOn(act); act.redraw() }
                else act.requestPerms(missing.toTypedArray()) { granted ->
                    // 위치가 없어도 켤 수는 있다(밖인지 확인 없이 걷기만으로 시작). 걸음(신체 활동)이 없으면 알아챌 수 없다
                    AutoRecord.turnOn(act)
                    if (!granted.getOrDefault(Manifest.permission.ACTIVITY_RECOGNITION, true))
                        act.toast("신체 활동 권한이 없으면 걷기를 알아챌 수 없습니다. 휴대폰 설정 > 앱 > Walkrawing > 권한에서 허용해 주세요.")
                    act.redraw()
                }
            } else { AutoRecord.turnOff(act); act.redraw() }
        }
    })
    add(hbox(act, 8) {
        add(text(act, "움직이지 않으면 멈추기", 14f), 0, -2, 1f)
        val choices = RecorderConfig.AUTO_IDLE_CHOICES_MIN
        add(Spinner(act).apply {
            adapter = ArrayAdapter(act, android.R.layout.simple_spinner_dropdown_item, choices.map { "${it}분" })
            setSelection(choices.indexOf(AutoRecord.idleMin(act)).coerceAtLeast(0), false)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    if (choices[pos] != AutoRecord.idleMin(act)) { AutoRecord.setIdleMin(act, choices[pos]); act.toast("다음 기록부터 ${choices[pos]}분으로 합니다.") }
                }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }, -2)
    })
    if (on) add(text(act, if (RecorderStatus.autoRunning) "지금: ${RecorderStatus.autoState.ifBlank { "기다리는 중" }}" else "지금: 시작하는 중…", 13f, C.OK))
    val pm = act.getSystemService(android.content.Context.POWER_SERVICE) as PowerManager
    if (on && !pm.isIgnoringBatteryOptimizations(act.packageName)) {
        add(hint(act, "배터리 최적화를 끄면 화면이 꺼져 있어도 더 잘 알아챕니다."))
        add(button(act, "배터리 최적화 끄기") {
            runCatching {
                act.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${act.packageName}")))
            }.onFailure { act.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        })
    }
}

/** 자동 걸음 기록에 필요한 권한: 위치(밖인지 확인·동선), 신체 활동(걸음), 알림 */
fun autoPermissions(): List<String> = buildList {
    add(Manifest.permission.ACCESS_FINE_LOCATION)
    add(Manifest.permission.ACCESS_COARSE_LOCATION)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(Manifest.permission.ACTIVITY_RECOGNITION)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
}
