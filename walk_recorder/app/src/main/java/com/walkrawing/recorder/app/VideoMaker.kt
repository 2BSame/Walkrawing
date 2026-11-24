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
import android.os.Build
import android.provider.MediaStore
import com.walkrawing.engine.Period
import com.walkrawing.engine.VideoPlan
import com.walkrawing.engine.Walk3D
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDate
import org.json.JSONObject

/**
 * 하루 걸음 영상(2-8): 그날의 GPS 경로를 3D 튜브로 만들어 카메라가 따라가며 날고(Walk3D), 그날의 곡을 깔아 MP4로 저장한다.
 *  기록(하루 묶음) → 곡 만들기(Period·SoundTest.renderPcm, 폰 안에서) → 길이 = 곡 길이 → 장면 그리기 → H.264 + AAC → MediaMuxer.
 * 그리기·계산은 engine(Walk3D·VideoPlan)이 하고 PC 쪽 파이썬 기준 구현과 같은 값이 나오는지 JVM 테스트로 확인했다.
 * 이 파일은 안드로이드 인코더(MediaCodec)와 파일만 다룬다.
 */
object VideoMaker {
    class Options(val genre: String = "pop", val shape: String = "square", val width: Int = 720, val height: Int = 1280, val fps: Int = 24)

    fun dir(ctx: Context) = File(ctx.filesDir, "videos").apply { mkdirs() }

    class Video(val id: String, val file: File, val title: String, val genre: String, val seconds: Double, val distanceM: Double)

    fun list(ctx: Context): List<Video> = dir(ctx).listFiles { f -> f.name.endsWith(".json") }?.mapNotNull { j ->
        runCatching {
            val o = JSONObject(j.readText()); val id = j.nameWithoutExtension
            File(dir(ctx), "$id.mp4").takeIf { it.isFile }?.let { Video(id, it, o.optString("title"), o.optString("genre"), o.optDouble("seconds"), o.optDouble("distance_m")) }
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

    /** 하루 영상 만들기. 오래 걸리므로 백그라운드에서. onProgress(설명, 0~1) */
    fun make(ctx: Context, recs: List<Period.Record>, date: String, opt: Options, onProgress: (String, Double) -> Unit): Video {
        val day = LocalDate.parse(date)
        val todays = recs.filter { it.date == date && it.day != null }
        require(todays.isNotEmpty()) { "이 날에는 걸은 기록이 없습니다." }
        val pts = Walk3D.mergeDay(todays.map { it.path })
        require(pts.size >= 2) { "이 날의 기록에 GPS 위치가 없어 경로를 그릴 수 없습니다(실내이거나 위치를 껐을 수 있습니다)." }
        val path = Walk3D.pathTo3D(pts)

        // 1) 곡
        onProgress("곡을 만드는 중…", 0.0)
        val unit = Period.dayUnit(day, recs.filter { it.date == date })
        // 만들 때마다 다른 곡(앨범과 같은 방식: 새 무작위 값으로 장르·곡 시드)
        val salt = java.security.SecureRandom().nextLong()
        val genre = if (opt.genre == "random") PhoneMaker.randomGenres(3, java.util.Random(salt)).last() else opt.genre
        val job = PhoneMaker.varyPop(listOf(Period.Job(0, "video_$date", unit, PhoneMaker.songSeed(Period.unitSeed(unit), salt, 0), genre, 120.0,
            "${unit.title} 영상")), java.util.Random(salt)).first().first
        val song = Period.compose(job)
        val pcm = SoundTest.renderPcm(ctx, genre, song.midi, song.ng)

        // 2) 영상 + 소리
        val id = date.replace("-", "") + "_" + System.currentTimeMillis() % 100000
        val out = File(dir(ctx), "$id.mp4")
        val title = "${unit.title} 걸음"
        val plan = VideoPlan.plan(pcm.size / 2, opt.fps)
        try {
            encode(out, path, opt, plan, pcm, "${unit.title}  ${VideoPlan.info(path.distanceM, path.durationSec)}") { onProgress("영상을 그리는 중…", it) }
        } catch (e: Throwable) { out.delete(); throw e }
        File(dir(ctx), "$id.json").writeText(JSONObject().put("title", title).put("genre", genre).put("seconds", plan.seconds)
            .put("distance_m", path.distanceM).put("date", date).put("shape", opt.shape).toString())
        return Video(id, out, title, genre, plan.seconds, path.distanceM)
    }

    // ------------------------------------------------------------------ 인코딩
    private class Pending(val track: Int, val data: ByteArray, val info: MediaCodec.BufferInfo)

    private fun encode(out: File, path: Walk3D.Path, o: Options, plan: VideoPlan.Plan, pcm: ShortArray, hud: String, progress: (Double) -> Unit) {
        val w = o.width; val h = o.height
        val vFmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, if (w >= 720) 5_000_000 else 3_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, o.fps)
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

        val tube = Walk3D.buildTube(path.curve, o.shape, Walk3D.SIZE * Walk3D.RADIUS_RATIO, Walk3D.TUBE_SAMPLES)
        val cam = Walk3D.FlyCamera(path.curve)
        val rd = Walk3D.Renderer(w, h)
        val px = IntArray(w * h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(232, 234, 240); textSize = h / 40f; setShadowLayer(4f, 0f, 2f, Color.BLACK) }
        val bar = Paint().apply { color = Color.rgb(217, 83, 79) }
        try {
            for (i in 0 until plan.frames) {
                val u = VideoPlan.progress(i, plan.frames)
                cam.update(u, 1.0 / plan.fps)
                rd.render(tube, path.curve, cam.pos, cam.target, u, px)
                bmp.setPixels(px, 0, w, 0, 0, w, h)
                canvas.drawText(hud, h / 60f, h / 22f, txt)
                canvas.drawRect(0f, h - h / 160f, (w * u).toFloat(), h.toFloat(), bar)
                bmp.getPixels(px, 0, w, 0, 0, w, h)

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
            runCatching { vEnc.stop() }; runCatching { vEnc.release() }
            runCatching { aEnc.stop() }; runCatching { aEnc.release() }
            runCatching { if (started) muxer.stop() }; runCatching { muxer.release() }
        }
    }
}
