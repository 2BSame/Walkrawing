package com.walkrawing.recorder.app

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import kotlinx.coroutines.launch
import org.json.JSONObject

/** 보관함: [앨범] 만든 앨범 / [나만의 보관함] 내가 만든 모음집 / [3D 작품] 돌려 보는 걸음 3D 작품(Works3D) */
class LibraryScreen(act: AppActivity) : Screen(act) {
    override fun signature() = sigAlbums() + sigMine()

    override fun build(): View = page("보관함") {
        val tab = sub ?: "albums"
        add(segment(act, listOf("albums" to "앨범", "mine" to "나만의 보관함", "works" to "3D 작품"), tab) { sub = it; act.redraw() })
        connectionBanner(act)?.let { add(it) }
        if (tab == "works") Works3D.into(act, this)                 // 3D 작품만 돌려 보기(2026-11-25)
        else if (tab == "mine") {
            add(hint(act, "앨범의 곡을 골라 담아 두는 나만의 모음집입니다. 곡 파일을 따로 복사해 두므로 원래 앨범을 지워도 남습니다."))
            val newCard = vbox(act, gapDp = 4) {
                add(text(act, "＋", 40f, C.MUTED).apply {
                    gravity = Gravity.CENTER
                    background = round(C.BG, 8f, act, C.LINE)
                }, -1, act.dp(150))
                add(text(act, "새 모음집", 14f, bold = true))
                setOnClickListener { if (Library.online || !PC_FEATURES) Actions.newMine(act) else act.toast("PC에 연결되어야 만들 수 있습니다.") }
            }
            add(grid(act, Library.mine.map { mineCard(act, it) } + newCard))
        } else {
            if (Library.albums.isEmpty()) add(hint(act, if (Library.online || !PC_FEATURES) "아직 만든 앨범이 없습니다. '만들기'에서 시작하세요." else "폰에 받은 앨범이 없습니다."))
            add(grid(act, Library.albums.map { albumCard(act, it) }))
        }
    }
}

/** 곡 목록 한 줄(번호 · 제목/정보 · 시간 · ⋯) */
fun trackRow(act: AppActivity, n: Int, title: String, line: String, seconds: Double, playing: Boolean, enabled: Boolean,
             onPlay: () -> Unit, menu: () -> List<Pair<String, () -> Unit>>): View = hbox(act, 10) {
    setPadding(act.dp(6), act.dp(10), 0, act.dp(10))
    if (playing) background = round(android.graphics.Color.parseColor("#2A1A20"), 8f, act)
    alpha = if (enabled) 1f else .5f
    add(text(act, if (playing) "♪" else "$n", 15f, if (playing) C.ACCENT else C.MUTED).apply { gravity = Gravity.CENTER }, act.dp(26))
    add(vbox(act) { add(text(act, title, 15f, bold = true, lines = 1)); add(text(act, line, 12f, C.MUTED, lines = 2)) }, 0, -2, 1f)
    add(text(act, if (seconds > 0) mmss(seconds) else "", 13f, C.MUTED), -2)
    add(moreButton(act, menu), -2)
    setOnClickListener { if (enabled) onPlay() }
}

/** 앨범 화면: 표지 · 걸음 데이터 · 곡 목록 · 전체 재생 · 폰에 받기 · 표지 고르기 · 앨범 삭제 */
class AlbumScreen(act: AppActivity, private val id: String) : Screen(act) {
    private var album: Album? = Library.albums.firstOrNull { it.id == id }
    private var showDetail = false
    private var playingKey: String? = null

    override fun signature() = Library.albums.firstOrNull { it.id == id }?.let { "${it.status}:${it.done}:${it.cover}:${it.tracks.size}:${it.title}" } ?: "gone"
    override fun onShown() { act.scope.launch { album = Library.album(act, id) ?: album; act.redrawIf(this@AlbumScreen) } }
    override fun onPlayer() { val k = Player.current?.key; if (k != playingKey) { playingKey = k; act.redrawIf(this) } }

