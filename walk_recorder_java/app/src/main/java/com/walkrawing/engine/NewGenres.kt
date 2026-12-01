package com.walkrawing.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 새 장르 다섯 가지(walkmusic/newgenres): 앰비언트 피아노 · 밤 시티팝 · 보사노바 · 드럼앤베이스 · 풍악.
 * 걸음 구간 → 4마디 프레이즈(walk.py) → 장르별 편곡(styles.py) → 박 단위로 음 담기(song.py Song) → MIDI.
 * 같은 입력·시드면 파이썬과 같은 음표·피치 벤드가 나온다(EngineComposerTest가 MIDI 바이트까지 비교).
 *
 * 소리(FluidSynth·도시 소음·사물놀이 합성·국악 녹음 샘플러)는 2-5에서 옮긴다. 여기서는 그때 쓸 재료만 남긴다:
 * 직접 합성하는 타악기(hits), 필터 곡선(filters), 꼬리 길이(tail).
 */
object NewGenres {
    val GENRE_KO = linkedMapOf("ambient" to "앰비언트 피아노", "citypop" to "밤 시티팝", "bossa" to "보사노바",
        "dnb" to "드럼앤베이스", "pungak" to "풍악")
    fun isNew(genre: String) = genre in GENRE_KO

    // ======================= theory.py =======================
    val NOTE_NAMES = "C Db D Eb E F Gb G Ab A Bb B".split(" ")
    private val QUAL = mapOf(
        "maj" to listOf(0, 4, 7), "m" to listOf(0, 3, 7), "6" to listOf(0, 4, 7, 9), "m6" to listOf(0, 3, 7, 9), "69" to listOf(0, 4, 7, 9, 14),
        "maj7" to listOf(0, 4, 7, 11), "maj9" to listOf(0, 4, 7, 11, 14), "add9" to listOf(0, 4, 7, 14), "sus2" to listOf(0, 2, 7),
        "m7" to listOf(0, 3, 7, 10), "m9" to listOf(0, 3, 7, 10, 14), "7" to listOf(0, 4, 7, 10), "9" to listOf(0, 4, 7, 10, 14),
        "13" to listOf(0, 4, 10, 14, 21), "7sus" to listOf(0, 5, 7, 10), "m7b5" to listOf(0, 3, 6, 10))
    private val SUFFIX = mapOf("maj" to "", "m" to "m", "6" to "6", "m6" to "m6", "69" to "6/9", "maj7" to "maj7", "maj9" to "maj9",
        "add9" to "add9", "sus2" to "sus2", "m7" to "m7", "m9" to "m9", "7" to "7", "9" to "9", "13" to "13", "7sus" to "7sus4", "m7b5" to "m7b5")
    private val ROMAN = mapOf("I" to 0, "II" to 2, "III" to 4, "IV" to 5, "V" to 7, "VI" to 9, "VII" to 11)
    private val SCALES = mapOf("major" to listOf(0, 2, 4, 5, 7, 9, 11), "minor" to listOf(0, 2, 3, 5, 7, 8, 10), "gyemyeon" to listOf(0, 3, 5, 7, 10))

    class Chord(val beat: Double, val len: Double, val deg: String, val q: String, val root: Int, val pcs: List<Int>, var name: String) {
        var bass: Int? = null
    }

    private fun rootOf(deg0: String): Int {
        var deg = deg0; var acc = 0
        while (deg[0] == 'b' || deg[0] == '#') { acc += if (deg[0] == 'b') -1 else 1; deg = deg.substring(1) }
        return Math.floorMod(ROMAN.getValue(deg.uppercase()) + acc, 12)
    }

    fun makeChord(tonic: Int, deg: String, q: String, beat: Double = 0.0, length: Double = 4.0): Chord {
        val r = Math.floorMod(tonic + rootOf(deg), 12)
        return Chord(beat, length, deg, q, r, QUAL.getValue(q).map { (r + it) % 12 }, NOTE_NAMES[r] + SUFFIX.getValue(q))
    }

    fun keyName(tonic: Int, mode: String) = "${NOTE_NAMES[tonic]} " + mapOf("major" to "장조", "minor" to "단조", "gyemyeon" to "계면조").getValue(mode)

    private fun scalePitches(tonic: Int, mode: String, lo: Int, hi: Int): List<Int> {
        val sc = SCALES.getValue(mode)
        return (lo..hi).filter { Math.floorMod(it - tonic, 12) in sc }
    }

    private fun chordAt(bar: List<Chord>, beat: Double): Chord = bar.firstOrNull { it.beat <= beat && beat < it.beat + it.len } ?: bar.last()

    /** 화음 구성음을 [lo, hi] 안에서 앞 화음과 가깝게 쌓는다 */
    private fun voice(ch: Chord, lo: Int, hi: Int, prev: List<Int>? = null, maxN: Int = 4, dropRoot: Boolean = false): List<Int> {
        val pcs = ch.pcs.distinct()
        val tones = (if (dropRoot && pcs.size > 3) pcs.drop(1) else pcs).toMutableList()
        val r = pcs[0]; val fifth = (pcs[0] + 7) % 12
        while (tones.size > maxN) {
            if (fifth in tones) tones.remove(fifth) else if (r in tones) tones.remove(r) else tones.removeAt(tones.size - 1)
        }
        val center = if (!prev.isNullOrEmpty()) Signal.mean(DoubleArray(prev.size) { prev[it].toDouble() }) else (lo + hi) / 2.0
        val out = HashSet<Int>()
        for (pc in tones) {
            val cands = (lo..hi).filter { it % 12 == pc }
            if (cands.isNotEmpty()) out += cands.minBy { abs(it - center) }
        }
        return out.sorted()
    }

    private fun bassPitch(pc: Int, lo: Int) = lo + Math.floorMod(pc - lo, 12)

    // ======================= walk.py =======================
    private const val RUN_CAD = 145.0
    private const val GAP_BREAK_SEC = 600.0

    /** 기록 하나: 구간 표 + 구간별 걸음 세기 + 시작 시각(여러 기록일 때 사이 공백 계산용, 초) */
    class Rec(val segs: List<SegRow>, val amps: List<DoubleArray>, val durationSec: Double, val steps: Int, val startEpoch: Double = 0.0,
              val startClockSec: Double = 0.0)   // 하루 시작부터 초(walkmusic 경로는 시작 시각이 없어 0 = 00:00, 파이썬과 같음)

    class Phrase(val energy: Double, val cadence: Double?, val stop: Double, val run: Double, val steps: Double, val seconds: Double,
                 val ampPts: DoubleArray) {
        var newOuting = false
        var part = 0; var partLabel = ""; var half = 0; var per = 1; var stepFrom = 0; var stepTo = 0; var partSteps = 0
        var contour = DoubleArray(16); var cadRel = 1.0; var pos = 0.0
        var role = ""; var letter = "A"; var level = 0; var variant = 0; var first = false
        var clock = ""                                          // 프레이즈가 시작하는 시각 "HH:MM"(도시 소음 버튼음)
    }

    /** walkmusic 입력(구간 표·걸음) → 새 장르 기록 하나(engine._rec) */
    fun recOf(seg: List<SegRow>, steps: Steps): Rec {
        val bySeg = LinkedHashMap<Int, ArrayList<Double>>()
        for (i in 0 until steps.size) bySeg.getOrPut(steps.seg[i]) { ArrayList() } += steps.amp[i]
        val amps = seg.map { s -> bySeg[s.seg]?.takeIf { it.isNotEmpty() }?.toDoubleArray() ?: doubleArrayOf(if (s.amp != 0.0) s.amp else 1.0) }
        return Rec(seg, amps, seg.maxOfOrNull { it.end } ?: 1.0, seg.sumOf { it.steps })
    }

    fun cadences(recs: List<Rec>): Pair<Double, Double?> {
        var w = 0.0; var r = 0.0; var wr = 0.0; var rr = 0.0
        for (rec in recs) for (s in rec.segs) {
            val c = s.cadence
            if (s.kind == "stop" || c == null || c == 0.0) continue
            if (c >= RUN_CAD) { r += c * s.duration; rr += s.duration } else { w += c * s.duration; wr += s.duration }
        }
        return (if (wr != 0.0) w / wr else 110.0) to (if (rr != 0.0) r / rr else null)
    }

    private fun ampAt(rec: Rec, t: Double): Double {
        val segs = rec.segs
        var i = segs.indexOfFirst { it.start <= t && t < it.end }
        if (i < 0) i = segs.size - 1
        val s = segs[i]
        val a = if (i < rec.amps.size && rec.amps[i].isNotEmpty()) rec.amps[i] else doubleArrayOf(s.amp)
        val f = (t - s.start) / max(s.duration, 1e-6)
        return a[min(a.size - 1, max(0, (f * a.size).toInt()))]
    }

    private class Piece(val ri: Int, val t0: Double, val t1: Double)

    private fun features(recs: List<Rec>, pieces: List<Piece>, nPts: Int = 16): Phrase {
        var tot = 0.0; var e = 0.0; var cad = 0.0; var cadW = 0.0; var stop = 0.0; var run = 0.0; var steps = 0.0
        for (pc in pieces) for (s in recs[pc.ri].segs) {
            val o = min(pc.t1, s.end) - max(pc.t0, s.start)
            if (o <= 0) continue
            tot += o
            e += s.energy * o
            steps += s.steps * o / max(s.duration, 1e-6)
            if (s.kind == "stop") stop += o
            else if (s.cadence != null && s.cadence != 0.0) {
                cad += s.cadence * o; cadW += o
                if (s.cadence >= RUN_CAD) run += o
            }
        }
        var length = 0.0
        for (pc in pieces) length += pc.t1 - pc.t0
        val pts = DoubleArray(nPts)
        for (k in 0 until nPts) {
            var u = (k + 0.5) / nPts * length
            var got: Double? = null
            for (pc in pieces) {
                if (u <= pc.t1 - pc.t0) { got = ampAt(recs[pc.ri], pc.t0 + u); break }
                u -= pc.t1 - pc.t0
            }
            pts[k] = got ?: if (pieces.isNotEmpty()) ampAt(recs[pieces.last().ri], pieces.last().t1 - 1e-3) else 0.0
        }
        tot = max(tot, 1e-6)
        return Phrase(e / tot, if (cadW != 0.0) cad / cadW else null, stop / tot, run / tot, steps, length, pts).also { ph ->
            if (pieces.isNotEmpty()) {
                val sec = recs[pieces[0].ri].startClockSec + pieces[0].t0
                ph.clock = "%02d:%02d".format((sec / 3600).toInt() % 24, ((sec % 3600) / 60).toInt())
            }
        }
    }

