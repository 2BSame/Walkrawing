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

    override fun signature() = Library.online.toString()
    override fun onShown() { act.scope.launch { Library.refreshSettings(); act.redrawIf(this@SettingsScreen) } }

    private fun group(title: String, build: android.widget.LinearLayout.() -> Unit) = vbox(act, padDp = 16, gapDp = 10) {
        background = round(C.PANEL, 14f, act, C.LINE)
        add(text(act, title, 15f, C.ACCENT2, bold = true))
        build()
    }

    override fun build(): View = page("설정") {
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
        // ---------------------------------------------------------------- 소리 엔진 시험(2-5 진행 중)
        add(group("폰에서 곡 만들기 시험") {
            add(hint(act, "이 폰의 마지막 걸음 기록(없으면 예시 기록)으로 곡을 만들어 들어 봅니다(작곡 → FluidSynth → MP3). " +
                "장르별 믹스 처리(로파이 질감·신스·도시 소음·국악 녹음 등)까지 거칩니다. 누를 때마다 장르가 바뀝니다."))
            add(button(act, if (testing) "만드는 중…" else "만들어 듣기: ${SoundTest.nextGenre(act)}", primary = true) { soundTest() }.apply { isEnabled = !testing })
            testResult?.let { add(hint(act, it)) }
        })
        add(group("앱") {
            add(hint(act, "Walkrawing ${BuildConfig.VERSION_NAME} · 걸음 기록 + 곡·표지·영상 만들기(모두 이 폰에서)"))
        })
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
