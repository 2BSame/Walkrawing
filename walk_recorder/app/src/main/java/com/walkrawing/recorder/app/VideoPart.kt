package com.walkrawing.recorder.app

import android.content.Intent
import android.view.View
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.Spinner
import com.walkrawing.engine.Period
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 영상: 하루 걸음을 3D 튜브로 그려 카메라가 따라가는 영상 + 그날의 곡. PC 없이 폰 안에서 만든다.
 * 걸음 기록의 GPS 경로가 필요하다(위치를 켜고 걸은 기록).
 * 2026-11-25 사용자 지시: 영상 탭을 없애고 만들기 탭 안의 '영상'으로 옮겼다. owner = 이 부분을 품은 화면(만들기).
 */
class VideoPart(private val act: AppActivity, private val owner: Screen) {
    private var days: List<PhoneMaker.Card>? = null
    private var recs: List<Period.Record> = emptyList()
    private var target: String? = null
    private var shape = "square"
    private var hd = true
    private var genre = 0
    private var busy: String? = null
    private var ratio = 0.0
    private val genres = listOf("random" to "랜덤") + SoundTest.GENRES.map { it to genreName(it) }

    fun load() {
        if (days != null || busy != null) return
        busy = "걸음 기록을 펼쳐 보고 있습니다…"
        act.scope.launch {
            recs = withContext(Dispatchers.Default) { PhoneMaker.records(act) }
            val withGps = recs.filter { it.path.size >= 2 }.map { it.date }.toSet()
            days = (PhoneMaker.cards(recs)["day"] ?: emptyList()).filter { it.id in withGps }
            busy = null
            act.redrawIf(owner)
        }
    }

    fun into(box: LinearLayout) = with(box) {
        load()
        add(hint(act, "하루 걸은 길을 3D로 따라가는 영상에 그날의 곡을 입힙니다."))
        val list = days
        busy?.let { add(hint(act, it)); if (ratio > 0) add(progress(act, (ratio * 100).toInt(), 100, false)) }
        if (list != null && list.isEmpty()) add(hint(act, "위치(GPS)가 있는 걸음 기록이 없습니다. 위치 권한을 켜고 걸어서 기록하세요."))
        if (list != null && list.none { it.id == target }) target = list.firstOrNull()?.id
        list?.forEach { c ->
            val on = c.id == target
            add(vbox(act, padDp = 14, gapDp = 4) {
                background = round(if (on) android.graphics.Color.parseColor("#231419") else C.PANEL, 14f, act, if (on) C.ACCENT else null)
                val n = recs.count { it.date == c.id }
                add(text(act, "${c.id.substring(5).replace('-', '/')}  ${c.title}", 16f, bold = true))
                add(hint(act, "기록 ${n}개"))
                setOnClickListener { target = c.id; act.redraw() }
            })
        }
        add(section(act, "모양"))
        add(segment(act, listOf("square" to "사각 단면", "circle" to "원형 단면"), shape) { shape = it; act.redraw() })
        add(segment(act, listOf("sd" to "540×960", "hd" to "720×1280"), if (hd) "hd" else "sd") { hd = it == "hd"; act.redraw() })
        add(text(act, "곡 장르", 14f, C.MUTED))
        add(Spinner(act).apply {
            adapter = ArrayAdapter(act, android.R.layout.simple_spinner_dropdown_item, genres.map { it.second })
            setSelection(genre)
            onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: android.widget.AdapterView<*>?, v: View?, pos: Int, id: Long) { genre = pos }
                override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
            }
        })
        add(button(act, if (busy != null) "만드는 중…" else "영상 만들기", primary = true) { make() }
            .apply { isEnabled = target != null && busy == null; alpha = if (isEnabled) 1f else .45f })
        add(hint(act, "몇 분 걸립니다. 그동안 앱을 켜 두세요."))

        add(section(act, "만든 영상"))
        val videos = VideoMaker.list(act)
        if (videos.isEmpty()) add(hint(act, "아직 만든 영상이 없습니다."))
        videos.forEach { v ->
            add(vbox(act, padDp = 12, gapDp = 6) {
                background = round(C.PANEL, 10f, act, C.LINE)
                add(text(act, v.title, 16f, bold = true))
                add(hint(act, "${genreName(v.genre)} · ${mmss(v.seconds)} · ${Math.round(v.distanceM)}m · ${"%.1f".format(v.file.length() / 1e6)}MB"))
                add(hbox(act, 8) {
                    add(button(act, "▶ 재생", primary = true) { act.startActivity(Intent(act, VideoPlayerActivity::class.java).putExtra("file", v.file.absolutePath)) }, 0, -2, 1f)
                    add(button(act, "갤러리에 저장") {
                        act.toast(if (runCatching { VideoMaker.saveToGallery(act, v) }.getOrDefault(false)) "갤러리(영화/Walkrawing)에 저장했습니다." else "이 안드로이드 버전에서는 앱 안에서만 볼 수 있습니다.")
                    }, 0, -2, 1f)
                    add(button(act, "삭제", danger = true) { confirm(act, "영상을 지울까요?", "'${v.title}' 영상 파일을 지웁니다.", "삭제", true) { VideoMaker.delete(act, v); act.redraw() } }, -2)
                })
            })
        }
    }

    private fun make() {
        val date = target ?: return
        val opt = VideoMaker.Options(genre = genres[genre].first, shape = shape, width = if (hd) 720 else 540, height = if (hd) 1280 else 960)
        busy = "준비 중…"; ratio = 0.0; act.redraw()
        act.scope.launch {
            try {
                val v = withContext(Dispatchers.Default) {
                    // 진행 알림은 그림 한 장마다 와서, 문구나 1%가 바뀔 때만 다시 그린다(자주 그리면 화면이 튐)
                    var last = ""
                    VideoMaker.make(act, recs, date, opt) { msg, r ->
                        val k = "$msg${(r * 100).toInt()}"
                        if (k != last) { last = k; act.runOnUiThread { busy = msg; ratio = r; act.redrawIf(owner) } }
                    }
                }
                busy = null; ratio = 0.0
                act.toast("영상을 만들었습니다: ${v.title}")
            } catch (e: Throwable) {
                busy = null; ratio = 0.0
                act.toast("만들지 못했습니다: ${e.message ?: e.javaClass.simpleName}")
            }
            act.redrawIf(owner)
        }
    }
}