    override fun build(): View {
        Library.albums.firstOrNull { it.id == id }?.let { album = it }
        val a = album ?: return page("앨범") { add(hint(act, "앨범을 읽는 중…")) }
        playingKey = Player.current?.key
        return vbox(act, padDp = 18, gapDp = 12) {
            add(backLink(act, "보관함"))
            val cover = CoverView(act)
            cover.show(act.scope, a.id, a.title, a.coverPath, Offline.file(act, a.id, a.cover))
            cover.setOnClickListener { showDetail = !showDetail; act.redraw() }
            add(hbox(act) { add(cover, act.dp(220), act.dp(220)); gravity = Gravity.CENTER })
            add(text(act, a.kind, 13f, C.ACCENT2, bold = true))
            add(text(act, a.title, 26f, bold = true))
            val secs = a.tracks.sumOf { it.seconds }
            add(hint(act, "${a.tracks.size}곡 · ${mmss(secs)} · 걸음 ${"%,d".format(a.detail?.optInt("steps") ?: 0)} · 만든 날 ${a.created}" +
                if (Offline.has(act, a.id)) " · 폰에 있음" else ""))
            if (a.making || a.status == "failed") { add(progress(act, a.done, a.total, !a.making)); add(hint(act, a.progressText)) }
            if (showDetail) add(detailPanel(a))
            else add(hint(act, "표지를 누르면 걸음 데이터가 나옵니다. 곡 오른쪽 ⋯ 에서 나만의 보관함에 담거나 곡을 지울 수 있습니다."))
            add(hbox(act, 8) {
                add(button(act, "▶ 전체 재생", primary = true) { Player.play(act, a.doneTracks.map { Player.songOf(act, a, it) }); act.openNowPlaying() }
                    .apply { isEnabled = a.doneTracks.isNotEmpty() }, 0, -2, 1f)
                if (PC_FEATURES && !a.id.startsWith("phone_")) add(button(act, if (Offline.has(act, a.id)) "폰에 있음" else "폰에 받기") {
                    if (Offline.has(act, a.id)) Actions.removeOffline(act, a) else Actions.download(act, a)
                }, 0, -2, 1f)
            })
            add(hbox(act, 8) {
                val phone = a.id.startsWith("phone_")
                add(button(act, "표지 고르기") { CoverActivity.open(act, a.id) }.apply { isEnabled = Library.online || phone }, 0, -2, 1f)
                add(button(act, "앨범 삭제", danger = true) { Actions.deleteAlbum(act, a) }.apply { isEnabled = (Library.online || phone) && !a.making }, 0, -2, 1f)
            })
            if (a.tracks.isEmpty() && !a.making) add(hint(act, "곡이 없습니다(모두 지웠거나 옮겼습니다)."))
            val done = a.doneTracks
            a.tracks.forEachIndexed { i, t ->
                val line = if (t.done) t.line else if (t.status == "failed") "만들지 못함: ${t.error}" else "${genreName(t.genre)} · 만드는 중…"
                add(trackRow(act, i + 1, t.title, line, if (t.done) t.seconds else 0.0, Player.isPlaying("a:${a.id}:${t.order}"), t.done,
                    { Player.play(act, done.map { Player.songOf(act, a, it) }, done.indexOf(t)); act.openNowPlaying() }, { Actions.trackMenu(act, a, t) }))
            }
        }
    }

    /** 표지 뒷면 대신: 걸음 수·거리·시간·빠르기·에너지·성격 */
    private fun detailPanel(a: Album): View = vbox(act, padDp = 14, gapDp = 6) {
        background = round(C.PANEL, 12f, act, C.LINE)
        val d = a.detail ?: JSONObject()
        fun stat(k: String, v: String) = vbox(act) { add(hint(act, k)); add(text(act, v, 16f, bold = true)) }
        add(hbox(act, 8) {
            add(stat("걸음", "%,d".format(d.optInt("steps"))), 0, -2, 1f)
            add(stat("거리", "${d.optDouble("distance_km", 0.0)}km"), 0, -2, 1f)
            add(stat("걸은 시간", "${d.optInt("minutes")}분"), 0, -2, 1f)
        })
        add(hbox(act, 8) {
            add(stat("분당 걸음", "${d.optDouble("cadence", 0.0).toInt()}"), 0, -2, 1f)
            add(stat("에너지", "%.2f".format(d.optDouble("energy", 0.0))), 0, -2, 1f)
            add(stat(if (a.scope == "day") "구간" else "걸은 날",
                if (a.scope == "day") "${d.optJSONArray("slots")?.length() ?: 0}" else "${d.optInt("walked_days")}/${d.optInt("total_days")}"), 0, -2, 1f)
        })
        val slots = d.optJSONArray("slots")
        if (slots != null && slots.length() > 0) {
            val max = (0 until slots.length()).maxOf { slots.getJSONObject(it).optInt("steps") }.coerceAtLeast(1)
            add(hint(act, "${d.optString("slot_kind")}별 걸음"))
            add(hbox(act, 3) {
                gravity = Gravity.BOTTOM
                for (i in 0 until slots.length()) {
                    val s = slots.getJSONObject(i)
                    add(View(act).apply { background = round(if (s.optBoolean("walked")) C.ACCENT else C.LINE, 2f, act) },
                        0, act.dp(4 + 60 * s.optInt("steps") / max), 1f)
                }
            }, -1, act.dp(66))
        }
        val mood = d.optJSONObject("mood")
        if (mood != null) {
            val ko = mapOf("bright" to "밝음", "calm" to "차분", "sad" to "쓸쓸", "dreamy" to "몽환", "tense" to "긴장")
            val top = mood.keys().asSequence().map { it to mood.optDouble(it) }.sortedByDescending { it.second }.take(3)
            add(hint(act, "성격 " + top.joinToString(" · ") { "${ko[it.first] ?: it.first} ${"%.2f".format(it.second)}" }))
        }
    }
}

/** 나만의 보관함의 모음집 하나 */
class MineScreen(act: AppActivity, private val id: String) : Screen(act) {
    private var playingKey: String? = null
    override fun signature() = Library.mine.firstOrNull { it.id == id }?.let { "${it.name}:${it.songs.joinToString { s -> s.sid }}" } ?: "gone"
    override fun onPlayer() { val k = Player.current?.key; if (k != playingKey) { playingKey = k; act.redrawIf(this) } }

