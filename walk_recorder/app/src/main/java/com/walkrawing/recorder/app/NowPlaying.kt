package com.walkrawing.recorder.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.Gravity
import android.view.View
import android.widget.SeekBar
import android.widget.TextView
import java.io.File

/**
 * 재생 아이콘(재생·멈춤·이전·다음)을 직접 그린다. 글자(⏸ ⏮ ⏭)는 삼성 폰에서 노란 배경의 이모지로 보여서 바꿨다(2026-11-24).
 * circle = true면 흰 원 안에 어두운 아이콘(큰 재생 버튼).
 */
class IconView(ctx: Context, kind: String, private val color: Int = C.TEXT, private val circle: Boolean = false) : View(ctx) {
    var kind: String = kind
        set(v) { if (field != v) { field = v; invalidate() } }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val s = minOf(w, h)
        val cx = w / 2; val cy = h / 2
        var fg = color
        if (circle) {
            paint.color = Color.WHITE
            c.drawCircle(cx, cy, s / 2, paint)
            fg = Color.parseColor("#111111")
        }
        paint.color = fg
        val u = s * (if (circle) 0.22f else 0.30f)               // 아이콘 반 크기
        when (kind) {
            "play" -> c.drawPath(Path().apply { moveTo(cx - u * 0.75f, cy - u); lineTo(cx + u, cy); lineTo(cx - u * 0.75f, cy + u); close() }, paint)
            "pause" -> {
                val bw = u * 0.55f; val gap = u * 0.35f
                c.drawRoundRect(cx - gap - bw, cy - u, cx - gap, cy + u, bw / 4, bw / 4, paint)
                c.drawRoundRect(cx + gap, cy - u, cx + gap + bw, cy + u, bw / 4, bw / 4, paint)
            }
            "refresh" -> {                                        // 새로고침: 열린 원 + 화살촉
                val ring = Paint(paint).apply { style = Paint.Style.STROKE; strokeWidth = u * 0.26f; strokeCap = Paint.Cap.ROUND }
                val r = u * 0.78f
                c.drawArc(cx - r, cy - r, cx + r, cy + r, -60f, 290f, false, ring)
                val ax = cx + r * kotlin.math.cos(Math.toRadians(-60.0)).toFloat(); val ay = cy + r * kotlin.math.sin(Math.toRadians(-60.0)).toFloat()
                c.drawPath(Path().apply { moveTo(ax + u * 0.42f, ay - u * 0.05f); lineTo(ax - u * 0.1f, ay - u * 0.45f); lineTo(ax - u * 0.12f, ay + u * 0.3f); close() }, paint)
            }
            "gear" -> {                                           // 톱니바퀴: 둥근 테 + 톱니 8개
                val ring = Paint(paint).apply { style = Paint.Style.STROKE; strokeWidth = u * 0.34f }
                c.drawCircle(cx, cy, u * 0.62f, ring)
                for (k in 0 until 8) {
                    c.save(); c.rotate(45f * k, cx, cy)
                    c.drawRoundRect(cx - u * 0.17f, cy - u * 1.08f, cx + u * 0.17f, cy - u * 0.7f, u * 0.05f, u * 0.05f, paint)
                    c.restore()
                }
            }
            "prev", "next" -> {
                val dir = if (kind == "next") 1f else -1f
                c.drawPath(Path().apply { moveTo(cx - dir * u, cy - u); lineTo(cx + dir * u * 0.6f, cy); lineTo(cx - dir * u, cy + u); close() }, paint)
                val bx = cx + dir * u * 0.75f; val bw = u * 0.28f
                c.drawRect(minOf(bx, bx + dir * bw), cy - u, maxOf(bx, bx + dir * bw), cy + u, paint)
            }
        }
    }
}

/** 재생 중인 곡의 앨범(폰 앨범) 또는 모음집에서 표지 그림 파일 */
private fun coverOf(act: AppActivity, s: Player.Song): Pair<String, File?> {
    s.ownerAlbum?.let { id ->
        val a = Library.albums.firstOrNull { it.id == id } ?: Offline.album(act, id)
        if (a != null) return a.coverPath to Offline.file(act, a.id, a.cover)
    }
    s.ownerMine?.let { id -> LocalMine.coverFile(act, id, s.ownerSid)?.let { return "" to it } }
    return s.coverPath to null
}