    /** 하루를 시간으로 n개의 4마디 프레이즈로 나눈다 */
    fun planTime(recs: List<Rec>, n: Int): List<Phrase> {
        val w = recs.map { sqrt(max(it.durationSec, 1.0)) }
        var wsum = 0.0; for (x in w) wsum += x            // numpy sum(작은 배열은 앞에서부터)
        val share = w.map { it / wsum * n }
        val k = share.map { max(1, floor(it).toInt()) }.toMutableList()
        while (k.sum() < n) { val d = share.indices.maxBy { share[it] - k[it] }; k[d] += 1 }
        while (k.sum() > n) { val d = k.indices.maxBy { k[it] }; k[d] -= 1 }
        val phr = ArrayList<Phrase>()
        for ((ri, r) in recs.withIndex()) {
            val kk = k[ri]; val dur = r.durationSec
            for (j in 0 until kk) {
                val f = features(recs, listOf(Piece(ri, dur * j / kk, dur * (j + 1) / kk)))
                f.newOuting = j == 0 && ri > 0 && r.startEpoch - (recs[ri - 1].startEpoch + recs[ri - 1].durationSec) > GAP_BREAK_SEC
                phr += f
            }
        }
        finish(phr, "time")
        return phr
    }

    private class TL(val ri: Int, val si: Int, val a: Double, val b: Double)

    private fun piecesBySteps(recs: List<Rec>, tl: List<TL>, k0: Double, k1: Double): List<Piece> {
        val pieces = ArrayList<Piece>()
        for (x in tl) {
            val lo = max(x.a, k0); val hi = min(x.b, k1)
            if (hi <= lo || x.b <= x.a) continue
            val s = recs[x.ri].segs[x.si]
            pieces += Piece(x.ri, s.start + (lo - x.a) / (x.b - x.a) * s.duration, s.start + (hi - x.a) / (x.b - x.a) * s.duration)
        }
        val merged = ArrayList<Piece>()
        for (p in pieces) {
            val l = merged.lastOrNull()
            if (l != null && l.ri == p.ri && abs(l.t1 - p.t0) < 1e-6) merged[merged.size - 1] = Piece(p.ri, l.t0, p.t1) else merged += p
        }
        return merged
    }

    /** 파트 하나 = barsPerPart 마디 = 걸음 stepsPerPart 개. 파트는 V → P → C 순서로 돈다 */
    fun planFixed(recs: List<Rec>, stepsPerPart: Int = 400, barsPerPart: Int = 8): List<Phrase> {
        require(barsPerPart % 4 == 0) { "파트 마디 수는 4의 배수여야 합니다" }
        val tl = ArrayList<TL>(); var kk = 0.0
        for ((ri, r) in recs.withIndex()) for ((si, s) in r.segs.withIndex()) { tl += TL(ri, si, kk, kk + s.steps); kk += s.steps }
        val total = kk
        val nParts = max(1, ceil(total / stepsPerPart).toInt())
        val per = barsPerPart / 4
        val order = listOf("V", "P", "C")
        val phr = ArrayList<Phrase>()
        for (k in 0 until nParts) {
            val k0 = (k * stepsPerPart).toDouble(); val k1 = min(total, ((k + 1) * stepsPerPart).toDouble())
            for (h in 0 until per) {
                val a = k0 + (k1 - k0) * h / per; val b = k0 + (k1 - k0) * (h + 1) / per
                val f = features(recs, piecesBySteps(recs, tl, a, b))
                f.part = k; f.partLabel = order[k % order.size]; f.half = h; f.per = per
                f.stepFrom = Math.rint(a).toInt(); f.stepTo = Math.rint(b).toInt(); f.partSteps = Math.rint(k1 - k0).toInt()
                phr += f
            }
        }
        finish(phr, "fixed")
        return phr
    }

    private fun finish(phr: List<Phrase>, mode: String) {
        val n = phr.size
        val walk = phr.filter { it.cadence != null && it.cadence != 0.0 && it.run < 0.5 }.map { it.cadence!! }
        val base = if (walk.isNotEmpty()) Signal.median(walk.toDoubleArray()) else 110.0
        val allamp = phr.flatMap { it.ampPts.toList() }.toDoubleArray()
        val glo = Signal.nanPercentile(allamp, 5.0); val ghi = Signal.nanPercentile(allamp, 95.0)
        for ((i, p) in phr.withIndex()) {
            val a = p.ampPts
            val amin = a.min(); val ptp = a.max() - amin
            val c = DoubleArray(a.size) { 0.5 * ((a[it] - glo) / max(ghi - glo, 1e-6)).coerceIn(0.0, 1.0) + 0.5 * ((a[it] - amin) / max(ptp, 1e-6)) }
            val pad = DoubleArray(c.size + 2) { c[(it - 1).coerceIn(0, c.size - 1)] }
            p.contour = DoubleArray(c.size) { Signal.pyRound(0.0 + pad[it] * 0.25 + pad[it + 1] * 0.5 + pad[it + 2] * 0.25, 3) }
            p.cadRel = (p.cadence?.takeIf { it != 0.0 } ?: base) / base
            p.pos = i.toDouble() / max(1, n - 1)
        }
        val score = phr.map { it.energy + 0.3 * it.pos + 0.6 * it.run }
        val sortedIdx = score.indices.sortedBy { score[it] }
        val rankOf = IntArray(n); sortedIdx.forEachIndexed { r, i -> rankOf[i] = r }
        val seen = HashMap<String, Int>()
        var prevRole: String? = null
        for ((i, p) in phr.withIndex()) {
            val r = rankOf[i].toDouble() / max(1, n - 1)
            var role: String; val letter: String; var lv: Int
            if (mode == "time") {
                lv = 1 + Math.rint(r * 3).toInt()
                if (i == 0) { role = "intro"; lv = 1 }
                else if (i == n - 1 && n > 2 && p.run <= 0.3) { role = "outro"; lv = 1 }
                else if (p.run > 0.3) { role = "peak"; lv = 4 }
                else if (p.stop > 0.3 || p.newOuting) { role = "break"; lv = 0 }
                else if (lv == 4) role = "peak"
                else role = "main"
                letter = mapOf("peak" to "B", "break" to "C")[role] ?: "A"
                p.variant = seen[letter] ?: 0
                seen[letter] = p.variant + 1
                p.first = role != prevRole
            } else {
                val lab = p.partLabel
                if (lab == "V") { role = "verse"; letter = "A"; lv = if (r < 0.5) 1 else 2 }
                else if (lab == "P") { role = "pre"; letter = "P"; lv = if (r < 0.5) 2 else 3; if (p.half == p.per - 1) lv = min(3, lv + 1) }
                else { role = "chorus"; letter = "B"; lv = if (r >= 0.4 || p.run > 0.3) 4 else 3 }
                if (i == 0) lv = 1
                p.variant = (seen[lab] ?: 0) * p.per + p.half
                if (p.half == p.per - 1) seen[lab] = (seen[lab] ?: 0) + 1
                p.first = p.half == 0
            }
            p.role = role; p.letter = letter; p.level = lv
            prevRole = role
        }
    }

    // ======================= song.py Song =======================
    class Hit(val t: Double, val kind: String, val vel: Double, val pan: Double)
    class Track(val name: String, val program: Int, val stem: String, val drum: Boolean) {
        val notes = ArrayList<Note>()
        val bends = ArrayList<Bend>()
        val bendsRaw = ArrayList<Pair<Double, Double>>()
    }

    /** 박(beat) 단위로 음을 담는다. 마디 = 4박. 마디마다 템포를 바꿀 수 있다 */
    class NgSong(val genre: String, bpm: Int, val tonic: Int, val mode: String, val seed: Long, jitterMs: Double) {
        val bpm = bpm.toDouble()
        val rng = NpRandom(seed)
        private val jitter = jitterMs / 1000.0
        val tracks = LinkedHashMap<String, Track>()
        var endBeat = 0.0
        var barBpm: List<Double>? = null
        private var barT: DoubleArray? = null
        val hits = ArrayList<Hit>()
        var tail = 3.0
        var filters: Map<String, List<Pair<Double, Double>>> = emptyMap()
        var filterBand: Pair<Int, Int>? = null
        var sections: List<String>? = null
        var tempoNote: String? = null; var introNote: String? = null; var soloNote: String? = null
        var windFrom: Double? = null
        var phrases: List<Phrase> = emptyList()
        var chords: List<List<Chord>> = emptyList()
        var formName = ""
        var daySteps = 0
        val sampled = HashSet<String>()                         // 국악 녹음 샘플러로 연주하는 트랙(FluidSynth에서 뺀다)
        var mix: NgMix.Mix? = null

        fun setBarTempos(bpms: List<Double>) {
            barBpm = bpms
            val t = DoubleArray(bpms.size + 1)
            var acc = 0.0
            for (i in bpms.indices) { acc += 4 * 60.0 / bpms[i]; t[i + 1] = acc }
            barT = t
        }

        fun sec(beat: Double): Double {
            val bb = barBpm ?: return beat * 60.0 / bpm
            val bt = barT!!
            val bar = floor(beat / 4).toInt()
            if (bar >= bb.size) return bt.last() + (beat - 4 * bb.size) * 60.0 / bb.last()
            return bt[bar] + (beat - 4 * bar) * 60.0 / bb[bar]
        }
        fun sec(beat: Int) = sec(beat.toDouble())

        fun track(name: String, program: Int, stem: String = "music", drum: Boolean = false) { tracks[name] = Track(name, program, stem, drum) }

        fun note(name: String, pitch: Int, beat: Double, dur: Double, vel: Double): Note {
            val t = tracks.getValue(name)
            val j = rng.normal(0.0, jitter * (if (t.drum) 0.4 else 1.0))
            val s = max(0.0, sec(beat) + j)
            val e = max(s + 0.04, sec(beat + max(dur, 0.05)) + j)
            val v = (vel + rng.normal(0.0, 4.0)).coerceIn(1.0, 127.0).toInt()
            val n = Note(pitch, v, s, e)
            t.notes += n
            endBeat = max(endBeat, beat + dur)
            return n
        }
        fun note(name: String, pitch: Int, beat: Number, dur: Number, vel: Number) = note(name, pitch, beat.toDouble(), dur.toDouble(), vel.toDouble())

        /** 피치 벤드(반음 단위, 기본 범위 ±2반음) */
        fun bend(name: String, tSec: Double, semis: Double) {
            val v = (semis / 2.0 * 8191).coerceIn(-8192.0, 8191.0).toInt()
            tracks.getValue(name).bends += Bend(v, max(0.0, tSec))
            tracks.getValue(name).bendsRaw += max(0.0, tSec) to semis
        }

