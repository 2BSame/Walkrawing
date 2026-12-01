package com.walkrawing.recorder.app

import android.content.Context
import com.walkrawing.engine.Mixdown
import com.walkrawing.engine.NgMix
import com.walkrawing.engine.Stereo
import com.walkrawing.engine.NativeAudio
import com.walkrawing.engine.NewGenres
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max

/**
 * 곡 소리 만들기: 작곡한 MIDI(+새 장르 곡) → FluidSynth 연주(앱에 든 SF3) → 장르별 마무리(Mixdown·NgMix)
 * → -1dBFS 16비트 PCM → MP3(LAME). 곡 만들기(PhoneMaker)와 영상(VideoMaker)이 쓴다. 오래 걸리므로 백그라운드에서 부른다.
 * (예전 이름 SoundTest: 설정의 소리 시험에서 시작해서 붙은 이름. 2026-12-01 정리하며 바꿨다)
 */
object SongRenderer {
    // 풍악은 폰에서 소리가 깨져서 앱에서 뺐다(2026-12-01 사용자 지시)
    val GENRES = listOf("pop", "lofi", "jazz", "ambient", "citypop", "bossa", "dnb")

    /** 앱에 든 사운드폰트를 파일로(FluidSynth는 파일 경로로 읽는다). 크기가 같으면 다시 쓰지 않는다 */
    fun soundfont(ctx: Context): File = Examples.unpackAsset(ctx, "sound/walkrawing.sf3", File(ctx.filesDir, "sound/walkrawing.sf3"))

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
            NgMix.render(ngSong, fluid, null)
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
