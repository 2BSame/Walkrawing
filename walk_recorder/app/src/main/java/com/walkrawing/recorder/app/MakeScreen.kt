package com.walkrawing.recorder.app

import android.content.Intent
import android.util.Log
import android.view.View
import com.walkrawing.recorder.MainActivity
import kotlinx.coroutines.launch

/**
 * 만들기: [곡 만들기] 하루·주간·월간(자동 / 기록 선택)으로 폰에서 앨범 만들기 · [영상] 3D 작품·영상 · [걸음 기록] 걸음 재기와 기록 목록.
 * 장르는 고르지 않는다: 곡마다 랜덤(pop 1곡, 이웃 곡끼리 느낌이 겹치지 않게).
 */
class MakeScreen(act: AppActivity) : Screen(act) {
    private var scope = "day"
    private var target: String? = null
    private val HINT = mapOf(
        "day" to "하루 걸음으로 앨범을 만듭니다.",
        "week" to "한 주 걸음으로 앨범을 만듭니다.",
        "month" to "한 달 걸음으로 앨범을 만듭니다.",
    )
    private val video = VideoPart(act, this)

    override fun build(): View = page("만들기", act.refreshButton(this)) {
        val tab = sub?.takeIf { it in listOf("phone", "video", "records") } ?: "phone"
        add(segment(act, listOf("phone" to "곡 만들기", "video" to "영상", "records" to "걸음 기록"), tab) { sub = it; act.redraw() })
        when (tab) { "records" -> records(this); "video" -> video.into(this); else -> phone(this) }
    }

    // ---------------------------------------------------------------- 곡 만들기
    private var phoneCards: Map<String, List<PhoneMaker.Card>>? = null
    private var phoneRecs: List<com.walkrawing.engine.Period.Record> = emptyList()
    private var phoneBusy: String? = null
    private var phoneError: String? = null                     // 마지막 실패 이유(토스트는 금방 사라져서 화면에 남긴다)
    private var phoneEta: String? = null                       // "곡 2/4 · 약 3분 남음"

    private var phoneKey: String? = null                       // 읽어 둔 걸음 기록 이름들(PhoneMaker.recordsKey)

    /** 새로고침: 걸음 기록을 다시 읽는다(곡을 만드는 중이면 그대로) */
    override fun reload() {
        if (phoneBusy == null) phoneCards = null
        video.reset()
        act.redraw()
    }

    private fun loadPhone() {
        // 걸은 뒤 새 기록이 생겼으면 저절로 다시 읽는다
        if (phoneCards != null && phoneBusy == null && phoneKey != PhoneMaker.recordsKey(act)) phoneCards = null
        if (phoneCards != null || phoneBusy != null) return
        phoneBusy = "걸음 기록을 펼쳐 보고 있습니다…"
        phoneKey = PhoneMaker.recordsKey(act)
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
        // 자동 = 하루·주·달의 기록 전체 / 기록 선택 = 날짜를 고르고 그날 기록 중 몇 개만(2026-11-26 사용자 지시)
        add(segment(act, listOf("auto" to "자동", "record" to "기록 선택"), pickMode) { pickMode = it; act.redraw() })
        val list = phoneCards?.get(scope)
        phoneBusy?.let { b ->
            add(vbox(act, padDp = 14, gapDp = 4) {
                background = round(C.PANEL, 12f, act, C.ACCENT2)
                // 지금 만드는 곡(2026-11-30 사용자 지시: 어느 곡을 만드는 중인지)
                if (Step.songLabel.isNotBlank()) add(text(act, "지금 만드는 곡 · ${Step.songLabel}", 13f, C.MUTED))
                add(text(act, b, 16f, C.TEXT, bold = true))
                phoneEta?.let { if (it.isNotBlank()) add(text(act, it, 13f, C.ACCENT2)) }
                if (Step.songs > 0) add(progress(act, (Step.song - 1).coerceAtLeast(0), Step.songs, false))
            })
        }
        if (phoneBusy == null) phoneError?.let { add(text(act, "만들지 못했습니다 · $it", 13f, C.ACCENT)) }
        if (phoneBusy == null) Step.unfinished(act)?.let {
            val (code, why) = ErrorCode.of(null, it)
            add(text(act, "지난번 곡 만들기가 끝나지 못했습니다 · 오류 $code: $why(앱이 꺼짐). 다시 만들어 보고, 또 그러면 이 코드를 알려 주세요.", 13f, C.ACCENT))
        }
        if (phoneCards != null && PhoneMaker.readErrors.isNotEmpty())
            add(text(act, "오류 W-10: 걸음 기록 ${PhoneMaker.readErrors.size}개를 읽지 못해 빼고 보여 줍니다.", 13f, C.ACCENT2))
        if (pickMode == "record") {
            add(hint(act, "고른 기록마다 한 곡씩 만들어 그날 앨범으로 묶습니다(여러 개를 고르면 고른 기록 전체로 한 곡 더)."))
            if (phoneCards != null) {
                val rs = phoneRecs.filter { it.day != null && it.day.steps > 0 }
                if (rs.isEmpty()) add(hint(act, "폰의 걸음 기록이 없습니다."))
                recordPicker(act, this, rs, recPick)
            }
        } else {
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
        }
        val ready = if (pickMode == "record") recPick.picked.isNotEmpty() else target != null
        add(button(act, if (phoneBusy != null) "만드는 중…" else "곡 만들기", primary = true) { makeOnPhone() }
            .apply { isEnabled = ready && phoneBusy == null; alpha = if (isEnabled) 1f else .45f })
    }