    override fun build(): View {
        val c = Library.mine.firstOrNull { it.id == id } ?: return page("모음집") { add(hint(act, "모음집이 없습니다.")) }
        playingKey = Player.current?.key
        return vbox(act, padDp = 18, gapDp = 12) {
            add(backLink(act, "나만의 보관함"))
            val cover = CoverView(act)
            cover.show(act.scope, c.id, c.name, c.coverPath, if (PC_FEATURES) null else LocalMine.coverFile(act, c.id))
            add(hbox(act) { add(cover, act.dp(200), act.dp(200)); gravity = Gravity.CENTER })
            add(text(act, "나만의 보관함", 13f, C.ACCENT2, bold = true))
            add(text(act, c.name, 26f, bold = true))
            add(hint(act, "${c.songs.size}곡 · ${mmss(c.songs.sumOf { it.seconds })} · 만든 날 ${c.created}"))
            add(hbox(act, 8) {
                add(button(act, "▶ 전체 재생", primary = true) { Player.play(act, c.songs.map { Player.songOf(act, c, it) }); act.openNowPlaying() }.apply { isEnabled = c.songs.isNotEmpty() }, 0, -2, 1f)
                add(button(act, "이름 바꾸기") { Actions.renameMine(act, c) }, 0, -2, 1f)
            })
            add(button(act, "모음집 삭제", danger = true) { Actions.deleteMine(act, c) })
            if (c.songs.isEmpty()) add(hint(act, "아직 담은 곡이 없습니다. 앨범의 곡 오른쪽 ⋯ 에서 '나만의 보관함에 담기'를 누르세요."))
            c.songs.forEachIndexed { i, s ->
                add(trackRow(act, i + 1, s.title, "${s.line} · ${s.albumTitle}", s.seconds, Player.isPlaying("m:${c.id}:${s.sid}"), true,
                    { Player.play(act, c.songs.map { Player.songOf(act, c, it) }, i); act.openNowPlaying() },
                    { listOfNotNull(
                        "▶ 재생" to { Player.play(act, listOf(Player.songOf(act, c, s))); act.openNowPlaying() },
                        if (Library.albums.any { it.id == s.albumId }) "원래 앨범 열기" to { act.push(AlbumScreen(act, s.albumId)) } else null,
                        "모음집에서 삭제" to { Actions.removeSong(act, c, s) },
                    ) }))
            }
        }
    }
}

/** 작업창: 만드는 중인 앨범 + 표지를 아직 안 고른 앨범(표지 고르기) */
class WorkScreen(act: AppActivity) : Screen(act) {
    override fun signature() = sigAlbums()

    override fun build(): View = page("작업창") {
        connectionBanner(act)?.let { add(it) }
        val making = Library.albums.filter { it.making }
        val noCover = Library.albums.filter { !it.making && it.status != "failed" && it.cover.isBlank() }.take(6)
        if (making.isEmpty() && noCover.isEmpty()) add(hint(act, "지금 하는 작업이 없습니다. '만들기'에서 곡을 만들면 여기서 진행 상황을 보고 표지를 고릅니다."))
        if (making.isNotEmpty()) {
            add(section(act, "만드는 중"))
            making.forEach { a ->
                add(jobCard(act, a))
                add(button(act, if (a.cover.isBlank()) "표지 고르기" else "표지 다시 고르기", primary = a.cover.isBlank()) { CoverActivity.open(act, a.id) })
            }
        }
        if (noCover.isNotEmpty()) {
            add(section(act, "표지를 아직 고르지 않은 앨범"))
            noCover.forEach { a ->
                add(jobCard(act, a))
                add(button(act, "표지 고르기", primary = true) { CoverActivity.open(act, a.id) })
            }
        }
        add(hint(act, if (PC_FEATURES) "표지 고르기는 걸음 기록으로 그린 그림을 고르는 표지 편집기를 앱 안에서 엽니다(PC 앨범은 PC 서버 화면, 폰에서 만든 앨범은 앱에 든 편집기)."
            else "표지 고르기는 걸음 기록으로 그린 그림을 고르는 표지 편집기를 앱 안에서 엽니다."))
    }
}

/**
 * 왼쪽 위 나가기 버튼(‹ 보관함). 2026-11-25 사용자 지시: 누르기 쉽게 크게.
 * 글자를 키우고, 누르는 곳을 위아래·오른쪽으로 넓혔다(최소 높이 52dp).
 */
fun backLink(act: AppActivity, label: String): View = hbox(act, 6) {
    add(text(act, "‹", 34f, C.TEXT).apply { includeFontPadding = false }, -2)
    add(text(act, label, 18f, C.TEXT, bold = true), -2)
    minimumHeight = act.dp(52)
    setPadding(act.dp(2), act.dp(6), act.dp(24), act.dp(6))
    background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(C.LINE), null,
        round(C.TEXT, 12f, act))
    setOnClickListener { act.pop() }
}

fun LinearLayout.space(act: AppActivity, dp: Int) = add(View(act), -1, act.dp(dp))
