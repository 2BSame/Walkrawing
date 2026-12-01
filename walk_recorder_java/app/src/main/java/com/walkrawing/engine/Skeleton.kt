package com.walkrawing.engine

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow

/** 마디 하나의 계획(structure.py plan_bars의 dict). 파이썬처럼 마디를 복사해 늘리므로 copy()가 있다. */
data class Bar(
    var k: Int, var b: Int, var nb: Int, var role: String,
    var section: String? = null, var secJ: Int? = null, var secN: Int? = null,
    var level: Int = 0, var bpm: Double = 0.0, var mod: Boolean = false, var pk: Int? = null,
    var opening: String? = null, var only: List<String>? = null, var sabi: Boolean = false,
    var ej: Int? = null, var en: Int? = null,
)

/** 곡 뼈대: 구성·시작 방식·템포·조·마디 계획·마디별 코드(compose_genre 앞부분) */
class Skeleton(
    val genre: String, val formKey: String?, val intro: String?, val introSeed: Long, val baseBpm: Double,
    val barsPerSeg: List<Int>, val roles: List<String>, val plan: List<Bar>, val tonic: Int, val mode: String,
    val scaleMode: String, val barChords: List<String>, val harmony: Harmony.Result?,
)

/**
 * 곡 구조: walkmusic/structure.py(pick_style · allocate_bars · plan_structure · choose_form · phrase_grid · plan_bars)와
 * composer.compose_genre의 앞부분(구성·시작 방식 고르기, 기본 템포, 조, 화성).
 */
object Structure {
    const val STYLE_HIGH = 0.55
    const val STYLE_LOW = 0.25

    fun pickStyle(variability: Double) = when {
        variability >= STYLE_HIGH -> "highlight"
        variability < STYLE_LOW -> "vamp"
        else -> "drone"
    }

    private fun pyRoundInt(x: Double): Int = Math.rint(x).toInt()

    /** 구간별 마디 수(가중치 비례, [bmin, bmax], 합 = 목표. 못 채우면 상한을 늘림) */
    fun allocateBars(weights: List<Int>, targetBars: Int, bmin: Int, bmax: Int): List<Int> {
        val n = weights.size
        val w = DoubleArray(n) { max(weights[it].toDouble(), 0.0) + 1e-6 }
        val target = max(targetBars, n * bmin)
        fun sumOf(sel: List<Int>, v: DoubleArray) = Signal.pairwiseSum(DoubleArray(sel.size) { v[sel[it]] }, 0, sel.size)
        fun fill(cap: Int): IntArray {
            val alloc = DoubleArray(n); val fixed = BooleanArray(n)
            repeat(n + 1) {
                val free = (0 until n).filter { !fixed[it] }
                if (free.isEmpty()) return@repeat
                val rem = target - sumOf((0 until n).filter { fixed[it] }, alloc)
                val ws = sumOf(free, w)
                for (i in free) alloc[i] = rem * w[i] / ws
                val lo = free.filter { alloc[it] < bmin }; val hi = free.filter { alloc[it] > cap }
                if (lo.isEmpty() && hi.isEmpty()) return@repeat
                for (i in lo) alloc[i] = bmin.toDouble()
                for (i in hi) alloc[i] = cap.toDouble()
                for (i in lo + hi) fixed[i] = true
            }
            val base = IntArray(n) { floor(alloc[it] + 1e-9).toInt().coerceIn(bmin, cap) }
            var short = target - base.sum()
            val order = (0 until n).sortedBy { -(alloc[it] - floor(alloc[it] + 1e-9)) }
            for (i in order) {
                if (short <= 0) break
                if (base[i] < cap) { base[i]++; short-- }
            }
            return base
        }
        var cap = bmax
        var base = fill(cap)
        while (base.sum() < target && cap < target) { cap++; base = fill(cap) }
        return base.toList()
    }