        fun hit(kind: String, beat: Double, vel: Double, pan: Double = 0.0) {
            hits += Hit(max(0.0, sec(beat) + rng.normal(0.0, jitter * 0.5)), kind, vel, pan)
            endBeat = max(endBeat, beat + 0.25)
        }
        fun hit(kind: String, beat: Number, vel: Number) = hit(kind, beat.toDouble(), vel.toDouble())

        fun endSec() = sec(endBeat)

        /** MIDI에 들어갈 악기들(song.pretty): 음은 시작 순, 벤드는 시각 순, 끝에 서스테인 끄기 */
        fun insts(): List<Inst> {
            val tailT = endSec() + tail
            return tracks.values.filter { it.notes.isNotEmpty() }.map { t ->
                Inst(t.name, t.program, t.drum).also { ins ->
                    ins.notes += t.notes.sortedBy { it.start }
                    ins.bends += t.bends.sortedBy { it.time }
                    ins.controls += Control(64, 0, tailT)
                }
            }
        }

        fun midiBytes() = MidiWriter.bytesConstant(insts(), bpm)
        /** 묶음(stem) 하나만, 샘플러 트랙은 빼고(song.pretty(stem, skip)) */
        fun stemMidi(stem: String): ByteArray = MidiWriter.bytesConstant(insts().filter { tracks.getValue(it.name).stem == stem && it.name !in sampled }, bpm)
        val stems get() = tracks.values.filter { it.notes.isNotEmpty() && it.name !in sampled }.map { it.stem }.toSortedSet().toList()
        fun kicks() = tracks["drums"]?.notes?.filter { it.pitch == 35 || it.pitch == 36 }?.map { it.start } ?: emptyList()
    }

    // ======================= styles.py =======================
    private const val KICK = 36; private const val RIM = 37; private const val SNARE = 38; private const val CLAP = 39
    private const val CH = 42; private const val OH = 46; private const val CRASH = 49; private const val RIDE = 51

    private class Ch(val deg: String, val q: String)
    private fun c(deg: String, q: String) = listOf(Ch(deg, q))
    private fun split(vararg items: Ch) = items.toList()
    private fun ch(deg: String, q: String) = Ch(deg, q)

    /** 진행: 마디마다 화음 목록(한 마디에 둘이면 반씩) */
    private class GenreProg(val mode: String, val end: Ch, val pools: Map<String, List<List<List<Ch>>>>)

    private val PROGS: Map<String, GenreProg> = mapOf(
        "ambient" to GenreProg("major", ch("I", "maj9"), mapOf(
            "A" to listOf(listOf(c("I", "maj9"), c("IV", "maj9"), c("vi", "m9"), c("V", "7sus")),
                listOf(c("I", "maj9"), c("iii", "m7"), c("IV", "maj9"), c("iv", "m6")),
                listOf(c("vi", "m9"), c("IV", "maj9"), c("I", "maj9"), c("V", "sus2"))),
            "P" to listOf(listOf(c("ii", "m9"), c("iii", "m7"), c("IV", "maj9"), c("V", "7sus")),
                listOf(c("IV", "maj9"), c("V", "sus2"), c("vi", "m9"), c("V", "7sus"))),
            "B" to listOf(listOf(c("IV", "maj9"), c("V", "sus2"), c("iii", "m7"), c("vi", "m9")),
                listOf(c("IV", "maj9"), c("I", "maj9"), c("ii", "m9"), c("V", "7sus")),
                listOf(c("bVI", "maj9"), c("bVII", "add9"), c("I", "maj9"), c("I", "maj9"))),
            "C" to listOf(listOf(c("IV", "maj9"), c("IV", "maj9"), c("I", "maj9"), c("I", "maj9"))))),
        "citypop" to GenreProg("minor", ch("i", "m9"), mapOf(
            "A" to listOf(listOf(c("i", "m9"), c("bVI", "maj7"), c("bVII", "add9"), c("v", "m7")),
                listOf(c("i", "m9"), c("iv", "m9"), c("bVII", "9"), c("bIII", "maj7")),
                listOf(c("bVI", "maj7"), c("bVII", "add9"), c("i", "m9"), split(ch("iv", "m9"), ch("v", "m7")))),
            "P" to listOf(listOf(c("iv", "m9"), c("v", "m7"), c("bVI", "maj7"), c("bVII", "7sus")),
                listOf(c("bIII", "maj7"), c("bVI", "maj7"), c("iv", "m9"), c("bVII", "9"))),
            "B" to listOf(listOf(c("bVI", "maj9"), c("bVII", "add9"), c("v", "m7"), c("i", "m9")),
                listOf(c("iv", "m9"), c("bVII", "9"), c("bIII", "maj7"), c("bVI", "maj7")),
                listOf(c("bVI", "maj7"), c("v", "m7"), c("iv", "m9"), split(ch("bVII", "add9"), ch("bVII", "9")))),
            "C" to listOf(listOf(c("bVI", "maj7"), c("bVI", "maj7"), c("iv", "m9"), c("iv", "m9")),
                listOf(c("i", "m9"), c("i", "m9"), c("bVII", "7sus"), c("bVII", "9"))))),
        "pungak" to GenreProg("gyemyeon", ch("i", "m"), mapOf("A" to listOf(List(4) { c("i", "m") }))),
        "bossa" to GenreProg("major", ch("I", "69"), mapOf(
            "A" to listOf(listOf(c("I", "maj7"), c("vi", "m7"), c("ii", "m7"), c("V", "7")),
                listOf(c("iii", "m7"), c("VI", "7"), c("ii", "m9"), c("bII", "7")),
                listOf(c("I", "maj7"), c("IV", "maj7"), c("iii", "m7"), c("VI", "7"))),
            "P" to listOf(listOf(c("ii", "m7"), c("V", "7"), c("iii", "m7"), c("VI", "7")),
                listOf(c("IV", "maj7"), c("iv", "m6"), c("iii", "m7"), c("VI", "7"))),
            "B" to listOf(listOf(c("IV", "maj7"), c("iv", "m6"), c("iii", "m7"), c("VI", "7")),
                listOf(c("ii", "m9"), c("V", "13"), c("I", "69"), c("VI", "7")),
                listOf(c("II", "7"), c("II", "7"), c("ii", "m7"), c("V", "7"))),
            "C" to listOf(listOf(c("I", "maj7"), c("I", "maj7"), c("ii", "m7"), c("V", "7"))))),
        "dnb" to GenreProg("minor", ch("i", "m9"), mapOf(
            "A" to listOf(listOf(c("i", "m9"), c("bVI", "maj7"), c("iv", "m9"), c("v", "m7")),
                listOf(c("i", "m9"), c("bIII", "maj7"), c("bVI", "maj9"), c("bVII", "add9")),
                listOf(c("iv", "m9"), c("i", "m9"), c("bVI", "maj7"), c("bVII", "7sus"))),
            "P" to listOf(listOf(c("bVI", "maj9"), c("bVII", "add9"), c("i", "m9"), c("v", "m7")),
                listOf(c("iv", "m9"), c("bVI", "maj7"), c("bVII", "add9"), c("bVII", "7sus"))),
            "B" to listOf(listOf(c("bVI", "maj9"), c("bVII", "add9"), c("i", "m9"), c("i", "m9")),
                listOf(c("iv", "m9"), c("bVII", "add9"), c("bIII", "maj9"), c("bVI", "maj7")),
                listOf(c("bVI", "maj7"), c("v", "m7"), c("iv", "m9"), c("bVII", "add9"))),
            "C" to listOf(listOf(c("bVI", "maj9"), c("bVI", "maj9"), c("iv", "m9"), c("iv", "m9"))))),
    )
    private val JITTER_MS = mapOf("ambient" to 14.0, "citypop" to 3.0, "bossa" to 8.0, "dnb" to 2.0, "pungak" to 9.0)

    fun bpmFor(genre: String, walkCad: Double, runCad: Double?): Int {
        fun clamp(v: Double, a: Int, b: Int) = Math.rint(min(b.toDouble(), max(a.toDouble(), v))).toInt()
        return when (genre) {
            "ambient" -> clamp(walkCad * 0.6, 62, 76)
            "citypop" -> clamp(walkCad, 110, 120)
            "pungak" -> clamp(walkCad * 0.85, 84, 108)
            "bossa" -> clamp(walkCad * 1.1, 118, 134)
            else -> if (runCad != null && runCad != 0.0) clamp(runCad, 168, 176) else 174
        }
    }

    private fun barChords(phr: List<Phrase>, genre: String, tonic: Int): MutableList<List<Chord>> {
        val prog = PROGS.getValue(genre)
        val bars = ArrayList<List<Chord>>()
        for (p in phr) {
            val pool = prog.pools[p.letter] ?: prog.pools.getValue("A")
            for (items in pool[p.variant % pool.size]) {
                val span = 4.0 / items.size
                bars += items.mapIndexed { k, it -> makeChord(tonic, it.deg, it.q, k * span, span) }
            }
        }
        bars[bars.size - 1] = listOf(makeChord(tonic, prog.end.deg, prog.end.q))
        return bars
    }

    private class MNote(val pitch: Int, val beat: Double, val dur: Double, val vel: Double)
    private fun cells(vararg cs: List<Pair<Int, Int>>) = cs.toList()

    /** 한 프레이즈(4마디) 멜로디: 높낮이는 걸음 세기 곡선, 센박은 화음 구성음, 큰 도약은 줄인다 */
    private fun melody(S: NgSong, track: String?, p: Phrase, bar0: Int, bars: List<List<Chord>>, lo: Int, hi: Int,
                       cells: List<List<Pair<Int, Int>>>, rng: NpRandom, vel: Int = 85, density: Double = 0.5,
                       ending: Boolean = false, emit: Boolean = true): List<MNote> {
        val sc = scalePitches(S.tonic, S.mode, lo, hi)
        val order = cells.indices.sortedBy { cells[it].size }
        var prev: Int? = null
        val out = ArrayList<MNote>()
        for (b in 0 until 4) {
            val bi = bar0 + b
            val cell: List<Pair<Int, Int>> = if (b == 3 && ending) listOf(0 to 16)
            else if (b == 3) { if (rng.random() < 0.5) listOf(0 to 6, 8 to 8) else listOf(0 to 4, 4 to 12) }
            else {
                val k = Math.rint(density * (order.size - 1) + rng.normal(0.0, 0.7)).coerceIn(0.0, (order.size - 1).toDouble()).toInt()
                cells[order[k]]
            }
            for ((st, ln) in cell) {
                val beat = st / 4.0
                val chd = chordAt(bars[bi], beat)
                val cc = p.contour[min(15, b * 4 + beat.toInt())]
                var target = lo + 3 + cc * (hi - lo - 6)
                if (prev != null) target = prev + (target - prev).coerceIn(-5.0, 5.0)
                val strong = st % 8 == 0 || ln >= 6 || b == 3
                val cand = if (strong) (lo..hi).filter { it % 12 in chd.pcs } else sc
                var pitch = cand.minBy { abs(it - target) + 0.3 * rng.random() }
                if (pitch == prev && rng.random() < 0.6) {
                    val near = cand.sortedBy { abs(it - pitch) }
                    pitch = if (near.size > 1) near[1] else pitch
                }
                val nt = MNote(pitch, bi * 4 + beat, ln / 4.0 * 0.92, (vel + (if (st % 8 == 0) 8 else 0)).toDouble())
                out += nt
                if (emit) S.note(track!!, nt.pitch, nt.beat, nt.dur, nt.vel)
                prev = pitch
            }
        }
        return out
    }