/**
 * 지금 재생 화면(2026-11-24 사용자 지시, 음악 앱처럼): 큰 표지 · 곡 제목 · 앨범 · 진행 막대 · 이전/재생/다음 · 이 목록의 곡들.
 * 아래 재생 막대를 누르거나 앨범에서 곡을 틀면 열린다.
 */
class NowPlayingScreen(act: AppActivity) : Screen(act) {
    private var shownKey: String? = null
    private var seek: SeekBar? = null
    private var tPos: TextView? = null
    private var tDur: TextView? = null
    private var playBtn: IconView? = null

    override fun onPlayer() {
        val s = Player.current
        if (s?.key != shownKey) { act.redrawIf(this); return }
        seek?.let { if (!it.isPressed && Player.duration > 0) it.progress = Player.position * 1000 / Player.duration }
        tPos?.text = mmss(Player.position / 1000.0)
        tDur?.text = mmss(Player.duration / 1000.0)
        playBtn?.kind = if (Player.playing) "pause" else "play"
    }

    override fun build(): View {
        val s = Player.current
        shownKey = s?.key
        return vbox(act, padDp = 22, gapDp = 14) {
            add(hbox(act) {
                add(text(act, "⌄", 26f, C.TEXT).apply { setPadding(0, 0, act.dp(16), 0); setOnClickListener { act.pop() } }, -2)
                add(text(act, "지금 재생 중", 14f, C.MUTED).apply { gravity = Gravity.CENTER }, 0, -2, 1f)
                add(View(act), act.dp(26), 1)
            })
            if (s == null) { add(hint(act, "재생 중인 곡이 없습니다.")); return@vbox }
            val cover = CoverView(act)
            val (srv, local) = coverOf(act, s)
            cover.show(act.scope, s.ownerAlbum ?: s.key, s.title, srv, local)
            cover.background = round(C.PANEL2, 14f, act)
            add(cover)
            s.ownerAlbum?.let { id -> cover.setOnClickListener { act.push(AlbumScreen(act, id)) } }
            add(vbox(act, gapDp = 2) {
                add(text(act, s.title, 26f, bold = true, lines = 2))
                add(text(act, s.sub, 16f, C.MUTED, lines = 1))
            })
            seek = SeekBar(act).apply {
                max = 1000
                if (Player.duration > 0) progress = Player.position * 1000 / Player.duration
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {}
                    override fun onStartTrackingTouch(sb: SeekBar) {}
                    override fun onStopTrackingTouch(sb: SeekBar) { if (Player.duration > 0) Player.seek(act, sb.progress * Player.duration / 1000) }
                })
            }
            add(seek!!)
            tPos = text(act, mmss(Player.position / 1000.0), 12f, C.MUTED)
            tDur = text(act, mmss(Player.duration / 1000.0), 12f, C.MUTED).apply { gravity = Gravity.END }
            add(hbox(act) { add(tPos!!, 0, -2, 1f); add(tDur!!, 0, -2, 1f) })
            add(hbox(act, 26) {
                gravity = Gravity.CENTER
                add(IconView(act, "prev").apply { setOnClickListener { Player.prev(act) } }, act.dp(48), act.dp(48))
                playBtn = IconView(act, if (Player.playing) "pause" else "play", circle = true).apply { setOnClickListener { Player.toggle(act) } }
                add(playBtn!!, act.dp(76), act.dp(76))
                add(IconView(act, "next").apply { setOnClickListener { Player.next(act) } }, act.dp(48), act.dp(48))
            })
            // 이 목록(앨범·모음집)의 곡들
            if (Player.queue.size > 1) {
                add(section(act, "이 목록의 곡 ${Player.queue.size}개"))
                Player.queue.forEachIndexed { i, q ->
                    add(trackRow(act, i + 1, q.title, q.sub, 0.0, i == Player.index, true, { Player.play(act, Player.queue, i) }, { emptyList() }))
                }
            }
        }
    }
}

/** 아래 재생 막대·앨범에서 재생을 시작하면 지금 재생 화면을 연다(이미 열려 있으면 그대로) */
fun AppActivity.openNowPlaying() { if (current() !is NowPlayingScreen) push(NowPlayingScreen(this)) }

