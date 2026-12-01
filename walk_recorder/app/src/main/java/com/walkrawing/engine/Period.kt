package com.walkrawing.engine

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.IsoFields
import java.util.zip.CRC32
import kotlin.math.max
import kotlin.math.sqrt

/**
 * 기간 묶기(2-6): period_music/periodmusic/periods.py · works.py(작곡 계획)를 Kotlin으로.
 * 하루 = 그날 기록의 구간을 이어 붙인 것, 주 = 하루 하나가 구간 하나, 월 = 7일씩 묶은 주차 하나가 구간 하나.
 * 걸음 기록 분석(collect.analyze)은 Analysis가 하므로 여기서는 분석 결과(Record)를 받는다.
 */
object Period {
    const val WEEKDAYS = "월화수목금토일"
    private const val AMP_PER_ROW = 160

    /** 분석한 기록 하나(collect.analyze 결과). start = "yyyy-MM-dd HH:mm:ss" */
    class Record(val label: String, val start: String, val startHour: Int?, val day: Day?,
                 val segments: List<SegRow>, val amps: List<List<Double>>, val source: String = "",
                 val path: List<Walk3D.PathPoint> = emptyList()) {
        val date: String get() = start.substring(0, 10)
    }

    /** 묶음(하루·주·주차·월). rows·amps가 작곡 엔진 입력의 구간 표·걸음 세기 */
    class PeriodUnit(val id: String, val kind: String, val title: String, val dates: List<String>, val rows: List<SegRow>,
               val amps: List<List<Double>>, val day: Day, val children: List<PeriodUnit> = emptyList(),
               val date: String? = null, val recordings: List<String> = emptyList(), val starts: List<String> = emptyList(),
               val walked: Boolean)

    /**
     * 곡 하나의 작업. form·intro는 pop 곡 구성(basic·sabi·jpop·rock)과 시작 방식(normal·sabi·drums·guitar·piano).
     * "auto"/null이면 걸음 데이터로 고른다(앨범 안 pop 곡이 모두 같은 버전이 되므로, 폰 앨범은 곡마다 다르게 정한다).
     */
    class Job(val no: Int, val name: String, val unit: PeriodUnit, val seed: Long, val genre: String, val sec: Double, val what: String,
              val form: String = "auto", val intro: String? = null, val introSeed: Long? = null,
              val comp: String? = null, val chorus: Int? = null, val pre: Int? = null)

    private fun clip01(x: Double) = x.coerceIn(0.0, 1.0)
    private fun r3(x: Double) = Signal.pyRound(x, 3)

    fun moodOf(e: Double, v: Double, c: Double, sr: Double, startHour: Int?): Map<String, Double> {
        val daytime: Double; val night: Double
        if (startHour == null) { daytime = 0.5; night = 0.5 } else {
            daytime = if (startHour in 9..16) 1.0 else 0.3
            night = if (startHour >= 19 || startHour < 5) 1.0 else 0.2
        }
        return linkedMapOf(
            "bright" to r3(clip01(0.6 * e + 0.4 * daytime)), "calm" to r3(clip01(0.5 * (1 - e) + 0.5 * sr * 3)),
            "sad" to r3(clip01(0.5 * night + 0.5 * (1 - e))), "dreamy" to r3(clip01(0.6 * c + 0.4 * (1 - v))),
            "tense" to r3(clip01(0.5 * v + 0.5 * e)))
    }

    private fun mostCommon(a: List<Int>): Int? {
        // collections.Counter.most_common(1): 동점이면 먼저 나온 값
        val cnt = LinkedHashMap<Int, Int>(); for (h in a) cnt[h] = (cnt[h] ?: 0) + 1
        var best: Int? = null; var bc = 0
        for ((k, c) in cnt) if (c > bc) { best = k; bc = c }
        return best
    }

