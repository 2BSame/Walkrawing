package com.walkrawing.recorder.app

import android.content.Intent
import android.util.Log
import android.view.View
import android.widget.CheckBox
import com.walkrawing.recorder.MainActivity
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * 만들기: [곡 만들기] 하루·주간·월간 카드를 고르고 곡 만들기(PC가 만든다) / [걸음 기록] 걸음 재기·PC로 올리기.
 * 장르는 고르지 않는다: 곡마다 랜덤(pop 최소 2곡, 컨셉이 겹치지 않게 — PC의 make_album.random_genres).
 */
class MakeScreen(act: AppActivity) : Screen(act) {
    private var scope = "day"
    private var target: String? = null
    private var sources: Map<String, List<Source>>? = null
    private var sourceError: String? = null
    private var pcRecs: List<PcRecording>? = null
    // 설명은 짧게(2026-11-25 사용자 지시)
    private val HINT = mapOf(
        "day" to "하루 걸음으로 앨범을 만듭니다.",
        "week" to "한 주 걸음으로 앨범을 만듭니다.",
        "month" to "한 달 걸음으로 앨범을 만듭니다.",
    )
    private val video = VideoPart(act, this)                    // 영상(2026-11-25: 영상 탭에서 옮겨 옴)

    override fun onShown() {
        if (!PC_FEATURES) return
        act.scope.launch {
            Library.refreshSettings()
            val demo = Library.settings.optBoolean("demo")
            try { sources = Source.scopes(Pc.getJson("/api/sources?demo=${if (demo) 1 else 0}")); sourceError = null } catch (e: Exception) { sourceError = e.message }
            pcRecs = runCatching { PcRecording.list(Pc.getJson("/api/recordings").getJSONArray("recordings")) }.getOrNull()
            act.redrawIf(this@MakeScreen)
        }
    }

    override fun build(): View = page("만들기") {
        val tab = (sub ?: if (PC_FEATURES) "songs" else "phone").let { if (!PC_FEATURES && it == "songs") "phone" else it }
        val tabs = if (PC_FEATURES) listOf("songs" to "곡 만들기", "phone" to "폰에서 만들기", "video" to "영상", "records" to "걸음 기록")
                   else listOf("phone" to "곡 만들기", "video" to "영상", "records" to "걸음 기록")
        add(segment(act, tabs, tab) { sub = it; act.redraw() })
        connectionBanner(act)?.let { add(it) }
        when (tab) { "records" -> records(this); "phone" -> phone(this); "video" -> video.into(this); else -> songs(this) }
    }

    private fun songs(box: android.widget.LinearLayout) = with(box) {
        add(segment(act, SCOPES.entries.map { it.key to it.value }, scope) { scope = it; target = null; act.redraw() })
        add(hint(act, HINT[scope] ?: ""))
        val list = sources?.get(scope)
        when {
            sourceError != null -> add(hint(act, "기록을 읽지 못했습니다: $sourceError"))
            list == null -> add(hint(act, "기록을 읽는 중…"))
            list.isEmpty() -> add(hint(act, "이 단위로 만들 수 있는 기록이 없습니다. '걸음 기록' 탭에서 기록을 PC로 올리세요."))
        }
        if (list != null && list.none { it.id == target }) target = list.firstOrNull()?.id
        list?.forEach { s ->
            val on = s.id == target
            add(vbox(act, padDp = 14, gapDp = 4) {
                background = round(if (on) android.graphics.Color.parseColor("#231419") else C.PANEL, 14f, act, if (on) C.ACCENT else null)
                add(text(act, s.title + if (s.demo) "  · 가짜" else "", 16f, bold = true))
                add(hint(act, s.sub))
                add(text(act, "걸음 ${"%,d".format(s.steps)} · ${s.minutes}분", 14f))
                setOnClickListener { target = s.id; act.redraw() }
            })
        }
        add(button(act, "곡 만들기", primary = true) { make() }.apply { isEnabled = target != null && Library.online; alpha = if (isEnabled) 1f else .45f })
        add(hint(act, "장르는 곡마다 랜덤입니다(pop 최소 2곡, 나머지는 느낌이 겹치지 않게). 곡은 PC가 만들고, 그동안 작업창에서 표지를 고릅니다."))
    }

    // ---------------------------------------------------------------- 폰에서 만들기(2-7, PC 없이)
    private var phoneCards: Map<String, List<PhoneMaker.Card>>? = null
    private var phoneRecs: List<com.walkrawing.engine.Period.Record> = emptyList()
    private var phoneBusy: String? = null
    private var phoneError: String? = null                     // 마지막 실패 이유(토스트는 금방 사라져서 화면에 남긴다)
    private var phoneEta: String? = null                       // "곡 2/4 · 약 3분 남음"

    private fun loadPhone() {
        if (phoneCards != null || phoneBusy != null) return
        phoneBusy = "걸음 기록을 펼쳐 보고 있습니다…"
        act.scope.launch {
            phoneRecs = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { PhoneMaker.records(act) }
            phoneCards = PhoneMaker.cards(phoneRecs); phoneBusy = null
            act.redrawIf(this@MakeScreen)
        }
    }

