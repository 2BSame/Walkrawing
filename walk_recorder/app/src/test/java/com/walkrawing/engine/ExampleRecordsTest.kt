package com.walkrawing.engine

import java.io.File
import java.time.LocalDate
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 앱에 넣는 예시 걸음 기록(music/data 폴더의 zip, 저장소에는 없고 이 PC에만)이 폰의 '곡 만들기'에서 쓰일 수 있는지:
 * 분석 → 기록(Period.recordOf, 앱과 같은 코드) → 하루·주·월 카드 → 하루마다 곡 하나 작곡(MIDI).
 */
class ExampleRecordsTest {
    @Test fun examplesMakeSongs() {
        val dir = File("../../music/data")
        val zips = dir.listFiles { f -> f.name.endsWith(".zip") }?.sortedBy { it.name } ?: emptyList()
        if (zips.isEmpty()) { println("[예시 기록] music/data 없음 → 건너뜀"); return }
        val recs = zips.map { z ->
            val t0 = System.nanoTime()
            val a = Analysis.analyze(z)
            val m = Regex("""(\d{4}-\d{2}-\d{2})_(\d{2})-(\d{2})-(\d{2})""").find(z.name)
            val r = Period.recordOf(a, "example_" + z.nameWithoutExtension, m?.let { "${it.groupValues[1]} ${it.groupValues[2]}:${it.groupValues[3]}:${it.groupValues[4]}" })
            println("[예시 기록] ${z.name}: 시작 ${a.start} → 기록 ${r?.start}, 하루 요약 ${if (r?.day == null) "없음" else "있음(걸음 ${r.day.steps})"}, " +
                "구간 ${r?.segments?.size}, GPS 점 ${r?.path?.size}, ${(System.nanoTime() - t0) / 1_000_000}ms")
            assertNotNull("${z.name} 기록", r)
            r!!
        }
        val (days, weeks, months) = Period.available(recs)
        println("[예시 기록] 카드: 하루 $days · 주 $weeks · 월 $months")
        assertTrue("하루 카드", days.isNotEmpty())
        for (d in days) {
            val unit = Period.dayUnit(d, recs.filter { it.date == d.toString() })
            println("  ${unit.title}: 걸음 ${unit.day.steps}, 걸었음 ${unit.walked}")
            assertTrue("$d 걸은 날", unit.walked)
            val song = Period.compose(Period.Job(0, "01_test", unit, Period.unitSeed(unit), "pop", 120.0, "test"))
            println("  → pop MIDI ${song.midi.size}바이트")
            assertTrue(song.midi.size > 1000)
        }
        Period.weekUnit(weeks.last(), recs).also { println("  주 ${it.title}: 걸음 ${it.day.steps}") }
        Period.monthUnit(months.last(), recs).also { println("  월 ${it.title}: 걸음 ${it.day.steps}") }
        LocalDate.parse(recs.first().date)
    }
}
