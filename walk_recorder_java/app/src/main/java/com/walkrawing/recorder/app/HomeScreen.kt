package com.walkrawing.recorder.app

import android.view.View
import java.time.LocalTime

/** 홈: 곡 만들기 바로 가기, 만드는 중인 곡, 최근 앨범, 나만의 보관함, 폰의 걸음 기록. 오른쪽 위 ↻ 새로고침·⚙ 설정 */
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
        // 앱 이름 줄: 점 나선 로고 + WALKRAWING(아이콘과 같은 모양)
        add(hbox(act, 10) {
            add(SpiralMark(act, dots = 22, spread = 1.3f), act.dp(34), act.dp(34))
            add(vbox(act) {
                add(text(act, "WALKRAWING", 13f, C.ACCENT, bold = true).apply { letterSpacing = 0.18f })
                add(text(act, "걸음이 모여 하나의 작품이 됩니다", 12f, C.MUTED))
            }, 0, -2, 1f)
        })
        val songs = Library.albums.sumOf { it.doneTracks.size }
        add(hint(act, "앨범 ${Library.albums.size}개 · 곡 ${songs}개 · 나만의 보관함 ${Library.mine.sumOf { it.songs.size }}곡"))
        // 곡을 만드는 중이면 맨 위에 지금 곡과 진행. 누르면 만들기 화면
        if (Step.current != null && Step.songs > 0) add(vbox(act, padDp = 14, gapDp = 4) {
            background = round(C.PANEL, 12f, act, C.ACCENT2)
            add(text(act, "곡 만드는 중 · ${minOf(Step.song, Step.songs)}/${Step.songs}", 15f, C.ACCENT2, bold = true))
            if (Step.songLabel.isNotBlank()) add(text(act, Step.songLabel, 14f, C.TEXT))
            add(progress(act, (Step.song - 1).coerceAtLeast(0), Step.songs, false))
            setOnClickListener { act.select("make", "phone") }
        })
        add(button(act, "＋ 곡 만들기", primary = true) { act.select("make", "phone") })

        add(section(act, "최근 앨범", "보관함 ›") { act.select("library", "albums") })
        if (Library.albums.isEmpty()) add(hint(act, "아직 만든 앨범이 없습니다. '곡 만들기'로 시작하세요."))
        else add(row(act, Library.albums.take(8).map { albumCard(act, it, 150) }))

        if (Library.mine.isNotEmpty()) {
            add(section(act, "나만의 보관함", "모두 보기 ›") { act.select("library", "mine") })
            add(row(act, Library.mine.take(8).map { mineCard(act, it, 150) }))
        }

        add(section(act, "폰의 걸음 기록", "걸음 기록 ›") { act.select("make", "records") })
        val sessions = Sessions.all(act).take(3)
        if (sessions.isEmpty()) add(hint(act, "아직 잰 기록이 없습니다. 설정에서 걸음 재기를 하거나 자동 걸음 기록을 켜세요."))
        sessions.forEach { s ->
            add(text(act, "${s.name.removePrefix("walk_").replace('_', ' ')} · ${if (Sessions.finished(s)) "기록 끝남" else "기록 중"}", 14f, C.MUTED))
        }
        if (Starter.busy) add(hint(act, "앱에 든 기본 걸음 기록·노래·영상을 준비하고 있습니다. 잠시 뒤 새로고침하세요."))
    }
}
