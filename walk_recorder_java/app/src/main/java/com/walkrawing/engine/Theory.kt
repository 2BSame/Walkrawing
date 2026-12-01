package com.walkrawing.engine

import java.util.zip.CRC32
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 음악 이론 바탕: walkmusic의 progressions.py · voicing.py · genres.py · forms.py.
 * 진행 프리셋, 진행 고르기, 로마 숫자 해석, 화음 구성음, 반주·기타 보이싱, 장르·곡 구성 숫자.
 */
data class Prog(val name: String, val chords: List<String>, val mode: String, val tags: Map<String, Double>,
                val scale: String? = null, val final: String? = null)

object Theory {
    val MOODS = listOf("bright", "calm", "sad", "dreamy", "tense")
    private fun tags(b: Double, c: Double, s: Double, d: Double, t: Double) = mapOf("bright" to b, "calm" to c, "sad" to s, "dreamy" to d, "tense" to t)

    val PROGRESSIONS = listOf(
        Prog("팝 기본", listOf("I", "V", "vi", "IV"), "major", tags(0.8, 0.3, 0.1, 0.1, 0.2)),
        Prog("따뜻한 향수", listOf("I", "vi", "IV", "V"), "major", tags(0.6, 0.6, 0.2, 0.2, 0.1)),
        Prog("기본 해결형", listOf("I", "IV", "V", "I"), "major", tags(0.7, 0.4, 0.1, 0.0, 0.2)),
        Prog("재즈 종지", listOf("ii7", "V7", "Imaj7", "Imaj7"), "major", tags(0.4, 0.5, 0.2, 0.5, 0.4)),
        Prog("쓸쓸한 시작", listOf("vi", "IV", "I", "V"), "minor", tags(0.3, 0.4, 0.8, 0.2, 0.2), scale = "major", final = "vi"),
        Prog("단조 하행", listOf("i", "bVII", "bVI", "V"), "minor", tags(0.2, 0.1, 0.4, 0.2, 0.9)),
        Prog("단조 서정", listOf("i", "bVI", "bIII", "bVII"), "minor", tags(0.3, 0.4, 0.7, 0.4, 0.3)),
        Prog("몽환 maj7", listOf("Imaj7", "IVmaj7", "Imaj7", "IVmaj7"), "major", tags(0.4, 0.6, 0.2, 0.9, 0.0)),
        Prog("차분 순환", listOf("I", "iii", "IV", "V"), "major", tags(0.5, 0.7, 0.2, 0.3, 0.1)),
        Prog("긴장 상승", listOf("vi", "V", "IV", "V"), "major", tags(0.2, 0.1, 0.4, 0.2, 0.9)),
    )
    private val DEGREES = mapOf("I" to 0, "II" to 2, "III" to 4, "IV" to 5, "V" to 7, "VI" to 9, "VII" to 11)
    val MAJOR_SCALE = listOf(0, 2, 4, 5, 7, 9, 11)
    val MINOR_SCALE = listOf(0, 2, 3, 5, 7, 8, 10)

    /** 파이썬 str(float)과 같은 글자(시드 만들 때 씀). 정수 값은 "102.0"처럼 */
    fun pyStr(x: Double): String {
        if (x == Math.rint(x) && abs(x) < 1e16) return java.math.BigDecimal(x).toBigInteger().toString() + ".0"
        val bd = java.math.BigDecimal(x.toString())
        return if (abs(x) >= 1e-4 && abs(x) < 1e16) bd.toPlainString() else x.toString()
    }

    /** 같은 데이터 → 같은 시드(crc32) */
    fun seedFromDay(day: Day): Long {
        val key = "${pyStr(day.durationSec)}|${day.steps}|${pyStr(day.meanCadence)}|${pyStr(day.totalDistM)}"
        return CRC32().apply { update(key.toByteArray(Charsets.UTF_8)) }.value
    }

    /** 하루 성격과 가까운 상위 k개 중 시드로 하나 */
    fun chooseProgression(mood: Map<String, Double>, seed: Long, k: Int = 3): Pair<Prog, List<String>> {
        val scored = PROGRESSIONS.map { p -> MOODS.sumOf { m -> (mood.getValue(m) - (p.tags[m] ?: 0.0)).let { it * it } } to p }
            .sortedBy { it.first }
        val top = scored.take(k).map { it.second }
        return top[NpRandom(seed).integers(top.size)] to top.map { it.name }
    }

    private val ROMAN = Regex("^([b#]?)([ivIV]+)(maj7|m7b5|ø7|°|dim|m7|7)?$")

