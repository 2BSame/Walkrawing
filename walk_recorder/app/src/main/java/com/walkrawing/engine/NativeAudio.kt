package com.walkrawing.engine

import java.io.File

/**
 * 폰에서 소리 내기(2-5): FluidSynth 2.6.2(PC와 같은 버전)와 LAME 3.100(MP3)을 부른다. C 쪽은 app/src/main/cpp.
 * 안드로이드에서만 쓸 수 있다(PC의 JVM 단위 테스트에서는 라이브러리가 없다).
 */
object NativeAudio {
    @Volatile private var loaded = false

    fun load() {
        if (!loaded) synchronized(this) { if (!loaded) { System.loadLibrary("walkrawing_audio"); loaded = true } }
    }

    /** PC `fluidsynth -ni -q -g gain -r rate -O s16 -T wav [-o synth.reverb.*] -F wav sf mid`와 같다. 0이면 성공 */
    @JvmStatic private external fun renderMidi(sf: String, mid: String, wav: String, gain: Double, rate: Double, reverb: DoubleArray?): Int

    /** 16비트 PCM(채널 섞어 담음) → MP3 파일(고정 비트레이트). 0이면 성공 */
    @JvmStatic private external fun mp3Encode(pcm: ShortArray, rate: Int, channels: Int, kbps: Int, quality: Int, out: String): Int

    @JvmStatic private external fun decodeOgg(path: String, info: IntArray): ShortArray?

    /** Ogg 파일 → (16비트 PCM 채널 섞어 담음, 채널 수, 샘플레이트) */
    fun readOgg(f: File): Triple<ShortArray, Int, Int> {
        load()
        val info = IntArray(2)
        val pcm = decodeOgg(f.absolutePath, info) ?: error("Ogg를 읽지 못함: ${f.name}")
        return Triple(pcm, info[0], info[1])
    }

    /** reverb = (room-size, level, width, damp) 또는 null(기본 리버브) */
    fun render(soundfont: File, midi: File, wav: File, gain: Double = 0.6, rate: Int = 44100, reverb: DoubleArray? = null) {
        load()
        val rc = renderMidi(soundfont.absolutePath, midi.absolutePath, wav.absolutePath, gain, rate.toDouble(), reverb)
        check(rc == 0 && wav.isFile) { "FluidSynth 연주 실패($rc)" }
    }

    /** PC의 lameenc(192kbps, 품질 2)와 같은 설정 */
    fun writeMp3(pcm: ShortArray, out: File, rate: Int = 44100, channels: Int = 2, kbps: Int = 192, quality: Int = 2) {
        load()
        val rc = mp3Encode(pcm, rate, channels, kbps, quality, out.absolutePath)
        check(rc == 0) { "MP3 저장 실패($rc)" }
    }
}
