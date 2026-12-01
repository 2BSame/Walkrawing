package com.walkrawing.engine

import java.io.File
import kotlin.math.abs
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * 2-4 장르별 작곡(lofi · jazz · pop)이 파이썬과 같은지: 악기별 음표(음·세기·시작·끝)와 MIDI 파일 바이트.
 * 기준값: golden/mid(합성 기록, 저장소), app/build/golden_local/mid(실제 기록, 이 PC에만). make_engine_golden.py가 만든다.
 * 입력: 구간 표·하루 요약은 파이썬 값(skeleton_*.json), 걸음(시각·세기·구간)은 Kotlin 분석 결과(파이썬과 1e-11초 안).
 */
class EngineComposerTest {
    private fun res(name: String) = File(javaClass.classLoader!!.getResource("golden/$name")!!.toURI())
    private val sk = EngineSkeletonTest()

    private fun check(g: JSONObject, zip: File, midDir: File) {
        val name = g.getString("label")
        val seg = sk.segRowsOf(g.getJSONArray("segments"))
        val d = sk.dayOf(g.getJSONObject("day"))
        val steps = Analysis.analyze(zip).steps
        val seed = Theory.seedFromDay(d)
        val (prog, _) = Theory.chooseProgression(d.mood, seed)
        val style = Structure.pickStyle(d.variability)
        val cases = g.getJSONArray("cases")
        var same = 0
        for (ci in 0 until cases.length()) {
            val c = cases.getJSONObject(ci)
            val stem = c.getString("mid")
            val popComp = if (c.has("pop_comp") && !c.isNull("pop_comp")) c.getString("pop_comp") else null
            val tag = "$name ${c.getString("genre")}/${c.getString("form")}/${c.optString("intro_mode", "auto")}" + (popComp?.let { "/$it" } ?: "")
            val song = Composer.compose(seg, steps, d, prog, style, seed, c.getString("genre"), c.getString("form"), 1234,
                if (c.isNull("intro_mode")) null else c.getString("intro_mode"), comp = popComp)
            assertEquals("$tag 곡 길이", c.getDouble("song_length_sec"), Signal.pyRound(song.lengthSec, 1), 0.0)
            assertEquals("$tag 카운트인 마디", c.getInt("pickup_bars"), song.pickupBars)
            val w = JSONObject(File(midDir, "$stem.notes.json").readText())
            val order = w.getJSONArray("order")
            assertEquals("$tag 악기 순서", List(order.length()) { order.getString(it) }, song.insts.map { it.name })
            val notes = w.getJSONObject("notes")
            var maxDt = 0.0
            for (inst in song.insts) {
                val want = notes.getJSONArray(inst.name)
                for (i in 0 until minOf(want.length(), inst.notes.size)) {
                    val a = want.getJSONArray(i); val n = inst.notes[i]
                    val dt = maxOf(abs(a.getDouble(2) - n.start), abs(a.getDouble(3) - n.end))
                    maxDt = maxOf(maxDt, dt)
                    if (a.getInt(0) != n.pitch || a.getInt(1) != n.velocity || dt > 1e-9)
                        fail("$tag ${inst.name} 음 $i: 파이썬 $a / Kotlin [${n.pitch}, ${n.velocity}, ${n.start}, ${n.end}]")
                }
                assertEquals("$tag ${inst.name} 음 수", want.length(), inst.notes.size)
            }
            val wantMid = File(midDir, "$stem.mid").readBytes()
            val got = MidiWriter.bytes(song)
            val firstDiff = (0 until minOf(wantMid.size, got.size)).firstOrNull { wantMid[it] != got[it] }
            assertTrue("$tag MIDI 바이트(파이썬 ${wantMid.size} / Kotlin ${got.size}, 처음 다른 곳 $firstDiff)",
                firstDiff == null && wantMid.size == got.size)
            same++
            println("[$tag] 음 ${song.insts.sumOf { it.notes.size }}개, 시각 최대 차이 $maxDt, MIDI ${got.size}바이트 같음")
        }
        println("[$name] ${same}곡 같음")
        checkNew(g, seg, steps, seed, midDir)
    }