    /** 구간별 마디 수와 역할(intro/verse/chorus/prechorus/rest/outro) */
    fun planStructure(seg: List<SegRow>, style: String, bar: Double, targetSongSec: Double): Pair<List<Int>, List<String>> {
        val n = seg.size
        val targetBars = max(8, pyRoundInt(targetSongSec / bar) - 1)
        val bps = allocateBars(seg.map { it.steps }, targetBars, 2, 8)
        val roles = MutableList(n) { "verse" }
        if (n >= 1) roles[0] = "intro"
        if (n >= 2) roles[n - 1] = "outro"
        if (style == "highlight" && n >= 3) {
            val mid = (1 until n - 1).filter { seg[it].kind == "walk" }
            if (mid.isNotEmpty()) {
                val peak = mid.maxBy { seg[it].energy }
                roles[peak] = "chorus"
                if (peak - 1 >= 1 && seg[peak - 1].kind == "walk") roles[peak - 1] = "prechorus"
            }
        }
        for (i in 1 until n - 1) if (seg[i].kind == "stop") roles[i] = "rest"
        return bps to roles
    }

    fun chooseForm(day: Day, prog: Prog): String = when {
        day.meanCadence >= 150 || day.energy >= 0.8 -> "rock"
        prog.name in Harmony.JAZZY_PROGS -> "jpop"
        day.variability >= 0.6 -> "sabi"
        else -> "basic"
    }

    /** numpy linspace(0, hi, num).round() → 정수(동점은 짝수) */
    private fun linspaceRound(hi: Int, num: Int): List<Int> {
        if (num == 1) return listOf(0)
        val step = hi.toDouble() / (num - 1)
        return List(num) { if (it == num - 1) hi else Math.rint(it * step + 0.0).toInt() }
    }

    /** pop·격자 장르용 4마디 격자: 인트로 headN·아웃트로 tailN, 가운데는 4의 배수 마디 */
    fun phraseGrid(plan: List<Bar>, headN: Int = 4, tailN: Int = 4): MutableList<Bar> {
        val head0 = plan.filter { it.role == "intro" }
        val tail0 = plan.filter { it.role == "outro" }
        var mid = plan.filter { it.role != "intro" && it.role != "outro" }
        fun fit(group: List<Bar>, n: Int, atEnd: Boolean): List<Bar> {
            if (group.isEmpty()) return emptyList()
            if (group.size >= n) return if (atEnd) group.takeLast(n) else group.take(n)
            val extra = List(n - group.size) { (if (atEnd) group.last() else group.first()).copy() }
            return if (atEnd) group + extra else extra + group
        }
        val head = fit(head0, headN, false); val tail = fit(tail0, tailN, true)
        for (grp in listOf(head, tail)) grp.forEachIndexed { j, pl -> pl.ej = j; pl.en = grp.size }
        if (mid.isNotEmpty()) {
            val m4 = max(4, pyRoundInt(mid.size / 4.0) * 4)
            if (m4 != mid.size) { val idx = linspaceRound(mid.size - 1, m4); mid = idx.map { mid[it].copy() } }
        }
        return (head + mid + tail).toMutableList()
    }

    private val LIMITS = mapOf("V" to (1 to 3), "C" to (3 to 4), "B" to (1 to 2), "A0" to (1 to 2), "P" to (2 to 3), "K" to (3 to 3),
        "D" to (2 to 3), "C+" to (3 to 4))