    fun summarize(rows: List<SegRow>, curviness: List<Double>, startHours: List<Int?>, weightedStop: Boolean): Day {
        val steps = rows.sumOf { it.steps }
        val dur = rows.sumOf { it.duration }
        val act = rows.filter { it.steps > 0 && (it.cadence ?: 0.0) != 0.0 }
        val cad = if (act.isNotEmpty()) act.sumOf { it.cadence!! * it.steps } / max(act.sumOf { it.steps }, 1) else 100.0
        val en = if (rows.isEmpty()) listOf(0.0) else rows.map { it.energy }
        val mean = en.sum() / en.size
        val varRaw = if (en.size > 1) sqrt(en.sumOf { (it - mean) * (it - mean) } / en.size) else 0.0
        val stop = if (weightedStop && dur > 0) rows.sumOf { it.stopRatio * it.duration } / dur
        else if (rows.isNotEmpty()) rows.sumOf { it.stopRatio } / rows.size else 1.0
        val curv = if (curviness.isNotEmpty()) curviness.sum() / curviness.size else 0.0
        val sh = mostCommon(startHours.filterNotNull())
        val energy = Signal.pyRound(mean, 3)
        val variability = Signal.pyRound(clip01(varRaw / Config.VARIABILITY_NORM), 3)
        val curviness3 = Signal.pyRound(clip01(curv), 3)
        val stop3 = Signal.pyRound(stop, 3)
        return Day(Signal.pyRound(dur, 1), steps, Signal.pyRound(cad, 1), energy, variability, Signal.pyRound(varRaw, 3),
            curviness3, 0.0, stop3, Signal.pyRound(rows.sumOf { it.distM }, 1), sh, moodOf(energy, variability, curviness3, stop3, sh))
    }

    /** np.linspace(0, len-1, n).round() 로 n개 고르기 */
    private fun <T> sample(a: List<T>, n: Int): List<T> {
        if (a.size <= n) return a
        return List(n) { i -> a[Math.rint(i * (a.size - 1).toDouble() / (n - 1)).toInt()] }
    }

    fun unitSeed(u: PeriodUnit): Long {
        val d = u.day
        val key = "${u.id}|${d.steps}|${Theory.pyStr(d.meanCadence)}|${Theory.pyStr(d.totalDistM)}"
        return CRC32().apply { update(key.toByteArray(Charsets.UTF_8)) }.value
    }

    // ------------------------------------------------------------------ 하루
    fun dayUnit(d: LocalDate, recs: List<Record>): PeriodUnit {
        var rows = ArrayList<SegRow>(); var amps = ArrayList<List<Double>>()
        val curv = ArrayList<Double>(); val hours = ArrayList<Int?>(); val labels = ArrayList<String>()
        for (r in recs) {
            labels += r.label; hours += r.startHour
            val day = r.day ?: continue
            curv += day.curviness
            for ((s, a) in r.segments.zip(r.amps)) { rows += s.copy(seg = rows.size); amps += a }
        }
        if (rows.isEmpty()) {                       // 걷지 않은 날: 멈춤 구간 하나
            rows = arrayListOf(SegRow(0, "stop", 0.0, 60.0, 0.0, 0, null, 0.0, 0.0, 0.0, 1.0, Config.DEFAULT_STRIDE_M))
            amps = arrayListOf(emptyList())
        }
        val day = summarize(rows, curv, hours, true)
        val wd = WEEKDAYS[d.dayOfWeek.value - 1]
        return PeriodUnit("day_$d", "day", "${d.monthValue}/${d.dayOfMonth}($wd)", listOf(d.toString()), rows, amps, day,
            date = d.toString(), recordings = labels, starts = recs.map { it.start.substring(11, 16) }, walked = day.steps >= 10)
    }

    /** 하루·주차 묶음 하나를 상위 묶음의 구간 하나로 */
    private fun asRow(u: PeriodUnit, i: Int): Pair<SegRow, List<Double>> {
        val d = u.day
        val walk = d.steps >= 10
        val ampAll = u.amps.flatten()
        val st = u.rows.filter { it.steps > 0 && it.stride != 0.0 }
        val stride = if (st.isNotEmpty()) st.sumOf { it.stride * it.steps } / max(st.sumOf { it.steps }, 1) else Config.DEFAULT_STRIDE_M
        val row = SegRow(i, if (walk) "walk" else "stop", i.toDouble(), (i + 1).toDouble(), d.durationSec, d.steps,
            if (walk) d.meanCadence else null, if (ampAll.isNotEmpty()) Signal.pyRound(ampAll.sum() / ampAll.size, 3) else 0.0,
            if (walk) d.energy else 0.0, d.totalDistM, if (walk) d.stopRatio else 1.0, Signal.pyRound(stride, 2))
        return row to sample(ampAll, AMP_PER_ROW)
    }

