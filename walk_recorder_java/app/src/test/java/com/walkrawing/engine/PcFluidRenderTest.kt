package com.walkrawing.engine

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 폰의 곡 마무리 경로를 PC에서 그대로(이 PC에만): Kotlin 작곡 → MIDI → PC FluidSynth 2.6.2(폰과 같은 버전) + 앱의 SF3 →
 * Kotlin 마무리(Mixdown·NgMix). 결과 WAV를 build/pc_render에 남기고, 악기 묶음별 소리 크기를 출력한다.
 * FluidSynth·SF3가 없으면 건너뛴다.
 */
class PcFluidRenderTest {
    private val exe = File("../../music/tools/fluidsynth/bin/fluidsynth.exe")
    private val sf3 = File("src/main/assets/sound/walkrawing.sf3")
    private val out = File("build/pc_render").apply { mkdirs() }
    private fun res(name: String) = File(javaClass.classLoader!!.getResource("golden/$name")!!.toURI())

    private fun readWav(f: File): Stereo {
        RandomAccessFile(f, "r").use { r ->
            var pos = 12L
            while (pos + 8 <= r.length()) {
                r.seek(pos)
                val id = ByteArray(4); r.readFully(id)
                val sz = Integer.reverseBytes(r.readInt()).toLong() and 0xFFFFFFFFL
                if (String(id) == "data") {
                    val b = ByteArray(sz.toInt()); r.readFully(b)
                    val s = ShortArray(b.size / 2); ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(s)
                    val n = s.size / 2
                    return Stereo(FloatArray(n) { s[2 * it] / 32768f }, FloatArray(n) { s[2 * it + 1] / 32768f })
                }
                pos += 8 + sz + (sz and 1)
            }
        }
        error("no data")
    }

    private fun writeWav(f: File, pcm: ShortArray) {
        val bb = ByteBuffer.allocate(44 + pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray()).putInt(36 + pcm.size * 2).put("WAVE".toByteArray()).put("fmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(2).putInt(44100).putInt(44100 * 4).putShort(4).putShort(16).put("data".toByteArray()).putInt(pcm.size * 2)
        for (v in pcm) bb.putShort(v)
        f.writeBytes(bb.array())
    }

    private fun rms(x: Stereo): Double { var s = 0.0; for (i in 0 until x.size) s += x.l[i] * x.l[i] + x.r[i] * x.r[i]; return sqrt(s / (2.0 * maxOf(1, x.size))) }

    private var part = 0
    private val log = ArrayList<String>()
    private val fluid = NgMix.Fluid { midi, rv ->
        part++
        val mid = File(out, "part.mid").apply { writeBytes(midi) }
        val wav = File(out, "part.wav")
        val p = ProcessBuilder(exe.absolutePath, "-ni", "-q", "-g", "0.6", "-r", "44100", "-O", "s16", "-T", "wav",
            "-o", "synth.reverb.room-size=${rv[0]}", "-o", "synth.reverb.level=${rv[1]}", "-o", "synth.reverb.width=${rv[2]}",
            "-o", "synth.reverb.damp=${rv[3]}", "-F", wav.absolutePath, sf3.absolutePath, mid.absolutePath).redirectErrorStream(true).start()
        p.inputStream.readBytes(); p.waitFor()
        val s = readWav(wav)
        val names = MidiFile.parse(midi).insts.joinToString(",") { "${it.name}(${it.notes.size})" }
        log += "  FluidSynth $part: ${"%.1f".format(s.size / 44100.0)}초, RMS ${"%.4f".format(rms(s))} ← $names"
        s
    }

    @Test fun popOnPcFluid() {
        if (!exe.isFile || !sf3.isFile) { println("[PC 연주] FluidSynth 또는 SF3 없음 → 건너뜀"); return }
        val a = Analysis.analyze(res("synthetic_total.zip"))
        val day = a.day!!
        val seed = Theory.seedFromDay(day)
        val (prog, _) = Theory.chooseProgression(day.mood, seed)
        val style = Structure.pickStyle(day.variability)
        for (g in listOf("pop", "lofi")) {
            part = 0; log.clear()
            val song = Composer.compose(a.segments, a.steps, day, prog, style, seed, g, if (g == "pop") "basic" else "auto", seed)
            println("[$g] 악기: " + song.insts.joinToString(", ") { "${it.name}(${it.notes.size})" })
            val mixed = Mixdown.renderClassic(g, MidiWriter.bytes(song), fluid)
            log.forEach { println(it) }
            println("  마무리: ${"%.1f".format(mixed.size / 44100.0)}초, RMS ${"%.4f".format(rms(mixed))}, 최대 ${"%.3f".format(mixed.peak())}")
            writeWav(File(out, "$g.wav"), Mixdown.toPcm16(mixed))
            assertTrue(rms(mixed) > 0.01)
        }
    }
}
