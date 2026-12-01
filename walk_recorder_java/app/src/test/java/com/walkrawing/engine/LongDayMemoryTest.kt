package com.walkrawing.engine

import java.io.File
import java.lang.management.ManagementFactory
import java.lang.management.MemoryType
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.io.RandomAccessFile
import java.time.LocalDate
import org.json.JSONObject
import org.junit.Test

/**
 * 긴 하루(1시간 기록 9개)로 폰의 곡 만들기 경로를 PC에서 돌려 단계마다 메모리 최고치를 잰다(2026-11-26 W-50 조사).
 * 기록은 build/longday(실기록을 1시간으로 늘린 것, git에 없음). 없으면 건너뛴다.
 * 국악 녹음은 PC에서 Ogg를 풀 수 없어 같은 길이의 소리로 대신한다(메모리 크기는 같음).
 */
class LongDayMemoryTest {
    private val root = File("build/longday")
    private val exe = File("../../music/tools/fluidsynth/bin/fluidsynth.exe")
    private val sf3 = File("src/main/assets/sound/walkrawing.sf3")

    private fun resetPeak() = ManagementFactory.getMemoryPoolMXBeans().filter { it.type == MemoryType.HEAP }.forEach { it.resetPeakUsage() }
    private fun peakMb() = ManagementFactory.getMemoryPoolMXBeans().filter { it.type == MemoryType.HEAP }.sumOf { it.peakUsage.used } / 1e6
    private fun usedMb(): Double { System.gc(); val r = Runtime.getRuntime(); return (r.totalMemory() - r.freeMemory()) / 1e6 }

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

    private val tmp = File("build/longday/tmp").apply { mkdirs() }
    private val fluid = NgMix.Fluid { midi, rv ->
        val mid = File(tmp, "part.mid").apply { writeBytes(midi) }
        val wav = File(tmp, "part.wav")
        val p = ProcessBuilder(exe.absolutePath, "-ni", "-q", "-g", "0.6", "-r", "44100", "-O", "s16", "-T", "wav",
            "-o", "synth.reverb.room-size=${rv[0]}", "-o", "synth.reverb.level=${rv[1]}", "-o", "synth.reverb.width=${rv[2]}",
            "-o", "synth.reverb.damp=${rv[3]}", "-F", wav.absolutePath, sf3.absolutePath, mid.absolutePath).redirectErrorStream(true).start()
        p.inputStream.readBytes(); p.waitFor()
        readWav(wav)
    }

    /** 국악 녹음 대신: 녹음마다 실제와 같은 길이의 작은 소리(메모리는 실제와 같다) */
    private inner class FakeGugak : NgMix.Gugak {
        private val index = JSONObject(File("src/main/assets/sound/gugak/gugak.json").readText())
        private val frames = JSONObject(File(root, "gugak_frames.json").readText())
        private val cache = HashMap<String, Stereo>()
        private fun load(file: String): Stereo = cache.getOrPut(file) {
            val n = frames.getLong(file).toInt()
            Stereo(FloatArray(n) { (Math.sin(it * 0.05) * 0.1).toFloat() }, FloatArray(n) { (Math.sin(it * 0.05) * 0.1).toFloat() })
        }
        override fun melodic(name: String) = melodicLazy(name).let { (l, p) -> l.map { x -> x.map { it.first to it.second() } } to p }
        override fun melodicLazy(name: String): Pair<List<List<Pair<Double, () -> Stereo>>>, Boolean> {
            val o = index.getJSONObject("melodic").getJSONObject(name)
            val layers = o.getJSONArray("layers")
            return (0 until layers.length()).map { li -> val a = layers.getJSONArray(li)
                (0 until a.length()).map { k -> val e = a.getJSONObject(k); val f = e.getString("file"); e.getDouble("m") to { load(f) } } } to o.getBoolean("pluck")
        }
        override fun release() { cache.clear() }
        override fun hasKit(kind: String) = index.getJSONObject("kit").has(kind)
        override fun kitFile(kind: String, layer: Int): Stereo? {
            val row = index.getJSONObject("kit").optJSONArray(kind) ?: return null
            return load(row.getJSONObject(layer.coerceIn(0, row.length() - 1)).getString("file"))
        }
    }

    @Test fun longDay() {
        val dirs = root.listFiles { f -> f.isDirectory && f.name.startsWith("walk_") }?.sortedBy { it.name }.orEmpty()
        if (dirs.isEmpty() || !exe.isFile) { println("[긴 하루] 기록 또는 FluidSynth 없음 → 건너뜀"); return }
        println("[긴 하루] 최대 힙 ${Runtime.getRuntime().maxMemory() / 1_000_000}MB, 기록 ${dirs.size}개")
        val recs = ArrayList<Period.Record>()
        for (d in dirs) {
            resetPeak()
            val t0 = System.nanoTime()
            val r = Period.recordOf(Analysis.analyze(d), d.name, null)!!
            recs += r
            println("  분석 ${d.name}: ${r.day?.steps}걸음, 최고 ${"%.0f".format(peakMb())}MB, 지금 ${"%.0f".format(usedMb())}MB, ${(System.nanoTime() - t0) / 1_000_000}ms")
        }
        val date = LocalDate.parse(recs.first().date)
        val unit = Period.dayUnit(date, recs)
        val genres = listOf("pop", "pungak", "lofi", "jazz", "ambient", "citypop", "bossa", "dnb", "pop", "pungak")
        val jobs = ArrayList<Period.Job>()
        jobs += Period.Job(1, "whole", unit, 11L, genres[0], 150.0, "그날 전체")
        recs.forEachIndexed { i, r -> jobs += Period.Job(i + 2, "rec$i", Period.dayUnit(date, listOf(r)), 100L + i, genres[i + 1], 120.0, "기록 하나") }
        val gugak = FakeGugak()
        for (j in jobs) {
            resetPeak()
            val t0 = System.nanoTime()
            val c = Period.compose(j)
            val pComp = peakMb()
            val mf = MidiFile.parse(c.midi)
            println("  작곡 ${j.name}(${j.genre}): 곡 ${"%.0f".format(c.seconds)}초, MIDI 끝 ${"%.0f".format(mf.endTime)}초, 음 ${c.notes}개, BPM ${c.bpm}")
            if (mf.endTime > 600) { println("    → 너무 길어 연주 건너뜀"); continue }
            val mixed = if (c.ng != null) NgMix.render(c.ng!!, fluid, if (j.genre == "pungak") gugak else null) else Mixdown.renderClassic(j.genre, c.midi, fluid)
            val pcm = Mixdown.toPcm16(mixed)
            println("  곡 ${j.name}(${j.genre}): ${"%.0f".format(pcm.size / 2 / 44100.0)}초, 작곡 최고 ${"%.0f".format(pComp)}MB, 전체 최고 ${"%.0f".format(peakMb())}MB, " +
                "${(System.nanoTime() - t0) / 1_000_000}ms")
        }
        println("  끝: 지금 ${"%.0f".format(usedMb())}MB")
    }
}