    fun groupUnit(id: String, kind: String, title: String, children: List<PeriodUnit>): PeriodUnit {
        val rows = ArrayList<SegRow>(); val amps = ArrayList<List<Double>>()
        children.forEachIndexed { i, c -> val (r, a) = asRow(c, i); rows += r; amps += a }
        val walked = children.filter { it.day.steps >= 10 }
        val day = summarize(rows, walked.map { it.day.curviness }, walked.map { it.day.startHour }, false)
        return PeriodUnit(id, kind, title, children.flatMap { it.dates }, rows, amps, day, children, walked = day.steps >= 10)
    }

    /**
     * 곡 하나에 넣는 구간 수 최대치(2026-11-26 W-50 조사). 작곡 엔진은 구간마다 최소 2마디를 주므로, 1시간 기록 9개(구간 수백 개)를
     * 그대로 넣으면 목표 2분 30초가 무시되고 25분짜리 곡(음 5만 개)이 나와 폰 메모리가 모자랐다.
     * 구간이 이보다 많으면 이웃 구간을 고르게 묶어 이 수로 줄인다(걸음·거리·시간은 합치고 템포·세기는 평균). 짧은 기록은 그대로다.
     */
    const val MAX_SEGMENTS = 12

    /** 구간이 많으면 이웃끼리 묶어 max개로 줄인 묶음(걸음 세기 amps도 같이 묶음) */
    fun mergeSegments(u: PeriodUnit, max: Int = MAX_SEGMENTS): PeriodUnit {
        val n = u.rows.size
        if (n <= max) return u
        val groups = (0 until max).map { g -> (g * n / max) until ((g + 1) * n / max) }.filter { !it.isEmpty() }
        val rows = ArrayList<SegRow>(); val amps = ArrayList<List<Double>>()
        groups.forEachIndexed { gi, r ->
            val rs = r.map { u.rows[it] }
            val dur = rs.sumOf { it.duration }; val steps = rs.sumOf { it.steps }; val dist = rs.sumOf { it.distM }
            fun wAvg(f: (SegRow) -> Double, w: (SegRow) -> Double): Double { val tw = rs.sumOf(w); return if (tw > 0) rs.sumOf { f(it) * w(it) } / tw else rs.sumOf(f) / rs.size }
            val cadRows = rs.filter { it.cadence != null && it.steps > 0 }
            val cad = if (cadRows.isEmpty()) null else cadRows.sumOf { it.cadence!! * it.steps } / cadRows.sumOf { it.steps }.toDouble()
            rows += SegRow(gi, if (steps > 0) "walk" else "stop", rs.first().start, rs.last().end, dur, steps, cad,
                wAvg({ it.amp }, { it.steps.toDouble() }), wAvg({ it.energy }, { it.duration }), dist,
                wAvg({ it.stopRatio }, { it.duration }), if (steps > 0) dist / steps else 0.0)
            amps += r.flatMap { u.amps.getOrElse(it) { emptyList() } }
        }
        return PeriodUnit(u.id, u.kind, u.title, u.dates, rows, amps, u.day, u.children, u.date, u.recordings, u.starts, u.walked)
    }

    /** 작곡 엔진 입력: (구간 표, 걸음 표, 요약). 걸음 표는 seg·amp·stride만 쓴다(t는 0,1,2…) */
    fun composerInput(u: PeriodUnit): Triple<List<SegRow>, Steps, Day> {
        val seg = ArrayList<Int>(); val amp = ArrayList<Double>()
        u.amps.forEachIndexed { i, a -> for (x in a) { seg += i; amp += x } }
        val n = seg.size
        val st = Steps(DoubleArray(n) { it.toDouble() }, amp.toDoubleArray(), DoubleArray(n), DoubleArray(n))
        st.seg = seg.toIntArray()
        st.stride = DoubleArray(n) { u.rows[seg[it]].stride }
        return Triple(u.rows, st, u.day)
    }