    /** 마디마다 편곡 단계(0~4)와 템포 */
    fun planBars(seg: List<SegRow>, roles: List<String>, bps: List<Int>, day: Day, baseBpm: Double, G: GenreSpec, F: FormSpec?): List<Bar> {
        var plan = ArrayList<Bar>()
        bps.forEachIndexed { k, nb -> for (b in 0 until nb) plan += Bar(k, b, nb, roles[k]) }
        val edge = 4
        for (pl in plan) {
            if (pl.role == "intro" && pl.b >= edge) pl.role = "verse"
            else if (pl.role == "outro" && pl.b < pl.nb - edge) pl.role = "verse"
        }
        val grid = F != null || G.grid
        val introKind = F?.intro ?: "normal"
        if (grid) {
            val headN = Forms.INTRO_STAGES[introKind]?.let { 4 * (it.size + 1) } ?: (mapOf("normal" to 8, "sabi" to 4)[introKind] ?: 8)
            plan = ArrayList(phraseGrid(plan, headN = headN))
        }
        val total = plan.size
        val meanE = day.energy
        val meanCad = day.meanCadence
        if (F != null && F.intro == "sabi") for (pl in plan.take(edge)) { pl.role = "chorus"; pl.sabi = true }

        val mid = plan.indices.filter { plan[it].role != "intro" && plan[it].role != "outro" && !plan[it].sabi }
        var form = listOf("V" to 1.2, "C" to 1.0, "V" to 1.0, "C" to 1.0, "B" to 0.8, "C" to 1.2)
        if (mid.size < 24) form = listOf("V" to 1.0, "C" to 1.0, "B" to 0.6, "C" to 1.0)
        if (F != null) form = F.sections
        else if (!G.breakdown) form = if (mid.size >= 24) listOf("V" to 1.2, "C" to 1.0, "V" to 1.0, "C" to 1.4) else listOf("V" to 1.0, "C" to 1.0, "V" to 0.6, "C" to 1.0)
        val wsum = form.sumOf { it.second }
        var edges: List<Int>
        run {
            var acc = 0.0
            val cs = ArrayList<Double>(); cs += 0.0
            for ((_, w) in form) { acc += w / wsum * mid.size; cs += acc }
            edges = cs.map { Math.rint(it).toInt() }
        }
        if (grid) {
            val units = mid.size / 4
            val ideal = form.map { it.second / wsum * units }
            val cnt = ideal.map { floor(it).toInt() }.toIntArray()
            if (units >= form.size) for (i in cnt.indices) cnt[i] = max(cnt[i], 1)
            while (cnt.sum() > units) {
                val j = cnt.indices.filter { cnt[it] > 1 }.maxBy { cnt[it] - ideal[it] }
                cnt[j]--
            }
            while (cnt.sum() < units) {
                var j = 0
                for (i in cnt.indices) if (ideal[i] - cnt[i] > ideal[j] - cnt[j]) j = i
                cnt[j]++
            }
            val e = ArrayList<Int>(); e += 0; var a = 0
            for (c in cnt) { a += 4 * c; e += a }
            edges = e
        }
        val origRole = plan.map { it.role }
        val section = HashMap<Int, Triple<String, Int, Int>>()
        form.forEachIndexed { fi, (name, _) ->
            val a = edges[fi]; val c = edges[fi + 1]
            mid.subList(a.coerceAtMost(mid.size), c.coerceAtMost(mid.size)).forEachIndexed { j, i -> section[i] = Triple(name, j, c - a) }
        }

        var ema: Double? = null
        for ((i, pl) in plan.withIndex()) {
            val p = i / max(total - 1, 1).toDouble()
            var e = seg[pl.k].energy
            val role = pl.role; val b = pl.b; val nb = pl.nb
            var level: Int
            val stages = Forms.INTRO_STAGES[introKind]
            if (pl.sabi) {
                level = 4; pl.section = "C"; pl.secJ = i; pl.secN = edge
            } else if (role == "intro" && stages != null && pl.ej != null) {
                val ej = pl.ej!!
                pl.opening = introKind
                val nSt = 4 * stages.size
                if (ej < nSt) {
                    val st = stages[ej / 4]
                    level = st.first; pl.only = st.second; pl.section = "intro"
                } else {
                    level = 4; pl.role = "verse"; pl.section = "I"; pl.secJ = ej - nSt; pl.secN = pl.en!! - nSt
                }
            } else if (role == "intro") {
                level = if (grid) (if (pl.ej!! < max(1, pl.en!! / 2)) 0 else 1) else {
                    val ni = minOf(nb, edge); if (b < max(1, ni / 2)) 0 else 1
                }
                pl.section = "intro"
            } else if (role == "outro") {
                val no = minOf(nb, edge)
                level = if (grid) 2 else pyRoundInt(3 * (1 - (b - (nb - no)).toDouble() / max(no, 1)))
                pl.section = "outro"
            } else {
                var (name, j, n) = section.getValue(i)
                val base: Int
                val grp = (i - j % 4) until (i - j % 4 + 4)
                if (grid) {
                    val split = if (n >= 8) 4 * max(1, pyRoundInt(n / 8.0)) else n
                    base = when (name) {
                        "V" -> if (j < split) 2 else 3; "C" -> 4; "A0" -> if (j < split) 1 else 2; "B" -> if (j < split) 1 else 2
                        "P" -> if (n >= 8 && j < 4) 2 else 3; "K" -> 3; "D" -> if (j < split) 2 else 3; else -> 4
                    }
                    e = Signal.mean(DoubleArray(4) { seg[plan[grp.first + it].k].energy })
                } else {
                    base = when (name) {
                        "V" -> if (j < n / 2.0) 2 else 3; "C" -> 4; "B" -> if (j < n / 2.0) 1 else 2; "A0" -> if (j < n / 2.0) 1 else 2
                        "P" -> if (j < n / 3.0) 2 else 3; "K" -> 3; "D" -> if (j < n / 2.0) 2 else 3; else -> 4
                    }
                }
                val off = if (e > meanE + 0.12) 1 else if (e < meanE - 0.12) -1 else 0
                val (lo, hi) = LIMITS.getValue(name)
                level = (base + off).coerceIn(lo, hi)
                if (F != null) {
                    val gRoles = grp.map { origRole[it] }
                    if (gRoles.count { it == "chorus" } * 2 > gRoles.size) level = (level + 1).coerceIn(lo, hi)
                    if (gRoles.count { it == "rest" } * 2 > gRoles.size && name in listOf("V", "A0")) { level = 1; pl.role = "rest" }
                    else if (role == "chorus" || role == "rest") pl.role = "verse"
                } else if (grid) {
                    val gRoles = grp.map { origRole[it] }
                    if (gRoles.count { it == "chorus" } * 2 > gRoles.size) { level = 4; pl.role = "chorus" }
                    else if (gRoles.count { it == "rest" } * 2 > gRoles.size) { level = 1; pl.role = "rest" }
                    else if (role == "chorus" || role == "rest") pl.role = "verse"
                } else if (role == "chorus") level = 4
                else if (role == "rest") level = 1
                if (name == "C+") { name = "C"; pl.mod = true }
                pl.section = name; pl.secJ = j; pl.secN = n
            }
            pl.level = level

            val hold = G.tempoHold
            var target = baseBpm * (1 + G.tempoPush * Theory.smoothstep(0.05, 0.75, p))
            val cad = seg[pl.k].cadence
            if (G.tempoPush > 0 && cad != null && !cad.isNaN()) {
                val f = (cad / meanCad).pow(G.cadenceFollow)
                target *= if (hold) max(f, 1.0) else f
            }
            if (role == "outro" && b >= nb - 2 && G.tempoPush > 0 && !hold) target *= 0.94
            ema = if (ema == null) target else ema + 0.35 * (target - ema)
            var bpm = Math.rint(ema).coerceIn(G.bpmLo.toDouble(), G.bpmMax.toDouble())
            if (hold && i > 0) bpm = max(bpm, plan[i - 1].bpm)
            pl.bpm = bpm
        }
        if (grid) {
            val bpms = plan.map { it.bpm }
            for ((i, pl) in plan.withIndex()) {
                val g = (i - i % 4) until minOf(i - i % 4 + 4, total)
                pl.bpm = Math.rint(Signal.mean(DoubleArray(g.count()) { bpms[g.first + it] }))
                pl.pk = pyMaxCount(g.map { plan[it].k })
            }
        }
        val firstMod = plan.indexOfFirst { it.mod }
        if (firstMod >= 0) for (pl in plan.subList(max(firstMod - 1, 0), plan.size)) pl.mod = true
        return plan
    }