    /** 'bVII', 'ii7', 'Imaj7', 'iiø7' → (근음 반음 오프셋, 구성음 간격) */
    fun parseRoman(rn: String): Pair<Int, List<Int>> {
        val m = ROMAN.matchEntire(rn) ?: throw IllegalArgumentException("알 수 없는 코드 표기: $rn")
        val acc = m.groupValues[1]; val numeral = m.groupValues[2]; val ext = m.groupValues[3]
        val isMinor = numeral == numeral.lowercase()
        val root = DEGREES.getValue(numeral.uppercase()) + (if (acc == "b") -1 else if (acc == "#") 1 else 0)
        val r = Math.floorMod(root, 12)
        if (ext == "m7b5" || ext == "ø7") return r to listOf(0, 3, 6, 10)
        if (ext == "°" || ext == "dim") return r to listOf(0, 3, 6)
        val iv = if (isMinor) mutableListOf(0, 3, 7) else mutableListOf(0, 4, 7)
        when (ext) { "7" -> iv += 10; "maj7" -> iv += 11; "m7" -> iv += 10 }
        return r to iv
    }

    private val ACC_NUM = Regex("^([b#]?)([ivIV]+)")

    /** 로마 숫자 → (근음 오프셋, 간격). ext='9': 7th+9th, 'add9': 3화음+9th(음계에 맞는 것만) */
    fun chordTones(rn: String, mode: String, ext: String): Pair<Int, List<Int>> {
        val (rootOff, iv0) = parseRoman(rn)
        val iv = iv0.toMutableList()
        val m = ACC_NUM.find(rn)!!
        val acc = m.groupValues[1]; val numeral = m.groupValues[2]
        if ((ext == "7" || ext == "9") && iv.size == 3) {
            iv += when {
                numeral == numeral.lowercase() -> 10
                numeral == "V" || (numeral == "VII" && acc == "b") -> 10
                else -> 11
            }
        }
        if (ext == "9" || ext == "add9") {
            val skip = (numeral.uppercase() in listOf("III", "VII") && acc == "") ||
                (mode == "minor" && numeral.uppercase() == "V" && acc == "") || (iv.size >= 3 && iv[2] == 6)
            if (!skip) iv += 14
        }
        return rootOff to iv
    }

    private fun meanI(v: List<Int>): Double = Signal.mean(DoubleArray(v.size) { v[it].toDouble() })

    /** 화음 구성음을 lo~hi 안에서, 직전 화음과 가장 덜 움직이게 쌓는다 */
    fun voiceChord(pcs0: List<Int>, prev: List<Int>?, lo: Int, hi: Int): List<Int> {
        val pcs = pcs0.distinct()
        val cands = ArrayList<List<Int>>()
        for (rot in pcs.indices) {
            val order = pcs.subList(rot, pcs.size) + pcs.subList(0, rot)
            val first = lo + Math.floorMod(order[0] - lo, 12)
            var stack = mutableListOf(first)
            for (pc in order.drop(1)) stack += stack.last() + (Math.floorMod(pc - stack.last(), 12).let { if (it == 0) 12 else it })
            while (stack.last() <= hi) { cands += stack.toList(); stack = stack.map { it + 12 }.toMutableList() }
        }
        if (cands.isEmpty()) return pcs.map { lo + Math.floorMod(it - lo, 12) }.sorted()
        if (!prev.isNullOrEmpty()) {
            val pm = meanI(prev)
            return cands.minBy { c -> c.sumOf { p -> prev.minOf { q -> abs(p - q) } }.toDouble() + 0.3 * abs(meanI(c) - pm) }
        }
        val mid = (lo + hi) / 2.0
        return cands.minBy { abs(meanI(it) - mid) }
    }

