package com.walkrawing.engine

import com.walkrawing.engine.Harmony.splitInv
import com.walkrawing.engine.Theory.chordTones
import com.walkrawing.engine.Theory.gtrVoicing
import com.walkrawing.engine.Theory.parseRoman
import com.walkrawing.engine.Theory.voiceChord
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** MIDI 음 하나(pretty_midi.Note와 같은 값) */
class Note(val pitch: Int, val velocity: Int, val start: Double, var end: Double)
class Control(val number: Int, val value: Int, val time: Double)
/** 피치 벤드(-8192~8191) */
class Bend(val pitch: Int, val time: Double)
class Inst(val name: String, val program: Int, val drum: Boolean) {
    val notes = ArrayList<Note>()
    val controls = ArrayList<Control>()
    val bends = ArrayList<Bend>()
}

/** 장르별 반주·악기 숫자(genres.py GENRES의 나머지) */
private class Spec(val melody: IntRange, val keys: IntRange, val bass: IntRange, val solo: IntRange?, val legato: Double,
                   val swing: Double, val swingUnit: Int, val programs: Map<String, Int>)

/** 한 곡의 결과: 악기별 음표, 마디 시작 시각·템포, 곡 정보 */
class Song(val skeleton: Skeleton, val insts: List<Inst>, val barStarts: List<Pair<Double, Double>>, val lengthSec: Double,
           val pickupBars: Int, val modClock: Double?) {
    val bpm get() = skeleton.plan.first().bpm.toInt()
    val bpmPeak get() = skeleton.plan.maxOf { it.bpm }.toInt()
}

/**
 * 작곡 본체: walkmusic/composer.py compose_genre(lofi · jazz · pop)의 음표 쓰기.
 * 같은 입력·시드면 파이썬과 같은 음표가 나온다(EngineComposerTest가 MIDI 파일 바이트까지 비교).
 *
 * 음을 하나 쓸 때마다(add) 공용 난수(rng)에서 시각 흔들림·세기 흔들림을 꺼내므로, 음을 쓰는 순서가 파이썬과 같아야 한다.
 * 지금 장르 설정에서 쓰이지 않는 갈래는 옮기지 않았다:
 *  - pop 브레이크다운 악기 쌓기(stack_build=False), 분산화음 반주(comp="arp" → stab으로 되돌림),
 *  - 피아노·기타 스탭 사이 채움음(connect는 베이스만), 하이햇 32분 롤(fills="sections"면 안 씀).
 */
object Composer {
    private val SPECS = mapOf(
        "lofi" to Spec(62..84, 50..74, 31..47, null, 0.92, 0.60, 16,
            mapOf("keys" to 4, "melody" to 4, "bass" to 33, "pad" to 89, "arp" to 4, "drone" to 89)),
        "jazz" to Spec(60..82, 50..72, 28..50, 55..82, 0.85, 0.64, 8,
            mapOf("keys" to 0, "melody" to 26, "bass" to 32, "brass" to 61, "solo" to 65, "drone" to 89)),
        "pop" to Spec(62..84, 52..76, 28..45, null, 0.9, 0.5, 16,
            mapOf("keys" to 0, "melody" to 4, "lead" to 81, "bass" to 38, "pad" to 90, "arp" to 27, "mute" to 28, "drone" to 90,
                "air" to 94, "gtr" to 27, "egtr" to 29, "gsolo" to 29)),
    )
    private val CELLS = mapOf(
        "lofi" to mapOf(
            "dense" to listOf(listOf(0 to 3, 3 to 3, 6 to 4, 10 to 6), listOf(4 to 2, 6 to 4, 10 to 6), listOf(2 to 2, 4 to 4, 8 to 8)),
            "sparse" to listOf(listOf(2 to 4, 6 to 10), listOf(0 to 6, 10 to 6), listOf(4 to 12)),
            "hook" to listOf(listOf(0 to 2, 2 to 2, 4 to 4, 10 to 6), listOf(2 to 2, 4 to 2, 6 to 2, 8 to 4, 12 to 4))),
        "jazz" to mapOf(
            "dense" to listOf(listOf(0 to 2, 2 to 2, 4 to 2, 6 to 4, 12 to 2, 14 to 2), listOf(2 to 2, 4 to 2, 6 to 2, 8 to 4, 14 to 2),
                listOf(0 to 2, 2 to 2, 4 to 2, 6 to 2, 8 to 2, 10 to 2, 12 to 4)),
            "sparse" to listOf(listOf(2 to 2, 4 to 6, 12 to 4), listOf(0 to 6, 6 to 2, 8 to 8), listOf(4 to 4, 10 to 6)),
            "hook" to listOf(listOf(0 to 2, 2 to 2, 4 to 2, 6 to 2, 8 to 2, 10 to 2, 12 to 2, 14 to 2), listOf(2 to 2, 4 to 2, 6 to 2, 8 to 2, 10 to 2, 12 to 4))),
        "pop" to mapOf(
            "dense" to listOf(listOf(0 to 2, 2 to 2, 4 to 4, 10 to 2, 12 to 4), listOf(0 to 3, 3 to 3, 6 to 2, 8 to 4, 12 to 4)),
            "sparse" to listOf(listOf(0 to 4, 4 to 4, 8 to 8), listOf(2 to 6, 8 to 8), listOf(0 to 8, 10 to 6)),
            "hook" to listOf(listOf(0 to 2, 2 to 2, 4 to 2, 6 to 2, 8 to 4, 12 to 4), listOf(0 to 3, 3 to 3, 6 to 2, 8 to 8),
                listOf(2 to 2, 4 to 2, 6 to 4, 10 to 2, 12 to 4))),
    )
    private val MIDI_ORDER = listOf("keys", "pad", "gapfill", "arp", "mute", "gtr", "egtr", "gsolo", "brass", "bass", "melody", "lead",
        "air", "solo", "drone", "drums")
    private val TOMS = listOf(50, 48, 47, 45, 43, 41)

    /** pop 반주 방식(파이썬 COMP_STYLES 순서). 곡마다 하나(2026-11-24 "단 단단"이 늘 남던 것을 바꿈) */
    val COMP_STYLES = listOf("stab", "arp", "sustain", "pulse8")
    val COMP_KO = mapOf("stab" to "스탭", "arp" to "분산화음", "sustain" to "길게 깔기", "pulse8" to "8분 펄스")

    /** 파이썬 pick_comp: 지정이 있으면 그것, 없으면 intro_seed + 31337로 고른다 */
    fun pickComp(introSeed: Long, comp: String? = null): String =
        if (comp != null && comp in COMP_STYLES) comp else COMP_STYLES[NpRandom(introSeed + 31337).integers(COMP_STYLES.size)]

    /** comp·chorus·pre: pop 반주 방식·후렴·B메로 진행(이름, chorus·pre는 번호도). null이면 introSeed로 고른다 */
    fun compose(seg: List<SegRow>, steps: Steps, day: Day, prog: Prog, style: String, seed: Long, genre: String,
                form: String = "auto", introSeed: Long, introMode: String? = null, targetSongSec: Double = 120.0,
                comp: String? = null, chorus: Any? = null, pre: Any? = null, popIntro: String? = null): Song {
        val sk = Structure.build(seg, day, prog, style, seed, genre, form, introSeed, introMode, targetSongSec, chorus, pre, popIntro)
        return write(sk, seg, steps, day, prog, style, seed, if (genre == "pop") pickComp(introSeed, comp) else "stab")
    }

