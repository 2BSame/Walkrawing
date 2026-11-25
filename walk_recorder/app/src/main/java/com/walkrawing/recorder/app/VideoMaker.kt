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

    class Video(val id: String, val file: File, val title: String, val genre: String, val seconds: Double, val distanceM: Double,
                val work: String? = null, val aspect: String = "")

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

    /** 장면 준비: 그날 경로 + 걸음 조각 재료 + 새 무작위 값(만들 때마다 다른 작품) */
    private class Prepared(val path: Walk3D.Path, val input: ArtScene.Input, val scene: ArtScene.Scene, val title: String, val salt: Long)

    private fun prepare(ctx: Context, recs: List<Period.Record>, date: String, opt: Options, onProgress: (String, Double) -> Unit): Prepared {
        val day = LocalDate.parse(date)
        val todays = recs.filter { it.date == date && it.day != null }
        require(todays.isNotEmpty()) { "이 날에는 걸은 기록이 없습니다." }
        val pts = Walk3D.mergeDay(todays.map { it.path })
        require(pts.size >= 2) { "이 날의 기록에 GPS 위치가 없어 경로를 그릴 수 없습니다(실내이거나 위치를 껐을 수 있습니다)." }
        val path = Walk3D.pathTo3D(pts)
        onProgress("걸음 조각을 고르는 중…", 0.0)
        val clips = GaitReader.clips(ctx, todays, GaitReader.count(path.durationSec))
        val salt = java.security.SecureRandom().nextLong()
        val palette = if (opt.palette == "random") ArtScene.PALETTES[java.util.Random(salt).nextInt(ArtScene.PALETTES.size)].id else opt.palette
        // 진행도마다 걸음 템포·하루 중 시각(인포그래픽·움직임 색). 못 만들면 없이
        val timeline = runCatching { ArtTimeline.build(todays) }.getOrNull()
        val input = ArtScene.Input(path.vecs, clips, salt, palette, opt.shape, path.durationSec, path.distanceM, timeline?.first, timeline?.second)
        return Prepared(path, input, ArtScene.compose(input), "${day.monthValue}월 ${day.dayOfMonth}일, 하루 걸음", salt)
    }

    /** 영상 없이 3D 작품만(보관함 > 3D 작품). 몇 초 걸린다 */
    fun makeWork(ctx: Context, recs: List<Period.Record>, date: String, opt: Options, onProgress: (String, Double) -> Unit): Works3D.Work {
        val p = prepare(ctx, recs, date, opt, onProgress)
        onProgress("작품을 담는 중…", 0.5)
        return Works3D.save(ctx, p.title, date, p.input, null, p.scene)
    }

    /** 하루 영상 만들기. 오래 걸리므로 백그라운드에서. onProgress(설명, 0~1) */
    fun make(ctx: Context, recs: List<Period.Record>, date: String, opt: Options, onProgress: (String, Double) -> Unit): Video {
        val day = LocalDate.parse(date)
        val p = prepare(ctx, recs, date, opt, onProgress)
        val path = p.path

        // 1) 곡
        onProgress("곡을 만드는 중…", 0.0)
        val unit = Period.dayUnit(day, recs.filter { it.date == date })
        // 만들 때마다 다른 곡(앨범과 같은 방식: 새 무작위 값으로 장르·곡 시드)
        val salt = p.salt
        val genre = if (opt.genre == "random") PhoneMaker.randomGenres(3, java.util.Random(salt)).last() else opt.genre
        val job = PhoneMaker.varyPop(listOf(Period.Job(0, "video_$date", unit, PhoneMaker.songSeed(Period.unitSeed(unit), salt, 0), genre, 120.0,
            "${unit.title} 영상")), java.util.Random(salt)).first().first
        val song = Period.compose(job)
        val pcm = SoundTest.renderPcm(ctx, genre, song.midi, song.ng)

        // 2) 영상 + 소리
        val id = date.replace("-", "") + "_" + System.currentTimeMillis() % 100000
        val out = File(dir(ctx), "$id.mp4")
        val plan = VideoPlan.plan(pcm.size / 2, opt.fps)
        val size = pickSize(opt)
        onProgress("카메라 길을 짜는 중…", 0.0)
        try {
            encode(out, p.scene, salt, size.first, size.second, opt.fps, plan, pcm,
                p.title to "걸음, 3D · ${VideoPlan.info(path.distanceM, path.durationSec)} · ${genreName(genre)}", genre, song.bpm.toDouble()) { onProgress("영상을 그리는 중…", it) }
        } catch (e: Throwable) { out.delete(); throw e }
        // 같은 장면을 보관함의 3D 작품에도
        val work = runCatching { Works3D.save(ctx, p.title, date, p.input, id, p.scene).id }.getOrNull()
        File(dir(ctx), "$id.json").writeText(JSONObject().put("title", p.title).put("genre", genre).put("seconds", plan.seconds)
            .put("distance_m", path.distanceM).put("date", date).put("shape", opt.shape).put("aspect", opt.aspect)
            .put("palette", p.input.palette).put("work", work ?: "").toString())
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