    /**
     * 파이썬 max(set(ks), key=ks.count): 같은 횟수면 집합을 도는 순서에서 먼저 나온 값.
     * 작은 정수 집합(크기 8 표)에 넣는 순서를 CPython과 같게 흉내 낸다.
     */
    fun pyMaxCount(ks: List<Int>): Int {
        val table = arrayOfNulls<Int>(8)
        for (key in ks) {
            if (table.contains(key)) continue
            var i = key and 7; var perturb = key.toLong()
            while (table[i] != null) { perturb = perturb ushr 5; i = ((i * 5 + 1 + perturb) and 7L).toInt() }
            table[i] = key
        }
        var best: Int? = null; var bestN = -1
        for (v in table) if (v != null) { val c = ks.count { it == v }; if (c > bestN) { bestN = c; best = v } }
        return best!!
    }

    /**
     * compose_genre의 앞부분: 구성(pop)·시작 방식 → 기본 템포 → 구조 → 마디 계획 → 조 → 마디별 코드.
     * introSeed: pop 시작 방식·시작 진행 시드(파이썬 cfg['intro_seed']). introMode: null이면 데이터로(auto).
     */
    fun build(seg: List<SegRow>, day: Day, prog: Prog, style: String, seed: Long, genre: String, form: String = "auto",
              introSeed: Long, introMode: String? = null, targetSongSec: Double = 120.0,
              chorus: Any? = null, pre: Any? = null, popIntro: String? = null): Skeleton {
        val G = Genres.ALL.getValue(genre)
        var formKey: String? = null
        var F: FormSpec? = null
        var target = targetSongSec
        if (G.forms) {
            formKey = if (form in Forms.ALL) form else chooseForm(day, prog)
            target = Forms.ALL.getValue(formKey).sec
            var intro = Forms.ALL.getValue(formKey).intro
            if (introMode != null && introMode in Forms.INTRO_KINDS) intro = introMode
            else {
                val c0 = seg[0]
                val cad0 = c0.cadence ?: 0.0
                intro = if (c0.kind == "walk" && cad0 >= Forms.RUN_START_CADENCE) "sabi"
                else Forms.SOLO_STARTS[NpRandom(introSeed + 1).integers(Forms.SOLO_STARTS.size)]
                    .let { if (popIntro != null && popIntro in Forms.SOLO_STARTS) popIntro else it }   // 앨범: 곡끼리 시작 악기를 나눠 줌
            }
            F = Forms.ALL.getValue(formKey).copy(intro = intro)
        }
        val baseBpm = Math.rint(day.meanCadence * G.tempoRatio).coerceIn(G.bpmLo.toDouble(), G.bpmHi.toDouble())
        val estBpm = baseBpm * (1 + 0.6 * G.tempoPush)
        val (bps, roles) = planStructure(seg, style, 240.0 / estBpm, target)
        val plan = planBars(seg, roles, bps, day, baseBpm, G, F)
        val tonic = NpRandom(seed + 7).integers(12)
        val scaleMode = prog.scale ?: prog.mode
        var barChords = List(plan.size) { if (style == "vamp") prog.chords[0] else prog.chords[it % prog.chords.size] }
        var harmony: Harmony.Result? = null
        if (G.functionalHarmony) {
            harmony = Harmony.planPopHarmony(plan, prog, style, scaleMode, seg, day, formKey, introSeed, chorus, pre)
            barChords = harmony.chords
        }
        return Skeleton(genre, formKey, F?.intro, introSeed, baseBpm, bps, roles, plan, tonic, prog.mode, scaleMode, barChords, harmony)
    }
}