    private var pickMode = "auto"                               // 자동 · 기록 선택
    private val recPick = RecordPick(multi = true)

    /** 지금 만들 것: (단위, 대상, 쓸 기록). 기록 선택이면 고른 날의 하루 앨범을 고른 기록만으로 */
    private fun what(): Triple<String, String, List<com.walkrawing.engine.Period.Record>>? =
        if (pickMode == "record") {
            val d = recPick.date
            val rs = phoneRecs.filter { it.source in recPick.picked }
            if (d == null || rs.isEmpty()) null else Triple("day", d, rs)
        } else target?.let { Triple(scope, it, phoneRecs) }

    /**
     * 같은 하루·주·달로 이미 만든 폰 앨범이 있으면 먼저 묻는다(2026-11-24 사용자 지시: 다시 만들면 중복으로 쌓여 공간을 차지함).
     * 덮어쓰기(2026-11-26 사용자 지시) = 가장 최근 앨범에 이어서: 이미 있는 곡은 만들지 않고 건너뛰고, 곡이 없는 기록만 만들어 더한다.
     *   같은 앨범이 여럿이면 나머지는 다 만든 뒤 지운다. 새로 만들기 = 모든 곡을 새로 만들어 앨범을 하나 더.
     */
    private fun makeOnPhone() {
        val (sc, t, _) = what() ?: return
        val same = Offline.albums(act).filter { it.id.startsWith("phone_") && it.scope == sc && it.raw.optString("target") == t }
        if (same.isEmpty()) { makeOnPhone(emptyList()); return }
        val mb = same.sumOf { a -> Offline.dir(act, a.id).walkTopDown().filter { it.isFile }.sumOf { it.length() } } / 1e6
        androidx.appcompat.app.AlertDialog.Builder(act)
            .setTitle("이미 만든 앨범이 있습니다")
            .setMessage("'${same.first().title}' 앨범이 ${same.size}개 있습니다(${"%.0f".format(mb)}MB).\n" +
                "덮어쓰기: 앨범에 이미 있는 곡은 다시 만들지 않고, 아직 곡이 없는 기록만 만들어 그 앨범에 더합니다.\n" +
                "새로 만들기: 모든 곡을 새로 만들어 앨범을 하나 더 만듭니다.")
            .setNegativeButton("취소", null)
            .setNeutralButton("새로 만들기") { _, _ -> makeOnPhone(emptyList()) }
            .setPositiveButton("덮어쓰기") { _, _ -> makeOnPhone(same) }
            .show()
    }

