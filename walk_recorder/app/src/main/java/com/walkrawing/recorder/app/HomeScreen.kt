package com.walkrawing.recorder.app

import android.content.Intent
import android.view.View
import com.walkrawing.recorder.MainActivity
import java.time.LocalTime

/** 홈: 곡 만들기·걸음 재기 바로 가기, 만드는 중, 최근 앨범, 나만의 보관함, 폰의 걸음 기록 */
class HomeScreen(act: AppActivity) : Screen(act) {
    override fun signature() = sigAlbums() + sigMine()

    private fun greet(): String {
        val h = LocalTime.now().hour
        return when { h < 6 -> "늦은 밤이에요"; h < 12 -> "좋은 아침이에요"; h < 18 -> "오늘은 얼마나 걸었나요?"; else -> "오늘 걸음으로 곡을 만들어 볼까요?" }
    }

    // 설정은 오른쪽 위 톱니바퀴 → 오른쪽에서 나오는 서랍(2026-11-25 사용자 지시)
    override fun build(): View = page(greet(), hbox(act) {
        add(act.refreshButton(this@HomeScreen), act.dp(44), act.dp(44))
        add(IconView(act, "gear").apply { contentDescription = "설정"; setOnClickListener { act.openSettings() } }, act.dp(44), act.dp(44))
    }) {
        connectionBanner(act)?.let { add(it) }
        val songs = Library.albums.sumOf { it.doneTracks.size }
        add(hint(act, "앨범 ${Library.albums.size}개 · 곡 ${songs}개 · 나만의 보관함 ${Library.mine.sumOf { it.songs.size }}곡"))
        // 걸음 재기 버튼은 설정으로 옮겼다(2026-11-24 사용자 지시)
        // 곡을 만드는 중이면 맨 위에 지금 곡과 진행(2026-11-30 사용자 지시). 누르면 만들기 화면
        if (Step.current != null && Step.songs > 0) add(vbox(act, padDp = 14, gapDp = 4) {
            background = round(C.PANEL, 12f, act, C.ACCENT2)
            add(text(act, "곡 만드는 중 · ${minOf(Step.song, Step.songs)}/${Step.songs}", 15f, C.ACCENT2, bold = true))
            if (Step.songLabel.isNotBlank()) add(text(act, Step.songLabel, 14f, C.TEXT))
            add(progress(act, (Step.song - 1).coerceAtLeast(0), Step.songs, false))
            setOnClickListener { act.select("make", if (PC_FEATURES) "songs" else "phone") }
        })
        add(button(act, "＋ 곡 만들기", primary = true) { act.select("make", if (PC_FEATURES) "songs" else "phone") })

        val jobs = Library.albums.filter { it.making }
        if (jobs.isNotEmpty()) {
            add(section(act, "만드는 중", "만들기 ›") { act.select("make") })
            jobs.forEach { add(jobCard(act, it)) }
        }

        add(section(act, if (Library.online || !PC_FEATURES) "최근 앨범" else "폰에 받은 앨범", "보관함 ›") { act.select("library", "albums") })
        if (Library.albums.isEmpty()) add(hint(act, if (Library.online || !PC_FEATURES) "아직 만든 앨범이 없습니다. '곡 만들기'로 시작하세요." else "폰에 받은 앨범이 없습니다."))
        else add(row(act, Library.albums.take(8).map { albumCard(act, it, 150) }))

        if (Library.online || (!PC_FEATURES && Library.mine.isNotEmpty())) {
            add(section(act, "나만의 보관함", "모두 보기 ›") { act.select("library", "mine") })
            add(row(act, Library.mine.take(8).map { mineCard(act, it, 150) }))
        }

        add(section(act, "폰의 걸음 기록", "걸음 기록 ›") { act.select("make", "records") })
        val sessions = Uploads.sessions(act).take(3)
        if (sessions.isEmpty()) add(hint(act, "아직 잰 기록이 없습니다. '걸음 재기'를 누르세요."))
        val up = Uploads.uploaded()
        sessions.forEach { s ->
            val state = if (!Uploads.finished(s)) "기록 중" else if (!PC_FEATURES) "기록 끝남" else if (s.name in up) "PC에 올림" else "아직 안 올림"
            add(text(act, "${s.name.removePrefix("walk_").replace('_', ' ')} · $state", 14f, C.MUTED))
        }
        if (!PC_FEATURES && Examples.names(act).isNotEmpty()) add(hint(act, "예시 기록 ${Examples.names(act).size}개가 들어 있어, 아직 걷지 않았어도 곡과 영상을 만들어 볼 수 있습니다."))
    }
}

/** PC 연결 상태 안내(연결이 잘 되면 null) */
fun connectionBanner(act: AppActivity): View? {
    if (!PC_FEATURES) return null
    val msg = when {
        !Pc.configured -> "PC에 연결하지 않았습니다. 설정 > PC 연결에서 PC를 찾아 연결 코드를 적으세요."
        !Library.online -> "PC에 연결되지 않습니다(${Library.lastError ?: ""}). 폰에 받은 곡만 보입니다. PC에서 Walkrawing을 --lan으로 켜고 같은 와이파이인지 확인하세요."
        else -> return null
    }
    return text(act, msg, 13f, C.ACCENT2).apply {
        background = round(C.PANEL, 10f, act, C.ACCENT2)
        setPadding(act.dp(12), act.dp(10), act.dp(12), act.dp(10))
        setOnClickListener { act.openSettings() }
    }
}
