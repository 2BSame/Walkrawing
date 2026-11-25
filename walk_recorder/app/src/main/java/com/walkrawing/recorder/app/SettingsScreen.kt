package com.walkrawing.recorder.app

import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.Spinner
import android.widget.AdapterView
import com.walkrawing.recorder.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** 설정: PC 연결(찾기·연결 코드) · 곡 만들기(동시에 만들 곡 수·가짜 기록) · 걸음 기록 · 저장 공간 · 앱 정보 */
class SettingsScreen(act: AppActivity) : Screen(act) {
    private var found: List<Pc.Found>? = null
    private var scanning = false
    private var testing = false
    private var testResult: String? = null
    private var backupBusy: String? = null                     // 내보내는 중·가져오는 중 문구

    override fun signature() = Library.online.toString()
    override fun onShown() { act.scope.launch { Library.refreshSettings(); act.redrawIf(this@SettingsScreen) } }

    private fun group(title: String, build: android.widget.LinearLayout.() -> Unit) = vbox(act, padDp = 16, gapDp = 10) {
        background = round(C.PANEL, 14f, act, C.LINE)
        add(text(act, title, 15f, C.ACCENT2, bold = true))
        build()
    }

    override fun build(): View = page("설정") {
        add(autoRecordBox(act))
        // 걸음 재기(손으로 시작하는 기록): 홈에서 옮겨 왔다(2026-11-24 사용자 지시)
        add(group("걸음 재기") {
            add(hint(act, "지금부터 걸음을 직접 기록합니다. 기록 화면에서 시작·정지를 누르세요. 자동 걸음 기록이 켜져 있어도 쓸 수 있습니다."))
            add(button(act, "걸음 재기(기록 화면 열기)", primary = true) { act.startActivity(android.content.Intent(act, com.walkrawing.recorder.MainActivity::class.java)) })
        })
        // ---------------------------------------------------------------- PC 연결(PC_FEATURES일 때만)
        if (PC_FEATURES) add(group("PC 연결") {
            add(hint(act, "곡은 PC가 만듭니다. PC에서 Walkrawing을 'launch.py --lan'으로 켜고, 폰과 PC가 같은 와이파이에 있어야 합니다. " +
                "연결 코드는 PC 앱의 설정 > 폰 연결 코드에 있습니다."))
            add(text(act, when { !Pc.configured -> "연결 안 함"; Library.online -> "연결됨: ${Pc.base}"; else -> "연결 안 됨: ${Pc.base} (${Library.lastError ?: ""})" },
                14f, if (Library.online) C.OK else C.ACCENT2, bold = true))
            val addr = EditText(act).apply { setText(Pc.base.ifBlank { "http://" }); setSingleLine(); setTextColor(C.TEXT); hint = "http://192.168.0.10:5190" }
            val code = EditText(act).apply { setText(Pc.code); setSingleLine(); setTextColor(C.TEXT); hint = "연결 코드 6자리"; inputType = InputType.TYPE_CLASS_NUMBER }
            add(addr); add(code)
            add(hbox(act, 8) {
                add(button(act, if (scanning) "찾는 중…" else "같은 와이파이에서 찾기") { scan() }.apply { isEnabled = !scanning }, 0, -2, 1f)
                add(button(act, "연결", primary = true) { connect(addr.text.toString(), code.text.toString()) }, 0, -2, 1f)
            })
            found?.let { list ->
                if (list.isEmpty()) add(hint(act, "찾지 못했습니다. PC에서 --lan으로 켰는지, 같은 와이파이인지 확인하고 주소를 직접 적으세요."))
                list.forEach { f -> add(button(act, "${f.name}  ${f.base}") { addr.setText(f.base) }) }
            }
        })
        // ---------------------------------------------------------------- 곡 만들기(PC 설정)
        val s = Library.settings
        if (PC_FEATURES) add(group("곡 만들기") {
            if (!Library.online) add(hint(act, "PC에 연결되면 바꿀 수 있습니다."))
            add(text(act, "동시에 만들 곡 수", 14f, bold = true))
            add(Spinner(act).apply {
                adapter = ArrayAdapter(act, android.R.layout.simple_spinner_dropdown_item, listOf("1곡", "2곡", "3곡", "4곡"))
                setSelection((s.optInt("workers", 3) - 1).coerceIn(0, 3), false)
                isEnabled = Library.online
                onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                        if (pos + 1 != s.optInt("workers", 3)) save(JSONObject().put("workers", pos + 1))
                    }
                    override fun onNothingSelected(p: AdapterView<*>?) {}
                }
            })
            add(CheckBox(act).apply {
                text = "시험용 가짜 기록(한 달) 보기"; setTextColor(C.TEXT); isChecked = s.optBoolean("demo"); isEnabled = Library.online
                setOnCheckedChangeListener { _, v -> save(JSONObject().put("demo", v)) }
            })
            add(hint(act, "장르는 곡마다 8장르(pop·lofi·jazz·앰비언트·밤 시티팝·보사노바·DnB·풍악) 중 랜덤. pop은 최소 2곡, 나머지는 느낌이 겹치지 않게 고릅니다."))
        })
        // ---------------------------------------------------------------- 걸음 기록
        if (PC_FEATURES) add(group("걸음 기록") {
            add(CheckBox(act).apply {
                text = "기록이 끝나면 PC로 자동으로 올리기"; setTextColor(C.TEXT); isChecked = Uploads.auto
                setOnCheckedChangeListener { _, v -> Uploads.auto = v }
            })
        })
        // ---------------------------------------------------------------- 기록 백업(2026-11-25 사용자 지시)
        add(group("기록 백업") {
            add(hint(act, "앱을 지우면 기록도 지워집니다. 걸음 기록·앨범·나만의 보관함·영상을 파일 하나로 내보내 두었다가, 다시 설치한 뒤 가져오세요."))
            backupBusy?.let { add(text(act, it, 14f, C.ACCENT2, bold = true)) }
            add(hbox(act, 8) {
                add(button(act, "내보내기", primary = true) { exportBackup() }.apply { isEnabled = backupBusy == null }, 0, -2, 1f)
                add(button(act, "가져오기") { importBackup() }.apply { isEnabled = backupBusy == null }, 0, -2, 1f)
            })
            add(hint(act, "가져오기는 지금 기록을 지우지 않고 합칩니다."))
        })
        // ---------------------------------------------------------------- 저장 공간
        add(group("저장 공간") {
            add(hint(act, (if (PC_FEATURES) "폰에 받은 곡: " else "폰의 앨범: ") + "${"%.1f".format(Offline.bytes(act) / 1e6)}MB (앨범 ${Offline.albums(act).size}개)"))
            add(button(act, if (PC_FEATURES) "폰에 받은 곡 모두 지우기" else "폰의 앨범 모두 지우기", danger = true) {
                confirm(act, if (PC_FEATURES) "폰에 받은 곡을 모두 지울까요?" else "폰의 앨범을 모두 지울까요?",
                    if (PC_FEATURES) "PC의 앨범은 그대로입니다." else "만든 곡과 표지를 모두 지웁니다. 되돌릴 수 없습니다.", "지우기") { Offline.removeAll(act); act.redraw() }
            })
            val st = s.optJSONObject("storage")
            if (PC_FEATURES && st != null) add(hint(act, "PC 보관함: 앨범 ${st.optInt("albums")}개(곡 ${st.optInt("tracks")}개) · 나만의 보관함 ${st.optInt("mine")}개(곡 ${st.optInt("mine_songs")}개) · ${"%.0f".format(st.optLong("bytes") / 1e6)}MB"))
        })
        // 곡 만들기 시험(소리 시험)은 뺐다: 시험 곡이 나올 때 끌 수 없는 경우가 있어서(2026-11-24 사용자 지시)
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

    private fun save(changes: JSONObject) = act.scope.launch {
        try { Pc.post("/api/settings", changes); Library.refreshSettings(); act.toast("설정을 바꿨습니다.") } catch (e: Exception) { act.toast("바꾸지 못했습니다: ${e.message}") }
    }

    private fun soundTest() {
        testing = true; act.redraw()
        act.scope.launch {
            testResult = try {
                val r = withContext(Dispatchers.Default) { SoundTest.run(act) }
                SoundTest.play(r.mp3)
                "${r.genre}: ${"%.0f".format(r.seconds)}초, 음 ${r.notes}개 · ${r.timing}"
            } catch (e: Throwable) { "실패: ${e.message ?: e.javaClass.simpleName}" }
            testing = false
            act.redrawIf(this@SettingsScreen)
        }
    }

    private fun scan() {
        scanning = true; act.redraw()
        act.scope.launch {
            found = Pc.scan(act)
            scanning = false
            act.redrawIf(this@SettingsScreen)
        }
    }

    private fun connect(addr: String, code: String) {
        var base = addr.trim().trimEnd('/')
        if (!base.startsWith("http")) base = "http://$base"
        if (!Regex(":\\d+$").containsMatchIn(base.substringAfter("//"))) base += ":5190"
        act.scope.launch {
            val f = Pc.ping(base, code.trim())
            when {
                f == null -> act.toast("그 주소에서 Walkrawing을 찾지 못했습니다: $base")
                !f.codeOk -> act.toast("연결 코드가 맞지 않습니다. PC 앱의 설정 > 폰 연결 코드를 확인하세요.")
                else -> {
                    Pc.base = base; Pc.code = code.trim()
                    act.toast("${f.name}에 연결했습니다.")
                    Library.refresh(act); Library.refreshSettings()
                    act.redraw()
                }
            }
        }
    }
}
