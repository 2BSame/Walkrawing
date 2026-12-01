package com.walkrawing.engine

import com.walkrawing.engine.Theory.parseRoman

/**
 * pop 화성(harmony.py plan_pop_harmony): 섹션별 코드 → 시작 섹션 랜덤 진행 → 마루사 → 이음새 → 정격 종지 → 단조 7th.
 * 4536251(ROYAL_ROAD), 마루사, 록 진행, B메로·C메로, 진행 변형 규칙은 파이썬과 같다.
 * (화면·로그용 설명 줄(harmony_lines)은 옮기지 않았다.)
 */
object Harmony {
    val ROYAL_ROAD = mapOf(
        "A" to listOf("IV", "V", "iii", "vi", "ii", "V", "I", "I"),
        "B" to listOf("IV", "V", "III7", "vi", "ii", "V", "iii", "vi"),
        "C" to listOf("IV", "V", "III7", "vi", "iv", "V", "I", "I"),
    )
    private val ROYAL_SHORT = mapOf(
        "A" to mapOf(1 to listOf(6), 2 to listOf(5, 6), 3 to listOf(0, 5, 6), 4 to listOf(0, 1, 2, 3), 5 to listOf(0, 1, 3, 5, 6),
            6 to listOf(0, 1, 3, 4, 5, 6), 7 to listOf(0, 1, 2, 3, 4, 5, 6)),
        "B" to mapOf(1 to listOf(7), 2 to listOf(5, 7), 3 to listOf(0, 5, 7), 4 to listOf(0, 1, 2, 3), 5 to listOf(0, 2, 3, 5, 7),
            6 to listOf(0, 2, 3, 4, 5, 7), 7 to listOf(0, 1, 2, 3, 4, 5, 7)),
        "C" to mapOf(1 to listOf(6), 2 to listOf(5, 6), 3 to listOf(4, 5, 6), 4 to listOf(0, 4, 5, 6), 5 to listOf(0, 2, 3, 4, 6),
            6 to listOf(0, 2, 3, 4, 5, 6), 7 to listOf(0, 1, 2, 3, 4, 5, 6)),
    )
    private val MARUSA = mapOf(
        8 to listOf("IVmaj7", "IVmaj7/1", "III7", "III7/1", "vi7", "vi7/3", "v7", "I7/1"),
        4 to listOf("IVmaj7", "III7/1", "vi7", "I7/1"),
    )
    val JAZZY_PROGS = setOf("재즈 종지", "몽환 maj7")
    private val ROCK = mapOf(
        "V" to listOf(listOf("vi", "IV", "V", "I"), listOf("vi", "IV", "ii", "V")),
        "P" to listOf(listOf("ii7", "V", "I", "vi"), listOf("ii7", "V", "I", "I")),
        "C" to listOf(listOf("IV", "V", "iii", "vi"), listOf("IV", "V", "I", "vi"), listOf("IV", "V", "III7", "vi")),
        "K" to listOf(listOf("vi", "IV", "V", "I"), listOf("IV", "V", "I", "vi")),
        "outro" to listOf(listOf("I", "vi", "IV", "V")),
    )
    private val ROCK_C_END = listOf("ii", "V", "I", "I")
    private val ROCK_NAMES = mapOf(
        listOf("vi", "IV", "V", "I") to "6451", listOf("vi", "IV", "ii", "V") to "6425", listOf("ii7", "V", "I", "vi") to "2516",
        listOf("ii7", "V", "I", "I") to "251", listOf("IV", "V", "iii", "vi") to "4536", listOf("IV", "V", "I", "vi") to "4516",
        listOf("ii", "V", "I", "I") to "251", listOf("I", "vi", "IV", "V") to "1645", listOf("IV", "V", "III7", "vi") to "4536(III7)",
    )
    /** 시작 섹션 랜덤 진행 후보(파이썬 dict 순서 그대로) */
    val INTRO_POOL = linkedMapOf(
        "1564" to listOf("I", "V", "vi", "IV"), "1645" to listOf("I", "vi", "IV", "V"), "6415" to listOf("vi", "IV", "I", "V"),
        "6451" to listOf("vi", "IV", "V", "I"), "4536" to listOf("IV", "V", "iii", "vi"), "4516" to listOf("IV", "V", "I", "vi"),
        "2516" to listOf("ii7", "V", "I", "vi"), "1345" to listOf("I", "iii", "IV", "V"), "4321" to listOf("IV", "iii", "ii7", "I"),
        "1451" to listOf("I", "IV", "V", "I"), "캐논" to listOf("I", "V", "vi", "iii", "IV", "I", "IV", "V"),
    )
    private val VARY_MAJOR = mapOf("I" to "vi7", "Imaj7" to "vi7", "vi" to "iii7", "vi7" to "iii7", "iii" to "Imaj7", "iii7" to "Imaj7",
        "IV" to "ii7", "IVmaj7" to "ii7", "ii" to "IVmaj7", "ii7" to "IVmaj7", "V" to "bVII", "V7" to "bVII")
    private val VARY_MINOR = mapOf("i" to "bIIImaj7", "i7" to "bIIImaj7", "bIII" to "i7", "bIIImaj7" to "i7", "iv" to "iiø7", "iv7" to "iiø7",
        "bVI" to "iv7", "bVImaj7" to "iv7", "bVII" to "V7", "bVII7" to "V7", "v" to "V7", "v7" to "V7", "V" to "bVII7", "V7" to "bVII7")
    private val PRECHORUS = listOf("vi7", "V", "IVmaj7", "iii7", "ii7", "iii7", "IVmaj7", "V")
    private val PRECHORUS_MINOR = listOf("iv7", "v7", "bVImaj7", "bVII7", "bVImaj7", "bVII7", "V7", "V7")
    private val CMELO = listOf("bVImaj7", "bVII7", "Imaj7", "Imaj7", "bVImaj7", "bVII7", "IVmaj7", "V")