    private fun bassLine(S: NgSong, track: String, bars: List<List<Chord>>, bi: Int, pat: List<Triple<Int, Int, String>>, lo: Int, vel: Int) {
        val nxt = if (bi + 1 < bars.size) bars[bi + 1][0].root else bars[bi][0].root
        for ((st, ln, kind) in pat) {
            val chd = chordAt(bars[bi], st / 4.0)
            val r = bassPitch(chd.root, lo)
            val pitch = when (kind) { "R" -> r; "O" -> r + 12; "5" -> r + 7; "5L" -> if (r - 5 >= lo - 3) r - 5 else r + 7; else -> bassPitch(nxt, lo) - 1 }
            S.note(track, pitch, bi * 4 + st / 4.0, ln / 4.0 * 0.9, vel.toDouble())
        }
    }

    private fun pad(S: NgSong, track: String, bars: List<List<Chord>>, bi: Int, lo: Int, hi: Int, prev: MutableMap<String, List<Int>>,
                    vel: Number, maxN: Int = 4) {
        var v = prev[track]
        for (cd in bars[bi]) {
            v = voice(cd, lo, hi, v, maxN)
            for (x in v) S.note(track, x, bi * 4 + cd.beat, cd.len * 0.98, vel.toDouble())
        }
        prev[track] = v!!
    }

    private fun stabs(S: NgSong, track: String, bars: List<List<Chord>>, bi: Int, pat: List<Pair<Int, Int>>, lo: Int, hi: Int,
                      prev: MutableMap<String, List<Int>>, vel: Int, maxN: Int = 4, gate: Double = 0.8, dropRoot: Boolean = false) {
        for ((st, ln) in pat) {
            val cd = chordAt(bars[bi], st / 4.0)
            val v = voice(cd, lo, hi, prev[track], maxN, dropRoot)
            prev[track] = v
            for (x in v) S.note(track, x, bi * 4 + st / 4.0, ln / 4.0 * gate, vel.toDouble())
        }
    }

    private fun dens(p: Phrase) = (0.25 + 0.15 * p.level + 0.6 * (p.cadRel - 1.0)).coerceIn(0.05, 0.95)

    // ---------------- 앰비언트 피아노 ----------------
    private fun ambient(S: NgSong, phr: List<Phrase>, bars: MutableList<List<Chord>>, rng: NpRandom) {
        S.track("piano", 0); S.track("low", 0, "bass"); S.track("pad", 89); S.track("strings", 49); S.track("bell", 8)
        val prev = HashMap<String, List<Int>>()
        for ((i, p) in phr.withIndex()) {
            val L = p.level; val b0 = i * 4
            val nArp = listOf(1, 2, 4, 6, 8)[L] + (if (p.cadRel > 1.05 && L >= 2) 2 else 0)
            for (b in 0 until 4) {
                val bi = b0 + b; val base = bi * 4
                pad(S, "pad", bars, bi, 48, 67, prev, 48 + 4 * L)
                if (L >= 3) pad(S, "strings", bars, bi, 55, 74, prev, 40 + 5 * (L - 3))
                if (L >= 2) S.note("low", bassPitch(bars[bi][0].root, 36), base, 3.9, 72)
                val v = voice(bars[bi][0], 55, 79, prev["arp"], 5)
                prev["arp"] = v
                val seq = if (v.size > 2) v + (v.size - 2 downTo 1).map { v[it] } else v
                for (k in 0 until min(nArp, 8)) {
                    val st = Math.rint(k * 16.0 / nArp).toInt()
                    val chd = chordAt(bars[bi], st / 4.0)
                    var x = seq[(k + b) % seq.size]
                    if (x % 12 !in chd.pcs) { val x0 = x; x = voice(chd, 55, 79, v, 5).minBy { abs(it - x0) } }
                    S.note("piano", x, base + st / 4.0, 2.5, 52 + 4 * L + (if (k == 0) 6 else 0))
                }
                if (L == 4) for (k in 0 until 2) {
                    val cd = chordAt(bars[bi], 2.0 * k)
                    val x = rng.choice((84 until 97).filter { it % 12 in cd.pcs })
                    S.note("bell", x, base + 2 * k + 0.5, 1.5, 40)
                }
            }
            if (L >= 2 || L == 0)
                melody(S, "piano", p, b0, bars, 72, 91, cells(listOf(0 to 8, 8 to 8), listOf(0 to 12, 12 to 4), listOf(4 to 12),
                    listOf(0 to 6, 6 to 6, 12 to 4), listOf(0 to 4, 4 to 4, 8 to 8)),
                    rng, vel = 66, density = dens(p) * 0.7, ending = i == phr.size - 1)
        }
    }

    // ---------------- 밤 시티팝 ----------------
    private class CpCh(val deg: String, val q: String, val up: Int)
    private fun cp(vararg x: Triple<String, String, Int>) = x.map { CpCh(it.first, it.second, it.third) }
    private val CP_VAMP = listOf(cp(Triple("i", "m9", 0), Triple("i", "m9", 2), Triple("i", "m9", 0), Triple("iv", "m9", 0)),
        cp(Triple("i", "m9", 0), Triple("i", "m9", 2), Triple("i", "m9", 0), Triple("v", "m9", 0)))
    private val CP_LIFT = listOf(cp(Triple("i", "m9", 0), Triple("i", "m9", 2), Triple("bVI", "maj7", 0), Triple("bVII", "9", 0)))
    private val CP_BREAK = listOf(cp(Triple("iv", "m9", 0), Triple("bVII", "9", 0), Triple("bIII", "maj7", 0), Triple("bVI", "maj7", 0)),
        cp(Triple("iv", "m9", 0), Triple("v", "m7", 0), Triple("bVI", "maj7", 0), Triple("IV", "7", 0)))
    private val CP_BASS = listOf(
        listOf(Triple(0, 2, "R"), Triple(2, 1, "O"), Triple(3, 1, "R"), Triple(7, 2, "R"), Triple(10, 1, "O"), Triple(12, 2, "R"), Triple(14, 1, "5")),
        listOf(Triple(0, 2, "R"), Triple(2, 1, "O"), Triple(7, 2, "R"), Triple(10, 2, "O"), Triple(12, 3, "R")),
        listOf(Triple(0, 1, "R"), Triple(2, 2, "O"), Triple(3, 1, "R"), Triple(7, 1, "R"), Triple(8, 1, "O"), Triple(10, 1, "R"), Triple(12, 2, "R"), Triple(15, 1, "O")))
    private val CP_KEYS = listOf(listOf(0 to 3, 3 to 3, 8 to 2, 11 to 3), listOf(2 to 2, 6 to 2, 10 to 2, 14 to 2), listOf(0 to 2, 3 to 3, 6 to 2, 10 to 4))
    private const val CP_SWING = 0.022
    private val CP_STATE_KO = mapOf("atmos" to "도입", "filtered" to "필터 그루브", "drop" to "본 구간", "groove" to "그루브", "break" to "브레이크다운")

    private fun cpStates(phr: List<Phrase>): List<String> {
        val out = ArrayList<String>(); var dropped = false
        for ((i, p) in phr.withIndex()) {
            val L = p.level
            val s = if (i == 0) "atmos" else if (L >= 3) "drop" else if (!dropped) "filtered" else if (L <= 1) "break" else "groove"
            dropped = dropped || s == "drop"
            out += s
        }
        return out
    }

    private fun cpBass(S: NgSong, bars: List<List<Chord>>, bi: Int, pat: List<Triple<Int, Int, String>>, vel: Int) {
        for ((st, ln, kind) in pat) {
            val chd = chordAt(bars[bi], st / 4.0)
            val r = bassPitch(chd.bass ?: chd.root, 28)
            S.note("bass", when (kind) { "R" -> r; "O" -> r + 12; else -> r + 7 }, bi * 4 + st / 4.0, ln / 4.0 * 0.9,
                (vel - (if (st % 4 != 0) 14 else 0)).toDouble())
        }
    }

    private fun chop(S: NgSong, track: String, notes: List<MNote>, rng: NpRandom) {
        for (n in notes) {
            if (n.dur >= 0.7 && rng.random() < 0.65) {
                S.note(track, n.pitch, n.beat, 0.17, n.vel)
                S.note(track, n.pitch, n.beat + 0.25, 0.17, n.vel - 10)
                S.note(track, n.pitch, n.beat + 0.5, n.dur - 0.5, n.vel - 4)
            } else S.note(track, n.pitch, n.beat, min(n.dur, 0.42), n.vel)
        }
    }