    /** 새 장르 5개(시간 흐름·파트 고정, 풍악 시작 방식 3가지): 음표 + 피치 벤드 + MIDI 바이트 */
    private fun checkNew(g: JSONObject, seg: List<SegRow>, steps: Steps, seed: Long, midDir: File) {
        val name = g.getString("label")
        val cases = g.optJSONArray("new_cases") ?: return
        var same = 0
        for (ci in 0 until cases.length()) {
            val c = cases.getJSONObject(ci)
            val stem = c.getString("mid")
            val intro = if (c.isNull("intro_mode")) "random" else c.getString("intro_mode")
            val tag = "$name ${c.getString("genre")}/${c.getString("form")}/$intro"
            val song = NewGenres.compose(seg, steps, seed, c.getString("genre"), c.getString("form"), pungakIntro = intro)
            val lv = c.getJSONArray("levels")
            assertEquals("$tag 단계", List(lv.length()) { lv.getInt(it) }, song.phrases.map { it.level })
            assertEquals("$tag 템포", c.getInt("bpm"), Math.rint(song.barBpm?.min() ?: song.bpm).toInt())
            val insts = song.insts()
            val w = JSONObject(File(midDir, "$stem.notes.json").readText())
            val order = w.getJSONArray("order")
            assertEquals("$tag 악기 순서", List(order.length()) { order.getString(it) }, insts.map { it.name })
            val notes = w.getJSONObject("notes"); val bends = w.getJSONObject("bends")
            var maxDt = 0.0
            for (inst in insts) {
                val want = notes.getJSONArray(inst.name)
                for (i in 0 until minOf(want.length(), inst.notes.size)) {
                    val a = want.getJSONArray(i); val n = inst.notes[i]
                    val dt = maxOf(abs(a.getDouble(2) - n.start), abs(a.getDouble(3) - n.end))
                    maxDt = maxOf(maxDt, dt)
                    if (a.getInt(0) != n.pitch || a.getInt(1) != n.velocity || dt > 1e-9)
                        fail("$tag ${inst.name} 음 $i: 파이썬 $a / Kotlin [${n.pitch}, ${n.velocity}, ${n.start}, ${n.end}]")
                }
                assertEquals("$tag ${inst.name} 음 수", want.length(), inst.notes.size)
                val wb = bends.getJSONArray(inst.name)
                for (i in 0 until minOf(wb.length(), inst.bends.size)) {
                    val a = wb.getJSONArray(i); val b = inst.bends[i]
                    if (a.getInt(0) != b.pitch || abs(a.getDouble(1) - b.time) > 1e-9)
                        fail("$tag ${inst.name} 벤드 $i: 파이썬 $a / Kotlin [${b.pitch}, ${b.time}]")
                }
                assertEquals("$tag ${inst.name} 벤드 수", wb.length(), inst.bends.size)
            }
            assertEquals("$tag 곡 길이", c.getDouble("song_length_sec"), Signal.pyRound(song.endSec(), 1), 0.0)
            val wantMid = File(midDir, "$stem.mid").readBytes()
            val got = song.midiBytes()
            val firstDiff = (0 until minOf(wantMid.size, got.size)).firstOrNull { wantMid[it] != got[it] }
            assertTrue("$tag MIDI 바이트(파이썬 ${wantMid.size} / Kotlin ${got.size}, 처음 다른 곳 $firstDiff)",
                firstDiff == null && wantMid.size == got.size)
            same++
            println("[$tag] 음 ${insts.sumOf { it.notes.size }}개, 벤드 ${insts.sumOf { it.bends.size }}개, 시각 최대 차이 $maxDt, MIDI ${got.size}바이트 같음")
        }
        println("[$name] 새 장르 ${same}곡 같음")
    }

    @Test fun synthetic() {
        check(JSONObject(res("skeleton_synthetic_total.json").readText()), res("synthetic_total.zip"), res("mid"))
    }

    @Test fun realRecordings() {
        val dir = File("build/golden_local")
        val files = dir.listFiles { f -> f.name.startsWith("skeleton_") && f.name.endsWith(".json") }?.sortedBy { it.name } ?: emptyList()
        if (files.isEmpty()) { println("[실제 기록] build/golden_local 없음 → 건너뜀"); return }
        for (f in files) {
            val a = File(dir, f.name.removePrefix("skeleton_"))
            val zip = File(JSONObject(a.readText()).getString("zip"))
            if (!zip.isFile || !File(dir, "mid").isDirectory) { println("[실제 기록] ${zip.name} 없음 → 건너뜀"); continue }
            check(JSONObject(f.readText()), zip, File(dir, "mid"))
        }
    }
}
