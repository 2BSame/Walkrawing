package com.walkrawing.recorder.app

import android.content.Context
import android.media.MediaPlayer
import com.walkrawing.engine.Analysis
import com.walkrawing.engine.Composer
import com.walkrawing.engine.MidiWriter
import com.walkrawing.engine.GugakBank
import com.walkrawing.engine.Mixdown
import com.walkrawing.engine.NgMix
import com.walkrawing.engine.Stereo
import com.walkrawing.engine.NativeAudio
import com.walkrawing.engine.NewGenres
import com.walkrawing.engine.Structure
import com.walkrawing.engine.Theory
import com.walkrawing.recorder.core.SessionStore
import com.walkrawing.recorder.exportsDir
import com.walkrawing.recorder.sessionsRoot
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max

/**
 * 소리 엔진 시험(2-5 진행 중, 설정 화면): PC 없이 폰에서 마지막 걸음 기록 → 작곡(Kotlin 엔진) → MIDI → FluidSynth → MP3 → 재생.
 * 아직 장르별 믹스 처리(로파이 질감·pop 신스·도시 소음·사물놀이·국악 녹음·잔향)는 없다. FluidSynth 소리만 -1dB로 맞춰 저장한다.
 * 누를 때마다 장르가 바뀐다(8장르 차례로).
 */
object SoundTest {
    val GENRES = listOf("pop", "lofi", "jazz", "ambient", "citypop", "bossa", "dnb", "pungak")
    // genres.py GENRES의 reverb, newgenres/styles.py MIX의 reverb (room-size, level). width 0.8, damp 0.4
    private val REVERB = mapOf("lofi" to (0.55 to 0.55), "jazz" to (0.4 to 0.4), "pop" to (0.5 to 0.5), "ambient" to (0.9 to 0.7),
        "citypop" to (0.5 to 0.4), "pungak" to (0.5 to 0.4), "bossa" to (0.4 to 0.35), "dnb" to (0.6 to 0.5))
    private var player: MediaPlayer? = null

    class Result(val genre: String, val mp3: File, val seconds: Double, val notes: Int, val timing: String)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("sound_test", Context.MODE_PRIVATE)
    fun nextGenre(ctx: Context) = GENRES[prefs(ctx).getInt("next", 0) % GENRES.size]

    /** 앱에 든 사운드폰트를 파일로(FluidSynth는 파일 경로로 읽는다). 크기가 같으면 다시 쓰지 않는다 */
    fun soundfont(ctx: Context): File = Examples.unpackAsset(ctx, "sound/walkrawing.sf3", File(ctx.filesDir, "sound/walkrawing.sf3"))

    /** 앱에 든 국악 녹음(assets/sound/gugak)을 파일로 풀어 둔다. 파일 수가 같으면 다시 풀지 않는다 */
    fun gugakDir(ctx: Context): File {
        val out = File(ctx.filesDir, "sound/gugak")
        val names = ctx.assets.list("sound/gugak") ?: emptyArray()
        if ((out.list()?.size ?: 0) != names.size) {
            out.mkdirs()
            for (n in names) ctx.assets.open("sound/gugak/$n").use { i -> File(out, n).outputStream().use { o -> i.copyTo(o) } }
        }
        return out
    }

    /** MIDI(+새 장르 곡) → 장르별 마무리 → -1dBFS 16비트 PCM(스테레오 섞어 담음, 44.1kHz) */
    fun renderPcm(ctx: Context, genre: String, midi: ByteArray, ngSong: NewGenres.NgSong?): ShortArray {
        val dir = File(ctx.cacheDir, "sound_test").apply { mkdirs() }
        Step.set("악기 소리(사운드폰트) 꺼내는 중")
        val sf = soundfont(ctx)
        Step.set("소리 엔진 불러오는 중")
        NativeAudio.load()
        var part = 0
        val fluid = NgMix.Fluid { m, rv ->
            part++
            val mid = File(dir, "part.mid").apply { writeBytes(m) }
            val wav = File(dir, "part.wav")
            Step.set("$genre: 악기 연주 중(FluidSynth $part)")
            NativeAudio.render(sf, mid, wav, reverb = rv)
            Step.set("$genre: 연주한 소리 읽는 중($part)")
            val pcm = readWav16(wav); wav.delete(); mid.delete()
            val n = pcm.size / 2
            Stereo(FloatArray(n) { pcm[2 * it] / 32768f }, FloatArray(n) { pcm[2 * it + 1] / 32768f })
        }
        val mixed: Stereo = if (ngSong != null) {
            val gugak = if (genre == "pungak") { Step.set("국악 녹음 꺼내는 중"); GugakBank(gugakDir(ctx)) } else null
            NgMix.render(ngSong, fluid, gugak)
        } else Mixdown.renderClassic(genre, midi, fluid)
        Step.set("$genre: 소리 마무리 중")
        return Mixdown.toPcm16(mixed)
    }