    // 후렴·B메로 진행 후보(파이썬 harmony.CHORUS_POOL·PRE_POOL과 같은 순서). 곡마다 intro_seed로 하나씩 고른다(2026-11-24).
    // 후렴 null = 4536251(royalBlock). A = 첫 후렴, B = 중간 후렴, C = 마지막 후렴.
    val CHORUS_POOL: LinkedHashMap<String, Map<String, List<String>>?> = linkedMapOf(
        "4536251" to null,
        "1564" to mapOf("A" to listOf("I", "V", "vi", "IV", "I", "V", "IV", "I"),
            "B" to listOf("I", "V", "vi", "IV", "ii", "V", "vi", "IV"), "C" to listOf("I", "V", "vi", "IV", "ii", "V", "I", "I")),
        "6451" to mapOf("A" to listOf("vi", "IV", "V", "I", "vi", "IV", "V", "I"),
            "B" to listOf("vi", "IV", "V", "I", "vi", "IV", "ii", "V"), "C" to listOf("vi", "IV", "V", "I", "IV", "V", "I", "I")),
        "4563" to mapOf("A" to listOf("IV", "V", "vi", "iii", "IV", "V", "I", "I"),
            "B" to listOf("IV", "V", "vi", "iii", "IV", "V", "iii", "vi"), "C" to listOf("IV", "V", "vi", "iii", "ii", "V", "I", "I")),
        "4361(Just the Two of Us)" to mapOf("A" to listOf("IVmaj7", "III7", "vi7", "v7", "IVmaj7", "III7", "vi7", "vi7"),
            "B" to listOf("IVmaj7", "III7", "vi7", "v7", "IVmaj7", "III7", "vi7", "I7"),
            "C" to listOf("IVmaj7", "III7", "vi7", "v7", "ii7", "V", "I", "I")))
    private val PRE_POOL: LinkedHashMap<String, List<String>?> = linkedMapOf(
        "6543-2345" to null, "2345" to listOf("ii7", "iii7", "IVmaj7", "V", "ii7", "iii7", "IVmaj7", "V"),
        "4536-25" to listOf("IVmaj7", "V", "iii7", "vi7", "ii7", "V", "IVmaj7", "V"),
        "6415" to listOf("vi7", "IVmaj7", "I", "V", "vi7", "IVmaj7", "ii7", "V"))
    private val PRE_POOL_MINOR: LinkedHashMap<String, List<String>?> = linkedMapOf(
        "4-5-b6-b7" to null, "b6-b7-1" to listOf("bVImaj7", "bVII7", "i7", "i7", "iv7", "v7", "bVImaj7", "V7"),
        "4-b6-b7-b3" to listOf("iv7", "bVImaj7", "bVII7", "bIIImaj7", "iv7", "v7", "bVImaj7", "V7"))

