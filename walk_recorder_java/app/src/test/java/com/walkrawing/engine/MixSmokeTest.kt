package com.walkrawing.engine

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 장르별 소리 마무리(Mixdown·NgMix·PopSynth)가 8장르 모두 끝까지 도는지(폰의 '곡 만들기'와 같은 경로).
 * FluidSynth는 JVM에서 못 돌리므로, MIDI 길이만큼 작은 잡음을 돌려주는 가짜로 대신한다. 국악 녹음도 짧은 가짜 녹음.
 * 소리가 파이썬과 같은지는 따로(make_mix_golden.py) 본다. 여기서는 오류·이상한 값(NaN, 무음, 길이)만 잡는다.
 */
class MixSmokeTest {
    private val sr = Dsp.SR
    private fun res(name: String) = File(javaClass.classLoader!!.getResource("golden/$name")!!.toURI())

    private fun noise(n: Int, seed: Long, amp: Double = 0.05): Stereo {
        val r = NpRandom(seed)
        return Stereo(FloatArray(n) { (r.normal(0.0, amp)).toFloat() }, FloatArray(n) { (r.normal(0.0, amp)).toFloat() })
    }

    private val fluid = NgMix.Fluid { midi, reverb ->
        assertTrue("리버브 4개", reverb.size == 4)
        val m = MidiFile.parse(midi)
        noise(((m.endTime + 1.0) * sr).toInt(), midi.size.toLong())
    }

    private val gugak = object : NgMix.Gugak {
        override fun melodic(name: String) = List(3) { li -> List(6) { k -> (55.0 + 5 * k) to noise(sr, 100L * li + k, 0.1) } } to (name == "gayageum" || name == "geomungo")
        override fun hasKit(kind: String) = kind != "buk_rim"
        override fun kitFile(kind: String, layer: Int) = noise(sr / 4, (kind.hashCode().toLong() and 0xFFFF) + layer, 0.3)
    }

    private fun check(tag: String, x: Stereo, wantSec: Double) {
        var bad = 0; var peak = 0.0
        for (i in 0 until x.size) {
            val a = x.l[i].toDouble(); val b = x.r[i].toDouble()
            if (a.isNaN() || b.isNaN() || a.isInfinite() || b.isInfinite()) bad++
            peak = maxOf(peak, kotlin.math.abs(a), kotlin.math.abs(b))
        }
        val sec = x.size.toDouble() / sr
        println("[$tag] ${"%.1f".format(sec)}초(곡 ${"%.1f".format(wantSec)}초), 최대 ${"%.3f".format(peak)}")
        assertTrue("$tag 이상한 값 $bad", bad == 0)
        assertTrue("$tag 무음", peak > 0.01)
        assertTrue("$tag 길이 $sec / $wantSec", sec >= wantSec * 0.9)
        val pcm = Mixdown.toPcm16(x)
        assertTrue("$tag PCM", pcm.size == x.size * 2)
    }

    @Test fun allGenres() {
        val a = Analysis.analyze(res("synthetic_total.zip"))
        val day = a.day!!
        val seed = Theory.seedFromDay(day)
        val (prog, _) = Theory.chooseProgression(day.mood, seed)
        val style = Structure.pickStyle(day.variability)
        for (g in listOf("lofi", "jazz", "pop")) {
            val t0 = System.nanoTime()
            val song = Composer.compose(a.segments, a.steps, day, prog, style, seed, g, if (g == "pop") "basic" else "auto", seed, targetSongSec = 120.0)
            val out = Mixdown.renderClassic(g, MidiWriter.bytes(song), fluid)
            check("$g ${(System.nanoTime() - t0) / 1_000_000}ms", out, song.lengthSec)
        }
        for (g in listOf("ambient", "citypop", "bossa", "dnb", "pungak")) {
            val t0 = System.nanoTime()
            val song = NewGenres.compose(a.segments, a.steps, seed, g, targetSongSec = 120.0)
            val out = NgMix.render(song, fluid, if (g == "pungak") gugak else null)
            check("$g ${(System.nanoTime() - t0) / 1_000_000}ms", out, song.endSec())
        }
    }
}