    /** 기타 코드 보이싱: 맨 위 음이 targetTop에 가깝고, 직전과 덜 움직이며, 뭉치지 않는 것 */
    fun gtrVoicing(pcs0: List<Int>, targetTop: Double, prev: List<Int>?, lo: Int = 52, hi: Int = 76): List<Int> {
        var pcs = pcs0.distinct().take(4)
        val p0 = pcs[0]
        pcs = pcs.sortedBy { Math.floorMod(it - p0, 12) }
        val cands = ArrayList<List<Int>>()
        for (rot in pcs.indices) {
            val order = pcs.subList(rot, pcs.size) + pcs.subList(0, rot)
            var first = lo + Math.floorMod(order[0] - lo, 12)
            while (first <= hi) {
                val stack = mutableListOf(first)
                for (pc in order.drop(1)) stack += stack.last() + (Math.floorMod(pc - stack.last(), 12).let { if (it == 0) 12 else it })
                if (stack.last() <= hi) cands += stack.toList()
                first += 12
            }
        }
        if (cands.isEmpty()) return pcs.map { lo + Math.floorMod(it - lo, 12) }.sorted()
        fun score(c: List<Int>): Double {
            var s = abs(c.last() - targetTop).toDouble()
            if (!prev.isNullOrEmpty()) s += 0.15 * c.sumOf { p -> prev.minOf { q -> abs(p - q) } }
            for (i in 0 until c.size - 1) {
                val a = c[i]; val b = c[i + 1]
                if (b - a == 1) s += 5 else if (b - a == 2 && a < 64) s += 12
            }
            if (c[0] < 57) s += 1.5 * (57 - c[0])
            return s
        }
        return cands.minBy { score(it) }
    }

    fun smoothstep(a: Double, b: Double, x: Double): Double {
        val t = min(max((x - a) / max(b - a, 1e-9), 0.0), 1.0)
        return t * t * (3 - 2 * t)
    }
}

/** 장르 숫자(genres.py GENRES 중 뼈대에 쓰는 것) */
data class GenreSpec(val name: String, val tempoRatio: Double, val bpmLo: Int, val bpmHi: Int, val bpmMax: Int, val tempoPush: Double,
                     val tempoHold: Boolean, val cadenceFollow: Double, val grid: Boolean, val breakdown: Boolean,
                     val forms: Boolean, val functionalHarmony: Boolean, val hasLead: Boolean, val ext: String)

object Genres {
    val ALL = mapOf(
        "lofi" to GenreSpec("lofi", 0.75, 70, 92, 92, 0.0, false, 0.3, true, true, false, false, false, "9"),
        "jazz" to GenreSpec("jazz", 0.95, 92, 132, 172, 0.35, false, 0.3, true, true, false, false, false, "9"),
        "pop" to GenreSpec("pop", 1.08, 114, 134, 136, 0.05, true, 0.12, false, false, true, true, true, "add9"),
    )
}

/** pop 곡 구성(forms.py) */
data class FormSpec(val key: String, val name: String, val intro: String, val sec: Double, val sections: List<Pair<String, Double>>)

object Forms {
    val ALL = linkedMapOf(
        "basic" to FormSpec("basic", "기본", "normal", 120.0, listOf("V" to 1.2, "C" to 1.0, "V" to 1.0, "C" to 1.4)),
        "sabi" to FormSpec("sabi", "サビ 시작(후렴 훅으로 터뜨리고 힘 뺐다가 다시 쌓기)", "sabi", 150.0,
            listOf("A0" to 1.4, "P" to 0.6, "C" to 1.0, "V" to 0.9, "P" to 0.5, "C" to 1.4)),
        "jpop" to FormSpec("jpop", "J-pop 정석(A-B-サビ x2, 간주, C메로, 転調 마지막 サビ)", "normal", 200.0,
            listOf("V" to 1.0, "P" to 0.6, "C" to 1.0, "K" to 0.4, "V" to 0.8, "P" to 0.5, "C" to 1.0, "D" to 0.7, "C+" to 1.3)),
        "rock" to FormSpec("rock", "록·애니송형(サビ 시작, 기타 솔로, 転調)", "sabi", 170.0,
            listOf("V" to 1.0, "P" to 0.5, "C" to 1.0, "K" to 0.7, "P" to 0.5, "C+" to 1.4)),
    )
    const val MOD_STEP = 1
    val INTRO_KINDS = listOf("normal", "sabi", "drums", "guitar", "piano", "bass", "synth")
    /** 한 악기씩 시작하는 인트로의 4마디 단계: (단계, 울릴 트랙) */
    val INTRO_STAGES = mapOf(
        "drums" to listOf(4 to listOf("drums", "gtr", "egtr")),
        "guitar" to listOf(4 to listOf("gtr", "arp"), 4 to listOf("gtr", "arp", "drums", "bass")),
        "piano" to listOf(3 to listOf("keys"), 4 to listOf("keys", "drums", "bass")),
        "bass" to listOf(4 to listOf("bass"), 4 to listOf("bass", "drums", "gtr")),
        "synth" to listOf(3 to listOf("pad"), 4 to listOf("pad", "arp", "drums", "bass")),
    )
    const val DRUM_SOLO_MAX_SEC = 5.0
    val SOLO_STARTS = listOf("drums", "guitar", "piano", "bass", "synth")
    const val RUN_START_CADENCE = 150.0
}