    /** 곡마다 후렴·B메로 진행 이름(파이썬 pick_pop_harmony). chorus·pre = 이름(String) 또는 번호(Int), null이면 시드로. */
    fun pickPopHarmony(seed: Long, scaleMode: String, chorus: Any? = null, pre: Any? = null): Pair<String, String> {
        val rr = NpRandom(seed + 104729)
        val names = CHORUS_POOL.keys.toList()
        val pool = (if (scaleMode == "minor") PRE_POOL_MINOR else PRE_POOL).keys.toList()
        val r1 = rr.integers(names.size); val r2 = rr.integers(pool.size)
        val ch = when (chorus) { is String -> if (chorus in names) chorus else names[r1]; is Int -> names[Math.floorMod(chorus, names.size)]; else -> names[r1] }
        val pr = when (pre) { is String -> if (pre in pool) pre else pool[r2]; is Int -> pool[Math.floorMod(pre, pool.size)]; else -> pool[r2] }
        return ch to pr
    }
    private val CMELO_MINOR = listOf("bVImaj7", "bVII7", "i7", "i7", "bVImaj7", "bVII7", "iv7", "V7")
    private val REL_IN_MINOR = mapOf("I" to "bIII", "ii" to "iv", "iii" to "v", "III7" to "V7", "IV" to "bVI", "iv" to "bvi",
        "V" to "bVII", "vi" to "i", "IVmaj7" to "bVImaj7", "vi7" to "i7", "v7" to "bvii7", "I7" to "bIII7", "iii7" to "v7", "ii7" to "iv7")
    private val MINOR_DIATONIC_7 = mapOf("i" to "i7", "ii" to "iiø7", "ii°" to "iiø7", "bIII" to "bIIImaj7", "iv" to "iv7", "v" to "v7",
        "bVI" to "bVImaj7", "bVII" to "bVII7", "V" to "V7")
    private val NUM = mapOf(0 to "I", 1 to "bII", 2 to "II", 3 to "bIII", 4 to "III", 5 to "IV", 6 to "#IV", 7 to "V", 8 to "bVI",
        9 to "VI", 10 to "bVII", 11 to "VII")

    fun splitInv(rn: String): Pair<String, Int> = if ('/' in rn) rn.substringBefore('/') to rn.substringAfter('/').toInt() else rn to 0
    private fun base(rn: String) = splitInv(rn).first

    fun romanOf(off: Int, minor: Boolean = false, ext: String = ""): String {
        var tok = NUM.getValue(Math.floorMod(off, 12))
        if (minor) { val acc = tok.trimEnd('I', 'V'); tok = acc + tok.substring(acc.length).lowercase() }
        return tok + ext
    }
    fun chordRoot(rn: String) = parseRoman(base(rn)).first
    fun isDom7(rn: String): Boolean { val iv = parseRoman(base(rn)).second; return iv.size >= 4 && iv[1] == 4 && iv[3] == 10 }
    fun dominantOf(rn: String, inv: Int = 0) = romanOf(chordRoot(rn) + 7, ext = "7") + (if (inv != 0) "/$inv" else "")
    fun harmFunc(rn: String, scaleMode: String): String {
        val off = chordRoot(rn)
        if (off == 7 || off == 11) return "D"
        return if (off in (if (scaleMode == "minor") listOf(2, 5, 8) else listOf(2, 5))) "S" else "T"
    }

    fun isChorusBar(pl: Bar) = (pl.section == "C" || pl.role == "chorus") && pl.role !in listOf("intro", "outro", "rest")

    /** 연속한 같은 종류 마디 묶음 (종류, 시작, 길이) */
    fun sectionBlocks(plan: List<Bar>): List<Triple<String, Int, Int>> {
        fun kind(pl: Bar) = when {
            isChorusBar(pl) -> "chorus"
            pl.role in listOf("intro", "outro", "rest") -> pl.role
            else -> pl.section ?: "V"
        }
        val out = ArrayList<IntArray>(); val kinds = ArrayList<String>()
        plan.forEachIndexed { i, pl ->
            val k = kind(pl)
            if (kinds.isNotEmpty() && kinds.last() == k) out.last()[1]++ else { kinds += k; out += intArrayOf(i, 1) }
        }
        return kinds.indices.map { Triple(kinds[it], out[it][0], out[it][1]) }
    }