    private fun citypop(S: NgSong, phr: List<Phrase>, bars: MutableList<List<Chord>>, rng: NpRandom) {
        S.track("drums", 0, "drums", drum = true); S.track("bass", 38, "bass"); S.track("keys", 4); S.track("gtr", 27)
        S.track("pizz", 45); S.track("pad", 89); S.track("strings", 50); S.track("vox", 53); S.track("lead", 81)
        S.track("bari", 67); S.track("celesta", 8); S.track("fx", 98)
        S.tail = 7.0
        S.filterBand = 320 to 1700
        val states = cpStates(phr)
        S.sections = states.map { CP_STATE_KO.getValue(it) }
        for ((i, p) in phr.withIndex()) {
            val s = states[i]
            val pool = if (s == "break") CP_BREAK else if (p.level >= 4) CP_LIFT + CP_VAMP else CP_VAMP
            for ((b, x) in pool[i % pool.size].withIndex()) {
                val cd = makeChord(S.tonic, x.deg, x.q)
                if (x.up != 0) { cd.bass = (cd.root + x.up) % 12; cd.name += "/" + NOTE_NAMES[cd.bass!!] }
                bars[i * 4 + b] = listOf(cd)
            }
        }
        bars[bars.size - 1] = listOf(makeChord(S.tonic, "i", "m9"))
        val cells = cells(listOf(0 to 2, 2 to 2, 4 to 4, 10 to 2, 12 to 4), listOf(2 to 2, 4 to 2, 6 to 4, 12 to 2, 14 to 2),
            listOf(0 to 3, 3 to 3, 6 to 2, 8 to 6), listOf(0 to 4, 6 to 2, 8 to 8), listOf(0 to 2, 2 to 2, 4 to 2, 6 to 2, 8 to 4, 12 to 4))
        val prev = HashMap<String, List<Int>>()
        val filt = ArrayList<Pair<Double, Double>>()
        for ((i, p) in phr.withIndex()) {
            val s = states[i]; val L = p.level; val b0 = i * 4
            val nxt = states.getOrNull(i + 1)
            val t0 = S.sec(b0 * 4); val tLast = S.sec((b0 + 3) * 4); val t1 = S.sec((b0 + 4) * 4) - 0.01
            when (s) {
                "atmos" -> { filt += t0 to 0.7; filt += tLast to 0.7; filt += t1 to (if (nxt == "filtered") 0.7 else 0.0) }
                "filtered" -> { filt += t0 to 1.0; filt += tLast to 1.0; filt += t1 to (if (nxt == "drop") 0.0 else 1.0) }
                else -> { filt += t0 to 0.0; filt += t1 to 0.0 }
            }
            val build = nxt == "drop" && (s == "break" || s == "groove")
            val firstDrop = s == "drop" && (i == 0 || states[i - 1] != "drop")
            val kp = CP_KEYS[(i + p.variant) % CP_KEYS.size]
            for (b in 0 until 4) {
                val bi = b0 + b; val base = bi * 4
                if (firstDrop && b == 0) S.note("drums", CRASH, base, 1, 90)
                if (s == "filtered" || s == "drop" || s == "groove") {
                    for (q in 0 until 4) S.note("drums", KICK, base + q, 0.25, 110)
                    for (q in listOf(1, 3)) S.note("drums", CLAP, base + q, 0.25, 94)
                    for (st in 0 until 16) {
                        val tt = base + st / 4.0 + (if (st % 2 != 0) CP_SWING else 0.0)
                        if (st % 4 == 2) {
                            if (s == "drop") S.note("drums", OH, tt, 0.4, if (st == 2 || st == 10) 82 else 70)
                            else S.note("drums", CH, tt, 0.1, 74)
                        } else if (st % 2 != 0) S.note("drums", CH, tt, 0.08, 34)
                        else if (s != "filtered") S.note("drums", CH, tt, 0.08, 46)
                    }
                    cpBass(S, bars, bi, CP_BASS[(i + b / 2 + p.variant) % CP_BASS.size], 100)
                } else if (s == "break") {
                    for (st in 0 until 16 step (if (build && b >= 2) 1 else 2)) {
                        if (!build && st % 4 != 2) continue
                        val k = (b * 16 + st) / 64.0
                        S.note("drums", CH, base + st / 4.0 + (if (st % 2 != 0) CP_SWING else 0.0), 0.08, if (build) 18 + 86 * k else 36.0)
                    }
                }
                if (s == "atmos" || s == "break") pad(S, "keys", bars, bi, 55, 76, prev, 60)
                else stabs(S, "keys", bars, bi, kp, 55, 76, prev, 74, gate = 0.9)
                pad(S, "pad", bars, bi, 50, 69, prev, if (s == "atmos" || s == "break") 62 else 50)
                if (s == "break" || (s == "drop" && L >= 4)) pad(S, "strings", bars, bi, 60, 84, prev, if (s == "break") 46 else 52)
                if (s == "drop" || s == "groove") {
                    for ((st, v) in listOf(2 to 60, 3 to 34, 6 to 60, 10 to 60, 11 to 34, 14 to 60)) {
                        val cd = chordAt(bars[bi], st / 4.0)
                        for (x in voice(cd, 62, 81, prev["gtr"], 3, dropRoot = true))
                            S.note("gtr", x, base + st / 4.0 + (if (st % 2 != 0) CP_SWING else 0.0), 0.09, v)
                    }
                }
                if (s == "groove" || s == "break") {
                    val v = voice(bars[bi][0], 67, 86, prev["pizz"], 4)
                    prev["pizz"] = v
                    for ((k, st) in listOf(2, 6, 10, 14).withIndex()) S.note("pizz", v[k % v.size], base + st / 4.0, 0.25, 52)
                }
                if (s == "drop" && L >= 4) for (k in 0 until 2) {
                    val cd = chordAt(bars[bi], 2.0 * k)
                    val x = rng.choice((84 until 97).filter { it % 12 in cd.pcs })
                    S.note("celesta", x, base + 2 * k + 1.5, 0.5, 50)
                }
                if (s == "groove" && b % 2 == 1) {
                    val r = bassPitch(bars[bi][0].root, 40)
                    S.note("bari", r, base + 1.5, 0.4, 80)
                    S.note("bari", if (r + 7 <= 60) r + 7 else r - 5, base + 3.5, 0.4, 76)
                }
            }
            if (firstDrop) {
                val cd = bars[b0][0]
                S.note("fx", (79 until 92).filter { it % 12 in cd.pcs }.minOrNull() ?: 84, b0 * 4, 3.5, 52)
            }
            if (s == "atmos" || s == "drop" || s == "break") {
                val d = when (s) { "atmos" -> 0.15; "break" -> dens(p) * 0.6; else -> dens(p) }
                val mel = melody(S, null, p, b0, bars, 62, 81, cells, rng, vel = 80, density = d, emit = false, ending = i == phr.size - 1)
                chop(S, "vox", mel, rng)
                if (s == "drop" && L >= 4) for (n in mel) S.note("lead", if (n.pitch + 12 <= 93) n.pitch + 12 else n.pitch, n.beat, n.dur, n.vel - 12)
            }
        }
        S.filters = mapOf("drums" to filt, "bass" to filt, "music" to filt)
    }

    // ---------------- 보사노바 ----------------
    private fun bossa(S: NgSong, phr: List<Phrase>, bars: MutableList<List<Chord>>, rng: NpRandom) {
        S.track("drums", 0, "drums", drum = true); S.track("bass", 32, "bass"); S.track("guitar", 24); S.track("strings", 48); S.track("flute", 73)
        val comps = listOf(listOf(0, 3, 6, 10, 13) to listOf(2, 6, 10, 13), listOf(0, 3, 6, 10, 12) to listOf(3, 6, 10, 14),
            listOf(0, 4, 6, 10, 13) to listOf(0, 3, 6, 10))
        val clave = listOf(0, 3, 6, 10, 13) to listOf(2, 6, 10)
        val prev = HashMap<String, List<Int>>()
        for ((i, p) in phr.withIndex()) {
            val L = p.level; val b0 = i * 4
            val comp = comps[(i + p.variant) % comps.size]
            for (b in 0 until 4) {
                val bi = b0 + b; val base = bi * 4
                val c0 = bars[bi][0]
                val r = bassPitch(c0.root, 40)
                S.note("guitar", r, base, 1.4, 62)
                S.note("guitar", if (r + 7 <= 52) r + 7 else r - 5, base + 2, 1.4, 58)
                for (st in (if (b % 2 == 0) comp.first else comp.second)) {
                    val cd = chordAt(bars[bi], st / 4.0)
                    val v = voice(cd, 52, 69, prev["gtr"], 4, dropRoot = true)
                    prev["gtr"] = v
                    for (x in v) S.note("guitar", x, base + st / 4.0, 0.45, 64)
                }
                if (L >= 1) bassLine(S, "bass", bars, bi, listOf(Triple(0, 6, "R"), Triple(6, 2, "R"), Triple(8, 6, "5L"), Triple(14, 2, "5L")), 28, 92)
                if (L >= 2) {
                    for (st in (if (b % 2 == 0) clave.first else clave.second)) S.note("drums", RIM, base + st / 4.0, 0.2, 72)
                    for ((st, v) in listOf(0 to 62, 6 to 44, 8 to 58, 14 to 44)) S.note("drums", KICK, base + st / 4.0, 0.25, v)
                }
                if (L == 3) for (st in 0 until 16 step 2) S.note("drums", CH, base + st / 4.0, 0.1, if (st % 4 == 0) 52 else 38)
                if (L >= 4) for (st in 0 until 16 step 2) S.note("drums", RIDE, base + st / 4.0, 0.3, if (st % 4 == 0) 54 else 40)
                if (L >= 3) pad(S, "strings", bars, bi, 55, 79, prev, 42 + 8 * (L - 3))
            }
            if (L >= 2 || L == 0)
                melody(S, "flute", p, b0, bars, 67, 88, cells(listOf(0 to 4, 4 to 2, 6 to 4, 12 to 4), listOf(2 to 4, 6 to 2, 8 to 8),
                    listOf(0 to 2, 2 to 2, 4 to 4, 10 to 6), listOf(0 to 6, 6 to 2, 8 to 4, 12 to 4), listOf(0 to 2, 2 to 2, 4 to 2, 6 to 2, 8 to 4, 12 to 4)),
                    rng, vel = 78, density = dens(p), ending = i == phr.size - 1)
        }
    }

    // ---------------- 드럼앤베이스 ----------------
    private fun dnb(S: NgSong, phr: List<Phrase>, bars: MutableList<List<Chord>>, rng: NpRandom) {
        S.track("drums", 0, "drums", drum = true); S.track("bass", 38, "bass"); S.track("ep", 4); S.track("keys", 4)
        S.track("pad", 89); S.track("choir", 52)
        val kicksFull = listOf(listOf(0, 10), listOf(0, 10, 11), listOf(0, 6, 10))
        val ghosts = listOf(listOf(7, 15), listOf(9, 15), listOf(7, 9))
        val prev = HashMap<String, List<Int>>()
        var lastLv = 0
        for ((i, p) in phr.withIndex()) {
            val L = p.level; val b0 = i * 4
            val full = p.run > 0.3 || L >= 4
            val half = !full && L >= 2
            val kp = kicksFull[(i + p.variant) % 3]; val gp = ghosts[(2 * i + p.variant) % 3]
            for (b in 0 until 4) {
                val bi = b0 + b; val base = bi * 4
                if (full && lastLv < 4 && b == 0) S.note("drums", CRASH, base, 1, 92)
                if (full) {
                    for (st in kp) S.note("drums", KICK, base + st / 4.0, 0.25, 112)
                    for (st in listOf(4, 12)) S.note("drums", SNARE, base + st / 4.0, 0.25, 112)
                    for (st in gp) S.note("drums", SNARE, base + st / 4.0, 0.2, 38)
                } else if (half) {
                    for (st in (if ((i + b) % 2 != 0) listOf(0, 11) else listOf(0, 6))) S.note("drums", KICK, base + st / 4.0, 0.25, 108)
                    S.note("drums", SNARE, base + 2, 0.25, 108)
                }
                if (L >= 1) {
                    val step = if (full && p.cadRel > 1.03) 1 else 2
                    for (st in 0 until 16 step step) S.note("drums", CH, base + st / 4.0, 0.1, if (st % 2 == 0) (if (st % 4 == 2) 70 else 50) else 34)
                }
                if (L >= 4) for (q in 0 until 4) S.note("drums", RIDE, base + q, 0.4, 46)
                val r = bassPitch(bars[bi][0].root, 28)
                if (full) for ((st, ln) in listOf(0 to 6, 6 to 4, 10 to 6)) S.note("bass", r, base + st / 4.0, ln / 4.0 * 0.95, 104)
                else if (L >= 1) S.note("bass", r, base, 3.8, 92)
                pad(S, "pad", bars, bi, 50, 72, prev, if (L <= 1) 58 else 50)
                if (full) stabs(S, "ep", bars, bi, listOf(0 to 3, 6 to 3, 10 to 6), 57, 77, prev, 74)
                else if (L >= 1) pad(S, "ep", bars, bi, 57, 77, prev, 62)
                if (L == 0 || L == 4) pad(S, "choir", bars, bi, 60, 79, prev, 52, maxN = 3)
            }
            if (L == 0 || L >= 3)
                melody(S, "keys", p, b0, bars, 67, 88, cells(listOf(0 to 6, 6 to 2, 8 to 8), listOf(0 to 4, 6 to 4, 12 to 4),
                    listOf(2 to 2, 4 to 6, 10 to 6), listOf(0 to 2, 2 to 2, 4 to 4, 8 to 2, 10 to 6)),
                    rng, vel = 76, density = dens(p), ending = i == phr.size - 1)
            lastLv = if (full) 4 else L
        }
    }

