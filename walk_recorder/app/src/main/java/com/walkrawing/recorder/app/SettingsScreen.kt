package com.walkrawing.recorder.app

import android.view.View
import com.walkrawing.recorder.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 설정(홈 오른쪽 위 톱니바퀴 → 서랍): 자동 걸음 기록 · 걸음 재기 · 기록 백업 · 저장 공간 · 앱 정보 */
class SettingsScreen(act: AppActivity) : Screen(act) {
    private var backupBusy: String? = null                     // 내보내는 중·가져오는 중 문구

    private fun group(title: String, build: android.widget.LinearLayout.() -> Unit) = vbox(act, padDp = 16, gapDp = 10) {
        background = round(C.PANEL, 14f, act, C.LINE)
        add(text(act, title, 15f, C.ACCENT2, bold = true))
        build()
    }

    override fun build(): View = page("설정") {
        add(autoRecordBox(act))
        add(group("걸음 재기") {
            add(hint(act, "지금부터 걸음을 직접 기록합니다. 기록 화면에서 시작·정지를 누르세요. 자동 걸음 기록이 켜져 있어도 쓸 수 있습니다."))
            add(button(act, "걸음 재기(기록 화면 열기)", primary = true) { act.startActivity(android.content.Intent(act, com.walkrawing.recorder.MainActivity::class.java)) })
        })
        add(group("기록 백업") {
            add(hint(act, "앱을 지우면 기록도 지워집니다. 걸음 기록·앨범·나만의 보관함·영상을 파일 하나로 내보내 두었다가, 다시 설치한 뒤 가져오세요."))
            backupBusy?.let { add(text(act, it, 14f, C.ACCENT2, bold = true)) }
            add(hbox(act, 8) {
                add(button(act, "내보내기", primary = true) { exportBackup() }.apply { isEnabled = backupBusy == null }, 0, -2, 1f)
                add(button(act, "가져오기") { importBackup() }.apply { isEnabled = backupBusy == null }, 0, -2, 1f)
            })
            add(hint(act, "가져오기는 지금 기록을 지우지 않고 합칩니다."))
        })
        add(group("저장 공간") {
            add(hint(act, "폰의 앨범: ${"%.1f".format(Offline.bytes(act) / 1e6)}MB (앨범 ${Offline.albums(act).size}개)"))
            add(button(act, "폰의 앨범 모두 지우기", danger = true) {
                confirm(act, "폰의 앨범을 모두 지울까요?", "만든 곡과 표지를 모두 지웁니다. 되돌릴 수 없습니다.", "지우기") { Offline.removeAll(act); act.redraw() }
            })
        })
        add(group("앱") {
            add(hint(act, "Walkrawing ${BuildConfig.VERSION_NAME} · 걸음 기록 + 곡·표지·영상 만들기(모두 이 폰에서)"))
        })
    }

    private fun exportBackup() = act.pickSaveFile(Backup.fileName()) { uri ->
        if (uri == null) return@pickSaveFile
        backupBusy = "내보내는 중…"; act.redrawIf(this)
        act.scope.launch {
            val r = runCatching {
                withContext(Dispatchers.IO) {
                    act.contentResolver.openOutputStream(uri)!!.use { out ->
                        var last = -1
                        Backup.export(Backup.roots(act), out, BuildConfig.VERSION_NAME) { d, t ->
                            val p = if (t > 0) (d * 100 / t).toInt() else 100
                            if (p != last) { last = p; act.runOnUiThread { backupBusy = "내보내는 중… $p%"; act.redrawIf(this@SettingsScreen) } }
                        }
                    }
                }
            }
            backupBusy = null
            act.toast(r.fold({ "내보냈습니다 · $it (${"%.0f".format(it.bytes / 1e6)}MB)" }, { "내보내지 못했습니다: ${it.message ?: it.javaClass.simpleName}" }))
            act.redrawIf(this@SettingsScreen)
        }
    }

    private fun importBackup() = act.pickOpenFile { uri ->
        if (uri == null) return@pickOpenFile
        confirm(act, "백업을 가져올까요?", "백업의 걸음 기록·앨범·나만의 보관함·영상을 지금 기록에 합칩니다. 이름이 같은 것은 백업 것으로 바뀝니다.", "가져오기") {
            backupBusy = "가져오는 중…"; act.redrawIf(this)
            act.scope.launch {
                val r = runCatching {
                    withContext(Dispatchers.IO) {
                        act.contentResolver.openInputStream(uri)!!.use { inp ->
                            var last = -1L
                            Backup.import(Backup.roots(act), inp) { d ->
                                val mb = d / 10_000_000
                                if (mb != last) { last = mb; act.runOnUiThread { backupBusy = "가져오는 중… ${d / 1_000_000}MB"; act.redrawIf(this@SettingsScreen) } }
                            }
                        }
                    }
                }
                backupBusy = null
                act.toast(r.fold({ "가져왔습니다 · $it" }, { "가져오지 못했습니다: ${it.message ?: it.javaClass.simpleName}" }))
                Library.refresh(act)
                act.reloadAll()
                act.redrawIf(this@SettingsScreen)
            }
        }
    }
}