    /** 간주 마디: 후렴이 끝난 직후 n마디 */
    fun interludeBars(plan: List<Bar>, n: Int = 4): Set<Int> {
        val out = HashSet<Int>()
        for (c in 0 until plan.size - 1) {
            if (isChorusBar(plan[c]) && !isChorusBar(plan[c + 1])) {
                val sec = plan[c + 1].section
                var run = 0
                for (q in c + 1 until plan.size) {
                    if (plan[q].section != sec || plan[q].role in listOf("outro", "rest", "intro")) break
                    run++
                }
                if (run < n + 4) continue
                for (q in c + 1 until c + 1 + n) {
                    if (plan[q].role in listOf("outro", "rest", "intro") || isChorusBar(plan[q]) || plan[q].section in listOf("K", "A0")) break
                    out += q
                }
            }
        }
        return out
    }

    private fun varyCycle(cyc: List<String>, nextFirst: String?, scaleMode: String): List<String> {
        val v = cyc.toMutableList()
        val sub = (if (scaleMode == "minor") VARY_MINOR else VARY_MAJOR)[base(v[1])]
        if (sub != null && sub != base(v[0]) && sub != base(v[2])) v[1] = sub
        if (nextFirst != null) {
            val dom = dominantOf(nextFirst)
            if (dom != base(v[2]) && chordRoot(nextFirst) != chordRoot(v[2])) v[3] = dom
        }
        return v
    }

    fun cycleWithVariants(base0: List<String>, n: Int, scaleMode: String, stretch: Boolean = false): MutableList<String> {
        val b = if (base0.size >= 4) base0.take(4) else (base0 + base0 + base0 + base0).take(4)
        val out = if (stretch && n >= 12) b.flatMap { listOf(it, it) }.toMutableList() else mutableListOf()
        var k = 0
        while (out.size < n) { out += if (k % 2 == 1) varyCycle(b, b[0], scaleMode) else b; k++ }
        val res = out.take(n).toMutableList()
        val subs = if (scaleMode == "minor") VARY_MINOR else VARY_MAJOR
        for (i in 2 until n) {
            if (res[i] == res[i - 1] && res[i - 1] == res[i - 2]) {
                val alt = subs[base(res[i])]
                if (alt != null && (i + 1 >= n || alt != res[i + 1])) res[i] = alt
            }
        }
        return res
    }

    private fun rockCycle(kind: String, n: Int, last: Boolean = false): Pair<MutableList<String>, List<String>> {
        val pats = ROCK.getValue(kind)
        val seq = MutableList(n) { j -> pats[(j / 4) % pats.size][j % 4] }
        if (kind == "C" && last && n >= 8) for (j in 0 until 4) seq[n - 4 + j] = ROCK_C_END[j]
        val names = (0 until n - n % 4 step 4).map { j -> seq.subList(j, j + 4).let { ROCK_NAMES[it.toList()] ?: it.joinToString("-") } }
        return seq to names
    }

    private fun royalBlock(n: Int, bi: Int, nblocks: Int): Pair<List<String>, List<String>> {
        val last = bi == nblocks - 1 && nblocks > 1
        val endV = if (last) "C" else if (bi == 0) "A" else "B"
        if (n < 8) {
            val pat = ROYAL_ROAD.getValue(endV)
            return ROYAL_SHORT.getValue(endV).getValue(n).map { pat[it] } to listOf("$endV(짧게)")
        }
        val cycles = n / 8; val r = n % 8
        val pre = mapOf("A" to "B", "B" to "A", "C" to "B").getValue(endV)
        val names = (0 until cycles).map { c -> if ((cycles - 1 - c) % 2 == 0) endV else pre }
        val seq = ArrayList<String>()
        names.forEachIndexed { c, v ->
            var pat = ROYAL_ROAD.getValue(v)
            if (c == 0 && r != 0) pat = pat.flatMapIndexed { k, x -> List(if (k < r) 2 else 1) { x } }
            seq += pat
        }
        return seq to names
    }

    private fun chorusBlock(name: String, n: Int, bi: Int, nblocks: Int): Pair<List<String>, List<String>> {
        val P = CHORUS_POOL[name] ?: return royalBlock(n, bi, nblocks)
        val last = bi == nblocks - 1 && nblocks > 1
        val endV = if (last) "C" else if (bi == 0) "A" else "B"
        if (n < 8) {
            val pat = P.getValue(endV)
            val seq = if (n <= 2) pat.subList(6, 8).takeLast(n) else pat.subList(0, n - 2) + pat.subList(6, 8)
            return seq to listOf("$endV(짧게)")
        }
        val cycles = n / 8; val r = n % 8
        val pre = mapOf("A" to "B", "B" to "A", "C" to "B").getValue(endV)
        val names = (0 until cycles).map { c -> if ((cycles - 1 - c) % 2 == 0) endV else pre }
        val seq = ArrayList<String>()
        names.forEachIndexed { c, v ->
            var pat = P.getValue(v)
            if (c == 0 && r != 0) pat = pat.flatMapIndexed { k, x -> List(if (k < r) 2 else 1) { x } }
            seq += pat
        }
        return seq to names
    }