    // ---------------- 풍악 ----------------
    private val GYE = listOf(0, 3, 5, 7, 10)
    private val JANGGU = mapOf("base" to listOf("덩", "끼", "끼", "쿵", "따", "쿵"), "high" to listOf("쿵", "따", "쿵", "쿵", "따", "쿵"))
    private val JANGGU_T = mapOf("base" to listOf(0.0, 1.0, 2.0, 3.0, 3.8, 4.6), "high" to listOf(0.0, 0.8, 1.6, 3.0, 3.8, 4.6))
    private val JANGGU_V = mapOf("base" to listOf(104, 46, 46, 100, 90, 84), "high" to listOf(104, 92, 86, 100, 92, 86))
    private val JANGGU_SPEED = mapOf("base" to 1.5, "high" to 1.0)
    private const val FAST_JANGGU_BPM = 96
    private val BUK = listOf("쿵", "따", "쿵", "따")
    private val KKWAENG = mapOf(
        "base" to listOf(listOf(0 to 1, 1 to 0, 2 to 0, 3 to 1, 4 to 0, 5 to 1), listOf(0 to 1, 2 to 0, 3 to 1, 5 to 0),
            listOf(0 to 1, 1 to 0, 3 to 1, 4 to 0, 5 to 0)),
        "high" to listOf(listOf(0 to 1, 1 to 0, 2 to 1, 3 to 1, 4 to 0, 5 to 1), listOf(0 to 1, 1 to 1, 2 to 0, 3 to 1, 4 to 1, 5 to 0),
            (0 until 6).map { it to 1 }))
    private const val SUBS = 3
    private const val BREATH = 0.35
    private const val BREATH_EVERY = 1
    private const val PRESS_P = 0.45
    private const val PRESS_MAX = 3
    private val TP_DEG = listOf(0, 3, 5, 7, 10, 12, 15)
    private val TP_TARGET = listOf(5, 3, 5, 0)
    val INTRO_KO = linkedMapOf("together" to "다 같이 시작", "gayageum" to "가야금 먼저(3초 안에 한 악기씩 더해짐)", "janggu" to "장구만 먼저(첫 장단, 약 2.6초)")
    private const val WIND_FROM = 0.4
    private val SOLOISTS = listOf("gayageum", "geomungo", "haegeum", "taepyeongso")
    private val SOLO_KO = mapOf("gayageum" to "가야금", "geomungo" to "거문고", "haegeum" to "해금", "taepyeongso" to "태평소")
    private val SOLO_RANGE = mapOf("gayageum" to (57 to 86), "geomungo" to (43 to 67), "haegeum" to (62 to 86), "taepyeongso" to (67 to 88))
    private val SOLO_VEL = mapOf("gayageum" to 90, "geomungo" to 104, "haegeum" to 86, "taepyeongso" to 104)
    private class Vib(val depth: Double, val rate: Double, val slide: Double, val fall: Double)
    private val SOLO_VIB = mapOf("gayageum" to Vib(0.5, 4.0, 0.0, 0.3), "geomungo" to Vib(0.4, 3.0, 0.0, 0.2),
        "haegeum" to Vib(0.35, 5.5, 1.2, 0.3), "taepyeongso" to Vib(0.4, 6.5, 0.6, 0.1))

    private fun high(p: Phrase) = p.level >= 3 || p.run > 0.3

    /** 농현(떠는 소리)·추성(밀어 올림)·퇴성(흘려 내림)을 피치 벤드로 */
    private fun vibrato(S: NgSong, track: String, s: Double, e: Double, depth: Double, rate: Double, delay: Double = 0.15,
                        slide: Double = 0.0, fall: Double = 0.0) {
        S.bend(track, s - 0.004, -slide)
        if (slide != 0.0) for (k in 1 until 7) S.bend(track, s + 0.02 * k, -slide * (1 - k / 6.0))
        var t = s + delay
        val stop = e - (if (fall != 0.0) 0.2 else 0.03)
        while (t < stop) {
            val ramp = min(1.0, (t - s - delay) / 0.3)
            S.bend(track, t, depth * ramp * sin(2 * PI * rate * (t - s - delay)))
            t += 0.025
        }
        if (fall != 0.0) for (k in 1 until 8) S.bend(track, stop + (e - stop) * k / 7, -fall * k / 7)
    }

    private class KNote(val beat: Double, val dur: Double, val pitch: Int)

    private fun kMelody(p: Phrase, b0: Int, sc: List<Int>, rng: NpRandom, level: Int = p.level): MutableList<KNote> {
        val cells = listOf(listOf(0 to 3), listOf(0 to 2, 2 to 1), listOf(0 to 1, 1 to 2), listOf(0 to 2, 2 to 1), listOf(0 to 1, 1 to 1, 2 to 1))
        val order = cells.indices.sortedBy { cells[it].size }
        val dens = (0.2 + 0.18 * level + 0.5 * (p.cadRel - 1.0)).coerceIn(0.05, 0.95)
        val lo = sc.first(); val hi = sc.last()
        val out = ArrayList<KNote>(); var prev: Int? = null
        for (b in 0 until 4) for (q in 0 until 4) {
            val beat0 = (b0 + b) * 4 + q
            val cell = if (q == 3 && b % 2 == 1) listOf(0 to SUBS)
            else cells[order[Math.rint(dens * (order.size - 1) + rng.normal(0.0, 0.7)).coerceIn(0.0, (order.size - 1).toDouble()).toInt()]]
            for ((s, ln) in cell) {
                val cc = p.contour[b * 4 + q]
                var target = lo + 2 + cc * (hi - lo - 4)
                if (prev != null) target = prev + (target - prev).coerceIn(-5.0, 5.0)
                var x = sc.minBy { abs(it - target) + 0.3 * rng.random() }
                if (x == prev && rng.random() < 0.5) { val x0 = x; x = sc.sortedBy { abs(it - x0) }[1] }
                out += KNote(beat0 + s.toDouble() / SUBS, ln.toDouble() / SUBS, x)
                prev = x
            }
        }
        return out
    }

    private fun breathEnd(bt: Double, b0: Int, every: Int = BREATH_EVERY): Double? {
        for (b in (every - 1) until 4 step every) {
            val edge = ((b0 + b + 1) * 4).toDouble()
            if (bt < edge) return edge - BREATH
        }
        return null
    }

    private class Pressed(val beat: Double, val dur: Double, val pitch: Int, val glides: List<Pair<Double, Int>>)

    private fun press(mel: List<KNote>, rng: NpRandom): List<Pressed> {
        val out = ArrayList<Pressed>(); var i = 0
        while (i < mel.size) {
            val m = mel[i]
            var end = m.beat + m.dur; var cur = m.pitch; val glides = ArrayList<Pair<Double, Int>>(); var j = i + 1
            while (j < mel.size && glides.size < 2) {
                val n = mel[j]
                if (abs(n.pitch - cur) in 1..3 && abs(n.pitch - m.pitch) <= PRESS_MAX && abs(n.beat - end) < 1e-6 && rng.random() < PRESS_P) {
                    glides += n.beat to (n.pitch - m.pitch)
                    end = n.beat + n.dur; cur = n.pitch; j += 1
                } else break
            }
            out += Pressed(m.beat, end - m.beat, m.pitch, glides)
            i = j
        }
        return out
    }

    private fun pressBends(S: NgSong, track: String, nt: Note, glides: List<Pair<Double, Int>>) {
        S.bend(track, nt.start - 0.004, 0.0)
        var cur = 0.0
        for ((gb, semis) in glides) {
            val t0 = S.sec(gb) - 0.02
            for (k in 1 until 9) S.bend(track, t0 + 0.01 * k, cur + (semis - cur) * (1 - cos(PI * k / 8)) / 2)
            cur = semis.toDouble()
        }
        var t = S.sec(glides.last().first) + 0.18
        while (t < nt.end - 0.03) {
            S.bend(track, t, cur + 0.35 * sin(2 * PI * 4.2 * (t - S.sec(glides.last().first) - 0.18)))
            t += 0.025
        }
    }

