package com.walkrawing.recorder.app

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaCodecList
import android.os.Build
import android.provider.MediaStore
import com.walkrawing.engine.ArtCamera
import com.walkrawing.engine.ArtInfo
import com.walkrawing.engine.ArtMotion
import com.walkrawing.engine.ArtRenderer
import com.walkrawing.engine.ArtScene
import com.walkrawing.engine.ArtTimeline
import com.walkrawing.engine.Period
import com.walkrawing.engine.VideoPlan
import com.walkrawing.engine.Walk3D
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDate
import org.json.JSONObject

/**
 * 하루 걸음 영상(2-8, 2026-11-25 작품 영상으로 바꿈): 그날의 GPS 경로로 3D 작품(ArtScene: 걸음 튜브 + 추상미술 구조물 + 걸음 1~2초로 만든 조각)을
 * 만들고, 카메라(ArtCamera)가 처음 3초·끝 3초는 전체를, 그 사이는 숨긴 흰 공(현재 위치)을 기준으로 돌며 따라간다. 그날의 곡을 깔아 MP4로 저장한다.
 *  기록(하루 묶음) → 걸음 조각 재료(GaitReader) → 장면 → 곡 만들기(Period·SoundTest.renderPcm) → 길이 = 곡 길이 → 장면 그리기(ArtRenderer) → H.264 + AAC → MediaMuxer.
 *  화면은 정사각(1:1) 또는 미술관 액자 비율(4:5). 같은 장면은 보관함의 '3D 작품'에도 담는다(Works3D).
 * 그리기·카메라 계산은 engine(JVM 테스트 ArtSceneTest). 이 파일은 안드로이드 인코더(MediaCodec)와 파일만 다룬다.
 */
object VideoMaker {
    /**
     * aspect = "square"(1:1) / "frame"(4:5, 미술관 액자), hd = 또렷하게(정사각 960, 액자 768×960) / 보통(720, 576×720).
     * palette = ArtScene 팔레트 id 또는 "random"
     */
    class Options(val genre: String = "pop", val shape: String = "square", val aspect: String = "square", val hd: Boolean = true,
                  val palette: String = "random", val fps: Int = 24) {
        val width get() = if (aspect == "frame") (if (hd) 768 else 576) else (if (hd) 960 else 720)
        val height get() = if (aspect == "frame") (if (hd) 960 else 720) else (if (hd) 960 else 720)
    }

    fun dir(ctx: Context) = File(ctx.filesDir, "videos").apply { mkdirs() }

    /** note = 만든 뒤 알릴 말(메모리에 맞게 기록 하나로 줄였거나 곡을 5분에서 잘랐을 때) */
    class Video(val id: String, val file: File, val title: String, val genre: String, val seconds: Double, val distanceM: Double,
                val work: String? = null, val aspect: String = "", val note: String? = null)

    fun list(ctx: Context): List<Video> = dir(ctx).listFiles { f -> f.name.endsWith(".json") }?.mapNotNull { j ->
        runCatching {
            val o = JSONObject(j.readText()); val id = j.nameWithoutExtension
            File(dir(ctx), "$id.mp4").takeIf { it.isFile }?.let {
                Video(id, it, o.optString("title"), o.optString("genre"), o.optDouble("seconds"), o.optDouble("distance_m"),
                    o.optString("work").ifBlank { null }, o.optString("aspect"))
            }
        }.getOrNull()
    }?.sortedByDescending { it.id } ?: emptyList()

    fun delete(ctx: Context, v: Video) { v.file.delete(); File(dir(ctx), v.id + ".json").delete() }

