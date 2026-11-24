package com.walkrawing.engine

import kotlin.math.max
import kotlin.math.tanh

/**
 * lofi · jazz · pop 소리 마무리(walkmusic/render.py render_audio): FluidSynth 연주 → (pop) 베이스 덕킹 + 신스 합성
 * → (lofi) 테이프 질감 → -1dBFS. 새 장르는 NgMix.render. 결과는 MP3로 쓸 16비트 PCM(채널 섞어 담음).
 */
object Mixdown {
    private const val SR = Dsp.SR
    private val REVERB = mapOf("lofi" to (0.55 to 0.55), "jazz" to (0.4 to 0.4), "pop" to (0.5 to 0.5))
    private const val POP_DUCK = 0.35; private const val POP_DUCK_RELEASE = 0.09

    /** 로파이 테이프 질감: 고음 깎기(4.2kHz), 저음 정리, 살짝 찌그러뜨리기, 바이닐 잡음(rng 시드 0) */
    fun lofiPost(a0: Stereo, seed: Long = 0): Stereo {
        val rng = NpRandom(seed)
        val a = a0.copy().scale(0.75 / max(a0.peak(), 1e-9))
        Dsp.sosfiltInPlace(Dsp.butter(2, "low", 4200.0), a.l); Dsp.sosfiltInPlace(Dsp.butter(2, "low", 4200.0), a.r)
        Dsp.sosfiltInPlace(Dsp.butter(1, "high", 60.0), a.l); Dsp.sosfiltInPlace(Dsp.butter(1, "high", 60.0), a.r)
        Dsp.tanhNorm(a, 1.8)
        val n = a.size
        val hiss = Dsp.band(Dsp.normalArray(rng, n, 0.0, 0.012), 400.0, 3500.0)
        val k = (n.toDouble() / SR * 7).toInt()
        val pos = IntArray(k) { rng.integers(0L, n.toLong()).toInt() }
        val sgn = IntArray(k) { if (rng.integers(2) == 0) -1 else 1 }
        val amp = DoubleArray(k) { rng.uniform(0.02, 0.09) }
        val crackle = DoubleArray(n)
        for (i in 0 until k) crackle[pos[i]] = sgn[i] * amp[i]
        val cr = Dsp.band(crackle, 1200.0, 6000.0)
        for (i in 0 until n) {
            val add = hiss[i] + cr[i]
            a.l[i] = (a.l[i] + add).toFloat(); a.r[i] = (a.r[i] + add).toFloat()
        }
        return a
    }

    /** lofi · jazz · pop: MIDI(MidiWriter.bytes) → 마무리한 소리(-1dBFS 정규화 전) */
    fun renderClassic(genre: String, midiBytes: ByteArray, fluid: NgMix.Fluid): Stereo {
        val (room, level) = REVERB.getValue(genre)
        val reverb = doubleArrayOf(room, level, 0.8, 0.4)
        if (genre != "pop") {
            val a = fluid.render(midiBytes, reverb)
            return if (genre == "lofi") lofiPost(a) else a
        }
        // pop: 신스 트랙(pad·lead·air·gapfill)과 베이스를 빼고 FluidSynth, 베이스는 따로 연주해 킥에 맞춰 누름
        val full = MidiFile.parse(midiBytes)
        val fsInsts = full.insts.filter { it.name !in PopSynth.NAMES && it.name != "bass" }
        val bassInsts = full.insts.filter { it.name == "bass" }
        val tempo = tempoMap(midiBytes)
        // 처음부터 신스 단계가 쓸 길이(MIDI 끝 + 4초)로 늘려 두어, PopSynth.mix가 사본 없이 이 배열에 바로 섞게 한다(폰 메모리)
        val want = ((full.endTime + 4.0) * SR).toInt()
        var a = fluid.render(MidiWriter.bytesWithMap(fsInsts, tempo), reverb).let { if (it.size >= want) it else it.resized(want) }
        if (bassInsts.isNotEmpty()) {
            val bs = fluid.render(MidiWriter.bytesWithMap(bassInsts, tempo), reverb)
            val kicks = full.insts.filter { it.drum }.flatMap { i -> i.notes.filter { it.pitch == 35 || it.pitch == 36 }.map { it.start } }
            val env = PopSynth.duckEnv(kicks, bs.size, POP_DUCK, POP_DUCK_RELEASE)
            for (i in 0 until bs.size) { bs.l[i] *= env[i]; bs.r[i] *= env[i] }
            if (bs.size > a.size) a = a.resized(bs.size)
            a.add(bs)
        }
        val mixed = PopSynth.mix(full, a)
        mixed.scale(1 / max(mixed.peak(), 1e-9))
        Dsp.tanhNorm(mixed, 1.3)
        return mixed
    }

    private fun tempoMap(midi: ByteArray): MidiWriter.TempoMap = MidiWriter.TempoMap.of(MidiFile.parse(midi))

    /** -1dBFS(0.89)로 맞춘 16비트 PCM, 채널 섞어 담음(render.py 끝부분, 버림 변환) */
    fun toPcm16(x: Stereo, alreadyNormalized: Boolean = false): ShortArray {
        val peak = x.peak()
        val g = if (alreadyNormalized) 32767.0 else if (peak > 0) 0.89 * 32767 / peak else 0.0
        val out = ShortArray(x.size * 2)
        for (i in 0 until x.size) {
            out[2 * i] = (x.l[i] * g).coerceIn(-32768.0, 32767.0).toInt().toShort()
            out[2 * i + 1] = (x.r[i] * g).coerceIn(-32768.0, 32767.0).toInt().toShort()
        }
        return out
    }

    @Suppress("unused") private fun soft(x: Double, d: Double) = tanh(d * x) / tanh(d)
}