    private fun write(sk: Skeleton, seg: List<SegRow>, steps: Steps, day: Day, prog: Prog, style: String, seed: Long,
                      comp: String = "stab"): Song {
        val genre = sk.genre
        val G = Genres.ALL.getValue(genre)
        val S = SPECS.getValue(genre)
        val P = S.programs
        val plan = sk.plan
        val rng = NpRandom(seed + 1)
        val tonic = sk.tonic
        val mode = sk.mode
        val scaleSteps = if (sk.scaleMode == "major") Theory.MAJOR_SCALE else Theory.MINOR_SCALE
        val finalRn = prog.final ?: (if (mode == "minor") "i" else "I")
        val barChords = sk.barChords
        val leadBreaks = HashSet<Int>()
        if ("lead" in P) {
            leadBreaks += Harmony.interludeBars(plan)
            plan.forEachIndexed { i, pl -> if (pl.section == "I") leadBreaks += i }
        }

        fun tonicAt(gb: Int): Int { val pl = plan[gb.coerceIn(0, plan.size - 1)]; return (tonic + (if (pl.mod) Forms.MOD_STEP else 0)) % 12 }

        val insts = LinkedHashMap<String, Inst>()
        fun get(name: String, program: Int, drum: Boolean = false) = insts.getOrPut(name) { Inst(name, program, drum) }
        var only: List<String>? = null
        fun add(name: String, program: Int, pitch: Int, start: Double, dur: Double, vel: Double, drum: Boolean = false,
                jitter: Double = 0.008, vmax: Int = 127) {
            if (only != null && name !in only!!) return
            val st = max(0.0, start + (if (jitter != 0.0) rng.normal(0.0, jitter) else 0.0))
            val v = (vel + rng.normal(0.0, 4.0)).coerceIn(1.0, vmax.toDouble()).toInt()
            get(name, program, drum).notes += Note(pitch, v, st, st + max(dur, 0.03))
        }
        fun cc(name: String, program: Int, num: Int, value: Int, t: Double, drum: Boolean = false) {
            get(name, program, drum).controls += Control(num, value.coerceIn(0, 127), t)
        }
        fun pos(t0: Double, p0: Double, s16: Double): Double {
            var p = p0
            if (S.swingUnit == 16 && p % 2 == 1.0) p = p - 1 + 2 * S.swing
            else if (S.swingUnit == 8 && p % 4 == 2.0) p = p - 2 + 4 * S.swing
            return t0 + p * s16
        }
        fun pos(t0: Double, p: Int, s16: Double) = pos(t0, p.toDouble(), s16)

        val amps = DoubleArray(steps.size) { abs(steps.amp[it]) }
        val ampLo = Signal.nanPercentile(amps, 10.0); val ampHi = Signal.nanPercentile(amps, 90.0)
        fun amp01(a: Double) = ((abs(a) - ampLo) / max(ampHi - ampLo, 1e-6)).coerceIn(0.0, 1.0)

        class Chord(val rn: String, val rootPc: Int, val pcs: List<Int>, val iv: List<Int>)
        fun chordAt(gb: Int): Chord {
            val rn = if (gb in barChords.indices) barChords[gb] else finalRn
            val (rootOff, iv) = chordTones(splitInv(rn).first, mode, G.ext)
            val rootPc = (tonicAt(gb) + rootOff) % 12
            return Chord(rn, rootPc, iv.map { (rootPc + it) % 12 }, iv)
        }
        fun bassAt(gb: Int): Int {
            val rn = if (gb in barChords.indices) barChords[gb] else finalRn
            val (b, inv) = splitInv(rn)
            val (rootOff, iv) = parseRoman(b)
            return (tonicAt(gb) + rootOff + (if (inv > 0 && inv < iv.size) iv[inv] else 0)) % 12
        }
        fun inRange(pc: Int, lo: Int, hi: Int, near: Double): Int {
            val cands = (lo..hi).filter { it % 12 == pc }
            return if (cands.isNotEmpty()) cands.minBy { abs(it - near) } else lo + Math.floorMod(pc - lo, 12)
        }
        fun inRange(pc: Int, lo: Int, hi: Int, near: Int) = inRange(pc, lo, hi, near.toDouble())
        fun upperOf(cpcs: List<Int>, rootPc: Int) = if (cpcs.size >= 4) cpcs.filter { it != rootPc } else cpcs
        fun nearestIn(pitches: List<Int>, target: Double) = pitches.minBy { abs(it - target) }
        fun nearestIn(pitches: List<Int>, target: Int) = nearestIn(pitches, target.toDouble())

        // ---- 모티프: 벌스용 2개 + 훅(코러스)용 2개 ----
        val mrng = NpRandom(seed + 11)
        val cells = CELLS.getValue(genre)
        fun pick(kind: String): List<Pair<Int, Int>> { val lst = cells.getValue(kind); return lst[mrng.integers(lst.size)] }
        val verseSparse = listOf(pick("sparse"), pick("sparse"))
        val verseDense = listOf(pick("dense"), pick("dense"))
        val hook = listOf(pick("hook"), pick("hook"))
        val contourV = listOf(0) + List(7) { mrng.choice(listOf(-2, -1, 1, 2), doubleArrayOf(0.2, 0.3, 0.3, 0.2)) }
        val contourH = listOf(0) + List(7) { mrng.choice(listOf(-2, -1, 1, 2, 3), doubleArrayOf(0.15, 0.25, 0.25, 0.2, 0.15)) }

        val mlo = S.melody.first; val mhi = S.melody.last
        val klo = S.keys.first; val khi = S.keys.last
        val blo = S.bass.first; val bhi = S.bass.last
        val leg = S.legato

        // ---- 믹스: 리버브(91), 팬(10), 볼륨(7) ----
        val mix = LinkedHashMap<String, IntArray>()
        mix["keys"] = intArrayOf(P.getValue("keys"), 65, 54, 96)
        mix["melody"] = intArrayOf(P.getValue("melody"), 60, 74, 96)
        mix["bass"] = intArrayOf(P.getValue("bass"), 25, 64, 104)
        if ("lead" in P) { mix["melody"] = intArrayOf(P.getValue("melody"), 55, 70, 92); mix["lead"] = intArrayOf(P.getValue("lead"), 70, 58, 80) }
        for ((extra, pan) in listOf("pad" to 40, "arp" to 88, "brass" to 80, "mute" to 30, "solo" to 72, "air" to 64))
            if (extra in P) mix[extra] = intArrayOf(P.getValue(extra), 75, pan, 84)
        if ("gtr" in P) mix["gtr"] = intArrayOf(P.getValue("gtr"), 45, 28, 102)
        if ("egtr" in P) mix["egtr"] = intArrayOf(P.getValue("egtr"), 40, 100, 94)
        if ("gsolo" in P) mix["gsolo"] = intArrayOf(P.getValue("gsolo"), 60, 64, 104)
        if (comp == "arp" || comp == "pulse8") {                 // 분산화음·8분 펄스: 피아노·기타 음량을 낮춤
            mix.getValue("keys")[3] = 84
            mix["gtr"]?.let { it[3] = 88 }
        }
        val arpComp = comp == "arp"; val susComp = comp == "sustain"; val pulseComp = comp == "pulse8"
        for ((name, v) in mix) { cc(name, v[0], 91, v[1], 0.0); cc(name, v[0], 10, v[2], 0.0); cc(name, v[0], 7, v[3], 0.0) }
        cc("drums", 0, 91, 30, 0.0, drum = true)
        cc("drums", 0, 7, if (genre == "lofi") 92 else 104, 0.0, drum = true)

        var scalePcs: Set<Int> = scaleSteps.map { (tonic + it) % 12 }.toSet()
        var soloPitch: Int? = null; var soloDir = 1

        fun jazzSolo(t0: Double, s16: Double, cpcs: List<Int>, nrootPc: Int, energy: Double, stepAt: (Int) -> Double?, fade: Double) {
            val slo = S.solo!!.first; val shi = S.solo.last
            val sp = (slo..shi).filter { it % 12 in (cpcs.toSet() + scalePcs) }
            val ct = sp.filter { it % 12 in cpcs }
            var cur = soloPitch ?: nearestIn(ct, (slo + shi) / 2)
            val events = ArrayList<Pair<Double, Double>>()
            for (q in 0 until 4) {
                val b0 = (q * 4).toDouble()
                val r = rng.random()
                if (r < 0.15 + 0.25 * energy) for (i in 0 until 4) events += (b0 + i) to 1.0
                else if (r < 0.30 + 0.35 * energy) for (i in 0 until 3) events += (b0 + i * 4.0 / 3) to (4.0 / 3)
                else if (r < 0.92) { events += b0 to 2.0; events += (b0 + 2) to 2.0 }
                else events += b0 to 3.0
            }
            for ((ei, ev) in events.withIndex()) {
                val (p, d) = ev
                if (ei == events.size - 1) {
                    val tgt = inRange(nrootPc, slo + 1, shi, cur)
                    cur = tgt - 1
                } else {
                    val i0 = sp.indexOf(nearestIn(sp, cur))
                    if (rng.random() < 0.15) soloDir *= -1
                    var i1 = i0 + soloDir * (if (rng.random() < 0.7) 1 else 2)
                    if (i1 !in sp.indices) { soloDir *= -1; i1 = i0 + soloDir }
                    cur = sp[i1.coerceIn(0, sp.size - 1)]
                    if (abs(p % 4) < 1e-6 && ct.isNotEmpty()) cur = nearestIn(ct, cur)
                }
                val swung = abs(p - Math.rint(p)) < 1e-6 && Math.rint(p).toInt() % 4 == 2 && d == 2.0
                val t = if (swung) pos(t0, Math.rint(p).toInt(), s16) else t0 + p * s16
                val st = stepAt(p.toInt())
                val vel = (if (st != null) 72 + 22 * amp01(st) else 80.0) * (if (p % 4 == 0.0) 1.08 else 0.92)
                add("solo", P.getValue("solo"), cur, t, d * s16 * 0.92, vel * fade, jitter = 0.004)
            }
            soloPitch = cur
        }

        var clock = 0.0
        var prevVoicing: List<Int>? = null
        var gtrV: List<Int>? = null; var gtrLick = -9; var gtrLickP: Int? = null; var gtrDir = 1; var gtrSoloP: Int? = null
        val walk = HashMap<String, IntArray>()                    // 분산화음 단음이 걷는 자리(파이썬 walk)
        val blocks = Harmony.sectionBlocks(plan)
        val secEnd = blocks.dropLast(1).map { it.second + it.third - 1 }.toSet()
        val intoChorus = blocks.filter { it.first == "chorus" && it.second > 0 }.map { it.second - 1 }.toSet()
        val lvlEnd = (0 until plan.size - 1).filter { plan[it + 1].level != plan[it].level }.toSet()
        var lickBars: Set<Int> = emptySet()
        if ("gtr" in P) {
            val cands = (secEnd + lvlEnd).filter { b -> b !in intoChorus && b !in leadBreaks && plan[b].level >= 2 &&
                plan[b].role !in listOf("intro", "outro", "rest") && plan[b].section != "K" }.sorted()
            lickBars = cands.filterIndexed { i, _ -> i % 2 == 1 }.toSet()
        }
        val segHasSteps = steps.seg.toSet()
        fun airBar(x: Int): Boolean {
            val q = plan[x]
            return q.level >= 2 && q.section in listOf("V", "A0", "P", "D") && x !in leadBreaks && q.role !in listOf("intro", "outro", "rest") && q.k in segHasSteps
        }
        var airPhrase: MutableSet<Int>? = null
        if ("air" in P && plan.any { it.pk != null }) {
            airPhrase = HashSet()
            for (g0 in plan.indices step 4) { val grp = g0 until min(g0 + 4, plan.size); if (grp.all { airBar(it) }) airPhrase.addAll(grp) }
        }
        var prevBass = ((blo + bhi) / 2).toDouble()
        var prevMel: Int? = null
        val dayEnergy = day.energy
        val barStarts = ArrayList<Pair<Double, Double>>()
        var modClock: Double? = null
        var openT: Double? = null

        // ---- 드럼 카운트인(드럼 인트로): 4마디 격자 밖의 예비 마디, 드럼 혼자 5초 안 ----
        var pickupBars = 0
        if (sk.intro == "drums") {
            val bpm0 = plan[0].bpm
            val bar0 = 240.0 / bpm0
            pickupBars = if (2 * bar0 <= Forms.DRUM_SOLO_MAX_SEC) 2 else 1
            val s16p = bar0 / 16
            for (pb in 0 until pickupBars) {
                val t0p = clock
                barStarts += t0p to bpm0
                val grooveTo = if (pb == pickupBars - 1) 8 else 16
                fun Pd(pitch: Int, p16: Double, vel: Double) = add("drums", 0, pitch, pos(t0p, p16, s16p), 0.1, vel, true, 0.004)
                for (p in listOf(0, 3, 6, 10)) if (p < grooveTo) Pd(36, p.toDouble(), if (p == 0) 92.0 else 76.0)
                for (p in listOf(4, 12)) if (p < grooveTo) { Pd(38, p.toDouble(), 76.0); Pd(39, p.toDouble(), 50.0) }
                for (p in 0 until grooveTo) Pd(42, p.toDouble(), if (p % 4 == 0) 44.0 else if (p % 2 == 0) 32.0 else 22.0)
                if (grooveTo < 16) {
                    val ps = (8 until 14).map { it.toDouble() } + listOf(14.0, 14.5, 15.0, 15.5)
                    ps.forEachIndexed { j, p -> Pd(if (j % 2 == 0) 38 else TOMS[min(j, TOMS.size - 1)], p, 52.0 + 5 * j) }
                }
                clock += 16 * s16p
            }
        }

        for ((gb, pl) in plan.withIndex()) {
            val k = pl.k; val b = pl.b; val nb = pl.nb; val role = pl.role; val L = pl.level
            val bpmI = pl.bpm
            val beat = 60.0 / bpmI
            val s16 = beat / 4
            val t0 = clock
            only = pl.only
            if (openT == null && pl.only.isNullOrEmpty()) openT = t0
            barStarts += t0 to bpmI
            scalePcs = scaleSteps.map { (tonicAt(gb) + it) % 12 }.toSet()
            if (pl.mod && modClock == null) modClock = t0
            val pk = pl.pk ?: k
            val segEnergy = seg[pk].energy
            val segIdx = (0 until steps.size).filter { steps.seg[it] == k }
            val nst = segIdx.size
            val reg = ((seg[pk].stride - 0.5) / 0.4).coerceIn(0.0, 1.0)
            val variant = (gb / 8) % 2
            val nxt = plan.getOrNull(gb + 1)
            val prv = if (gb > 0) plan[gb - 1] else null
            val phraseEnd = gb % 4 == 3
            val bigEnd = gb % 8 == 7
            var build = nxt != null && nxt.level >= 3 && nxt.level > L
            val levelUp = prv != null && L > prv.level && L >= 2
            val no = min(nb, 4)
            val oj: Int; val on: Int
            if (pl.ej != null) { oj = pl.ej!!; on = pl.en!! } else { oj = b - (nb - no); on = no }
            val fade = if (role == "outro") 1.0 - 0.5 * (oj.toDouble() / max(on - 1, 1)) else 1.0
            val antic = !(G.grid || G.forms)
            val pkey = if (G.grid || G.forms) (gb / 4) * 2 + gb % 2 else gb / 2
            val prng = NpRandom(seed * 7919 + pkey * 31 + L)
            val soloBar = "solo" in P && L >= 4 && (gb / 4) % 2 == 0 && role !in listOf("intro", "outro", "rest")
            val danceBar = genre == "pop" && L >= 3 && role !in listOf("intro", "outro", "rest") && (pl.section in listOf("C", "I") || pl.sabi)

            val cur = chordAt(gb); val nx = chordAt(gb + 1)
            val rootPc = cur.rootPc; val cpcs = cur.pcs; val iv = cur.iv
            val nrootPc = nx.rootPc; val ncpcs = nx.pcs
            val bassPc = bassAt(gb); val nbassPc = bassAt(gb + 1)
            val vc = voiceChord(upperOf(cpcs, bassPc), prevVoicing, klo, khi)
            prevVoicing = vc
            fun nxtVc() = voiceChord(upperOf(ncpcs, nbassPc), vc, klo, khi)
            fun stepAt(p16: Int): Double? {
                if (nst == 0) return null
                val f = (b * 16 + p16).toDouble() / (nb * 16)
                return steps.amp[segIdx[min((f * nst).toInt(), nst - 1)]]
            }
            fun hit(notes: List<Int>, p16: Int, d16: Double, vel: Double, name: String = "keys", program: Int? = null, roll: Double = 0.012) {
                val st = pos(t0, p16, s16)
                notes.forEachIndexed { j, pitch -> add(name, program ?: P.getValue("keys"), pitch, st + j * roll, d16 * s16 * leg, (vel - 2 * j) * fade) }
            }

            // ================= 화음 반주 =================
            val kv = 44 + 5 * L + 8 * segEnergy
            if (genre == "lofi") {
                val pat: List<Pair<Int, Int>> = when (L) {
                    0 -> listOf(0 to 16)
                    1 -> listOf(listOf(0 to 8, 8 to 8), listOf(0 to 16))[variant]
                    2 -> { val pats = listOf(listOf(0 to 6, 10 to 6), listOf(0 to 4, 6 to 10), listOf(0 to 10, 14 to 2), listOf(0 to 14)); pats[prng.integers(pats.size)] }
                    else -> { val pats = listOf(listOf(0 to 3, 3 to 3, 6 to 4, 10 to 2, 14 to 2), listOf(0 to 2, 4 to 4, 10 to 4, 14 to 2), listOf(2 to 4, 6 to 2, 8 to 6, 14 to 2)); pats[prng.integers(pats.size)] }
                }
                for ((p16, d16) in pat) hit(if (p16 == 14 && antic) nxtVc() else vc, p16, d16.toDouble(), kv)
                if (L >= 4) {
                    for (pitch in vc) add("pad", P.getValue("pad"), pitch, t0, 16 * s16 * 0.99, 36 * fade, jitter = 0.0)
                    val tones = vc + (vc[0] + 12)
                    val order = if (variant == 0) listOf(0, 1, 2, 3, 2, 1, 0, 1) else listOf(3, 2, 1, 0, 1, 2, 3, 2)
                    for (q in 0 until 8) add("arp", P.getValue("arp"), tones[order[q] % tones.size] + 12, pos(t0, 2 * q, s16), 2 * s16 * 0.8, 30 * fade)
                }
            } else if (genre == "jazz") {
                val pat: List<Pair<Int, Int>> = when (L) {
                    0 -> listOf(0 to 16)
                    1 -> listOf(0 to 6, 8 to 6)
                    2 -> { val pats = listOf(listOf(0 to 3, 6 to 2), listOf(2 to 2, 10 to 2), listOf(0 to 2, 6 to 2, 12 to 2), listOf(6 to 2, 14 to 2)); pats[prng.integers(pats.size)] }
                    else -> { val pats = listOf(listOf(0 to 2, 6 to 2, 10 to 2, 14 to 2), listOf(2 to 2, 6 to 2, 12 to 2, 14 to 2), listOf(0 to 3, 4 to 2, 10 to 2, 14 to 2), listOf(0 to 2, 2 to 2, 8 to 2, 14 to 2)); pats[prng.integers(pats.size)] }
                }
                for ((p16, d16) in pat) hit(if (p16 == 14 && L >= 3 && antic) nxtVc() else vc, p16, d16.toDouble(), kv + 6)
                if (L >= 4 && !soloBar) {
                    for (p16 in if (variant == 0) listOf(6, 14) else listOf(2, 10))
                        hit((if (p16 == 14 && antic) nxtVc() else vc).map { it + 12 }, p16, 2.0, 76.0, name = "brass", program = P.getValue("brass"), roll = 0.004)
                }
            } else {
                val lh = inRange(bassPc, 40, 51, 45)
                /** 파이썬 arp_walk: 정해진 16분 칸마다 화음 구성음 단음을 하나씩 위아래로 걸어 다니며 다음 칸까지 이어 침 */
                fun arpWalk(name: String, program: Int, tones0: List<Int>, positions: List<Int>, vel: Double) {
                    val tones = tones0.toSortedSet().toList()
                    if (tones.size < 2) return
                    val st = walk[name + "_arp"] ?: intArrayOf(0, 1)
                    var i = min(st[0], tones.size - 1); var d = st[1]
                    positions.forEachIndexed { k, q ->
                        i += d
                        if (i !in tones.indices) { d = -d; i = (i + 2 * d).coerceIn(0, tones.size - 1) }
                        val end = if (k + 1 < positions.size) positions[k + 1] else 16
                        add(name, program, tones[i], pos(t0, q, s16), (end - q) * s16 * 0.95, vel * fade, jitter = 0.004)
                    }
                    walk[name + "_arp"] = intArrayOf(i, d)
                }
                val pat: List<Pair<Int, Int>> = when {
                    arpComp -> listOf(0 to 16)
                    susComp -> if (L < 2) listOf(0 to 16) else listOf(0 to 8, 8 to 8)
                    pulseComp && L >= 1 -> if (L >= 2) (0 until 16 step 2).map { it to 2 } else listOf(0 to 4, 4 to 4, 8 to 4, 12 to 4)
                    L == 0 -> listOf(0 to 16)
                    L == 1 -> listOf(listOf(0 to 6, 10 to 6), listOf(0 to 3, 6 to 10))[variant]
                    else -> { val pats = listOf(listOf(0 to 3, 3 to 3, 6 to 2, 10 to 3, 13 to 3), listOf(0 to 2, 3 to 2, 6 to 4, 11 to 2, 14 to 2),
                        listOf(0 to 2, 4 to 3, 7 to 3, 12 to 4), listOf(0 to 3, 3 to 3, 8 to 2, 11 to 3, 14 to 2)); pats[prng.integers(pats.size)] }
                }
                for ((p16, d16) in pat) {
                    val notes = if (p16 == 14 && antic && !susComp) nxtVc() else vc
                    when {
                        susComp -> hit(notes, p16, d16 * 0.98, kv - 6, roll = 0.012)
                        pulseComp -> hit(notes, p16, d16 * 0.7, kv + (if (p16 % 4 == 0) 6 else -8), roll = 0.003)
                        else -> hit(notes, p16, d16 * (if (L >= 2) 0.8 else 1.0), kv + (if (p16 % 4 == 0) 8 else 0), roll = 0.004)
                    }
                    if (L >= 4) hit(listOf(notes.last() + 12), p16, d16 * 0.8, kv - 6)
                }
                if (arpComp && L >= 2) { val sv = vc.sorted(); arpWalk("keys", P.getValue("keys"), sv + (sv[0] + 12), listOf(4, 8, 12), kv - 10) }
                if (L >= 2 && !arpComp && !susComp) for (pitch in vc) add("gapfill", 89, pitch, t0, 16 * s16 * 0.99, (46 + 3 * L) * fade, jitter = 0.0)
                for ((p16, d16) in (if (L < 1 || arpComp || susComp) listOf(0 to 16) else listOf(0 to 6, 10 to 6)))
                    add("keys", P.getValue("keys"), lh, pos(t0, p16, s16), d16 * s16 * leg, (kv - 4) * fade)
                if ("gtr" in P && L >= 1) {
                    val targetTop = 70 + 4 * sin(gb * PI / 4)
                    val gv = gtrVoicing(upperOf(cpcs, bassPc), targetTop, gtrV)
                    gtrV = gv
                    val gvel = 62 + 8 * segEnergy
                    fun stab(notes: List<Int>, p16: Int, d16: Int, vel: Double) {
                        val st = pos(t0, p16, s16)
                        notes.forEachIndexed { j, pitch -> add("gtr", P.getValue("gtr"), pitch, st + j * 0.007, max(d16 * s16 * 0.85 - j * 0.007, 0.05), (vel - 3 * j) * fade, jitter = 0.002, vmax = 74) }
                    }
                    // 시작 부분(드럼·기타만 울리는 인트로): 기타가 반주 방식을 확실히 들려준다(파이썬 in_open)
                    val inOpen = !pl.only.isNullOrEmpty()
                    if (L == 1 && !inOpen) stab(gv, 0, 14, gvel - 8)
                    else if (susComp) { stab(gv, 0, 8, gvel - 2); stab(gv, 8, 7, gvel - 10) }
                    else if (pulseComp) { for (p16 in (if (inOpen) (0 until 16 step 2).toList() else listOf(2, 6, 10, 14))) stab(gv, p16, 1, gvel - (if (p16 % 4 == 0) 2 else 8)) }
                    else if (arpComp && inOpen) {
                        stab(gv, 0, 2, gvel)
                        val top = gv.last()
                        val up = (top + 1 until top + 4).firstOrNull { it % 12 in scalePcs } ?: top
                        arpWalk("gtr", P.getValue("gtr"), (gv + up).toSortedSet().toList(), listOf(2, 4, 6, 8, 10, 12, 14), gvel - 6)
                    }
                    else if (arpComp) {
                        stab(gv, 0, 15, gvel)
                        if (L <= 3) {
                            val picks = if (gb !in lickBars) listOf(2, 6, 10, 14) else listOf(2, 6)
                            val top = gv.last()
                            val up = (top + 1 until top + 4).firstOrNull { it % 12 in scalePcs } ?: top
                            arpWalk("gtr", P.getValue("gtr"), (gv + up).toSortedSet().toList(), picks, gvel - 12)
                        }
                    }
                    else {
                        val rhythms = listOf(listOf(0 to 3, 8 to 1, 11 to 3), listOf(0 to 3, 6 to 2, 12 to 2), listOf(0 to 2, 6 to 3, 10 to 2), listOf(0 to 2, 7 to 1, 10 to 4))
                        val rh = rhythms[pkey % rhythms.size]
                        val top = gv.last()
                        val up = (top + 1 until top + 4).firstOrNull { it % 12 in scalePcs } ?: top
                        val sus = if (gv.size >= 2) listOf(gv[gv.size - 2], up) else listOf(up)
                        rh.forEachIndexed { i, (p16, d16) -> stab(if (i == 1) sus else gv, p16, d16, gvel + (if (i == 0) 2 else 0)) }
                    }
                }
                if ("egtr" in P && L >= 4 && (comp == "stab" || pl.only.isNullOrEmpty())) {
                    val r0 = inRange(rootPc, 40, 52, 46)
                    val power = listOf(r0, r0 + (if (iv.size > 2) iv[2] else 7), r0 + 12)
                    power.forEachIndexed { j, pitch -> add("egtr", P.getValue("egtr"), pitch, t0 + j * 0.006, 16 * s16 * 0.97, (74.0 - 3 * j) * fade, jitter = 0.002) }
                }
                if (L >= 3 || (susComp && L >= 2)) for (pitch in vc) add("pad", P.getValue("pad"), pitch + 12, t0, 16 * s16 * 0.99, (30.0 + 5 * L + (if (pl.only?.contains("pad") == true) 16 else 0)) * fade, jitter = 0.0)
                if (L >= 4) {
                    val tones = (vc + (vc[0] + 12)).sorted()
                    val order = listOf(0, 2, 4, 1, 3, 4, 0, 2, 4, 1, 3, 4, 2, 4, 3, 1)
                    for (q in 0 until 16) add("arp", P.getValue("arp"), tones[order[q] % tones.size] + 12, pos(t0, q, s16), s16 * 0.9, (if (q % 3 == 0) 44.0 else 34.0) * fade)
                }
            }

            // ================= 베이스 =================
            val r = inRange(bassPc, blo, bhi, prevBass)
            val nr = inRange(nbassPc, blo, bhi, r)
            val bv = (64.0 + 4 * L) * fade
            fun B(pitch: Int, p16: Int, d16: Double, v: Double = bv) = add("bass", P.getValue("bass"), pitch, pos(t0, p16, s16), d16 * s16 * leg, v)
            if (L >= 1) {
                if (genre == "lofi") {
                    if (L == 1) B(r, 0, 12.0)
                    else {
                        B(r, 0, 6.0)
                        B(if (r + 7 <= bhi && prng.random() < 0.4) r + 7 else r, 10, 3.0, bv - 8)
                        if (L >= 3) B(r + 12, 7, 1.0, bv - 14)
                        if (prng.random() < 0.6 || L >= 4) B(nr + (if (prng.random() < 0.6) -1 else 2), 14, 2.0, bv - 10)
                    }
                } else if (genre == "jazz") {
                    if (L == 1) { B(r, 0, 7.0); B(inRange(cpcs[2], blo, bhi, r + 7), 8, 7.0) }
                    else {
                        val tones = listOf(r, inRange(cpcs[1], blo, bhi, r + 4), inRange(cpcs[2], blo, bhi, r + 7))
                        val line = listOf(tones[0], tones[prng.integers(1, 3).toInt()], tones[prng.integers(1, 3).toInt()], nr + (if (prng.random() < 0.5) 1 else -1))
                        line.forEachIndexed { q, pitch ->
                            val skip = L >= 4 && q == 3 && prng.random() < 0.5
                            B(pitch, q * 4, if (skip) 2.0 else 3.6, bv + (if (q == 0) 8 else 0))
                            if (skip) B(pitch + (if (nr > pitch) 2 else -2), q * 4 + 2, 2.0, bv - 10)
                        }
                    }
                } else {
                    val fifth = inRange((rootPc + 7) % 12, blo, bhi, r + 7)
                    val appr = if (nr > r) nr - 1 else nr + 1
                    if (L == 1) for ((p16, d16) in listOf(0 to 6, 10 to 6)) B(r, p16, d16.toDouble())
                    else if (L == 2) {
                        for ((p16, d16, pitch) in listOf(Triple(0, 3, r), Triple(3, 1, r + 12), Triple(6, 2, r), Triple(8, 3, r), Triple(11, 1, r + 12), Triple(14, 2, r)))
                            B(pitch, p16, d16.toDouble(), bv - (if (pitch != r) 10 else 0))
                    } else if (danceBar) {
                        val line = listOf(Triple(0, 1, r), Triple(2, 2, r), Triple(6, 2, r + 12), Triple(10, 2, fifth), Triple(14, 1, if (variant != 0) r + 12 else fifth), Triple(15, 1, appr))
                        for ((p16, d16, pitch) in line) B(pitch, p16, d16 * 0.9, bv + (if (p16 == 0 || p16 == 2) 4 else -4))
                    } else {
                        val line = listOf(Triple(0, 2, r), Triple(3, 1, r + 12), Triple(4, 2, r), Triple(6, 2, fifth), Triple(8, 2, r), Triple(10, 1, r + 12),
                            Triple(11, 2, r), Triple(14, 1, if (variant != 0) fifth else r), Triple(15, 1, appr))
                        for ((p16, d16, pitch) in line) B(pitch, p16, d16 * 0.9, bv + (if (p16 % 4 == 0) 6 else -6))
                    }
                }
            }
            prevBass = r.toDouble()

            // ================= 드럼 =================
            val ds = 0.78 + 0.07 * L
            fun D(pitch: Int, p16: Double, vel: Double, lag: Double = 0.0) = add("drums", 0, pitch, pos(t0, p16, s16) + lag, 0.1, vel * fade * ds, true, 0.004)
            fun D(pitch: Int, p16: Int, vel: Double, lag: Double = 0.0) = D(pitch, p16.toDouble(), vel, lag)
            fun hatVel(p16: Int, base: Double): Double { val st = stepAt(p16); return if (st != null) base * (0.75 + 0.5 * amp01(st)) else base }
            var fillFrom = 16
            build = gb in intoChorus && L < 4                    // fills = "sections"(세 장르 모두)
            if (!build && L >= 2 && gb !in lickBars) {
                if (gb in secEnd) fillFrom = 8 else if (gb in lvlEnd) fillFrom = 12
            }
            if (build) fillFrom = 8
            val entry = (prv != null && !prv.only.isNullOrEmpty() && pl.only != prv.only) || (gb == 0 && pickupBars > 0)
            if (levelUp || entry) D(49, 0, 84.0)

            if (genre == "lofi" && L >= 1) {
                val kicks = if (L == 1) listOf(0) else listOf(0, 10) + (if (L >= 3 || prng.random() < 0.35) listOf(7) else emptyList())
                for (p in kicks) if (p < fillFrom) D(36, p, if (p == 0) 78.0 else 64.0)
                val back = if (L == 1) 37 else 38
                for (p in listOf(4, 12)) if (p < fillFrom) { D(back, p, if (L > 1) 62.0 else 50.0, lag = 0.018); if (L >= 4) D(39, p, 42.0, lag = 0.022) }
                for (p in 0 until min(16, fillFrom) step 2) D(if (L >= 3 && p == 14 && variant == 1) 46 else 42, p, hatVel(p, if (p % 4 == 0) 44.0 else 30.0))
                if (L >= 2) for (p in 1 until min(16, fillFrom) step 2) if (prng.random() < (0.22 + 0.08 * L)) D(42, p, 18.0)
                if (L >= 3) for (p in 0 until min(16, fillFrom)) D(82, p, 20.0 + (if (p % 4 == 2) 8 else 0))
            } else if (genre == "jazz" && L >= 1) {
                if (L == 1) {
                    for (p in listOf(0, 4, 8, 12)) D(51, p, 50.0)
                    for (p in listOf(4, 12)) D(44, p, 44.0)
                } else {
                    val ride = mutableListOf(0 to 66, 4 to 56, 6 to 40, 8 to 64, 12 to 56, 14 to 40)
                    if (L >= 4 && variant == 1) ride += 10 to 34
                    for ((p, v) in ride) if (p < fillFrom) D(51, p, v + 3.0 * L)
                    for (p in listOf(4, 12)) D(44, p, 46.0)
                    for (p in listOf(0, 8)) if (p < fillFrom) D(36, p, 22.0)
                    val compP = 0.25 + 0.12 * (L - 2)
                    for (p in listOf(2, 6, 10, 14)) if (p < fillFrom && prng.random() < compP) D(38, p, 26 + 10 * prng.random() + 4 * L)
                    val bombOk = gb in secEnd || gb in lvlEnd
                    if (L >= 3 && bombOk && fillFrom > 14) D(36, 14, 60.0)
                }
            } else if (genre == "pop" && danceBar) {
                for (p in listOf(0, 4, 8, 12)) if (p < fillFrom) D(36, p, if (p == 0) 96.0 else 90.0)
                for (p in listOf(4, 12)) if (p < fillFrom) { D(38, p, 80.0); D(39, p, 60.0) }
                for (p in listOf(2, 6, 10, 14)) if (p < fillFrom) D(46, p, hatVel(p, 50.0))
                for (p in 1 until min(16, fillFrom) step 2) D(42, p, hatVel(p, 24.0))
            } else if (genre == "pop" && L >= 1) {
                val kicks: List<Int>; val snares: List<Int>
                when (L) {
                    1 -> { kicks = listOf(0, 10); snares = emptyList() }
                    2 -> { kicks = if (variant != 0) listOf(0, 6, 10) else listOf(0, 3, 8, 10); snares = listOf(4, 12) }
                    3 -> { kicks = if (variant == 0) listOf(0, 3, 6, 10) else listOf(0, 6, 8, 11, 14); snares = listOf(4, 12) }
                    else -> { kicks = if (variant == 0) listOf(0, 3, 6, 8, 10, 14) else listOf(0, 6, 8, 11, 13); snares = listOf(4, 12) }
                }
                for (p in kicks) if (p < fillFrom) D(36, p, if (p % 4 == 0) 94.0 else 78.0)
                for (p in snares) if (p < fillFrom) { D(38, p, 78.0); if (L >= 3) D(39, p, 56.0) }
                if (L == 1) for (p in listOf(4, 12)) if (p < fillFrom) D(37, p, 62.0, lag = 0.006)
                if (L >= 2) for (p in (if (L >= 3) listOf(7, 9, 15) else listOf(7, 15))) if (p < fillFrom && prng.random() < 0.6) D(38, p, 22.0)
                val hstep = if (L == 1) 2 else 1
                val opens = if (variant == 0) listOf(14) else listOf(6, 14)
                for (p in 0 until min(16, fillFrom) step hstep) {
                    val base = if (p % 4 == 0) 48.0 else if (p % 2 == 0) 36.0 else 26.0
                    D(if (L >= 3 && p in opens) 46 else 42, p, hatVel(p, base))
                }
            }

            // ---- 필인 / 빌드업 ----
            if (build && L >= 1) {
                for (p in 8 until 16) D(38, p, 40.0 + 6 * (p - 8))
            } else if (fillFrom < 16) {
                val fpos: List<Double> = when (genre) {
                    "jazz" -> (fillFrom until 16 step 2).map { it.toDouble() }
                    "pop" -> (fillFrom until 14).map { it.toDouble() } + listOf(14.0, 14.5, 15.0, 15.5)
                    else -> (fillFrom until 16).map { it.toDouble() }
                }
                fpos.forEachIndexed { j, p -> D(if (j % 2 == 0 && !bigEnd) 38 else TOMS[min(j, TOMS.size - 1)], p, 50.0 + 5 * j) }
            }

            // ================= 재즈 솔로 =================
            if (soloBar) jazzSolo(t0, s16, cpcs, nrootPc, segEnergy, ::stepAt, fade)

            // ================= 멜로디 =================
            var melCover = 0.0; var leadOn = false
            val melSpans = ArrayList<Pair<Int, Int>>()
            val gtrSoloBar = pl.section == "K" && "gsolo" in P
            if (L >= 1 && role != "rest" && role != "intro" && nst > 0 && !soloBar && !gtrSoloBar) {
                val ph = gb % 4
                val isBreak = gb in leadBreaks
                val useHook = L >= 4 || role == "chorus" || isBreak
                val cellset: List<List<Pair<Int, Int>>>; val cont0: List<Int>; val regShift: Int
                if (useHook) { cellset = hook; cont0 = contourH; regShift = 5 } else { cellset = if (L >= 3) verseDense else verseSparse; cont0 = contourV; regShift = 0 }
                val cell: List<Pair<Int, Int>>; val shift: Int; val cont: List<Int>
                when {
                    isBreak -> { cell = cellset[gb % 2]; shift = 0; cont = cont0 }
                    L == 1 && (ph == 1 || ph == 3) -> { cell = emptyList(); shift = 0; cont = cont0 }
                    ph == 0 -> { cell = cellset[0]; shift = 0; cont = cont0 }
                    ph == 1 -> { cell = cellset[0]; shift = if (segEnergy >= dayEnergy) 2 else -2; cont = cont0 }
                    ph == 2 -> { cell = cellset[1]; shift = 1; cont = cont0.map { -it } }
                    gb in lickBars -> { cell = listOf(0 to 4, 4 to 4); shift = 0; cont = listOf(0, -1) }
                    else -> { cell = if (L >= 2 && role != "outro") listOf(0 to 4, 6 to 10) else emptyList(); shift = 0; cont = listOf(0, -1) }
                }
                val allowedPcs = cpcs.toSet() + scalePcs.filter { s -> cpcs.all { c -> min(Math.floorMod(s - c, 12), Math.floorMod(c - s, 12)) >= 2 } }
                val allowed = (mlo..mhi).filter { it % 12 in allowedPcs }
                val ctones = allowed.filter { it % 12 in cpcs && (it % 12 != bassPc || bassPc == rootPc) }
                var target = mlo + reg * (mhi - mlo - 9) + shift * 2 + regShift
                if (prevMel != null) target = 0.5 * target + 0.5 * prevMel!!
                var idx = if (ctones.isNotEmpty()) allowed.indexOf(nearestIn(ctones, target)) else allowed.size / 2
                for ((j, pd) in cell.withIndex()) {
                    val (p16, d16) = pd
                    if (j > 0) idx = (idx + cont[j % cont.size]).coerceIn(0, allowed.size - 1)
                    var pitch = allowed[idx]
                    if ((p16 % 8 == 0 || d16 >= 6 || j == cell.size - 1) && ctones.isNotEmpty()) { pitch = nearestIn(ctones, pitch); idx = allowed.indexOf(pitch) }
                    prevMel = pitch
                    val st = stepAt(p16)
                    val vel = (if (st != null) 58 + 30 * amp01(st) else 66.0) * (0.8 + 0.06 * L)
                    val tn = pos(t0, p16, s16); val dn = d16 * s16 * leg
                    if (isBreak) { leadOn = true; add("lead", P.getValue("lead"), if (pitch <= 81) pitch else pitch - 12, tn, dn, vel * fade); continue }
                    melCover += dn
                    melSpans += p16 to (p16 + d16)
                    add("melody", P.getValue("melody"), pitch, tn, dn, vel * fade)
                    if (useHook && "lead" in P) { leadOn = true; add("lead", P.getValue("lead"), if (pitch + 12 <= 81) pitch + 12 else pitch, tn, dn, vel * 0.7 * fade) }
                }
            }

            // ================= 간주 기타 솔로(K) =================
            if (gtrSoloBar) {
                val srng = NpRandom(seed * 977 + gb)
                val pent = (if (sk.scaleMode == "major") listOf(0, 2, 4, 7, 9) else listOf(0, 3, 5, 7, 10)).map { (tonicAt(gb) + it) % 12 }.toSet()
                val pool = (62 until 91).filter { it % 12 in pent + cpcs.toSet() }
                val ct = pool.filter { it % 12 in cpcs }
                val nct = pool.filter { it % 12 in ncpcs }.ifEmpty { ct }
                val rhythms = listOf(listOf(2, 1, 1, 2, 2, 1, 1, 2, 4), listOf(1, 1, 2, 1, 1, 2, 4, 2, 2), listOf(3, 1, 2, 2, 1, 1, 2, 4),
                    listOf(2, 2, 1, 1, 1, 1, 2, 2, 4), listOf(1, 1, 1, 1, 2, 2, 2, 6))
                val durs = rhythms[srng.integers(rhythms.size)]
                val ph4 = (pl.secJ ?: 0) % 4
                var direction = if (ph4 < 2) 1 else -1
                val curP = gtrSoloP ?: nearestIn(ct, 72)
                var i = pool.indexOf(nearestIn(pool, curP))
                var t16 = 0
                var pitch = 0
                for ((kk, d) in durs.withIndex()) {
                    if (kk > 0) {
                        i = (i + direction * (if (srng.random() < 0.65) 1 else 2)).coerceIn(0, pool.size - 1)
                        if (i == 0 || i == pool.size - 1) direction = -direction
                    }
                    pitch = pool[i]
                    if (t16 % 4 == 0 && ct.isNotEmpty()) pitch = nearestIn(ct, pitch)
                    if (kk == durs.size - 1) pitch = nearestIn(nct, pitch)
                    i = pool.indexOf(nearestIn(pool, pitch))
                    val st = pos(t0, t16, s16)
                    if (kk == 0 && ph4 == 0) add("gsolo", P.getValue("gsolo"), pitch - 1, st - 0.04, 0.04, 70.0, jitter = 0.0)
                    add("gsolo", P.getValue("gsolo"), pitch, st, d * s16 * 0.95, (if (t16 % 4 == 0) 84.0 else 74.0) * fade, jitter = 0.003)
                    t16 += d
                }
                gtrSoloP = pitch
            }

            // ================= 기타 응답 릭 =================
            val lickOk = gb in lickBars
            if ("gtr" in P && L >= 2 && role !in listOf("intro", "outro", "rest") && gb !in leadBreaks && lickOk && !gtrSoloBar) {
                val busy = BooleanArray(16)
                for ((a, bb) in melSpans) for (x in a until min(16, ceil(bb.toDouble()).toInt())) busy[x] = true
                var g0 = 0; var glen = 0; var run: Int? = null
                for (p in 0..16) {
                    if (p < 16 && !busy[p]) { if (run == null) run = p }
                    else if (run != null) { if (p - run > glen) { g0 = run; glen = p - run }; run = null }
                }
                if (glen >= 5) {
                    val lrng = NpRandom(seed * 131 + gb)
                    val length = min(glen - 1, 8)
                    val tmpl = listOf(listOf(1, 1, 2, 2), listOf(2, 1, 1, 3), listOf(1, 1, 1, 1, 2), listOf(1, 2, 1, 3), listOf(2, 2, 3), listOf(1, 1, 3, 2), listOf(1, 1, 2))
                        .filter { it.sum() <= length }
                    val durs = tmpl[lrng.integers(tmpl.size)]
                    val pent = (if (sk.scaleMode == "major") listOf(0, 2, 4, 7, 9) else listOf(0, 3, 5, 7, 10)).map { (tonicAt(gb) + it) % 12 }.toSet()
                    val pool = (60 until 85).filter { it % 12 in pent + cpcs.toSet() }
                    val ct = pool.filter { it % 12 in cpcs }
                    gtrDir = -gtrDir
                    val direction = gtrDir
                    var i = pool.indexOf(nearestIn(pool, (gtrLickP ?: 70) - direction * 3))
                    var t16 = g0 + 1
                    var pitch = pool[i]
                    for ((kk, d) in durs.withIndex()) {
                        if (kk > 0) i = (i + direction * (if (lrng.random() < 0.7) 1 else 2)).coerceIn(0, pool.size - 1)
                        pitch = pool[i]
                        if (kk == durs.size - 1 && ct.isNotEmpty()) pitch = nearestIn(ct, pitch)
                        val st = pos(t0, t16, s16)
                        if (kk == 0 && lrng.random() < 0.5) add("gtr", P.getValue("gtr"), pitch - 1, st - 0.035, 0.035, 50 * fade, jitter = 0.0)
                        add("gtr", P.getValue("gtr"), pitch, st, d * s16 * 0.9, (if (kk == 0) 78.0 else 70.0) * fade, jitter = 0.003)
                        t16 += d
                    }
                    gtrLick = gb; gtrLickP = pitch
                }
            }

            // ================= 에어 =================
            val airHere = if (airPhrase != null) (gb in airPhrase && melCover > 0) else (melCover >= 0.35 * 16 * s16 && role !in listOf("intro", "outro", "rest"))
            if ("air" in P && airHere && !leadOn) for (pitch in vc.sorted().takeLast(2)) add("air", P.getValue("air"), pitch, t0, 16 * s16 * 0.98, (40.0 + 4 * L) * fade, jitter = 0.0)

            clock += 16 * s16
        }
        only = null

        // ---- 마무리 화음 (2마디) ----
        val lastBpm = plan.last().bpm
        val beat = 60.0 / lastBpm
        val (rootOff, iv) = chordTones(finalRn, mode, G.ext)
        val rootPc = (tonicAt(plan.size) + rootOff) % 12
        val fpcs = iv.map { (rootPc + it) % 12 }
        val endLen = beat * 8
        val vc = voiceChord(upperOf(fpcs, rootPc), prevVoicing, klo, khi)
        vc.forEachIndexed { j, pitch -> add("keys", P.getValue("keys"), pitch, clock + j * 0.03, endLen, 58.0, jitter = 0.0) }
        add("bass", P.getValue("bass"), inRange(rootPc, blo, bhi, prevBass), clock, endLen, 72.0, jitter = 0.0)
        if ("egtr" in P) {
            val er = inRange(rootPc, 40, 52, 46)
            listOf(er, er + 7, er + 12).forEachIndexed { j, pitch -> add("egtr", P.getValue("egtr"), pitch, clock + j * 0.012, endLen * 0.9, 70.0, jitter = 0.0) }
        }
        add("melody", P.getValue("melody"), inRange(rootPc, mlo, mhi, (prevMel ?: ((mlo + mhi) / 2)).toDouble()), clock + beat * 0.5, endLen - beat * 0.5, 62.0, jitter = 0.0)
        add("drums", 0, 49, clock, 2.0, 70.0, true, 0.0)
        add("drums", 0, 36, clock, 0.1, 70.0, true, 0.0)
        barStarts += clock to lastBpm
        clock += endLen

        // ---- 지속음(drone·vamp) ----
        if (style == "drone" || style == "vamp") {
            val spans = mutableListOf(Triple(tonic, openT ?: 0.0, modClock?.takeIf { it != 0.0 } ?: clock))
            if (modClock != null) spans += Triple((tonic + Forms.MOD_STEP) % 12, modClock!!, clock)
            for ((tpc, a, bb) in spans) {
                val d = 36 + Math.floorMod(tpc - 36, 12) + 12
                add("drone", P.getValue("drone"), d, a, bb - a, 28.0, jitter = 0.0)
                add("drone", P.getValue("drone"), d + 7, a, bb - a, 20.0, jitter = 0.0)
            }
        }

        // ---- 이어치기(pop: 베이스만): 다음 음 직전까지 늘림 ----
        if (genre == "pop") insts["bass"]?.let { ins ->
            val onsets = ins.notes.map { Signal.pyRound(it.start, 3) }.toSortedSet().toList().toDoubleArray()
            for (nt in ins.notes) {
                val kk = Analysis.searchRight(onsets, Signal.pyRound(nt.start, 3) + 0.03)
                if (kk < onsets.size && onsets[kk] - nt.end > 0 && onsets[kk] - nt.end <= 0.30) nt.end = onsets[kk] - 0.012
            }
        }

        val ordered = MIDI_ORDER.mapNotNull { insts[it]?.takeIf { i -> i.notes.isNotEmpty() } }
        return Song(sk, ordered, barStarts, clock, pickupBars, modClock)
    }

}
