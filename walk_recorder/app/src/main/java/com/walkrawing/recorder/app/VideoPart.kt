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
 * 2026-11-25 3D 작품 영상: 화면은 정사각(1:1)·액자(4:5), 색(팔레트) 고르기, 3D 작품만 만들기(보관함 > 3D 작품), 영상마다 '3D 보기'.
 * 2026-11-26 사용자 지시: 만들기 방식 셋(자동 = 날짜 / 곡 선택 = 보관함의 곡 / 기록 선택 = 기록 하나), 예상 소요 시간,
 *  메모리가 모자랄 것 같으면 경고(다른 곡·기록을 고르라고), 곡은 5분까지(VideoMaker.MAX_SONG_SEC).
 *  자동은 메모리에 맞게 그날 전체 → 가장 긴 기록 → 다음 기록 순으로 줄여서 만든다(VideoMaker.estimate·withLevels).
 */
class VideoPart(private val act: AppActivity, private val owner: Screen) {
    private var days: List<PhoneMaker.Card>? = null
    private var recs: List<Period.Record> = emptyList()
    private var target: String? = null
    private var mode = "auto"                                   // auto · song · record
    private var pickRec: String? = null                         // 기록 선택: Record.source
    private var pickSong: String? = null                        // 곡 선택: "앨범id/곡 순번"
    private var shape = "square"
    private var hd = true
    private var aspect = "square"
    private var palette = "random"
    private var genre = 0
    private var busy: String? = null
    private var ratio = 0.0
    private val genres = listOf("random" to "랜덤") + SoundTest.GENRES.map { it to genreName(it) }
    // 예측(메모리·시간): 고른 것·설정이 바뀌면 백그라운드에서 다시 잰다
    private var estKey: String? = null
    private var est: VideoMaker.Estimate? = null
    private var estimating = false

    private var loadedKey: String? = null

    /** 새 걸음 기록이 생겼거나 새로고침을 누르면 다시 읽게 한다(영상을 만드는 중이면 그대로) */
    fun reset() { if (busy == null) days = null }

    fun load() {
        if (days != null && busy == null && loadedKey != PhoneMaker.recordsKey(act)) days = null
        if (days != null || busy != null) return
        busy = "걸음 기록을 펼쳐 보고 있습니다…"
        loadedKey = PhoneMaker.recordsKey(act)
        act.scope.launch {
            recs = withContext(Dispatchers.Default) { PhoneMaker.records(act) }
            val withGps = recs.filter { it.path.size >= 2 }.map { it.date }.toSet()
            days = (PhoneMaker.cards(recs)["day"] ?: emptyList()).filter { it.id in withGps }
            busy = null
            act.redrawIf(owner)
        }
    }

    /** 곡 선택에 보일 곡: 폰에 있는 앨범의 다 만든 곡(파일이 있는 것) */
    private fun songs(): List<Pair<Album, Track>> = Offline.albums(act).flatMap { a ->
        a.doneTracks.filter { Offline.file(act, a.id, it.file) != null }.map { a to it }
    }

    private fun recordsWithGps() = recs.filter { it.path.size >= 2 && it.day != null }.sortedByDescending { it.start }

    private fun options() = VideoMaker.Options(genre = genres[genre].first, shape = shape, aspect = aspect, hd = hd, palette = palette)

    /** 지금 고른 재료 */
    private fun source(): VideoMaker.Source? = when (mode) {
        "record" -> recordsWithGps().firstOrNull { it.source == pickRec }?.let { VideoMaker.Source.Record(it) }
        "song" -> songs().firstOrNull { (a, t) -> "${a.id}/${t.order}" == pickSong }?.let { (a, t) -> VideoMaker.Source.Song(a.id, a.title, t) }
        else -> target?.let { VideoMaker.Source.Day(it) }
    }

    // 기록 선택 화면은 곡 만들기와 같은 것(RecordPicker.kt: 날짜별로 묶음, 2026-11-26)
    private val recPick = RecordPick(multi = false)
    private val songPick = SongPick()
    private fun recordPicker(box: LinearLayout, rs: List<Period.Record>) {
        if (recPick.picked.isEmpty()) pickRec?.let { recPick.picked += it }
        recordPicker(act, box, rs, recPick)
        pickRec = recPick.single()
    }

    private fun card(title: String, line: String, on: Boolean, onClick: () -> Unit) = vbox(act, padDp = 14, gapDp = 4) {
        background = round(if (on) android.graphics.Color.parseColor("#231419") else C.PANEL, 14f, act, if (on) C.ACCENT else null)
        add(text(act, title, 16f, bold = true, lines = 1))
        add(hint(act, line))
        setOnClickListener { onClick() }
    }

