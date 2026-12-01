package com.walkrawing.recorder.app

import android.content.Context
import com.walkrawing.engine.Analysis
import com.walkrawing.engine.Period
import com.walkrawing.recorder.core.SessionInfo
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
 * 폰에서 하루·주간·월간 앨범 만들기: 폰의 걸음 기록 → 분석(Analysis) → 기간 묶기(Period) → 작곡 →
 * 소리(SongRenderer.renderMp3) → filesDir/offline/<id>/ 에 album.json + MP3. 보관함·재생 화면이 이것을 읽는다.
 * 표지는 다 만든 뒤 표지 편집기(CoverActivity)나 3D 작품에서 고른다.
 */
object PhoneMaker {
    private val CONCEPT = mapOf("pop" to "팝", "citypop" to "팝", "lofi" to "잔잔", "ambient" to "잔잔",
        "jazz" to "재즈", "bossa" to "재즈", "dnb" to "전자")
    // 풍악은 폰에서 소리가 계속 깨져서 앱에서 뺐다(2026-12-01 사용자 지시). 엔진 코드는 남아 있다
    private val POOL = listOf("lofi", "jazz", "ambient", "citypop", "bossa", "dnb")

    /** 장르 고르기(파이썬 make_album.random_genres를 바꿈): pop 1곡, 나머지는 덜 나온 장르·컨셉 순, 이웃 곡끼리 컨셉이 안 겹치게 섞기 */
    fun randomGenres(n: Int, rng: Random): List<String> {
        // pop은 앨범마다 1곡(2026-12-01 사용자 지시, 예전에는 최소 2곡). 나머지 6장르는 고르게, 느낌이 겹치지 않게
        val out = ArrayList<String>(); repeat(minOf(1, n)) { out += "pop" }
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

    // pop 여러 버전(2026-11-24 사용자 지시 "팝도 여러 종류가 있잖아, 기본만 나오게 하지 말고 여러 버전 섞이게"):
    // 앨범 안의 pop 곡마다 곡 구성과 시작 방식을 다르게 한다(섞은 순서는 앨범 시드로 정해져 같은 앨범은 다시 만들어도 같다)
    private val POP_FORMS = listOf("basic", "sabi", "jpop", "rock")
    // 시작 악기: 음악 세션이 엔진에 베이스 먼저·신스 패드 먼저를 더했다(2026-11-24)
    private val POP_INTROS = listOf("drums", "guitar", "piano", "bass", "synth", "normal")
    private val FORM_KO = mapOf("basic" to "기본", "sabi" to "후렴 시작", "jpop" to "J-pop 정석", "rock" to "록·애니송")
    private val INTRO_KO = mapOf("drums" to "드럼 먼저", "guitar" to "기타 먼저", "piano" to "피아노 먼저", "bass" to "베이스 먼저",
        "synth" to "신스 패드 먼저", "normal" to "다 같이", "sabi" to "후렴부터")

    /** 곡 하나의 시드: 묶음 시드·만들 때의 무작위 값·곡 순서를 섞은 CRC32(0 이상, 파이썬 엔진의 시드와 같은 범위) */
    fun songSeed(base: Long, salt: Long, index: Int): Long =
        java.util.zip.CRC32().apply { update("$base|$salt|$index".toByteArray()) }.value

    /** pop 곡마다 다른 구성·시작 방식을 붙인다. 돌려주는 값은 (작업, 버전 설명 또는 null) */
    fun varyPop(jobs: List<Period.Job>, rng: Random): List<Pair<Period.Job, String?>> {
        val forms = POP_FORMS.shuffled(rng)
        val intros = POP_INTROS.shuffled(rng)
        // 반주 방식(스탭·분산화음·길게 깔기·8분 펄스)과 후렴·B메로 진행도 곡마다 다르게(음악 세션이 엔진에 넣은 선택지)
        val comps = com.walkrawing.engine.Composer.COMP_STYLES.shuffled(rng)
        val prog0 = rng.nextInt(1000)
        var k = 0
        return jobs.map { j ->
            if (j.genre != "pop") j to null
            else {
                val f = forms[k % forms.size]
                val intro = if (f == "sabi") "sabi" else intros[k % intros.size]          // 후렴 시작 구성은 후렴부터
                k++
                val comp = comps[(k - 1) % comps.size]
                Period.Job(j.no, j.name, j.unit, j.seed, j.genre, j.sec, j.what, form = f, intro = intro,
                    introSeed = (j.seed + 7919L * k) % 1_000_000, comp = comp, chorus = prog0 + k, pre = prog0 + k) to
                    "${FORM_KO[f]} · ${INTRO_KO[intro]} · ${com.walkrawing.engine.Composer.COMP_KO[comp] ?: comp}"
            }
        }
    }

    private val cache = HashMap<String, Period.Record?>()

    // 기록 폴더를 zip으로 묶지 않고 바로 읽는다(2026-11-26: 1시간 기록 9개를 묶고 통째로 읽다가 메모리가 모자랐음).
    // 분석 결과(Record)는 작아서 기억해 두고, 원본 센서 값은 기록 하나를 다 읽으면 버린다.
    private fun toRecord(ctx: Context, s: SessionInfo): Period.Record? = cache.getOrPut(s.name) {
        recordOf(s.dir, s.name, s.name.removePrefix("walk_").let {
            runCatching { LocalDateTime.parse(it, DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")) }.getOrNull()
        }).also { System.gc() }
    }

    /** 앱에 든 예시 기록(Examples). 파일 이름의 날짜·시각(…2026-11-17_01-11-30)을 시작 시각 대신 쓸 수 있다 */
    private fun exampleRecord(ctx: Context, name: String): Period.Record? = cache.getOrPut(Examples.key(name)) {
        val m = Regex("""(\d{4}-\d{2}-\d{2})_(\d{2})-(\d{2})-(\d{2})""").find(name)
        recordOf(Examples.file(ctx, name), Examples.key(name), m?.let { "${it.groupValues[1]} ${it.groupValues[2]}:${it.groupValues[3]}:${it.groupValues[4]}" })
    }

    private fun recordOf(zip: File, source: String, fallbackStart: String?): Period.Record? =
        Period.recordOf(Analysis.analyze(zip), source, fallbackStart)

    /** 끝난 기록을 모두 분석한다(오래 걸림: 백그라운드에서) */
    /** 마지막 records()에서 읽지 못한 기록과 이유(화면에 보여 준다) */
    var readErrors: List<String> = emptyList(); private set

    /**
     * 끝난 걸음 기록 이름들(가볍다: 폴더만 본다). 화면이 읽어 둔 목록과 이것이 다르면 새 기록이 생긴 것이라 다시 읽는다
     * (2026-11-25 사용자 지시: 걸은 뒤 앱을 껐다 켜야 목록에 떴음).
     */
    fun recordsKey(ctx: Context): String =
        runCatching { Sessions.all(ctx).filter { Sessions.finished(it) }.joinToString(",") { it.name } }.getOrDefault("")

    fun records(ctx: Context): List<Period.Record> {
        val errs = ArrayList<String>()
        fun <T> tryRead(name: String, f: () -> T?): T? = try { f() } catch (e: Throwable) { errs += "$name: ${e.message ?: e.javaClass.simpleName}"; null }
        val out = Sessions.all(ctx).filter { Sessions.finished(it) }.mapNotNull { s -> tryRead(s.name) { toRecord(ctx, s) } } +
            Examples.names(ctx).mapNotNull { n -> tryRead("예시 " + n.removeSuffix(".zip")) { exampleRecord(ctx, n) } }
        readErrors = errs
        return out.sortedBy { it.start }
    }

    /** 하루·주간·월간 카드: 기록이 있는 날/주/달 */
    class Card(val id: String, val title: String)
    fun cards(recs: List<Period.Record>): Map<String, List<Card>> {
        val (days, weeks, months) = Period.available(recs)
        return mapOf("day" to days.reversed().map { Card(it.toString(), "${it.monthValue}/${it.dayOfMonth}(${Period.WEEKDAYS[it.dayOfWeek.value - 1]})") },
            "week" to weeks.reversed().map { Card(it, it) }, "month" to months.reversed().map { Card(it, it) })
    }

    /** 앨범 제목(make가 붙이는 것과 같다): "11/26 하루", "주간 2026-W48", "월간 2026-11" */
    fun albumTitle(scope: String, target: String): String = when (scope) {
        "week" -> "주간 $target"; "month" -> "월간 $target"
        else -> runCatching { LocalDate.parse(target).let { "${it.monthValue}/${it.dayOfMonth} 하루" } }.getOrDefault(target)
    }

    /** make의 결과: 앨범 id, 새로 만든 곡 수, 이미 있어서 건너뛴 곡 수 */
    class Made(val id: String, val made: Int, val kept: Int)

    /**
     * 앨범 하나 만들기. onProgress(끝낸 곡, 만들 곡).
     * base(덮어쓰기, 2026-11-26 사용자 지시): 그 앨범에 이미 있는 곡은 만들지 않고 건너뛰고, 아직 없는 곡(새 기록)만 만들어 그 앨범에 더한다.
     */
    fun make(ctx: Context, recs: List<Period.Record>, scope: String, target: String, base: Album? = null, onProgress: (Int, Int) -> Unit): Made {
        val (kind, unit, title) = when (scope) {
            "week" -> Triple("week", Period.weekUnit(target, recs), "주간 $target")
            "month" -> Triple("month", Period.monthUnit(target, recs), "월간 $target")
            else -> { val d = LocalDate.parse(target); Triple("day", Period.dayUnit(d, recs.filter { it.date == target }), "${d.monthValue}/${d.dayOfMonth} 하루") }
        }
        require(unit.walked) { "이 기간에는 걸은 기록이 없습니다." }
        val id = base?.id ?: ("phone_" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")))
        val dir = Offline.dir(ctx, id).apply { mkdirs() }
        // 만들 때마다 다르게(2026-11-24 사용자 지시): 새 무작위 값(salt)을 섞어 장르 순서와 곡마다의 시드를 정한다.
        // 곡 시드가 시작 진행·멜로디 모티프·조·진행 고르기를 정하므로, 곡끼리도 만들 때마다도 달라진다. salt는 album.json에 남긴다.
        val salt = base?.raw?.optLong("seed_salt")?.takeIf { base.raw.has("seed_salt") } ?: java.security.SecureRandom().nextLong()
        val rng = Random(salt xor Period.unitSeed(unit))
        // 곡 목록(작업, 곡 제목). 장르는 곡마다 랜덤(pop 1곡, 이웃 곡끼리 컨셉이 안 겹치게)
        val plan: List<Pair<Period.Job, String>> = if (kind == "day") {
            // 파이썬 make_album.plan과 같다: 그날 전체 한 곡(150초) + 기록이 여럿이면 기록마다 한 곡(120초)
            val d = LocalDate.parse(target)
            val mine = recs.filter { it.date == target }.sortedBy { it.start }
            val seed = Period.unitSeed(unit)
            val first = ArrayList<Pair<Period.Job, String>>()
            first += Period.Job(1, "01_하루_${target}_pop", unit, seed, "pop", 150.0, "그날 전체") to "${d.monthValue}월 ${d.dayOfMonth}일 하루"
            if (mine.size > 1) mine.forEachIndexed { i, r ->
                val hm = r.start.substring(11, 16)
                first += Period.Job(i + 2, "%02d_%s_pop".format(i + 2, hm.replace(":", "")), Period.dayUnit(d, listOf(r)), seed, "pop", 120.0, "기록 하나") to "$hm 걸음"
            }
            val gs = randomGenres(first.size, rng)
            first.mapIndexed { i, (j, t) -> Period.Job(j.no, j.name.removeSuffix("_pop") + "_" + gs[i], j.unit, j.seed, gs[i], j.sec, j.what) to t }
        } else {
            val first = Period.planJobs(kind, unit, listOf("pop"))
            val gs = randomGenres(first.size, rng)
            first.mapIndexed { i, j ->
                val nj = Period.Job(j.no, j.name.removeSuffix("_pop") + "_" + gs[i], j.unit, j.seed, gs[i], j.sec, j.what)
                nj to nj.name.substringAfter('_').removeSuffix("_" + nj.genre)
            }
        }
        val seeded = plan.mapIndexed { i, (j, _) ->
            Period.Job(j.no, j.name, j.unit, songSeed(Period.unitSeed(unit), salt, i), j.genre, j.sec,
                j.what.replace("(주간 시드: 같은 조·모티프)", ""), j.form, j.intro, j.introSeed)
        }
        val (jobs, popNotes) = varyPop(seeded, rng).let { v -> v.map { it.first } to v.map { it.second } }
        // 덮어쓰기: 예전 앨범에서 다 만든 곡(파일이 있는 것)을 제목으로 찾아 그대로 쓴다
        val oldTracks = HashMap<String, JSONObject>()
        base?.raw?.optJSONArray("tracks")?.let { a -> for (k in 0 until a.length()) a.optJSONObject(k)?.let { t ->
            if (t.optString("status") == "done" && File(dir, t.optString("file")).isFile) oldTracks.putIfAbsent(t.optString("title"), t) } }
        val slotsOut = arrayOfNulls<JSONObject>(plan.size)
        plan.forEachIndexed { i, (_, trackTitle) -> oldTracks[trackTitle]?.let { slotsOut[i] = JSONObject(it.toString()).put("order", i + 1) } }
        val todo = plan.indices.filter { slotsOut[it] == null }
        val tracks = JSONArray()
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
            .put("phone", true).put("title", title).put("scope", scope).put("genre", "random").put("seed_salt", salt)
            .put("demo", false).put("status", "partial").put("done", 0).put("total", jobs.size).put("cover", base?.cover ?: "")
            .put("created", base?.created?.takeIf { it.isNotBlank() } ?: LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))).put("tracks", tracks)
        fun save() {
            val arr = JSONArray(); slotsOut.forEach { if (it != null) arr.put(it) }
            album.put("tracks", arr).put("done", arr.length()).put("status", if (arr.length() == plan.size) "done" else "partial")
            val tmp = File(dir, "album.json.tmp")
            tmp.writeText(album.toString())
            if (!tmp.renameTo(File(dir, "album.json"))) { File(dir, "album.json").writeText(album.toString()); tmp.delete() }
        }
        if (todo.isEmpty()) { save(); return Made(id, 0, plan.size) }

        // 한 곡씩: 곡 하나를 끝까지 만들어 MP3로 저장하고 앨범(보관함)에 넣은 뒤, 그 곡에 쓴 메모리를 비우고 다음 곡으로
        // (2026-11-26 사용자 지시: 한 번에 다 하지 말고 한 곡 만들어 보관함에 넣고 또 만들기 → 램 아끼기).
        // 중간에 멈춰도(메모리 부족·앱 꺼짐) 이미 만든 곡은 보관함에 남는다(상태 partial).
        todo.forEachIndexed { k, i ->
            val trackTitle = plan[i].second
            val j = jobs[i]
            Step.songLabel = "$trackTitle · ${genreName(j.genre)}"
            Step.set("곡 ${k + 1}/${todo.size} 작곡 중(${j.genre})")
            val file = "${j.name}.mp3"
            val t = run {
                val c = Period.compose(j)
                val n = SongRenderer.renderMp3(ctx, j.genre, c.midi, c.ng, File(dir, file))
                JSONObject().put("order", i + 1).put("title", trackTitle).put("what", j.what)
                    .put("status", "done").put("file", file).put("genre", j.genre).put("form", popNotes[i] ?: c.form).put("key", c.key).put("bpm", c.bpm)
                    .put("bpm_peak", c.bpmPeak).put("seconds", n / 2 / 44100.0).put("progression", c.progression)
            }
            slotsOut[i] = t
            save()
            System.gc()                                             // 이 곡의 소리 버퍼를 다음 곡 전에 비운다
            onProgress(k + 1, todo.size)
        }
        return Made(id, todo.size, plan.size - todo.size)
    }
}