    /** renderPcm → MP3 파일. 돌려주는 값은 16비트 샘플 수(채널 합) */
    fun renderMp3(ctx: Context, genre: String, midi: ByteArray, ngSong: NewGenres.NgSong?, out: File): Int {
        val pcm = renderPcm(ctx, genre, midi, ngSong)
        Step.set("$genre: MP3로 저장 중")
        NativeAudio.writeMp3(pcm, out)
        return pcm.size
    }

    /** 오래 걸리므로 백그라운드에서 부른다 */
    fun run(ctx: Context): Result {
        val t0 = System.nanoTime()
        fun ms() = (System.nanoTime() - t0) / 1_000_000
        val genre = nextGenre(ctx)
        prefs(ctx).edit().putInt("next", (GENRES.indexOf(genre) + 1) % GENRES.size).apply()
        val sessions = Uploads.sessions(ctx).filter { Uploads.finished(it) }.sortedBy { it.dir.name }
        val s = sessions.lastOrNull()
        val example = if (s == null) Examples.names(ctx).lastOrNull() ?: error("끝난 걸음 기록이 없습니다. 먼저 걸음을 기록하세요.") else null
        val zip = if (s != null) SessionStore(sessionsRoot(ctx)).exportZip(s.dir, exportsDir(ctx)) else Examples.file(ctx, example!!)
        val a = Analysis.analyze(zip)
        val day = a.day ?: error("기록에서 걸음 구간을 찾지 못했습니다.")
        val tAnalyze = ms()
        val seed = Theory.seedFromDay(day)
        val midi: ByteArray; val notes: Int
        var ngSong: NewGenres.NgSong? = null
        if (NewGenres.isNew(genre)) {
            val song = NewGenres.compose(a.segments, a.steps, seed, genre)
            ngSong = song
            midi = song.midiBytes(); notes = song.tracks.values.sumOf { it.notes.size }
        } else {
            val (prog, _) = Theory.chooseProgression(day.mood, seed)
            val song = Composer.compose(a.segments, a.steps, day, prog, Structure.pickStyle(day.variability), seed, genre, introSeed = seed)
            midi = MidiWriter.bytes(song); notes = song.insts.sumOf { it.notes.size }
        }
        val tCompose = ms()
        val dir = File(ctx.cacheDir, "sound_test").apply { mkdirs() }
        val mp3 = File(dir, "test_$genre.mp3")
        dir.listFiles { f -> f.name.endsWith(".mp3") }?.forEach { it.delete() }
        val pcmSize = renderMp3(ctx, genre, midi, ngSong, mp3)
        val tRender = ms(); val tMp3 = tRender
        return Result(genre, mp3, pcmSize / 2 / 44100.0, notes,
            "분석 ${tAnalyze}ms · 작곡 ${tCompose - tAnalyze}ms · 연주 ${tRender - tCompose}ms · MP3 ${tMp3 - tRender}ms")
    }

    fun play(file: File) {
        stop()
        player = MediaPlayer().apply { setDataSource(file.absolutePath); prepare(); start() }
    }

    fun stop() { player?.release(); player = null }

    /** FluidSynth가 쓴 16비트 스테레오 WAV의 data 부분 */
    fun readWav16(f: File): ShortArray {
        RandomAccessFile(f, "r").use { r ->
            val head = ByteArray(12); r.readFully(head)
            var pos = 12L
            while (pos + 8 <= r.length()) {
                r.seek(pos)
                val id = ByteArray(4); r.readFully(id)
                val sz = Integer.reverseBytes(r.readInt()).toLong() and 0xFFFFFFFFL
                if (String(id) == "data") {
                    val b = ByteArray(sz.toInt()); r.readFully(b)
                    val out = ShortArray(b.size / 2)
                    ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(out)
                    return out
                }
                pos += 8 + sz + (sz and 1)
            }
        }
        error("WAV에 소리가 없습니다")
    }
}
