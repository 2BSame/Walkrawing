package com.walkrawing.recorder.app

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.walkrawing.engine.Period
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 걸음 기록 고르기(2026-11-26 사용자 지시: 기록이 많으면 보기 힘들어 날짜별로 묶음). 영상·곡 만들기의 '기록 선택'이 같이 쓴다.
 *  위: 날짜 칩(옆으로 넘김, 최근 날짜부터, 그날 기록 수)
 *  아래: 고른 날의 기록을 시간 순으로 한 줄씩(시각 · 길이 · 걸음 · 거리 + 그날 가장 긴 기록 대비 길이 막대)
 * multi = true면 여러 개를 고른다(곡 만들기: 같은 날 안에서). 날짜를 바꾸면 고른 것은 비운다.
 */
class RecordPick(val multi: Boolean) {
    var date: String? = null
    val picked = LinkedHashSet<String>()                       // Record.source
    fun single(): String? = picked.firstOrNull()
}

/** 곡 고르기 상태: 보고 있는 앨범, 고른 곡("앨범id/곡 순번") */
class SongPick { var album: String? = null; var picked: String? = null }

/**
 * 곡 고르기(영상의 '곡 선택', 2026-11-26 사용자 지시: 기록 선택처럼 묶어서).
 *  위: 앨범 칩(옆으로 넘김, 최근 앨범부터, 곡 수) / 아래: 고른 앨범의 곡을 순서대로 한 줄씩(번호 · 제목 · 장르 · 길이 + 길이 막대)
 *  maxSec보다 긴 곡은 "앞 5분만"이라고 적는다.
 */
fun songPicker(act: AppActivity, box: LinearLayout, items: List<Pair<Album, Track>>, pick: SongPick, maxSec: Double, onChange: () -> Unit = { act.redraw() }) = with(box) {
    if (items.isEmpty()) return@with
    fun key(a: Album, t: Track) = "${a.id}/${t.order}"
    val byAlbum = items.groupBy { it.first.id }
    val albums = items.map { it.first }.distinctBy { it.id }.sortedByDescending { it.created }
    if (pick.album == null || pick.album !in byAlbum) pick.album = items.firstOrNull { (a, t) -> key(a, t) == pick.picked }?.first?.id ?: albums.first().id
    val tracks = byAlbum.getValue(pick.album!!).sortedBy { it.second.order }
    if (tracks.none { (a, t) -> key(a, t) == pick.picked }) pick.picked = tracks.first().let { (a, t) -> key(a, t) }

    // 앨범 칩
    add(hscroll(act, hbox(act, 8) {
        for (a in albums) {
            val on = a.id == pick.album
            add(vbox(act) {
                gravity = Gravity.CENTER
                setPadding(act.dp(14), act.dp(8), act.dp(14), act.dp(8))
                background = round(if (on) C.TEXT else C.PANEL2, 18f, act, if (on) null else C.LINE)
                val fg = if (on) Color.parseColor("#111111") else C.TEXT
                add(text(act, a.title, 14f, fg, bold = true, lines = 1))
                add(text(act, "곡 ${byAlbum.getValue(a.id).size}개", 11f, if (on) fg else C.MUTED).apply { gravity = Gravity.CENTER })
                setOnClickListener { if (pick.album != a.id) { pick.album = a.id; pick.picked = null; onChange() } }
            }, -2)
        }
    }))

    // 고른 앨범의 곡
    val longest = tracks.maxOf { it.second.seconds }.coerceAtLeast(1.0)
    add(vbox(act, gapDp = 6) {
        for ((a, t) in tracks) {
            val k = key(a, t)
            val on = k == pick.picked
            add(hbox(act, 12) {
                setPadding(act.dp(14), act.dp(10), act.dp(12), act.dp(10))
                background = round(if (on) Color.parseColor("#231419") else C.PANEL, 12f, act, if (on) C.ACCENT else C.LINE)
                add(text(act, "${t.order}", 18f, if (on) C.ACCENT else C.MUTED, bold = true).apply { gravity = Gravity.CENTER }, act.dp(28))
                add(vbox(act, gapDp = 4) {
                    add(text(act, t.title.ifBlank { a.title }, 15f, bold = true, lines = 1))
                    add(text(act, "${genreName(t.genre)} · ${mmss(t.seconds)}" + if (t.seconds > maxSec) " · 앞 ${(maxSec / 60).toInt()}분만" else "", 12f, C.MUTED))
                    add(FrameLayout(act).apply {
                        background = round(C.PANEL2, 3f, act)
                        addView(View(act).apply { background = round(if (on) C.ACCENT else C.MUTED, 3f, act) }, FrameLayout.LayoutParams(0, -1))
                        post {
                            val full = width
                            getChildAt(0)?.let { c -> val lp = c.layoutParams; lp.width = (full * (t.seconds / longest)).toInt().coerceAtLeast(act.dp(4)); c.layoutParams = lp }
                        }
                    }, -1, act.dp(5))
                }, 0, -2, 1f)
                add(text(act, if (on) "✓" else "", 18f, C.ACCENT, bold = true).apply { gravity = Gravity.CENTER }, act.dp(22))
                setOnClickListener { pick.picked = k; onChange() }
            })
        }
    })
}

