package com.walkrawing.recorder.app

import android.content.Context
import com.walkrawing.engine.Analysis
import com.walkrawing.engine.Period
import com.walkrawing.recorder.core.SessionInfo
import com.walkrawing.recorder.core.SessionStore
import com.walkrawing.recorder.exportsDir
import com.walkrawing.recorder.sessionsRoot
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Random
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/**
 * 2-7: PC 없이 폰에서 하루·주간·월간 앨범 만들기. 폰의 걸음 기록 → 분석(Analysis) → 기간 묶기(Period) → 작곡 →
 * 소리(SoundTest.renderMp3) → filesDir/offline/<id>/ 에 album.json + MP3. 이 형식은 PC에서 받은 앨범과 같아서
 * 보관함·재생 화면이 그대로 쓴다. 표지는 아직 없다(표지 편집기는 PC 서버 쪽).
 */
object PhoneMaker {
    private val CONCEPT = mapOf("pop" to "팝", "citypop" to "팝", "lofi" to "잔잔", "ambient" to "잔잔",
        "jazz" to "재즈", "bossa" to "재즈", "dnb" to "전자", "pungak" to "국악")
    private val POOL = listOf("lofi", "jazz", "ambient", "citypop", "bossa", "dnb", "pungak")

    /** make_album.random_genres: pop 2곡, 나머지는 덜 나온 장르·컨셉 순, 이웃 곡끼리 컨셉이 안 겹치게 섞기 */
    fun randomGenres(n: Int, rng: Random): List<String> {
        val out = ArrayList<String>(); repeat(minOf(2, n)) { out += "pop" }
        while (out.size < n) {
            val gc = POOL.associateWith { g -> out.count { it == g } }
            val cc = CONCEPT.values.toSet().associateWith { c -> out.count { CONCEPT[it] == c } }
            val cand = POOL.filter { gc[it] == gc.values.min() }
            val low = cand.minOf { cc.getValue(CONCEPT.getValue(it)) }
            val pick = cand.filter { cc.getValue(CONCEPT.getValue(it)) == low }
            out += pick[rng.nextInt(pick.size)]
        }
        var best = out.toList(); var bestBad = Int.MAX_VALUE
        repeat(200) {
            val o = out.shuffled(rng)
            val bad = o.zipWithNext().count { (a, b) -> CONCEPT[a] == CONCEPT[b] }
            if (bad < bestBad) { best = o; bestBad = bad }
            if (bad == 0) return best
        }
        return best
    }

    private val cache = HashMap<String, Period.Record?>()