    /** 갤러리(영화 폴더)에 복사. 안드로이드 10 이상은 권한 없이, 그보다 낮으면 앱 전용 폴더에 두고 false */
    fun saveToGallery(ctx: Context, v: Video): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val cv = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "Walkrawing_${v.id}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Walkrawing")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv) ?: return false
        ctx.contentResolver.openOutputStream(uri)?.use { o -> v.file.inputStream().use { it.copyTo(o) } }
        return true
    }

    // ------------------------------------------------------------------ 무엇으로 만들까(2026-11-26 사용자 지시: 자동 · 곡 선택 · 기록 선택)
    /** 영상의 재료. Day = 그날(자동), Record = 기록 하나, Song = 보관함의 곡 하나(그 곡을 만든 기록이 3D가 된다) */
    sealed class Source {
        class Day(val date: String) : Source()
        class Record(val rec: Period.Record) : Source()
        class Song(val albumId: String, val albumTitle: String, val track: Track) : Source()
    }

    /** 노래(영상) 길이 상한: 5분(2026-11-26 사용자 지시). 더 긴 곡은 5분에서 자르고 끝을 서서히 줄인다 */
    const val MAX_SONG_SEC = 300.0
    /** 새로 만드는 곡의 길이(자동·기록 선택) */
    const val NEW_SONG_SEC = 120.0

    /** 한 단계(어떤 기록들로 만들지)와 그 이름 */
    class Level(val recs: List<Period.Record>, val label: String)

    /**
     * 메모리·시간 예측. level = 메모리에 맞는 첫 단계(전체 → 가장 긴 기록 → 다음 기록 …), ok = 그 단계로도 넉넉한가.
     * needMb·freeMb = 예상 최대 사용량·지금 남은 양(MB), seconds = 예상 소요 시간, songSec = 영상(곡) 길이
     */
    class Estimate(val levels: List<Level>, val start: Int, val needMb: Int, val freeMb: Int, val ok: Boolean,
                   val seconds: Double, val songSec: Double, val trimmed: Boolean) {
        val level get() = levels.getOrNull(start)
    }

    private fun hm(r: Period.Record) = r.start.substring(11, 16)
    private fun durMs(r: Period.Record) = r.path.maxOfOrNull { it.tMs }?.minus(r.path.minOf { it.tMs }) ?: 0.0

    /** 재료 → 단계들: 처음은 전체, 기록이 여럿이면 그다음은 긴 기록부터 하나씩 */
    fun levels(all: List<Period.Record>, src: Source, ctx: Context? = null): List<Level> {
        val recs: List<Period.Record> = when (src) {
            is Source.Day -> all.filter { it.date == src.date && it.day != null && it.path.size >= 2 }
            is Source.Record -> listOf(src.rec)
            is Source.Song -> songRecords(all, src, ctx)
        }.sortedBy { it.start }
        if (recs.isEmpty()) return emptyList()
        val out = ArrayList<Level>()
        out += Level(recs, if (recs.size == 1) "기록 ${hm(recs[0])}" else "그날 기록 ${recs.size}개 전체")
        if (recs.size > 1) recs.sortedByDescending { durMs(it) }.forEach { out += Level(listOf(it), "가장 긴 기록부터: ${hm(it)}") }
        return out
    }

    /** 곡을 만든 기록: 하루 앨범의 첫 곡 = 그날 전체, 나머지 곡 = 제목의 시각(HH:MM 걸음)과 같은 기록. 주간·월간은 앨범 날짜의 기록 전부 */
    private fun songRecords(all: List<Period.Record>, src: Source.Song, ctx: Context?): List<Period.Record> {
        val a = ctx?.let { Offline.album(it, src.albumId) }
        val dates = a?.raw?.optJSONArray("dates")?.let { d -> List(d.length()) { d.getString(it) } }?.toSet() ?: emptySet()
        val mine = all.filter { it.date in dates && it.day != null && it.path.size >= 2 }
        if (a?.scope == "day" && src.track.order > 1) {
            val t = Regex("""(\d{1,2}):(\d{2})""").find(src.track.title)?.value
            mine.firstOrNull { hm(it) == t }?.let { return listOf(it) }
        }
        return mine
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("video_make", Context.MODE_PRIVATE)

    /** 지금 쓸 수 있는 메모리(바이트) */
    private fun freeBytes(): Long {
        System.gc()
        val rt = Runtime.getRuntime()
        return rt.maxMemory() - (rt.totalMemory() - rt.freeMemory())
    }

    /**
     * 한 단계의 예상 최대 메모리(바이트). 단계마다 따로 쓰고 비우므로 가장 큰 단계 + 바탕:
     *  걸음 조각 읽기(가장 큰 기록 CSV × 1.6) / 곡 만들기(소리 × 3, 풍악은 국악 녹음 +64MB) 또는 곡 풀기(소리 × 1.2) /
     *  그리기(화소 × 27바이트 + 인코더) + 소리
     */
    private fun needBytes(ctx: Context, opt: Options, level: Level, songSec: Double, newSong: Boolean, genre: String?): Long {
        val sessions = runCatching { Uploads.sessions(ctx) }.getOrDefault(emptyList())
        val csv = level.recs.maxOfOrNull { GaitReader.csvBytes(ctx, it, sessions) } ?: 0L
        val pcm = (songSec * SongAudio.RATE * 4).toLong()
        val px = opt.width.toLong() * opt.height
        val gait = (csv * 1.6).toLong()
        val song = if (newSong) pcm * 3 + (if (genre == "pungak" || genre == "random") 64L shl 20 else 16L shl 20) else (pcm * 1.2).toLong()
        val draw = px * 27 + (12L shl 20) + pcm
        return (24L shl 20) + maxOf(gait, song, draw)
    }

    /** 예상 소요 시간(초): 장면 그리기(이 폰에서 잰 값으로 고쳐 감) + 곡 만들기·풀기 + 걸음 조각 읽기 */
    private fun needSeconds(ctx: Context, opt: Options, level: Level, songSec: Double, newSong: Boolean, genre: String?): Double {
        val p = prefs(ctx)
        val msPerMpx = p.getFloat("ms_per_mpx", 80f).toDouble()
        val frames = songSec * opt.fps
        val draw = frames * msPerMpx * (opt.width * opt.height / 1e6) / 1000
        val song = if (newSong) p.getFloat("song_sec_" + (genre ?: "pop"), if (genre == "pungak") 90f else 45f).toDouble() else 6.0
        return draw + song + level.recs.size * 4.0 + 4
    }

    /** 만들기 전 예측(화면에 보여 줄 값). 메모리가 모자라면 단계를 내려 본다 */
    fun estimate(ctx: Context, all: List<Period.Record>, src: Source, opt: Options): Estimate? {
        val lv = levels(all, src, ctx)
        if (lv.isEmpty()) return null
        val newSong = src !is Source.Song
        val raw = if (src is Source.Song) src.track.seconds.takeIf { it > 0 } ?: Offline.file(ctx, src.albumId, src.track.file)?.let { SongAudio.seconds(it) } ?: NEW_SONG_SEC else NEW_SONG_SEC
        val songSec = minOf(raw, MAX_SONG_SEC)
        val genre = if (src is Source.Song) src.track.genre else opt.genre
        val free = freeBytes()
        var start = lv.indices.firstOrNull { needBytes(ctx, opt, lv[it], songSec, newSong, genre) < free * 0.85 } ?: -1
        val ok = start >= 0
        if (!ok) start = lv.size - 1
        val need = needBytes(ctx, opt, lv[start], songSec, newSong, genre)
        return Estimate(lv, start, (need shr 20).toInt(), (free shr 20).toInt(), ok, needSeconds(ctx, opt, lv[start], songSec, newSong, genre), songSec, raw > MAX_SONG_SEC)
    }

    /** 장면 준비: 경로 + 걸음 조각 재료 + 새 무작위 값(만들 때마다·노래마다 다른 작품) */
    private class Prepared(val path: Walk3D.Path, val input: ArtScene.Input, val scene: ArtScene.Scene, val title: String, val salt: Long, val date: String)

    private fun prepare(ctx: Context, level: Level, title: String, opt: Options, onProgress: (String, Double) -> Unit): Prepared {
        val todays = level.recs.filter { it.day != null }
        require(todays.isNotEmpty()) { "걸은 기록이 없습니다." }
        val pts = Walk3D.mergeDay(todays.map { it.path })
        require(pts.size >= 2) { "기록에 GPS 위치가 없어 경로를 그릴 수 없습니다(실내이거나 위치를 껐을 수 있습니다)." }
        val path = Walk3D.pathTo3D(pts)
        onProgress("걸음 조각을 고르는 중…", 0.0)
        val clips = GaitReader.clips(ctx, todays, GaitReader.count(path.durationSec))
        val salt = java.security.SecureRandom().nextLong()
        val palette = if (opt.palette == "random") ArtScene.PALETTES[java.util.Random(salt).nextInt(ArtScene.PALETTES.size)].id else opt.palette
        // 진행도마다 걸음 템포·하루 중 시각(인포그래픽·움직임 색). 못 만들면 없이
        val timeline = runCatching { ArtTimeline.build(todays) }.getOrNull()
        val input = ArtScene.Input(path.vecs, clips, salt, palette, opt.shape, path.durationSec, path.distanceM, timeline?.first, timeline?.second)
        return Prepared(path, input, ArtScene.compose(input), title, salt, todays.first().date)
    }

    private fun titleOf(src: Source, level: Level): String {
        val d = LocalDate.parse(level.recs.first().date)
        val md = "${d.monthValue}월 ${d.dayOfMonth}일"
        return when {
            src is Source.Song -> src.track.title.ifBlank { src.albumTitle }
            level.recs.size == 1 && (src is Source.Record || level.label.startsWith("가장")) -> "$md ${hm(level.recs[0])} 걸음"
            else -> "$md, 하루 걸음"
        }
    }

    /**
     * 단계를 내려 가며 해 보기: 예측으로 고른 단계부터 시작하고, 그래도 메모리가 모자라 실패하면(OutOfMemoryError) 다음 단계(다음으로 긴 기록 하나)로.
     * 반환 = (결과, 실제로 쓴 단계)
     */
    private fun <T> withLevels(ctx: Context, all: List<Period.Record>, src: Source, opt: Options, onProgress: (String, Double) -> Unit,
                               body: (Level) -> T): Pair<T, Level> {
        val est = estimate(ctx, all, src, opt) ?: error("만들 기록이 없습니다.")
        var last: Throwable? = null
        for (i in est.start until est.levels.size) {
            val lv = est.levels[i]
            if (i > est.start) onProgress("메모리가 모자라 줄여서 다시: ${lv.label}", 0.0)
            try { return body(lv) to lv } catch (e: OutOfMemoryError) { last = e; System.gc() }
        }
        throw IllegalStateException("메모리가 모자라 만들지 못했습니다. 더 짧은 곡이나 기록을 골라 주세요.", last)
    }

    /** 영상 없이 3D 작품만(보관함 > 3D 작품). 몇 초 걸린다 */
    fun makeWork(ctx: Context, all: List<Period.Record>, src: Source, opt: Options, onProgress: (String, Double) -> Unit): Works3D.Work =
        withLevels(ctx, all, src, opt, onProgress) { lv ->
            val p = prepare(ctx, lv, titleOf(src, lv), opt, onProgress)
            onProgress("작품을 담는 중…", 0.5)
            Works3D.save(ctx, p.title, p.date, p.input, null, p.scene)
        }.first

    /** 영상 만들기. 오래 걸리므로 백그라운드에서. onProgress(설명, 0~1). 줄여서 만들었으면 Video.note에 적는다 */
    fun make(ctx: Context, all: List<Period.Record>, src: Source, opt: Options, onProgress: (String, Double) -> Unit): Video {
        val est = estimate(ctx, all, src, opt)
        val (v, lv) = withLevels(ctx, all, src, opt, onProgress) { lv -> makeLevel(ctx, src, lv, opt, onProgress) }
        val note = when {
            est != null && lv !== est.levels[0] -> "그날 기록이 많아 메모리에 맞게 '${lv.label.substringAfter(": ")}' 기록 하나로 만들었습니다."
            est?.trimmed == true -> "곡이 길어 5분까지만 썼습니다."
            else -> null
        }
        return Video(v.id, v.file, v.title, v.genre, v.seconds, v.distanceM, v.work, v.aspect, note)
    }

    private fun makeLevel(ctx: Context, src: Source, level: Level, opt: Options, onProgress: (String, Double) -> Unit): Video {
        val p = prepare(ctx, level, titleOf(src, level), opt, onProgress)
        val path = p.path
        val salt = p.salt
        val t0 = System.currentTimeMillis()
        // 1) 곡: 새로 만들기(자동·기록) 또는 보관함의 곡 풀기(곡 선택, 5분까지)
        val genre: String; val bpm: Double; val pcm: ShortArray
        if (src is Source.Song) {
            onProgress("곡을 여는 중…", 0.0)
            val f = Offline.file(ctx, src.albumId, src.track.file) ?: error("곡 파일이 폰에 없습니다.")
            pcm = SongAudio.decode(f, MAX_SONG_SEC)
            genre = src.track.genre; bpm = src.track.bpm.toDouble()
        } else {
            onProgress("곡을 만드는 중…", 0.0)
            val unit = Period.dayUnit(LocalDate.parse(p.date), level.recs)
            // 만들 때마다 다른 곡(앨범과 같은 방식: 새 무작위 값으로 장르·곡 시드)
            genre = if (opt.genre == "random") PhoneMaker.randomGenres(3, java.util.Random(salt)).last() else opt.genre
            val job = PhoneMaker.varyPop(listOf(Period.Job(0, "video_${p.date}", unit, PhoneMaker.songSeed(Period.unitSeed(unit), salt, 0), genre, NEW_SONG_SEC,
                "${unit.title} 영상")), java.util.Random(salt)).first().first
            val song = Period.compose(job)
            val full = SoundTest.renderPcm(ctx, genre, song.midi, song.ng)
            pcm = if (full.size / 2 > MAX_SONG_SEC * SongAudio.RATE) full.copyOf((MAX_SONG_SEC * SongAudio.RATE).toInt() * 2) else full
            bpm = song.bpm.toDouble()
            prefs(ctx).edit().putFloat("song_sec_$genre", ((System.currentTimeMillis() - t0) / 1000.0).toFloat()).apply()
        }
        System.gc()

        // 2) 영상 + 소리
        val id = p.date.replace("-", "") + "_" + System.currentTimeMillis() % 100000
        val out = File(dir(ctx), "$id.mp4")
        val plan = VideoPlan.plan(pcm.size / 2, opt.fps)
        val size = pickSize(opt)
        onProgress("카메라 길을 짜는 중…", 0.0)
        val tDraw = System.currentTimeMillis()
        try {
            encode(out, p.scene, salt, size.first, size.second, opt.fps, plan, pcm,
                p.title to "걸음, 3D · ${VideoPlan.info(path.distanceM, path.durationSec)} · ${genreName(genre)}", genre, bpm) { onProgress("영상을 그리는 중…", it) }
        } catch (e: Throwable) { out.delete(); throw e }
        // 이 폰에서 장면 한 장(백만 화소당) 그리는 데 걸린 시간 → 다음 예측에(반씩 섞어 고쳐 감)
        val ms = (System.currentTimeMillis() - tDraw).toDouble() / plan.frames / (size.first * size.second / 1e6)
        val pr = prefs(ctx); pr.edit().putFloat("ms_per_mpx", ((pr.getFloat("ms_per_mpx", ms.toFloat()) + ms) / 2).toFloat()).apply()
        // 같은 장면을 보관함의 3D 작품에도
        val work = runCatching { Works3D.save(ctx, p.title, p.date, p.input, id, p.scene).id }.getOrNull()
        File(dir(ctx), "$id.json").writeText(JSONObject().put("title", p.title).put("genre", genre).put("seconds", plan.seconds)
            .put("distance_m", path.distanceM).put("date", p.date).put("shape", opt.shape).put("aspect", opt.aspect)
            .put("palette", p.input.palette).put("work", work ?: "").put("source", when (src) { is Source.Song -> "song"; is Source.Record -> "record"; else -> "day" })
            .put("records", level.recs.size).toString())
        return Video(id, out, p.title, genre, plan.seconds, path.distanceM, work, opt.aspect)
    }

    /** 이 폰의 H.264 인코더가 받는 크기(고른 크기 → 보통 크기 → 720 정사각 순서) */
    private fun pickSize(o: Options): Pair<Int, Int> {
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        val tries = listOf(o.width to o.height, Options(aspect = o.aspect, hd = false).let { it.width to it.height }, 720 to 720)
        for ((w, h) in tries) {
            val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h)
            if (runCatching { list.findEncoderForFormat(f) }.getOrNull() != null) return w to h
        }
        return o.width to o.height
    }

    /** 미술관 이름표 같은 글자(처음·끝 전체 장면에만): 제목(굵게) + 한 줄 설명. ARGB와 놓을 자리 */
    private class Caption(val px: IntArray, val w: Int, val h: Int, val x: Int, val y: Int)

    private fun caption(pal: ArtScene.Palette, text: Pair<String, String>, w: Int, h: Int): Caption {
        val s = minOf(w, h)
        val t1 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF000000.toInt() or pal.text; textSize = s / 30f; typeface = android.graphics.Typeface.DEFAULT_BOLD }
        val t2 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF000000.toInt() or pal.muted; textSize = s / 44f }
        val cw = (w * 0.88).toInt()
        val ch = (t1.textSize * 1.3f + t2.textSize * 1.6f).toInt() + 4
        val bmp = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawText(text.first, 0f, t1.textSize, t1)
        c.drawText(text.second, 0f, t1.textSize * 1.3f + t2.textSize * 1.2f, t2)
        val px = IntArray(cw * ch); bmp.getPixels(px, 0, cw, 0, 0, cw, ch); bmp.recycle()
        return Caption(px, cw, ch, (s * 0.06).toInt(), h - ch - (s * 0.05).toInt())
    }

    /** 인포그래픽 글자 그림(안드로이드 Canvas). ArtInfo가 같은 글자는 다시 부르지 않는다 */
    private object AndroidText : ArtInfo.TextPainter {
        override fun paint(text: String, sizePx: Float, rgb: Int, bold: Boolean): ArtInfo.TextImg? {
            if (text.isEmpty()) return null
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF000000.toInt() or rgb; textSize = sizePx
                typeface = if (bold) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
            }
            val fm = p.fontMetrics
            val w = maxOf(1, kotlin.math.ceil(p.measureText(text)).toInt() + 2)
            val h = maxOf(1, kotlin.math.ceil(fm.descent - fm.ascent).toInt() + 1)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            Canvas(bmp).drawText(text, 1f, -fm.ascent, p)
            val px = IntArray(w * h); bmp.getPixels(px, 0, w, 0, 0, w, h); bmp.recycle()
            return ArtInfo.TextImg(px, w, h)
        }
    }

    // ------------------------------------------------------------------ 인코딩
    private class Pending(val track: Int, val data: ByteArray, val info: MediaCodec.BufferInfo)

    private fun encode(out: File, scene: ArtScene.Scene, seed: Long, w: Int, h: Int, fps: Int, plan: VideoPlan.Plan, pcm: ShortArray,
                       text: Pair<String, String>, genre: String, bpm: Double, progress: (Double) -> Unit) {
        val vFmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            // 선과 색면이 많은 그림이라 비트를 넉넉히(가는 선이 뭉개지지 않게)
            setInteger(MediaFormat.KEY_BIT_RATE, if (w * h >= 700_000) 7_000_000 else 4_500_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT601_NTSC)
            setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
        }
        val aFmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, VideoPlan.AUDIO_RATE, 2).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
        }
        val vEnc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val aEnc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        vEnc.configure(vFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); vEnc.start()
        aEnc.configure(aFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); aEnc.start()
        var vTrack = -1; var aTrack = -1; var started = false
        val pending = ArrayList<Pending>()
        var vDone = false; var aDone = false
        val info = MediaCodec.BufferInfo()

        fun write(track: Int, buf: ByteBuffer, bi: MediaCodec.BufferInfo) {
            if (started) { buf.position(bi.offset); buf.limit(bi.offset + bi.size); muxer.writeSampleData(track, buf, bi) }
            else {
                val d = ByteArray(bi.size); buf.position(bi.offset); buf.limit(bi.offset + bi.size); buf.get(d)
                pending += Pending(track, d, MediaCodec.BufferInfo().also { it.set(0, bi.size, bi.presentationTimeUs, bi.flags) })
            }
        }
        fun drain(enc: MediaCodec, video: Boolean, timeoutUs: Long) {
            while (true) {
                val i = enc.dequeueOutputBuffer(info, timeoutUs)
                when {
                    i == MediaCodec.INFO_TRY_AGAIN_LATER -> return
                    i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val t = muxer.addTrack(enc.outputFormat)
                        if (video) vTrack = t else aTrack = t
                        if (vTrack >= 0 && aTrack >= 0) {
                            muxer.start(); started = true
                            for (p in pending) muxer.writeSampleData(p.track, ByteBuffer.wrap(p.data), p.info)
                            pending.clear()
                        }
                    }
                    i >= 0 -> {
                        val buf = enc.getOutputBuffer(i)!!
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (info.size > 0) write(if (video) vTrack else aTrack, buf, info)
                        val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        enc.releaseOutputBuffer(i, false)
                        if (eos) { if (video) vDone = true else aDone = true; return }
                    }
                }
            }
        }

        // 소리: 채널당 표본 수 단위로 넣는다
        var audioSent = 0
        val totalA = pcm.size / 2
        fun feedAudio(upTo: Int, eos: Boolean) {
            while (audioSent < upTo || (eos && audioSent == upTo)) {
                var idx: Int
                while (true) {
                    drain(vEnc, true, 0); drain(aEnc, false, 0)
                    idx = aEnc.dequeueInputBuffer(5_000)
                    if (idx >= 0) break
                }
                val buf = aEnc.getInputBuffer(idx)!!; buf.clear()
                val n = minOf(upTo - audioSent, buf.capacity() / 4)
                val ptsUs = audioSent * 1_000_000L / VideoPlan.AUDIO_RATE
                if (n <= 0) { aEnc.queueInputBuffer(idx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM); return }
                buf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pcm, audioSent * 2, n * 2)
                audioSent += n
                aEnc.queueInputBuffer(idx, 0, n * 4, ptsUs, 0)
            }
        }

        // 카메라: 처음·끝 3초 전체 모습, 그 사이는 숨긴 흰 공 둘레(가림 피하기까지 미리 계산)
        val shots = ArtCamera.plan(scene, plan.frames, plan.fps, w.toDouble() / h, seed)
        val threads = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 4)
        val rd = ArtRenderer(w, h, threads)
        val px = IntArray(w * h)
        val cap = caption(scene.palette, text, w, h)
        // 움직임(카메라 둘레만, 곡의 박·음량과 걸음 템포로) + 인포그래픽(붙임표·데이터 패널)
        val motion = ArtMotion(scene, ArtMotion.style(genre), ArtMotion.analyzeAudio(pcm, VideoPlan.AUDIO_RATE, plan.fps, plan.frames), bpm)
        val infoLayer = ArtInfo(scene, w, h, AndroidText, bpm, motion.style.name)
        try {
            for (i in 0 until plan.frames) {
                val s = shots[i]
                // 흰 공은 그리지 않는다. 아직 안 걸은 길은 옅게(따라가기 동안만), 시선을 막는 것은 반투명하게
                val mf = motion.update(i, s.time, 1.0 / plan.fps, s.u, 1 - s.overview)
                rd.render(scene, s.cam, s.time, 1.0 / plan.fps, ArtRenderer.Fx(s.u, 0.5 * (1 - s.overview), 1 - s.overview), px, mf)
                infoLayer.draw(px, s.cam, s.u, 1 - s.overview, mf)
                ArtRenderer.overlay(px, w, h, cap.px, cap.w, cap.h, cap.x, cap.y, s.overview)
                ArtRenderer.hairline(px, w, h, s.u, scene.palette.line, 0.35 * (1 - s.overview), maxOf(2, h / 360))

                var idx: Int
                while (true) {
                    drain(vEnc, true, 0); drain(aEnc, false, 0)
                    idx = vEnc.dequeueInputBuffer(5_000)
                    if (idx >= 0) break
                }
                val img = vEnc.getInputImage(idx)!!
                val pl = img.planes
                VideoPlan.argbToYuv(px, w, h, VideoPlan.Plane(pl[0].buffer, pl[0].rowStride, pl[0].pixelStride),
                    VideoPlan.Plane(pl[1].buffer, pl[1].rowStride, pl[1].pixelStride), VideoPlan.Plane(pl[2].buffer, pl[2].rowStride, pl[2].pixelStride))
                val size = w * h * 3 / 2
                val last = i == plan.frames - 1
                vEnc.queueInputBuffer(idx, 0, size, VideoPlan.ptsUs(i, plan.fps), if (last) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                feedAudio(VideoPlan.audioUpTo(i, plan.frames, plan.fps, totalA), false)
                progress((i + 1).toDouble() / plan.frames)
            }
            feedAudio(totalA, true)
            var guard = 0
            while ((!vDone || !aDone) && guard++ < 20000) { drain(vEnc, true, 10_000); drain(aEnc, false, 10_000) }
            check(vDone && aDone && started) { "영상 인코더가 끝나지 않았습니다" }
        } finally {
            rd.close()
            runCatching { vEnc.stop() }; runCatching { vEnc.release() }
            runCatching { aEnc.stop() }; runCatching { aEnc.release() }
            runCatching { if (started) muxer.stop() }; runCatching { muxer.release() }
        }
    }
}