    // ------------------------------------------------------------------ 기간 묶기
    private fun byDate(recs: List<Record>) = recs.groupBy { LocalDate.parse(it.date) }

    /**
     * 걸음 기록 분석 결과 → 기간 묶기의 기록 하나(앱의 폰 기록·예시 기록이 같이 쓴다).
     * 시작 시각은 분석의 시각(Sensor Logger 시간 열) → 없으면 fallbackStart("yyyy-MM-dd HH:mm:ss"). 둘 다 없으면 null.
     * 구간별 걸음 세기는 80개까지 고르게 추린다. GPS 경로는 걸음 3D 영상용(시간 ms).
     */
    fun recordOf(a: WalkAnalysis, source: String, fallbackStart: String?): Record? {
        val start = a.start ?: fallbackStart ?: return null
        val day = a.day
        val segs = a.segments
        val amps = segs.indices.map { k ->
            val v = ArrayList<Double>()
            for (i in 0 until a.steps.size) if (a.steps.seg[i] == k) v += kotlin.math.abs(a.steps.amp[i])
            val pick = if (v.size > 80) List(80) { v[Math.rint(it * (v.size - 1) / 79.0).toInt()] } else v
            pick.map { Signal.pyRound(it, 4) }
        }
        val g = a.gps
        val path = if (g == null) emptyList() else List(g.size) { Walk3D.PathPoint(g.lat[it], g.lon[it], g.t[it] * 1000.0) }
        return Record(a.label, start, a.startHour, day, if (day == null) emptyList() else segs, if (day == null) emptyList() else amps, source, path)
    }