    class IntroPick(val name: String, var chords: List<String>, val seed: Long, val bars: Int)

    /** 시작 섹션(n마디) 진행을 INTRO_POOL에서 시드로 고른다. 마지막 코드가 다음 섹션 첫 코드와 같으면 다른 것 */
    fun pickIntroProgression(n: Int, nextChord: String?, toKey: (String) -> String, seed: Long): IntroPick {
        val rr = NpRandom(seed)
        val names = INTRO_POOL.keys.toList()
        var first: Pair<String, List<String>>? = null
        for (o in rr.permutation(names.size)) {
            val pat = INTRO_POOL.getValue(names[o])
            val cand = List(n) { toKey(pat[it % pat.size]) }
            if (first == null) first = names[o] to cand
            if (nextChord == null || base(cand.last()) != base(nextChord)) return IntroPick(names[o], cand, seed, n)
        }
        return IntroPick(first!!.first, first.second, seed, n)
    }

    class ChorusInfo(val bar: Int, val bars: Int, var variants: List<String>)
    class Result(val chords: List<String>, val chorus: List<ChorusInfo>, val marusaUsed: Boolean, val marusaBar: Int?, val marusaBars: Int?,
                 val intro: IntroPick?, val chorusName: String = "4536251", val preName: String = "")

    fun planPopHarmony(plan: List<Bar>, prog: Prog, style: String, scaleMode: String, seg: List<SegRow>, day: Day,
                       formKey: String?, introSeed: Long, chorus: Any? = null, pre: Any? = null): Result {
        val rock = formKey == "rock"
        val (chorusName, preName) = pickPopHarmony(introSeed, scaleMode, chorus, pre)
        val chords = prog.chords
        val finalRn = prog.final ?: (if (prog.mode == "minor") "i" else "I")
        fun toKey(tok: String): String {
            if (scaleMode != "minor") return tok
            val (b, k) = splitInv(tok)
            return (REL_IN_MINOR[b] ?: b) + (if (k != 0) "/$k" else "")
        }
        val blocks = sectionBlocks(plan)
        val seq = MutableList<String?>(plan.size) { null }
        val chorusUsed = ArrayList<ChorusInfo>()
        fun put(s: Int, xs: List<String>) { for (j in xs.indices) seq[s + j] = xs[j] }

        // 1) 섹션별 기본 코드
        val nCh = blocks.count { it.first == "chorus" }
        var ci = 0
        var verseOcc = 0
        for ((kind, s, n) in blocks) {
            if (rock && kind in listOf("chorus", "V", "A0", "P", "K", "outro")) {
                val rk = mapOf("chorus" to "C", "A0" to "V")[kind] ?: kind
                var (pat, names) = rockCycle(rk, n, last = kind == "chorus" && ci == nCh - 1 && nCh > 1)
                if (rk == "V" && n >= 12) pat = (ROCK.getValue("V")[0].flatMap { listOf(it, it) } + rockCycle("V", n - 8).first).toMutableList()
                put(s, pat.map { toKey(it) })
                if (kind == "chorus") { chorusUsed += ChorusInfo(s, n, names); ci++ }
            } else if (kind == "chorus") {
                val (pat, names) = chorusBlock(chorusName, n, ci, nCh)
                put(s, pat.map { toKey(it) })
                chorusUsed += ChorusInfo(s, n, names); ci++
            } else if (kind == "P") {
                val p = if (scaleMode == "minor") PRE_POOL_MINOR[preName] ?: PRECHORUS_MINOR else PRE_POOL[preName] ?: PRECHORUS
                put(s, List(n) { p[it % p.size] })
            } else if (kind == "D") {
                val p = if (scaleMode == "minor") CMELO_MINOR else CMELO
                put(s, List(n) { p[it % p.size] })
            } else if (kind == "K") {
                put(s, List(n) { toKey(ROYAL_ROAD.getValue("A")[it % 4]) })
            } else if ((kind == "V" || kind == "A0") && style != "vamp" && chords.size >= 4) {
                val rot = verseOcc % 2 == 1
                val b = if (rot) chords.subList(2, 4) + chords.subList(0, 2) else chords.subList(0, 4)
                put(s, cycleWithVariants(b, n, scaleMode, stretch = true))
                verseOcc++
            } else {
                put(s, List(n) { if (style == "vamp") chords[0] else chords[it % chords.size] })
            }
        }

        // 1-1) 시작 섹션 랜덤 진행
        var introInfo: IntroPick? = null
        if (blocks.isNotEmpty()) {
            val (kind0, s0, n00) = blocks[0]
            val nOpen = plan.count { it.opening != null }
            val n0 = if (nOpen > 0) nOpen else n00
            val nxt0 = if (s0 + n0 < seq.size) seq[s0 + n0] else null
            val info = pickIntroProgression(n0, nxt0, ::toKey, introSeed)
            var pat0 = info.chords.toMutableList()
            if (n0 >= 8 && INTRO_POOL.getValue(info.name).size == 4) {
                pat0 = cycleWithVariants(pat0.take(4), n0, scaleMode)
                if ((n0 / 4) % 2 == 0 && nxt0 != null && chordRoot(nxt0) != chordRoot(pat0[pat0.size - 2])) pat0[pat0.size - 1] = dominantOf(nxt0)
                if (nxt0 != null && base(pat0.last()) == base(nxt0)) pat0[pat0.size - 1] = info.chords[n0 - 1]
                info.chords = pat0
            }
            put(s0, pat0)
            if (kind0 == "chorus" && chorusUsed.isNotEmpty() && chorusUsed[0].bar == s0) chorusUsed[0].variants = listOf("랜덤 ${info.name}")
            introInfo = info
        }

        // 2) 마루사
        var marusaUsed = false; var marusaBar: Int? = null; var marusaBars: Int? = null
        val dayE = day.energy
        val jazzy = prog.name in JAZZY_PROGS
        var seenChorus = false
        if (style != "vamp" && !rock) {
            for ((t, blk) in blocks.withIndex()) {
                val (kind, s, n) = blk
                if (kind == "chorus") { seenChorus = true; continue }
                if (kind !in listOf("V", "A0", "P") || t + 1 >= blocks.size || blocks[t + 1].first != "chorus") continue
                val e = Signal.mean(DoubleArray(n) { seg[plan[s + it].k].energy })
                if (seq[blocks[t + 1].second] != toKey("IV")) continue
                if (n < 4) continue
                if (!(seenChorus || jazzy)) continue
                if (e > dayE + 0.05) continue
                val m = if (n >= 8) 8 else 4
                put(s + n - m, MARUSA.getValue(m).map { toKey(it) })
                marusaUsed = true; marusaBar = s + n - m; marusaBars = m
                break
            }
        }

        // 3) 섹션 이음새
        for (t in 1 until blocks.size) {
            val (kind, s, _) = blocks[t]
            val a = seq[s - 1]!!; val b = seq[s]!!
            if (kind == "chorus") {
                val want = dominantOf(b, inv = 1)
                if (base(a) != base(want)) seq[s - 1] = want
            } else if (isDom7(a) && Math.floorMod(chordRoot(b) - chordRoot(a), 12) != 5) {
                seq[s - 1] = dominantOf(b)
            } else if (harmFunc(a, scaleMode) == "D" && harmFunc(b, scaleMode) == "S") {
                seq[s - 1] = dominantOf(b)
            }
        }

        // 4) 곡 끝 정격 종지
        val (fRoot, fIv) = parseRoman(finalRn)
        val fMinor = fIv[1] == 3
        val end = mutableListOf(dominantOf(finalRn))
        if (blocks.last().first == "outro" && blocks.last().third >= 3) {
            end.add(0, if (fMinor) romanOf(fRoot + 2, minor = true, ext = "ø7") else romanOf(fRoot + 5))
        }
        for (j in end.indices) seq[seq.size - end.size + j] = end[j]

        // 5) 단조 곡은 내추럴 마이너 다이아토닉 7th
        if (scaleMode == "minor") for (i in seq.indices) {
            val (b, k) = splitInv(seq[i]!!)
            seq[i] = (MINOR_DIATONIC_7[b] ?: b) + (if (k != 0) "/$k" else "")
        }
        val out = seq.map { it!! }
        introInfo?.let { it.chords = out.subList(blocks[0].second, blocks[0].second + it.bars).toList() }
        return Result(out, chorusUsed, marusaUsed, marusaBar, marusaBars, introInfo,
            if (rock) "rock" else chorusName, if (rock) "rock" else preName)
    }
}