    private fun toRecord(ctx: Context, s: SessionInfo): Period.Record? = cache.getOrPut(s.name) {
        val zip = SessionStore(sessionsRoot(ctx)).exportZip(s.dir, exportsDir(ctx))
        try {
            recordOf(zip, s.name, s.name.removePrefix("walk_").let {
                runCatching { LocalDateTime.parse(it, DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")) }.getOrNull()
            })
        } finally { zip.delete() }
    }

    /** 앱에 든 예시 기록(Examples). 파일 이름의 날짜·시각(…2026-11-17_01-11-30)을 시작 시각 대신 쓸 수 있다 */
    private fun exampleRecord(ctx: Context, name: String): Period.Record? = cache.getOrPut(Examples.key(name)) {
        val m = Regex("""(\d{4}-\d{2}-\d{2})_(\d{2})-(\d{2})-(\d{2})""").find(name)
        recordOf(Examples.file(ctx, name), Examples.key(name), m?.let { "${it.groupValues[1]} ${it.groupValues[2]}:${it.groupValues[3]}:${it.groupValues[4]}" })
    }

    private fun recordOf(zip: File, source: String, fallbackStart: String?): Period.Record? {
        run {
            val a = Analysis.analyze(zip)
            val start = a.start ?: fallbackStart ?: return null
            val day = a.day
            val segs = a.segments
            val amps = segs.indices.map { k ->
                val v = ArrayList<Double>()
                for (i in 0 until a.steps.size) if (a.steps.seg[i] == k) v += abs(a.steps.amp[i])
                val pick = if (v.size > 80) List(80) { v[Math.rint(it * (v.size - 1) / 79.0).toInt()] } else v
                pick.map { com.walkrawing.engine.Signal.pyRound(it, 4) }
            }
            return Period.Record(a.label, start, a.startHour, day, if (day == null) emptyList() else segs, if (day == null) emptyList() else amps, source, gpsPath(a))
        }
    }

    /** 걸음 3D 영상용 GPS 경로(정리된 위치, 시간은 ms) */
    private fun gpsPath(a: com.walkrawing.engine.WalkAnalysis): List<com.walkrawing.engine.Walk3D.PathPoint> {
        val g = a.gps ?: return emptyList()
        return List(g.size) { com.walkrawing.engine.Walk3D.PathPoint(g.lat[it], g.lon[it], g.t[it] * 1000.0) }
    }

    /** 끝난 기록을 모두 분석한다(오래 걸림: 백그라운드에서) */
    fun records(ctx: Context): List<Period.Record> =
        (Uploads.sessions(ctx).filter { Uploads.finished(it) }.mapNotNull { runCatching { toRecord(ctx, it) }.getOrNull() } +
            Examples.names(ctx).mapNotNull { runCatching { exampleRecord(ctx, it) }.getOrNull() }).sortedBy { it.start }

    /** 하루·주간·월간 카드: 기록이 있는 날/주/달 */
    class Card(val id: String, val title: String)
    fun cards(recs: List<Period.Record>): Map<String, List<Card>> {
        val (days, weeks, months) = Period.available(recs)
        return mapOf("day" to days.reversed().map { Card(it.toString(), "${it.monthValue}/${it.dayOfMonth}(${Period.WEEKDAYS[it.dayOfWeek.value - 1]})") },
            "week" to weeks.reversed().map { Card(it, it) }, "month" to months.reversed().map { Card(it, it) })
    }

    /** 앨범 하나 만들기. onProgress(끝낸 곡, 전체 곡). 돌려주는 값은 앨범 id */
    fun make(ctx: Context, recs: List<Period.Record>, scope: String, target: String, onProgress: (Int, Int) -> Unit): String {
        val (kind, unit, title) = when (scope) {
            "week" -> Triple("week", Period.weekUnit(target, recs), "주간 $target")
            "month" -> Triple("month", Period.monthUnit(target, recs), "월간 $target")
            else -> { val d = LocalDate.parse(target); Triple("day", Period.dayUnit(d, recs.filter { it.date == target }), "${d.monthValue}/${d.dayOfMonth} 하루") }
        }
        require(unit.walked) { "이 기간에는 걸은 기록이 없습니다." }
        val id = "phone_" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
        val dir = Offline.dir(ctx, id).apply { mkdirs() }
        val rng = Random(Period.unitSeed(unit))
        val jobs: List<Period.Job> = if (kind == "day") {
            listOf(Period.Job(0, "01_${target.substring(5)}", unit, Period.unitSeed(unit), "pop", 120.0, "${unit.title} 하루"))
        } else {
            val first = Period.planJobs(kind, unit, listOf("pop"))
            val gs = randomGenres(first.size, rng)
            first.mapIndexed { i, j -> Period.Job(j.no, j.name.removeSuffix("_pop") + "_" + gs[i], j.unit, j.seed, gs[i], j.sec, j.what) }
        }
        val tracks = JSONArray()
        jobs.forEachIndexed { i, j ->
            val c = Period.compose(j)
            val file = "${j.name}.mp3"
            val n = SoundTest.renderMp3(ctx, j.genre, c.midi, c.ng, File(dir, file))
            tracks.put(JSONObject().put("order", i + 1).put("title", j.name.substringAfter('_').removeSuffix("_" + j.genre)).put("what", j.what)
                .put("status", "done").put("file", file).put("genre", j.genre).put("form", c.form).put("key", c.key).put("bpm", c.bpm)
                .put("bpm_peak", c.bpmPeak).put("seconds", n / 2 / 44100.0).put("progression", c.progression))
            onProgress(i + 1, jobs.size)
        }
        val days = if (kind == "day") listOf(unit) else unit.children.flatMap { if (it.kind == "chunk") it.children else listOf(it) }
        val slots = JSONArray().also { a -> (if (kind == "month") unit.children else days).forEach { a.put(JSONObject().put("steps", it.day.steps).put("walked", it.walked)) } }
        val d = unit.day
        val detail = JSONObject().put("steps", d.steps).put("distance_km", Math.round(d.totalDistM / 100.0) / 10.0)
            .put("minutes", Math.round(d.durationSec / 60.0).toInt()).put("cadence", d.meanCadence).put("energy", d.energy)
            .put("walked_days", days.count { it.walked }).put("total_days", days.size).put("mood", JSONObject(d.mood))
            .put("slot_kind", when (kind) { "week" -> "요일"; "month" -> "주차"; else -> "구간" })
        if (kind == "day") detail.put("slots", JSONArray().also { a -> unit.rows.forEach { r -> a.put(JSONObject().put("steps", r.steps).put("walked", r.steps > 0)) } })
        else detail.put("slots", slots)
        val dates = unit.dates.toSet()
        val used = recs.filter { it.date in dates && it.day != null }
        val album = JSONObject().put("id", id).put("target", target).put("detail", detail)
            .put("dates", JSONArray(unit.dates)).put("recordings", JSONArray().also { a -> used.forEach { a.put(JSONObject().put("session", it.source).put("date", it.date)) } })
            .put("phone", true).put("title", title).put("scope", scope).put("genre", if (kind == "day") "pop" else "random")
            .put("demo", false).put("status", "done").put("done", jobs.size).put("total", jobs.size).put("cover", "")
            .put("created", LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))).put("tracks", tracks)
        File(dir, "album.json").writeText(album.toString())
        return id
    }
}