    /** 태평소 4마디(장단 4번) 가락 */
    private fun tpPhrase(S: NgSong, p: Phrase, b0: Int, rng: NpRandom, vel: Int, first: Boolean = true, calm: Boolean = false,
                         lastFall: Boolean = false): List<KNote> {
        val base = (60 until 80).first { it % 12 == S.tonic % 12 && it >= 64 }
        val hot = p.level >= 4 && !calm
        val out = ArrayList<KNote>()
        for (b in 0 until 4) {
            val cAvg = Signal.mean(p.contour.copyOfRange(b * 4, (b + 1) * 4))
            var peak = when (b) {
                0 -> if (first || calm) 10 else (if (hot && cAvg > 0.55) 12 else 10)
                1 -> if (rng.random() < 0.6) 7 else 10
                2 -> if (!calm) listOf(7, 10, 12)[min(2, (cAvg * 3).toInt())] else listOf(7, 10)[if (cAvg > 0.5) 1 else 0]
                else -> if (rng.random() < 0.5) 7 else 5
            }
            if (b == 2 && hot && cAvg > 0.8 && rng.random() < 0.5) peak = 15
            val tgt = TP_TARGET[b]
            val path = TP_DEG.filter { tgt < it && it < peak }.reversed().toMutableList()
            if (path.size > 2 && rng.random() < 0.4) path.removeAt(rng.integers(path.size))
            val tlen = if (b == 3) 6 else 3
            val run = if (hot) 1 else 2
            while (12 - tlen - run * path.size < 3 && path.isNotEmpty()) path.removeAt(path.size / 2)
            val seq = ArrayList<Pair<Int, Int>>()
            seq += peak to (12 - tlen - run * path.size)
            for (d in path) seq += d to run
            if (tgt != peak) seq += tgt to tlen else seq[0] = peak to (seq[0].second + tlen)
            var st = 0
            for ((k, x0) in seq.withIndex()) {
                val (deg, ln) = x0
                val bt = (b0 + b) * 4 + st.toDouble() / SUBS
                val lastInBar = k == seq.size - 1
                val d = ln.toDouble() / SUBS - (if (lastInBar) BREATH else -0.02)
                val x = base + deg
                val tr = if (lastInBar && b == 3 && lastFall) "tp_fall" else if ((deg == 0 || deg == 5) && d >= 1.0) "tp_vib" else "taepyeongso"
                val nt = S.note(tr, x, bt, d, (vel - (if (k == 0) 0 else 8)).toDouble())
                if (tr == "taepyeongso") {
                    if (k == 0 && rng.random() < 0.5) vibrato(S, tr, nt.start, nt.end, 0.0, 1.0, slide = 1.0)
                    else S.bend(tr, nt.start - 0.004, 0.0)
                }
                out += KNote(bt, d, x)
                st += ln
            }
        }
        return out
    }

    private fun fit(x0: Int, lo: Int, hi: Int): Int { var x = x0; while (x < lo) x += 12; while (x > hi) x -= 12; return x }

    private fun janggu(S: NgSong, stroke: String, beat: Double, vel: Double) {
        when (stroke) {
            "덩" -> S.hit("deong", beat, vel)
            "쿵" -> S.hit("kung", beat, vel * 0.92)
            "따", "끼" -> S.hit("deok", beat, vel)
        }
    }

    private fun longsOf(mel: List<KNote>, b0: Int): List<Pair<Double, Int?>> {
        val longs = ArrayList<Pair<Double, Int?>>()
        for (m in mel) if (abs(m.beat - Math.rint(m.beat)) < 1e-6 && (longs.isEmpty() || longs.last().second != m.pitch)) longs += m.beat to m.pitch
        longs += ((b0 + 4) * 4).toDouble() to null
        return longs
    }

    private fun pungak(S: NgSong, phr: List<Phrase>, bars: MutableList<List<Chord>>, rng: NpRandom, introOpt: String, sampledMelodic: Boolean) {
        S.track("gayageum", 107); S.track("geomungo", 106, "bass"); S.track("piri", 68); S.track("taepyeongso", 111)
        S.track("tp_vib", 111); S.track("tp_fall", 111); S.track("haegeum", 110)
        if (sampledMelodic) S.sampled += listOf("gayageum", "geomungo", "haegeum", "taepyeongso", "piri", "tp_vib", "tp_fall")
        S.tail = 5.0
        fun clamp(v: Double, a: Double, b: Double) = min(b, max(a, v))
        val n = phr.size
        val intro = if (introOpt in INTRO_KO) introOpt else listOf("together", "gayageum", "janggu")[rng.integers(3)]
        val enter: Map<String, Int> = when (intro) {
            "together" -> emptyMap()
            "gayageum" -> mapOf("gayageum" to 0, "geomungo" to 1, "janggu" to 2, "piri" to 3, "jing" to 4, "buk" to 4, "kkwaeng" to 4)
            else -> listOf("gayageum", "geomungo", "piri", "jing", "buk", "kkwaeng", "taepyeongso", "haegeum").associateWith { 4 }
        }
        fun ok(inst: String, beat: Double) = beat >= (enter[inst] ?: 0) - 1e-6
        fun ok(inst: String, beat: Int) = ok(inst, beat.toDouble())

        val high = phr.map { high(it) }.toMutableList()
        for (i in 1 until n - 1) if (high[i - 1] == high[i + 1] && high[i + 1] != high[i]) high[i] = high[i - 1]
        val trans = List(n) { i -> i + 1 < n && high[i] != high[i + 1] }
        val release = List(n) { i -> i > 0 && high[i - 1] && !high[i] }
        val after = List(n) { i -> i > 1 && release[i - 1] && !high[i] }
        val soloOf = LinkedHashMap<Int, String>(); val partnerOf = HashMap<Int, String>()
        var last: String? = null
        for (i in 0 until n) {
            if (release[i]) {
                last = rng.choice(SOLOISTS.filter { it != last })
                soloOf[i] = last
                if (last == "gayageum") partnerOf[i] = "haegeum"
            } else if (after[i]) {
                soloOf[i] = soloOf.getValue(i - 1)
                partnerOf[i - 1]?.let { partnerOf[i] = it }
            }
        }
        val tp = ArrayList<Double>()
        for ((i, p) in phr.withIndex()) {
            val cad = p.cadence?.takeIf { it != 0.0 } ?: 110.0
            val t = if (high[i]) clamp(cad * 0.85 * 1.1, 96.0, 118.0) else clamp(cad * 0.85, 84.0, 104.0) * (if (p.level <= 1) 0.93 else 1.0)
            tp += t * (if (release[i]) 0.85 else if (after[i]) 0.93 else 1.0)
        }
        val tempos = ArrayList<Double>()
        for ((i, t) in tp.withIndex()) for (b in 0 until 4) {
            tempos += if (b == 0 && i > 0 && t > tp[i - 1]) (t + tp[i - 1]) / 2
            else if (b == 3 && trans[i] && tp[i + 1] > t) (t + tp[i + 1]) / 2
            else t
        }
        S.setBarTempos(tempos)
        val songLen = S.sec(n * 16)
        val midI = if (n > 1) (1 until n).minBy { abs(S.sec(it * 16) - WIND_FROM * songLen) } else 0
        for (k in 0 until min(midI, n)) {
            if (soloOf[k] == "taepyeongso") {
                val alt = SOLOISTS.filter { it != "taepyeongso" && it != soloOf[k - 1] }
                soloOf[k] = rng.choice(alt)
                if (soloOf.containsKey(k + 1) && after[k + 1]) soloOf[k + 1] = soloOf.getValue(k)
                if (soloOf[k] == "gayageum") {
                    partnerOf[k] = "haegeum"
                    if (k + 1 < n && after[k + 1]) partnerOf[k + 1] = "haegeum"
                }
            }
        }
        S.windFrom = Signal.pyRound(S.sec(midI * 16), 1)
        S.introNote = INTRO_KO[intro]
        S.soloNote = soloOf.filter { release[it.key] }.entries.joinToString(" · ") { (i, s) ->
            "${i * 4 + 1}마디 ${SOLO_KO[s]}" + (partnerOf[i]?.let { "+${SOLO_KO[it]}" } ?: "") }.ifEmpty { "없음" }
        val peaks = phr.indices.filter { high[it] && phr[it].level >= 4 && it >= midI }
        val tpTurn = peaks.withIndex().associate { (k, i) -> i to (k % 2 == 0) }
        fun tonicPitches(sc: List<Int>) = sc.filter { Math.floorMod(it - S.tonic, 12) == 0 }
        fun scale(lo: Int, hi: Int) = (lo..hi).filter { Math.floorMod(it - S.tonic, 12) in GYE }
        val sc = scale(57, 85)
        for ((i, p) in phr.withIndex()) {
            val L = p.level; val b0 = i * 4
            val rel = release[i]; val aft = after[i]
            val mode = if (high[i]) "high" else "base"
            val ens = if (rel) "sanjo" else if (high[i] && !aft) "pung" else "sinawi"
            val kpool = KKWAENG.getValue(mode)
            val kp = kpool[(i + p.variant) % kpool.size]
            for (b in 0 until 4) {
                val base = (b0 + b) * 4
                val bpmNow = tempos[b0 + b]
                val kf = if (bpmNow <= 100) 1.0 else max(0.4, 1 - (bpmNow - 100) / 30)
                if (b == 3 && trans[i]) {
                    for (k in 0 until 4 * SUBS) {
                        val v = 30 + 94 * (k.toDouble() / (4 * SUBS - 1)).pow(1.3)
                        if (ok("janggu", base + k.toDouble() / SUBS)) janggu(S, "덩", base + k.toDouble() / SUBS, v)
                        if ((ens == "pung" || (i + 1 < n && high[i + 1])) && ok("kkwaeng", base))
                            S.hit(if (k >= 4 * SUBS - 3) "kkwaeng" else "kkwaeng_m", base + k.toDouble() / SUBS, (40 + 0.7 * v) * kf)
                    }
                } else if (rel) {
                    janggu(S, "덩", base.toDouble(), 58.0)
                    janggu(S, "쿵", base + 2.0, 44.0)
                } else {
                    val sp = if (bpmNow >= FAST_JANGGU_BPM) JANGGU_SPEED.getValue(mode) else 1.0
                    for (half in 0 until Math.rint(2 * sp).toInt()) for ((j, stroke) in JANGGU.getValue(mode).withIndex()) {
                        val at = base + (2 * half + JANGGU_T.getValue(mode)[j] / SUBS) / sp
                        if ((L == 0 && (half != 0 || j != 0)) || !ok("janggu", at)) continue
                        janggu(S, stroke, at, JANGGU_V.getValue(mode)[j] * (if (L <= 1) 0.8 else 1.0) * (if (aft) 0.65 else 1.0) *
                            (if (ens == "sinawi") 0.72 else 1.0))
                    }
                    if (ens == "pung" && L >= 2 && ok("kkwaeng", base)) for (half in listOf(0, 2)) for ((sub, acc) in kp) {
                        if (L == 2 && sub % SUBS != 0) continue
                        S.hit(if (acc != 0) "kkwaeng" else "kkwaeng_m", base + half + sub.toDouble() / SUBS, (if (acc != 0) 100 else 76) * kf)
                    }
                }
                if (ens == "pung" && ok("buk", base)) for ((q, stroke) in BUK.withIndex())
                    S.hit(if (stroke == "쿵") "buk" else "buk_rim", base + q, if (stroke == "쿵") (if (q == 0) 100 else 86) else 80)
                if (intro == "gayageum" && base == 0) S.hit("jing", 4, 84)
                if (intro == "janggu" && base == 4) S.hit("jing", 4, 112)
                if (!ok("jing", base)) { }
                else if (rel) { }
                else if (high[i] || (b == 0 && i > 0 && trans[i - 1]))
                    S.hit("jing", base, if (b == 0 && i > 0 && trans[i - 1]) 112 else (if (b == 0) 96 else 80))
                else if (L >= 1 && b % 2 == 0) { if (!(intro == "janggu" && base == 4)) S.hit("jing", base, if (L == 1) 70 else 84) }
            }
            val mel = kMelody(p, b0, sc, rng)
            if (i == n - 1) {
                val m = mel.last()
                mel[mel.size - 1] = KNote(m.beat, m.dur, tonicPitches(sc).minBy { abs(it - m.pitch) })
            }
            val solo = soloOf[i]
            var tpl: List<KNote>? = null
            val tpNow = L >= 1 && !rel && !aft && high[i] && L >= 4 && (tpTurn[i] == true) && i >= midI
            val aftDrop = if (aft) 6 else 0
            if (solo == "taepyeongso") {
                tpl = tpPhrase(S, p, b0, rng, SOLO_VEL.getValue(solo) - aftDrop, first = true, calm = true, lastFall = !aft)
            } else if (solo != null) {
                val (slo, shi) = SOLO_RANGE.getValue(solo)
                val smel = kMelody(p, b0, scale(slo, shi), rng, level = 1)
                val vib = SOLO_VIB.getValue(solo)
                val smelIter: List<KNote>
                if (solo == "gayageum") {
                    for (pr in press(smel, rng)) {
                        val nt = S.note(solo, pr.pitch, pr.beat, pr.dur * 0.96, (SOLO_VEL.getValue(solo) - aftDrop).toDouble())
                        if (pr.glides.isNotEmpty()) pressBends(S, solo, nt, pr.glides)
                        else if (pr.dur >= 0.6) vibrato(S, solo, nt.start, nt.end, vib.depth, vib.rate, delay = 0.1, fall = if (rng.random() < vib.fall) 0.8 else 0.0)
                        else S.bend(solo, nt.start - 0.003, 0.0)
                    }
                    smelIter = emptyList()
                } else smelIter = smel
                for (m in smelIter) {
                    val d = m.dur * 0.96                                  // 태평소 독주는 위에서 따로 다룬다(wind = False)
                    val nt = S.note(solo, m.pitch, m.beat, d, (SOLO_VEL.getValue(solo) - aftDrop).toDouble())
                    if (d >= 0.6 || solo == "haegeum" || solo == "taepyeongso") {
                        val sl = if (rng.random() < 0.6) vib.slide else 0.0
                        val fl = if (rng.random() < vib.fall) 0.8 else 0.0
                        vibrato(S, solo, nt.start, nt.end, vib.depth, vib.rate, delay = 0.1, slide = sl, fall = fl)
                    } else S.bend(solo, nt.start - 0.003, 0.0)
                }
                val pt = partnerOf[i]
                if (pt != null) {
                    val (plo, phi) = SOLO_RANGE.getValue(pt)
                    val longs = longsOf(smel, b0)
                    val pv = SOLO_VIB.getValue(pt)
                    for (kk in 0 until longs.size - 1) {
                        val (bt, x) = longs[kk]; val nxt = longs[kk + 1].first
                        val nt = if (pt == "taepyeongso") {
                            val be = breathEnd(bt, b0)
                            val end = if (be != null && nxt > be) min(nxt, be) else nxt + 0.02
                            S.note(pt, fit(x!! + 12, plo, phi), bt + 0.05, end - bt - 0.05, (80 - aftDrop).toDouble())
                        } else S.note(pt, fit(x!! + 12, plo, phi), bt + 0.05, (nxt - bt) * 0.95, (74 - aftDrop).toDouble())
                        vibrato(S, pt, nt.start, nt.end, pv.depth, pv.rate, delay = 0.12, slide = if (rng.random() < 0.5) pv.slide else 0.0)
                    }
                }
            }
            val playGay = (solo == null || (aft && solo != "gayageum")) && ens != "pung" && solo != "taepyeongso"
            for (pr in (if (playGay) press(mel, rng) else emptyList())) {
                if (!ok("gayageum", pr.beat)) continue
                val nt = S.note("gayageum", pr.pitch, pr.beat, pr.dur * 0.95, (80 + (if (L >= 3) 6 else 0)) * (if (aft) 0.8 else 1.0))
                if (pr.glides.isNotEmpty()) pressBends(S, "gayageum", nt, pr.glides)
                else if (pr.dur >= 0.99) vibrato(S, "gayageum", nt.start, nt.end, 0.45, 4.2, fall = if (rng.random() < 0.25) 0.8 else 0.0)
                else S.bend("gayageum", nt.start - 0.003, 0.0)
            }
            if (tpNow) {
                val prevTp = i > 0 && high[i - 1] && phr[i - 1].level >= 4 && (tpTurn[i - 1] == true)
                tpl = tpPhrase(S, p, b0, rng, 108, first = !prevTp, lastFall = !(i + 1 < n && high[i + 1]))
            } else if (ens == "sinawi" && L >= 1 && !(aft && solo == "taepyeongso") && i >= midI) {
                val longs = longsOf(mel, b0)
                for (k in 0 until longs.size - 1) {
                    val (bt, x) = longs[k]
                    if (!ok("piri", bt)) continue
                    val nxt = longs[k + 1].first
                    val be = breathEnd(bt, b0)
                    val end = if (be != null && nxt > be) min(nxt, be) else nxt + 0.02
                    val nt = S.note("piri", fit(x!!, 62, 81), bt, end - bt, 90 * (if (aft) 0.8 else 1.0))
                    vibrato(S, "piri", nt.start, nt.end, 0.25, 5.2, delay = 0.12, slide = if (rng.random() < 0.4) 0.6 else 0.0)
                }
            }
            val haeBusy = solo == "haegeum" || partnerOf[i] == "haegeum"
            if (ens == "sinawi" && L >= 1 && !haeBusy && ok("haegeum", b0 * 4)) for (b in 0 until 4) for (q in listOf(0, 2)) {
                val bt = ((b0 + b) * 4 + q).toDouble()
                val x = mel.minBy { abs(it.beat - bt) }.pitch
                val nt = S.note("haegeum", fit(x, 62, 81), bt + 0.12, 1.75, 76 * (if (aft) 0.85 else 1.0))
                vibrato(S, "haegeum", nt.start, nt.end, 0.3, 5.0, delay = 0.2, slide = if (rng.random() < 0.3) 0.8 else 0.0)
            }
            if (solo != "geomungo" && ens == "sinawi") for (b in 0 until 4) for (q in (if (rel) listOf(0) else listOf(0, 2))) {
                val bt = ((b0 + b) * 4 + q).toDouble()
                if (!ok("geomungo", bt)) continue
                val src = if (!tpl.isNullOrEmpty()) tpl else mel
                val x = src.minBy { abs(it.beat - bt) }.pitch
                val vq = if (rel) 62 else (if (q == 0) 96 else 82)
                val nt = S.note("geomungo", fit(if (!tpl.isNullOrEmpty()) x - 24 else x - 12, 40, 57), bt, if (rel) 3.4 else 1.7,
                    vq * (if (!tpl.isNullOrEmpty()) 0.7 else 1.0))
                vibrato(S, "geomungo", nt.start, nt.end, 0.3, 3.0, delay = 0.3)
            }
        }
        val end = n * 16
        for ((kind, v) in listOf("jing" to 118, "kung" to 112, "deok" to 112, "buk" to 112, "kkwaeng" to 110)) S.hit(kind, end, v)
        S.note("gayageum", tonicPitches(sc).minBy { abs(it - 69) }, end, 3, 90)
        S.bend("gayageum", S.sec(end) - 0.003, 0.0)
        S.note("geomungo", fit(S.tonic + 36, 40, 57), end, 3, 100)
        S.bend("geomungo", S.sec(end) - 0.003, 0.0)
    }

