package com.walkrawing.recorder.app

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupMenu

/** 여러 화면이 같이 쓰는 카드: 앨범 · 모음집 · 만드는 중 · 2칸 격자 · ⋯ 메뉴 */

fun sigAlbums() = Library.online.toString() + Library.albums.joinToString("|") { "${it.id}:${it.status}:${it.done}:${it.cover}:${it.tracks.size}:${it.title}" }
fun sigMine() = Library.mine.joinToString("|") { "${it.id}:${it.name}:${it.songs.size}" }

/** ⋯ 메뉴: items = (글, 할 일). 글 앞에 "!"를 붙이면 꺼진 항목 */
fun moreMenu(anchor: View, items: List<Pair<String, () -> Unit>>) {
    val m = PopupMenu(anchor.context, anchor)
    items.forEachIndexed { i, (label, _) -> m.menu.add(0, i, i, label.removePrefix("!")).isEnabled = !label.startsWith("!") }
    m.setOnMenuItemClickListener { items[it.itemId].second(); true }
    m.show()
}

fun moreButton(act: AppActivity, items: () -> List<Pair<String, () -> Unit>>) =
    text(act, "⋯", 20f, C.MUTED).apply {
        gravity = Gravity.CENTER
        setPadding(act.dp(10), 0, act.dp(6), 0)
        setOnClickListener { moreMenu(it, items()) }
    }

fun albumCard(act: AppActivity, a: Album, widthDp: Int? = null): View = vbox(act, gapDp = 4) {
    val cover = CoverView(act)
    cover.show(act.scope, a.id, a.title, a.coverPath, Offline.file(act, a.id, a.cover))
    add(cover)
    if (a.making) add(text(act, a.progressText, 12f, C.ACCENT2))
    add(hbox(act) {
        add(text(act, a.title, 14f, bold = true, lines = 2), 0, -2, 1f)
        add(moreButton(act) { Actions.albumMenu(act, a) }, -2)
    })
    add(text(act, "${a.kind} · ${a.tracks.size}곡" + if (Offline.has(act, a.id)) " · 폰에 있음" else "", 12f, C.MUTED, lines = 2))
    setOnClickListener { act.push(AlbumScreen(act, a.id)) }
    if (widthDp != null) layoutParams = LinearLayout.LayoutParams(act.dp(widthDp), -2)
}

fun mineCard(act: AppActivity, c: Mine, widthDp: Int? = null): View = vbox(act, gapDp = 4) {
    val cover = CoverView(act)
    cover.show(act.scope, c.id, c.name, c.coverPath, if (PC_FEATURES) null else LocalMine.coverFile(act, c.id))
    add(cover)
    add(hbox(act) {
        add(text(act, c.name, 14f, bold = true, lines = 1), 0, -2, 1f)
        add(moreButton(act) { Actions.mineMenu(act, c) }, -2)
    })
    add(text(act, "나만의 보관함 · ${c.songs.size}곡", 12f, C.MUTED))
    setOnClickListener { act.push(MineScreen(act, c.id)) }
    if (widthDp != null) layoutParams = LinearLayout.LayoutParams(act.dp(widthDp), -2)
}

/** 2칸 격자 */
fun grid(act: AppActivity, views: List<View>): View = vbox(act, gapDp = 18) {
    views.chunked(2).forEach { pair ->
        add(hbox(act, 14) {
            pair.forEach { add(it, 0, -2, 1f) }
            if (pair.size == 1) add(View(act), 0, 1, 1f)
        })
    }
}

/** 가로로 흘러가는 줄(홈) */
fun row(act: AppActivity, views: List<View>): View = hscroll(act, hbox(act, 14) { views.forEach { addView(it) } })

fun jobCard(act: AppActivity, a: Album): View = hbox(act, 12) {
    background = round(C.PANEL, 12f, act, C.LINE)
    setPadding(act.dp(10), act.dp(10), act.dp(10), act.dp(10))
    val cover = CoverView(act)
    cover.show(act.scope, a.id, "", a.coverPath)
    add(cover, act.dp(56), act.dp(56))
    add(vbox(act, gapDp = 3) {
        add(text(act, a.title, 15f, bold = true, lines = 1))
        add(text(act, "${SCOPES[a.scope] ?: ""} 앨범 · ${if (a.cover.isBlank()) "표지 아직" else "표지 확정"}", 12f, C.MUTED))
        add(progress(act, a.done, a.total, !a.making))
        add(text(act, a.progressText, 12f, C.MUTED))
    }, 0, -2, 1f)
    setOnClickListener { act.push(AlbumScreen(act, a.id)) }
}

fun section(act: AppActivity, title: String, more: String? = null, onMore: (() -> Unit)? = null): View = hbox(act) {
    add(text(act, title, 19f, bold = true), 0, -2, 1f)
    if (more != null) add(text(act, more, 14f, C.MUTED).apply { setOnClickListener { onMore?.invoke() } }, -2)
}

fun hint(act: AppActivity, s: String) = text(act, s, 13f, C.MUTED)