    private fun phone(box: android.widget.LinearLayout) = with(box) {
        loadPhone()
        add(hint(act, (HINT[scope] ?: "") + " 곡마다 장르가 달라집니다."))
        add(segment(act, SCOPES.entries.map { it.key to it.value }, scope) { scope = it; target = null; act.redraw() })
        val list = phoneCards?.get(scope)
        phoneBusy?.let { b ->
            add(vbox(act, padDp = 14, gapDp = 4) {
                background = round(C.PANEL, 12f, act, C.ACCENT2)
                add(text(act, b, 16f, C.TEXT, bold = true))
                phoneEta?.let { if (it.isNotBlank()) add(text(act, it, 13f, C.ACCENT2)) }
            })
        }
        if (phoneBusy == null) phoneError?.let { add(text(act, "만들지 못했습니다 · $it", 13f, C.ACCENT)) }
        if (phoneBusy == null) Step.unfinished(act)?.let {
            val (code, why) = ErrorCode.of(null, it)
            add(text(act, "지난번 곡 만들기가 끝나지 못했습니다 · 오류 $code: $why(앱이 꺼짐). 다시 만들어 보고, 또 그러면 이 코드를 알려 주세요.", 13f, C.ACCENT))
        }
        if (phoneCards != null && PhoneMaker.readErrors.isNotEmpty())
            add(text(act, "오류 W-10: 걸음 기록 ${PhoneMaker.readErrors.size}개를 읽지 못해 빼고 보여 줍니다.", 13f, C.ACCENT2))
        if (list != null && list.isEmpty()) add(hint(act, "이 단위로 만들 수 있는 폰의 기록이 없습니다."))
        if (list != null && list.none { it.id == target }) target = list.firstOrNull()?.id
        list?.forEach { c ->
            val on = c.id == target
            add(vbox(act, padDp = 14, gapDp = 4) {
                background = round(if (on) android.graphics.Color.parseColor("#231419") else C.PANEL, 14f, act, if (on) C.ACCENT else null)
                add(text(act, c.title, 16f, bold = true))
                setOnClickListener { target = c.id; act.redraw() }
            })
        }
        add(button(act, if (phoneBusy != null) "만드는 중…" else if (PC_FEATURES) "폰에서 곡 만들기" else "곡 만들기", primary = true) { makeOnPhone() }
            .apply { isEnabled = target != null && phoneBusy == null; alpha = if (isEnabled) 1f else .45f })
    }

    /**
     * 같은 하루·주·달로 이미 만든 폰 앨범이 있으면 먼저 묻는다(2026-11-24 사용자 지시: 다시 만들면 중복으로 쌓여 공간을 차지함).
     * 덮어쓰기 = 새 앨범을 다 만든 뒤 예전 앨범(들)을 지운다(만들다 실패하면 예전 것은 그대로). 새로 만들기 = 둘 다 남긴다.
     */
    private fun makeOnPhone() {
        val t = target ?: return
        val same = Offline.albums(act).filter { it.id.startsWith("phone_") && it.scope == scope && it.raw.optString("target") == t }
        if (same.isEmpty()) { makeOnPhone(emptyList()); return }
        val mb = same.sumOf { a -> Offline.dir(act, a.id).walkTopDown().filter { it.isFile }.sumOf { it.length() } } / 1e6
        androidx.appcompat.app.AlertDialog.Builder(act)
            .setTitle("이미 만든 앨범이 있습니다")
            .setMessage("'${same.first().title}' 앨범이 ${same.size}개 있습니다(${"%.0f".format(mb)}MB).\n" +
                "덮어쓰기: 새로 다 만든 뒤 예전 앨범을 지웁니다(나만의 보관함에 담은 곡은 남습니다).\n" +
                "새로 만들기: 예전 앨범도 그대로 둡니다.")
            .setNegativeButton("취소", null)
            .setNeutralButton("새로 만들기") { _, _ -> makeOnPhone(emptyList()) }
            .setPositiveButton("덮어쓰기") { _, _ -> makeOnPhone(same) }
            .show()
    }

