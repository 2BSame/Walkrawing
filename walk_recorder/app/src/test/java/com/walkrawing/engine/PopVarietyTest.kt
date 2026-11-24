package com.walkrawing.engine

import com.walkrawing.recorder.app.PhoneMaker
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * "만들 때마다 다르게"(2026-11-24): 같은 기록이라도 만들 때마다(무작위 값) 곡 시드가 달라져
 * pop 시작 진행·조·멜로디 첫 음들이 달라지는지. 같은 시드면 같은 곡(엔진은 그대로 결정적)인지도 본다.
 */
class PopVarietyTest {
    private fun res(name: String) = File(javaClass.classLoader!!.getResource("golden/$name")!!.toURI())

    @Test fun openingsDifferPerMake() {
        val a = Analysis.analyze(res("synthetic_total.zip"))
        val unit = Period.dayUnit(java.time.LocalDate.parse("2026-11-17"), listOf(Period.recordOf(a, "t", "2026-11-17 10:00:00")!!))
        val base = Period.unitSeed(unit)
        val seen = HashSet<String>()
        for (salt in listOf(1L, 2L, 3L, 4L, 5L, 6L)) {
            val job = PhoneMaker.varyPop(listOf(Period.Job(1, "t_pop", unit, PhoneMaker.songSeed(base, salt, 0), "pop", 150.0, "t")), java.util.Random(salt)).first().first
            val c = Period.compose(job)
            val m = MidiFile.parse(c.midi)
            val mel = m.insts.firstOrNull { it.name == "melody" }?.notes?.sortedBy { it.start }?.take(6)?.joinToString(",") { "${it.pitch}" } ?: ""
            val sig = "${c.key} | ${c.form} ${job.intro} | ${c.progression} | $mel"
            println("[salt $salt] $sig")
            seen += sig
        }
        assertTrue("6번 중 서로 다른 시작 ${seen.size}", seen.size >= 5)
        // 같은 시드는 같은 곡
        val j = Period.Job(1, "t_pop", unit, PhoneMaker.songSeed(base, 9L, 0), "pop", 150.0, "t")
        assertTrue(Period.compose(j).midi.contentEquals(Period.compose(j).midi))
    }
}