    fun isoWeekId(d: LocalDate) = "%d-W%02d".format(d.get(IsoFields.WEEK_BASED_YEAR), d.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR))

    fun weekDates(weekId: String): List<LocalDate> {
        val (y, w) = weekId.split("-W").map { it.toInt() }
        val monday = LocalDate.of(y, 1, 4).with(IsoFields.WEEK_OF_WEEK_BASED_YEAR, w.toLong()).with(DayOfWeek.MONDAY)
        return List(7) { monday.plusDays(it.toLong()) }
    }

    fun weekUnit(weekId: String, recs: List<Record>): PeriodUnit {
        val by = byDate(recs); val ds = weekDates(weekId)
        val children = ds.map { dayUnit(it, by[it] ?: emptyList()) }
        val title = "$weekId (${ds[0].monthValue}/${ds[0].dayOfMonth}~${ds.last().monthValue}/${ds.last().dayOfMonth})"
        return groupUnit("week_$weekId", "week", title, children)
    }

    /** 그달을 1~7일, 8~14일 … 7일씩 나눈 주차 */
    fun monthChunks(monthId: String): List<List<LocalDate>> {
        val (y, m) = monthId.split("-").map { it.toInt() }
        val first = LocalDate.of(y, m, 1)
        val days = List(first.lengthOfMonth()) { first.plusDays(it.toLong()) }
        return days.chunked(7)
    }

    fun chunkUnit(monthId: String, n: Int, ds: List<LocalDate>, recs: List<Record>): PeriodUnit {
        val by = byDate(recs)
        val children = ds.map { dayUnit(it, by[it] ?: emptyList()) }
        val title = "${n}주차 (${ds[0].monthValue}/${ds[0].dayOfMonth}~${ds.last().monthValue}/${ds.last().dayOfMonth})"
        return groupUnit("chunk_${monthId}_$n", "chunk", title, children)
    }

    fun monthUnit(monthId: String, recs: List<Record>): PeriodUnit {
        val chunks = monthChunks(monthId).mapIndexed { n, ds -> chunkUnit(monthId, n + 1, ds, recs) }
        return groupUnit("month_$monthId", "month", "$monthId 한 달", chunks)
    }

    /** 기록이 있는 (날, 주, 달) 목록 */
    fun available(recs: List<Record>): Triple<List<LocalDate>, List<String>, List<String>> {
        val days = byDate(recs).keys.sorted()
        return Triple(days, days.map { isoWeekId(it) }.distinct().sorted(), days.map { "%d-%02d".format(it.year, it.monthValue) }.distinct().sorted())
    }

    fun resolve(spec: String?, options: List<String>) = if (spec.isNullOrEmpty() || spec == "latest") options.lastOrNull() else spec

    // ------------------------------------------------------------------ 작품 계획(works.plan_jobs)
    private val THEME_SEC = mapOf("week" to 210.0, "month" to 300.0, "chunk" to 180.0, "day" to 120.0)

    fun planJobs(kind: String, unit: PeriodUnit, genres: List<String>, withTracks: Boolean = true): List<Job> {
        val jobs = ArrayList<Job>()
        val seed = unitSeed(unit)
        for (g in genres) {
            if (kind == "week") {
                jobs += Job(0, "00_주간테마_${unit.id.substring(5)}_$g", unit, seed, g, THEME_SEC.getValue("week"), "주간 테마곡(월~일 = 곡의 흐름)")
                if (withTracks) unit.children.forEachIndexed { i, c ->
                    if (c.walked) jobs += Job(i + 1, "%02d_%s_%s_%s".format(i + 1, WEEKDAYS[i], c.date!!.substring(5), g), c, seed, g,
                        THEME_SEC.getValue("day"), "${c.title} 하루(주간 시드: 같은 조·모티프)")
                }
            } else {
                jobs += Job(0, "00_월간테마_${unit.id.substring(6)}_$g", unit, seed, g, THEME_SEC.getValue("month"), "월간 테마곡(1주차~ = 곡의 흐름)")
                if (withTracks) unit.children.forEachIndexed { i, c ->
                    if (c.walked) jobs += Job(i + 1, "%02d_%d주차_%s~%s_%s".format(i + 1, i + 1, c.dates.first().substring(5), c.dates.last().substring(5), g),
                        c, unitSeed(c), g, THEME_SEC.getValue("chunk"), "${c.title} 주차 테마곡(그 주차 날짜 = 곡의 흐름)")
                }
            }
        }
        return jobs
    }

    /** 작곡 결과: MIDI와 곡 정보(새 장르면 ng도) */
    class Composed(val midi: ByteArray, val ng: NewGenres.NgSong?, val bpm: Int, val bpmPeak: Int, val key: String,
                   val form: String, val progression: String, val seconds: Double, val notes: Int)

    /** 곡 하나 작곡(works.run_job의 작곡 부분). 소리 만들기는 SongRenderer/Mixdown 경로 */
    fun compose(job: Job): Composed {
        val (seg, steps, day) = composerInput(mergeSegments(job.unit))            // 긴 하루도 목표 길이 안에(MAX_SEGMENTS)
        val seed = job.seed
        if (NewGenres.isNew(job.genre)) {
            val s = NewGenres.compose(seg, steps, seed, job.genre, targetSongSec = job.sec)
            val bpm = s.bpm.toInt()
            return Composed(s.midiBytes(), s, bpm, bpm, NewGenres.keyName(s.tonic, s.mode), "", "", s.endSec(), s.tracks.values.sumOf { it.notes.size })
        }
        val (prog, _) = Theory.chooseProgression(day.mood, seed)
        val song = Composer.compose(seg, steps, day, prog, Structure.pickStyle(day.variability), seed, job.genre,
            form = job.form, introSeed = job.introSeed ?: (seed % 1_000_000), introMode = job.intro, targetSongSec = job.sec,
            comp = job.comp, chorus = job.chorus, pre = job.pre)
        val sk = song.skeleton
        return Composed(MidiWriter.bytes(song), null, song.bpm, song.bpmPeak, NewGenres.keyName(sk.tonic, sk.mode),
            sk.formKey ?: "", prog.name, song.lengthSec, song.insts.sumOf { it.notes.size })
    }

    fun composeMidi(job: Job): ByteArray = compose(job).midi
}