    private fun makeOnPhone(replace: List<Album>) {
        val t = target ?: return
        val sc = scope
        phoneBusy = "걸음 기록을 펼쳐 보고 있습니다"; phoneEta = null; act.redraw()
        phoneError = null
        Step.clear(act)
        Step.begin(act)
        Step.listener = { s, sec -> act.runOnUiThread { phoneBusy = Friendly.phrase(s); phoneEta = Friendly.progress(sec); act.redrawIf(this@MakeScreen) } }
        act.scope.launch {
            try {
                val id = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    PhoneMaker.make(act, phoneRecs, sc, t) { _, _ -> }
                }
                Step.end()
                phoneBusy = null
                for (old in replace) {                                 // 덮어쓰기: 새 앨범이 다 만들어진 뒤에 예전 것을 지운다
                    Player.drop(act) { it.ownerAlbum == old.id }
                    Offline.remove(act, old.id)
                }
                act.toast(if (replace.isEmpty()) "곡을 만들었습니다. 표지를 고르세요(건너뛰면 보관함에서 나중에)."
                          else "예전 앨범을 새 앨범으로 바꿨습니다. 표지를 고르세요.")
                Library.refresh(act)
                act.redrawIf(this@MakeScreen)
                Log.d("PhoneMaker", id)
                CoverActivity.open(act, id)
            } catch (e: Throwable) {
                val where = Step.current
                Step.end()
                phoneBusy = null
                val (code, why) = ErrorCode.of(e, where)
                phoneError = "오류 $code: $why"
                Log.e("PhoneMaker", "make failed", e)
                act.toast("만들지 못했습니다 · 오류 $code")
                act.redrawIf(this@MakeScreen)
            }
        }
    }

    private fun make() {
        val s = sources?.get(scope)?.firstOrNull { it.id == target } ?: return
        act.scope.launch {
            try {
                val body = JSONObject().put("scope", scope).put("target", s.id).put("genre", "random")
                    .put("demo", Library.settings.optBoolean("demo") || s.demo).put("title", s.title)
                val a = Album.of(Pc.post("/api/albums", body))
                act.toast("곡을 만들기 시작했습니다(${SCOPES[scope]}). 작업창에서 표지를 고르세요.")
                Library.refresh(act)
                act.select("library")
                CoverActivity.open(act, a.id)
            } catch (e: Exception) { act.toast("시작하지 못했습니다: ${e.message}") }
        }
    }

    private fun records(box: android.widget.LinearLayout) = with(box) {
        add(autoRecordBox(act))
        add(button(act, "걸음 재기(기록 화면 열기)", primary = true) { act.startActivity(Intent(act, MainActivity::class.java)) })
        add(hint(act, "시작을 누르고 걸은 뒤 정지하면 저장됩니다."))
        if (PC_FEATURES) add(CheckBox(act).apply {
            text = "기록이 끝나면 PC로 자동으로 올리기"; setTextColor(C.TEXT); isChecked = Uploads.auto
            setOnCheckedChangeListener { _, v -> Uploads.auto = v }
        })
        add(section(act, "폰의 걸음 기록"))
        val up = Uploads.uploaded()
        val list = Uploads.sessions(act)
        if (list.isEmpty()) add(hint(act, "아직 잰 기록이 없습니다."))
        list.forEach { s ->
            val sent = s.name in up
            add(hbox(act, 10) {
                background = round(C.PANEL, 10f, act, C.LINE)
                setPadding(act.dp(12), act.dp(10), act.dp(10), act.dp(10))
                add(vbox(act) {
                    add(text(act, s.name.removePrefix("walk_").replace('_', ' '), 15f, bold = true))
                    val state = when { !Uploads.finished(s) -> "기록 중"; !PC_FEATURES -> "기록 끝남"; sent -> "PC에 올림"; else -> "아직 안 올림" }
                    add(hint(act, "${s.meta?.status ?: "?"} · ${"%.1f".format(s.sizeBytes / 1e6)}MB · $state"))
                }, 0, -2, 1f)
                if (PC_FEATURES && Uploads.finished(s)) add(button(act, if (sent) "다시 올리기" else "PC로 올리기", primary = !sent) { btn ->
                    btn.isEnabled = false
                    act.scope.launch {
                        val r = runCatching { Uploads.upload(act, s) }
                        act.toast(r.fold({ "올렸습니다 · 점검 ${it.optJSONObject("check")?.optString("verdict") ?: ""}" }, { "올리지 못했습니다: ${it.message}" }))
                        onShown()
                    }
                }, -2)
            })
        }
        if (!PC_FEATURES) {
            val ex = Examples.names(act)
            if (ex.isNotEmpty()) {
                add(section(act, "예시 걸음 기록"))
                add(hint(act, "앱에 들어 있는 예시 기록입니다."))
                ex.forEach { add(text(act, it.removeSuffix(".zip"), 14f, C.MUTED)) }
            }
            return@with
        }
        add(section(act, "PC에 있는 걸음 기록"))
        val pr = pcRecs
        if (pr == null) add(hint(act, if (Library.online) "읽는 중…" else "PC에 연결되면 보입니다."))
        pr?.forEach { r ->
            add(vbox(act, padDp = 12, gapDp = 4) {
                background = round(C.PANEL, 10f, act, C.LINE)
                add(hbox(act) {
                    add(text(act, whenText(r.start), 15f, bold = true), 0, -2, 1f)
                    add(text(act, r.verdict.ifBlank { "점검 전" }, 12f, when {
                        r.verdict.contains("실패") -> C.ACCENT; r.verdict.contains("주의") -> C.ACCENT2; r.verdict.contains("통과") -> C.OK; else -> C.MUTED }), -2)
                })
                add(hint(act, "${r.app} · 걸음 ${"%,d".format(r.steps)} · ${r.minutes}분 · ${r.km}km"))
                add(button(act, "이 날로 곡 만들기") { sub = "songs"; scope = "day"; target = r.date; act.redraw() })
            })
        }
    }
}