    fun into(box: LinearLayout) = with(box) {
        load()
        add(hint(act, "걸은 길로 3D 작품을 만들고, 곡을 입혀 영상으로 담습니다."))
        val list = days
        busy?.let { add(hint(act, it)); if (ratio > 0) add(progress(act, (ratio * 100).toInt(), 100, false)) }
        add(segment(act, listOf("auto" to "자동", "song" to "곡 선택", "record" to "기록 선택"), mode) { mode = it; act.redraw() })
        when (mode) {
            "song" -> {
                val ss = songs()
                add(hint(act, "보관함의 곡 하나를 골라 그 곡에 영상을 입힙니다. 곡을 만든 걸음 기록이 3D가 됩니다(5분까지)."))
                if (ss.isEmpty()) add(hint(act, "폰에 있는 곡이 없습니다. 먼저 곡(앨범)을 만드세요."))
                if (ss.isNotEmpty()) {
                    // 곡 선택도 앨범별로 묶음(2026-11-26 사용자 지시): 위 앨범 칩 → 아래 그 앨범의 곡(RecordPicker.kt)
                    songPick.picked = pickSong
                    songPicker(act, this, ss, songPick, VideoMaker.MAX_SONG_SEC)
                    pickSong = songPick.picked
                }
            }
            "record" -> {
                val rs = recordsWithGps()
                add(hint(act, "날짜를 고른 뒤 그날의 기록 하나를 고르세요. 그 기록으로 3D 작품과 새 곡을 만듭니다."))
                if (list != null && rs.isEmpty()) add(hint(act, "위치(GPS)가 있는 걸음 기록이 없습니다. 위치 권한을 켜고 걸어서 기록하세요."))
                if (rs.isNotEmpty()) recordPicker(this, rs)
            }
            else -> {
                add(hint(act, "날짜를 고르면 그날 기록 전체로 만듭니다. 메모리가 모자라면 가장 긴 기록부터 하나만으로 줄여 만듭니다."))
                if (list != null && list.isEmpty()) add(hint(act, "위치(GPS)가 있는 걸음 기록이 없습니다. 위치 권한을 켜고 걸어서 기록하세요."))
                if (list != null && list.none { it.id == target }) target = list.firstOrNull()?.id
                list?.forEach { c ->
                    add(card("${c.id.substring(5).replace('-', '/')}  ${c.title}", "기록 ${recs.count { it.date == c.id }}개", c.id == target) { target = c.id; act.redraw() })
                }
            }
        }
        add(section(act, "모양"))
        add(segment(act, listOf("square" to "사각 단면", "circle" to "원형 단면"), shape) { shape = it; act.redraw() })
        add(segment(act, listOf("square" to "정사각 1:1", "frame" to "액자 4:5"), aspect) { aspect = it; act.redraw() })
        val size = { h: Boolean -> VideoMaker.Options(aspect = aspect, hd = h).let { "${it.width}×${it.height}" } }
        add(segment(act, listOf("sd" to size(false), "hd" to size(true)), if (hd) "hd" else "sd") { hd = it == "hd"; act.redraw() })
        add(text(act, "색", 14f, C.MUTED))
        add(segment(act, listOf("random" to "랜덤") + com.walkrawing.engine.ArtScene.PALETTES.map { it.id to it.name }, palette) { palette = it; act.redraw() })
        if (mode != "song") {
            add(text(act, "곡 장르", 14f, C.MUTED))
            add(Spinner(act).apply {
                adapter = ArrayAdapter(act, android.R.layout.simple_spinner_dropdown_item, genres.map { it.second })
                setSelection(genre)
                onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(p: android.widget.AdapterView<*>?, v: View?, pos: Int, id: Long) {
                        if (genre != pos) { genre = pos; act.redrawIf(owner) }
                    }
                    override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
                }
            })
        }
        // 예상 시간·메모리
        val src = source()
        estimateLine(this, src)
        add(button(act, if (busy != null) "만드는 중…" else "영상 만들기", primary = true) { make(workOnly = false) }
            .apply { isEnabled = src != null && busy == null; alpha = if (isEnabled) 1f else .45f })
        add(hint(act, "그동안 앱을 켜 두세요."))
        add(button(act, "3D 작품만 만들기") { make(workOnly = true) }
            .apply { isEnabled = src != null && busy == null; alpha = if (isEnabled) 1f else .45f })
        add(hint(act, "영상 없이 보관함 > 3D 작품에 담습니다(몇 초)."))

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
                    add(button(act, "삭제", danger = true) { confirm(act, "영상을 지울까요?", "'${v.title}' 영상 파일을 지웁니다. 3D 작품은 보관함에 남습니다.", "삭제", true) { VideoMaker.delete(act, v); act.redraw() } }, -2)
                })
                // 이 영상의 3D 작품(보관함에서 지웠으면 버튼 없음)
                v.work?.takeIf { java.io.File(Works3D.dir(act), "$it.json").isFile }?.let { wid ->
                    add(button(act, "3D 작품 돌려 보기") { Works3D.open(act, wid) })
                }
            })
        }
    }

    /** 예상 소요 시간 + 메모리 경고. 고른 것이 바뀌면 백그라운드에서 다시 잰다 */
    private fun estimateLine(box: LinearLayout, src: VideoMaker.Source?) = with(box) {
        if (src == null || busy != null) return@with
        val opt = options()
        val key = "$mode|$target|$pickRec|$pickSong|$aspect|$hd|${genres[genre].first}|${recs.size}"
        if (key != estKey && !estimating) {
            estimating = true
            act.scope.launch {
                val e = withContext(Dispatchers.Default) { runCatching { VideoMaker.estimate(act, recs, src, opt) }.getOrNull() }
                est = e; estKey = key; estimating = false
                act.redrawIf(owner)
            }
        }
        val e = est
        if (e == null || estKey != key) { add(hint(act, "예상 시간을 재는 중…")); return@with }
        val m = (e.seconds / 60).toInt(); val s = (e.seconds % 60).toInt()
        add(hint(act, "예상 약 ${if (m > 0) "${m}분 " else ""}${s}초 · 영상 ${mmss(e.songSec)} · 메모리 ${e.needMb}MB 필요 / ${e.freeMb}MB 남음"))
        val warn = when {
            !e.ok && mode == "song" -> "이 곡은 길어서 메모리가 모자라 실패할 수 있습니다. 더 짧은 다른 곡을 골라 주세요."
            !e.ok && mode == "record" -> "이 기록은 길어서 메모리가 모자라 실패할 수 있습니다. 다른 기록을 골라 주세요."
            !e.ok -> "메모리가 모자라 실패할 수 있습니다. '기록 선택'으로 짧은 기록을 골라 주세요."
            e.start > 0 -> "그날 기록이 많아 메모리에 맞게 '${e.level?.label?.substringAfter(": ")}' 기록 하나로 만듭니다."
            else -> null
        }
        warn?.let { add(text(act, it, 13f, C.ACCENT)) }
        if (e.trimmed) add(text(act, "곡이 5분을 넘어 5분까지만 씁니다.", 13f, C.ACCENT2))
    }

    private fun make(workOnly: Boolean) {
        val src = source() ?: return
        val e = est
        if (!workOnly && e != null && !e.ok) {
            confirm(act, "메모리가 모자랄 수 있습니다", "고른 ${if (mode == "song") "곡" else "기록"}이 길어 만들다 실패할 수 있습니다. 다른 것을 고르는 것을 권합니다. 그래도 만들까요?", "그래도 만들기") { start(src, workOnly) }
            return
        }
        start(src, workOnly)
    }

    private fun start(src: VideoMaker.Source, workOnly: Boolean) {
        val opt = options()
        busy = "준비 중…"; ratio = 0.0; act.redraw()
        act.scope.launch {
            try {
                val done = withContext(Dispatchers.Default) {
                    // 진행 알림은 그림 한 장마다 와서, 문구나 1%가 바뀔 때만 다시 그린다(자주 그리면 화면이 튐)
                    var last = ""
                    val report = { msg: String, r: Double ->
                        val k = "$msg${(r * 100).toInt()}"
                        if (k != last) { last = k; act.runOnUiThread { busy = msg; ratio = r; act.redrawIf(owner) } }
                    }
                    if (workOnly) "3D 작품을 보관함에 담았습니다: " + VideoMaker.makeWork(act, recs, src, opt, report).title
                    else VideoMaker.make(act, recs, src, opt, report).let { v -> "영상을 만들었습니다(3D 작품도 보관함에): ${v.title}" + (v.note?.let { "\n$it" } ?: "") }
                }
                busy = null; ratio = 0.0; estKey = null
                act.toast(done)
            } catch (e: Throwable) {
                busy = null; ratio = 0.0; estKey = null
                act.toast("만들지 못했습니다: ${e.message ?: e.javaClass.simpleName}")
            }
            act.redrawIf(owner)
        }
    }
}