fun recordPicker(act: AppActivity, box: LinearLayout, rs: List<Period.Record>, pick: RecordPick, onChange: () -> Unit = { act.redraw() }) = with(box) {
    if (rs.isEmpty()) return@with
    val byDate = rs.groupBy { it.date }.toSortedMap(compareByDescending { it })
    if (pick.date == null || pick.date !in byDate) pick.date = rs.firstOrNull { it.source in pick.picked }?.date ?: byDate.firstKey()
    val dayRecs = byDate.getValue(pick.date!!).sortedBy { it.start }
    pick.picked.retainAll(dayRecs.map { it.source }.toSet())
    if (!pick.multi && pick.picked.isEmpty()) dayRecs.maxByOrNull { it.day?.durationSec ?: 0.0 }?.let { pick.picked += it.source }

    // 날짜 칩
    add(hscroll(act, hbox(act, 8) {
        for ((d, list) in byDate) {
            val on = d == pick.date
            val ld = LocalDate.parse(d)
            add(vbox(act) {
                gravity = Gravity.CENTER
                setPadding(act.dp(14), act.dp(8), act.dp(14), act.dp(8))
                background = round(if (on) C.TEXT else C.PANEL2, 18f, act, if (on) null else C.LINE)
                val fg = if (on) Color.parseColor("#111111") else C.TEXT
                add(text(act, "${ld.monthValue}/${ld.dayOfMonth} (${Period.WEEKDAYS[ld.dayOfWeek.value - 1]})", 14f, fg, bold = true))
                add(text(act, "기록 ${list.size}개", 11f, if (on) fg else C.MUTED).apply { gravity = Gravity.CENTER })
                setOnClickListener { if (pick.date != d) { pick.date = d; pick.picked.clear(); onChange() } }
            }, -2)
        }
    }))

    if (pick.multi) add(hbox(act) {
        add(text(act, "${pick.picked.size}개 골랐습니다", 13f, C.MUTED), 0, -2, 1f)
        val all = pick.picked.size == dayRecs.size
        add(text(act, if (all) "모두 풀기" else "모두 고르기", 13f, C.ACCENT2, bold = true).apply {
            setPadding(act.dp(10), act.dp(6), act.dp(4), act.dp(6))
            setOnClickListener { if (all) pick.picked.clear() else pick.picked += dayRecs.map { it.source }; onChange() }
        }, -2)
    })

    // 고른 날의 기록(시간 순)
    val longest = dayRecs.maxOf { it.day?.durationSec ?: 0.0 }.coerceAtLeast(1.0)
    add(vbox(act, gapDp = 6) {
        for (r in dayRecs) {
            val on = r.source in pick.picked
            val d = r.day ?: continue
            val endHm = runCatching {
                LocalDateTime.parse(r.start.replace(' ', 'T')).plusSeconds(d.durationSec.toLong()).toLocalTime().toString().substring(0, 5)
            }.getOrDefault("")
            add(hbox(act, 12) {
                setPadding(act.dp(14), act.dp(10), act.dp(12), act.dp(10))
                background = round(if (on) Color.parseColor("#231419") else C.PANEL, 12f, act, if (on) C.ACCENT else C.LINE)
                add(vbox(act) {
                    add(text(act, r.start.substring(11, 16), 18f, bold = true))
                    if (endHm.isNotEmpty()) add(text(act, "~ $endHm", 12f, C.MUTED))
                }, act.dp(64))
                add(vbox(act, gapDp = 5) {
                    add(text(act, "${Math.round(d.durationSec / 60)}분 · ${"%,d".format(d.steps)}걸음 · ${"%.1f".format(d.totalDistM / 1000)}km", 14f))
                    add(FrameLayout(act).apply {                      // 길이 막대: 그날 가장 긴 기록 대비
                        background = round(C.PANEL2, 3f, act)
                        addView(View(act).apply { background = round(if (on) C.ACCENT else C.MUTED, 3f, act) }, FrameLayout.LayoutParams(0, -1))
                        post {
                            val full = width
                            getChildAt(0)?.let { c -> val lp = c.layoutParams; lp.width = (full * (d.durationSec / longest)).toInt().coerceAtLeast(act.dp(4)); c.layoutParams = lp }
                        }
                    }, -1, act.dp(6))
                }, 0, -2, 1f)
                add(text(act, if (on) "✓" else if (pick.multi) "○" else "", 18f, if (on) C.ACCENT else C.MUTED, bold = true).apply { gravity = Gravity.CENTER }, act.dp(22))
                setOnClickListener {
                    if (pick.multi) { if (!pick.picked.remove(r.source)) pick.picked += r.source }
                    else { pick.picked.clear(); pick.picked += r.source }
                    onChange()
                }
            })
        }
    })
}