    // ======================= engine.py compose_new =======================
    /**
     * 새 장르 곡 하나. form = "fixed"면 파트 고정(파트 하나 = barsPerPart 마디 = 걸음 stepsPerPart 개), 그 밖은 시간 흐름.
     * pungakIntro: together · gayageum · janggu, 그 밖(기본 random)은 시드로 고른다.
     */
    fun compose(seg: List<SegRow>, steps: Steps, seed: Long, genre: String, form: String = "auto", targetSongSec: Double = 120.0,
                pungakIntro: String = "random", stepsPerPart: Int = 400, barsPerPart: Int = 8, sampledMelodic: Boolean = true): NgSong =
        compose(listOf(recOf(seg, steps)), seed, genre, form, targetSongSec, pungakIntro, stepsPerPart, barsPerPart, sampledMelodic)

    /** sampledMelodic: 풍악 선율 악기를 국악 녹음으로(파이썬은 녹음이 있으면 그렇게 함. MIDI 음표는 같고 소리 낼 때만 다르다) */
    fun compose(recs: List<Rec>, seed: Long, genre: String, form: String = "auto", targetSongSec: Double = 120.0,
                pungakIntro: String = "random", stepsPerPart: Int = 400, barsPerPart: Int = 8, sampledMelodic: Boolean = true): NgSong {
        val (walkCad, runCad) = cadences(recs)
        val bpm = bpmFor(genre, walkCad, runCad)
        val phr: List<Phrase>; val formName: String
        if (form == "fixed") {
            phr = planFixed(recs, stepsPerPart, barsPerPart)
            formName = "파트 고정(파트 하나 = ${barsPerPart}마디 = 걸음 ${stepsPerPart}개)"
        } else {
            val target = if (targetSongSec != 0.0) targetSongSec else 125.0
            phr = planTime(recs, max(3, Math.rint(target / (16 * 60.0 / bpm)).toInt()))
            formName = "시간 흐름"
        }
        val total = recs.sumOf { it.steps }
        val tonic = total % 12
        val S = NgSong(genre, bpm, tonic, PROGS.getValue(genre).mode, seed, JITTER_MS.getValue(genre))
        S.daySteps = total
        S.mix = NgMix.MIX.getValue(genre)
        val bars = barChords(phr, genre, tonic)
        val rng = NpRandom(seed + 1)
        when (genre) {
            "ambient" -> ambient(S, phr, bars, rng)
            "citypop" -> citypop(S, phr, bars, rng)
            "bossa" -> bossa(S, phr, bars, rng)
            "dnb" -> dnb(S, phr, bars, rng)
            "pungak" -> pungak(S, phr, bars, rng, pungakIntro, sampledMelodic)
            else -> throw IllegalArgumentException("새 장르가 아님: $genre")
        }
        S.phrases = phr; S.chords = bars; S.formName = formName
        return S
    }
}