    private fun makeOnPhone(replace: List<Album>) {
        val (sc, t, useRecs) = what() ?: return
        // 덮어쓰기: 같은 앨범 중 가장 최근 것에 이어서 만들고, 나머지 중복 앨범은 다 만든 뒤 지운다
        val base = replace.maxByOrNull { it.created }
        val extra = replace.filter { it !== base }
        phoneBusy = "걸음 기록을 펼쳐 보고 있습니다"; phoneEta = null; act.redraw()
        phoneError = null
        Step.clear(act)
        Step.begin(act)
        // 진행 알림(앱을 내려도 위 알림에서 보임): 지금 곡 이름·장르, 단계 문구, 남은 시간, 끝낸 곡 수
        WorkService.start(act, PhoneMaker.albumTitle(sc, t))
        Step.listener = { s, sec ->
            val phrase = Friendly.phrase(s); val eta = Friendly.progress(sec)
            WorkService.update(act, Step.songLabel, phrase, eta, (Step.song - 1).coerceAtLeast(0), Step.songs)
            act.runOnUiThread { phoneBusy = phrase; phoneEta = eta; act.redrawIf(this@MakeScreen); if (act.current() is HomeScreen) act.redraw() }
        }
        act.scope.launch {
            try {
                val m = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    // 곡 하나가 끝날 때마다 보관함에 바로 보이게
                    PhoneMaker.make(act, useRecs, sc, t, base) { _, _ -> act.scope.launch { Library.refresh(act) } }
                }
                Step.end()
                phoneBusy = null
                for (old in extra) {                                   // 덮어쓰기: 이어 만든 앨범 말고 남은 중복 앨범은 지운다
                    Player.drop(act) { it.ownerAlbum == old.id }
                    Offline.remove(act, old.id)
                }
                val doneMsg = when {
                    base == null -> "곡을 만들었습니다. 표지를 고르세요(건너뛰면 보관함에서 나중에)."
                    m.made == 0 -> "새로 만들 곡이 없습니다(곡 ${m.kept}개가 이미 앨범에 있습니다)."
                    else -> "있던 곡 ${m.kept}개는 그대로 두고 새 곡 ${m.made}개를 더했습니다."
                }
                WorkService.finish(act, true, "${PhoneMaker.albumTitle(sc, t)} · 새 곡 ${m.made}개" + if (m.kept > 0) " (있던 곡 ${m.kept}개)" else "")
                act.toast(doneMsg)
                Library.refresh(act)
                act.redrawIf(this@MakeScreen)
                Log.d("PhoneMaker", m.id)
                if (base == null || base.cover.isBlank()) CoverActivity.open(act, m.id)
            } catch (e: Throwable) {
                val where = Step.current
                Step.end()
                phoneBusy = null
                val (code, why) = ErrorCode.of(e, where)
                val kept = Step.song - 1                               // 이미 만들어 보관함에 넣은 곡
                // 어느 곡·단계에서 멈췄는지도 적는다(예: "곡 3/10 작곡 중(jazz)") → 다음에 원인을 바로 찾게
                phoneError = "오류 $code: $why" + (where?.let { " [$it]" } ?: "") + if (kept > 0) " · 먼저 만든 ${kept}곡은 보관함에 있습니다" else ""
                Library.refresh(act)
                Log.e("PhoneMaker", "make failed", e)
                WorkService.finish(act, false, phoneError ?: "오류 $code")
                act.toast("만들지 못했습니다 · 오류 $code")
                act.redrawIf(this@MakeScreen)
            }
        }
    }

    private fun records(box: android.widget.LinearLayout) = with(box) {
        add(autoRecordBox(act))
        add(button(act, "걸음 재기(기록 화면 열기)", primary = true) { act.startActivity(Intent(act, MainActivity::class.java)) })
        add(hint(act, "시작을 누르고 걸은 뒤 정지하면 저장됩니다."))
        add(section(act, "폰의 걸음 기록"))
        val list = Sessions.all(act)
        if (list.isEmpty()) add(hint(act, "아직 잰 기록이 없습니다."))
        list.forEach { s ->
            add(vbox(act) {
                background = round(C.PANEL, 10f, act, C.LINE)
                setPadding(act.dp(12), act.dp(10), act.dp(10), act.dp(10))
                add(text(act, s.name.removePrefix("walk_").replace('_', ' '), 15f, bold = true))
                add(hint(act, "${s.meta?.status ?: "?"} · ${"%.1f".format(s.sizeBytes / 1e6)}MB · ${if (Sessions.finished(s)) "기록 끝남" else "기록 중"}"))
            })
        }
        val ex = Examples.names(act)
        if (ex.isNotEmpty()) {
            add(section(act, "예시 걸음 기록"))
            add(hint(act, "앱에 들어 있는 예시 기록입니다."))
            ex.forEach { add(text(act, it.removeSuffix(".zip"), 14f, C.MUTED)) }
        }
    }
}
