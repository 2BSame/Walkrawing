package com.walkrawing.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * 새 장르 소리 섞기(newgenres/song.py render): 묶음(드럼·베이스·나머지)별 FluidSynth + 직접 합성한 소리
 * (도시 소음 city.py · 사물놀이 korean.py · 국악 녹음 sampler.py) → 필터 · 덕킹 · 공간 잔향 · 글루 → 정규화.
 */
object NgMix {
    private const val SR = Dsp.SR

    class Mix(val room: Double, val level: Double, val gains: Map<String, Double>, val duck: Pair<Double, Double>?,
              val space: Pair<Double, Double>?, val glue: Double? = null)

    val MIX = mapOf(
        "ambient" to Mix(0.9, 0.7, mapOf("bass" to 2.2, "music" to 1.0), null, 3.8 to 0.35),
        "citypop" to Mix(0.5, 0.4, mapOf("drums" to 1.1, "bass" to 0.95, "music" to 0.8, "city" to 0.42), 0.15 to 0.1, 1.2 to 0.08),
        "pungak" to Mix(0.5, 0.4, mapOf("drums" to 0.24, "bass" to 3.0, "music" to 1.0), null, 2.2 to 0.2, 2.0),
        "bossa" to Mix(0.4, 0.35, mapOf("drums" to 2.2, "bass" to 0.75, "music" to 1.0), null, 1.6 to 0.12),
        "dnb" to Mix(0.6, 0.5, mapOf("drums" to 1.0, "bass" to 0.9, "music" to 0.75), 0.3 to 0.12, null),
    )

    /** song.py eq: 고역·저역 차단(2차), 고역·저역 선반(배율) */
    fun eq(x: Stereo, hp: Double? = null, lp: Double? = null, hs: Pair<Double, Double>? = null, ls: Pair<Double, Double>? = null): Stereo {
        var y = x
        if (hp != null) y = Dsp.sosfilt(Dsp.butter(2, "high", hp), y)
        if (lp != null) y = Dsp.sosfilt(Dsp.butter(2, "low", lp), y)
        if (hs != null) { val h = Dsp.sosfilt(Dsp.butter(2, "high", hs.first), y); y = y.copy().also { it.add(h, hs.second - 1) } }
        if (ls != null) { val h = Dsp.sosfilt(Dsp.butter(2, "low", ls.first), y); y = y.copy().also { it.add(h, ls.second - 1) } }
        return y
    }

    /** 묶음 압축(문턱 = 곡 소리 크기 상위 30%) */
    private fun glue(x: Stereo, ratio: Double, att: Double = 0.01, rel: Double = 0.18) {
        val n = x.size
        val c = exp(-1 / (0.02 * SR))
        val lv = FloatArray(n)
        var y = 0.0; var lmax = -1e9
        for (i in 0 until n) {
            val m = (x.l[i] + x.r[i]) / 2.0
            y = (1 - c) * m * m + c * y
            val v = 20 * log10(sqrt(y + 1e-12) + 1e-9)
            lv[i] = v.toFloat(); lmax = max(lmax, v)
        }
        val sel = lv.filter { it > lmax - 40 }.toFloatArray()
        sel.sort()
        val pos = 0.7 * (sel.size - 1); val i0 = pos.toInt()
        val th = if (sel.isEmpty()) 0.0 else sel[i0] + (pos - i0) * (sel[min(i0 + 1, sel.size - 1)] - sel[i0])
        val a = exp(-1 / (att * SR)).pow(64); val r = exp(-1 / (rel * SR)).pow(64)
        var g = 0.0
        var i = 0
        while (i < n) {
            val t = -max(0.0, lv[i] - th) * (1 - 1 / ratio)
            val cc = if (t < g) a else r
            g = cc * g + (1 - cc) * t
            val gain = 10.0.pow(g / 20).toFloat()
            for (k in i until min(n, i + 64)) { x.l[k] *= gain; x.r[k] *= gain }
            i += 64
        }
    }

    private fun duck(kicks: List<Double>, n: Int, depth: Double, release: Double): FloatArray {
        val env = FloatArray(n) { 1f }
        val L = (release * 5 * SR).toInt()
        val curve = FloatArray(L) { (1.0 - depth * exp(-it / (release * SR))).toFloat() }
        for (k in kicks) {
            val i = (k * SR).toInt()
            if (i >= n) continue
            for (j in 0 until min(L, n - i)) env[i + j] = min(env[i + j], curve[j])
        }
        return env
    }

    /** 긴 잔향(잡음 임펄스 합성곱): dry + wet·잔향, 길이는 len(x) + 1초 */
    private fun space(x: Stereo, t60: Double, wet: Double, seed: Long = 1): Stereo {
        val rng = NpRandom(seed)
        val n = (t60 * SR).toInt()
        val outLen = x.size + SR
        val out = Stereo(outLen)
        System.arraycopy(x.l, 0, out.l, 0, x.size); System.arraycopy(x.r, 0, out.r, 0, x.size)
        for (c in 0 until 2) {
            val ir = DoubleArray(n) { rng.normal(0.0, 1.0) * exp(-6.9 * (it.toDouble() / SR) / t60) }
            for (i in 0 until (0.02 * SR).toInt()) ir[i] = 0.0
            var e = 0.0; for (v in ir) e += v * v
            val s = sqrt(e); for (i in ir.indices) ir[i] /= s
            val w = Dsp.convolve(if (c == 0) x.l else x.r, ir, outLen)
            val dst = if (c == 0) out.l else out.r
            for (i in 0 until outLen) dst[i] = (dst[i] + wet * w[i]).toFloat()
        }
        return out
    }

    /** FluidSynth 연주(묶음 MIDI → -1~1 스테레오). 폰은 NativeAudio, 테스트는 미리 만든 WAV */
    fun interface Fluid { fun render(midi: ByteArray, reverb: DoubleArray): Stereo }

    /** 섞은 결과(-1dBFS 정규화, 아직 16비트 아님) */
    fun render(song: NewGenres.NgSong, fluid: Fluid, gugak: Gugak?): Stereo {
        val mix = song.mix!!
        val reverb = doubleArrayOf(mix.room, mix.level, 0.8, 0.4)
        val stems = LinkedHashMap<String, Stereo>()
        for (st in song.stems) stems[st] = fluid.render(song.stemMidi(st), reverb)
        val n = max(stems.values.maxOfOrNull { it.size } ?: 0, ((song.endSec() + song.tail) * SR).toInt())
        fun addExtra(name: String, a: Stereo) {
            val cur = stems[name]
            if (cur == null) stems[name] = a else { cur.addAt(a.resized(min(a.size, cur.size)), 0) }
        }
        when (song.genre) {
            "citypop" -> addExtra("city", City.bed(song, n, song.seed))
            "pungak" -> {
                addExtra("drums", Korean.renderHits(song.hits, n, song.seed, gugak))
                gugak?.release()                                    // 트랙마다 쓴 녹음만 펼치고, 다 그리면 버린다
                if (gugak != null && song.sampled.isNotEmpty()) {
                    val music = Stereo(n)
                    val mel = listOf(Triple("gayageum", "gayageum", -0.3 to 0.43), Triple("haegeum", "haegeum", 0.35 to 0.34),
                        Triple("taepyeongso", "taepyeongso", 0.2 to 0.42), Triple("piri", "piri", -0.1 to 0.3),
                        Triple("tp_vib", "taepyeongso_vib", 0.2 to 0.42), Triple("tp_fall", "taepyeongso_fall", 0.2 to 0.42))
                    val melEq = mapOf("gayageum" to { x: Stereo -> eq(x, hp = 140.0) }, "haegeum" to { x: Stereo -> eq(x, hp = 200.0, hs = 5000.0 to 0.6) },
                        "taepyeongso" to { x: Stereo -> eq(x, hp = 300.0, hs = 4000.0 to 0.5) }, "piri" to { x: Stereo -> eq(x, hp = 220.0, hs = 4500.0 to 0.45) })
                    for ((tr, nm, pg) in mel) {
                        val f = melEq[tr] ?: melEq.getValue("taepyeongso")
                        music.add(f(Sampler.renderTrack(song, tr, nm, n, pg.first, pg.second, gugak)))
                        gugak.release()
                    }
                    addExtra("music", music)
                    addExtra("bass", eq(Sampler.renderTrack(song, "geomungo", "geomungo", n, 0.1, 0.17, gugak), hp = 55.0))
                    gugak.release()
                }
            }
        }
        for ((name, pts0) in song.filters) {
            val a = stems[name] ?: continue
            if (pts0.isEmpty()) continue
            val sos = song.filterBand?.let { Dsp.butter(3, "band", it.first.toDouble(), it.second.toDouble()) } ?: Dsp.butter(4, "low", 420.0)
            val lp = Dsp.sosfilt(sos, a)
            val pts = pts0.sortedWith(compareBy({ it.first }, { it.second }))
            val xp = DoubleArray(pts.size) { pts[it].first }; val fp = DoubleArray(pts.size) { pts[it].second }
            for (i in 0 until a.size) {
                val amt = Dsp.interp(i.toDouble() / SR, xp, fp)
                a.l[i] = (amt * lp.l[i] + (1 - amt) * a.l[i]).toFloat(); a.r[i] = (amt * lp.r[i] + (1 - amt) * a.r[i]).toFloat()
            }
        }
        var out = Stereo(n)
        val env = mix.duck?.let { duck(song.kicks(), n, it.first, it.second) }
        for ((stem, a0) in stems) {
            val a = a0.resized(n)
            val g = mix.gains[stem] ?: 1.0
            val useEnv = env != null && stem != "drums" && stem != "city"
            for (i in 0 until n) {
                val e = if (useEnv) env!![i] else 1f
                out.l[i] += (a.l[i] * g).toFloat() * e; out.r[i] += (a.r[i] * g).toFloat() * e
            }
        }
        mix.space?.let { (t60, wet) -> out = space(out, t60, wet) }
        mix.glue?.let { glue(out, it) }
        out.scale(1 / max(out.peak(), 1e-9))
        Dsp.tanhNorm(out, 1.25)
        val fade = 2 * SR
        for (k in 0 until fade) { val i = out.size - fade + k; if (i < 0) continue; val w = (1.0 - k.toDouble() / (fade - 1)).toFloat(); out.l[i] *= w; out.r[i] *= w }
        out.scale(0.89 / max(out.peak(), 1e-9))
        return out
    }

    // ======================================================================= 도시 소음(city.py)
    object City {
        private fun t(i: Int) = i.toDouble() / SR
        private fun add(out: Stereo, x: Stereo, i: Int) { if (i < out.size) out.addAt(x, i) }

        private fun footstep(rng: NpRandom, vel: Double): DoubleArray {
            val n = (0.12 * SR).toInt()
            val s1 = Dsp.band(Dsp.normalArray(rng, n), 900.0, 4500.0)
            val s2 = Dsp.high(Dsp.normalArray(rng, n), 3000.0)
            return DoubleArray(n) { i -> val tt = t(i)
                val thud = sin(2 * PI * (62 + 30 * exp(-tt / 0.015)) * tt) * exp(-tt / 0.03)
                (0.9 * thud + 0.45 * s1[i] * exp(-tt / 0.018) + s2[i] * exp(-((tt - 0.035) / 0.012).pow(2)) * 0.35) * vel }
        }

        private fun carPass(rng: NpRandom, dur: Double = 4.0): Stereo {
            val n = (dur * SR).toInt()
            val rumble = Dsp.low(Dsp.normalArray(rng, n), 380.0)
            val hiss = Dsp.band(Dsp.normalArray(rng, n), 700.0, 3200.0)
            var ph = 0.0
            val eng = DoubleArray(n) { i -> ph += 85 * (1 + 0.06 * tanh((dur / 2 - t(i)) * 2)); sign(sin(2 * PI * ph / SR)) * 0.15 }
            val engF = Dsp.low(eng, 500.0)
            val side = if (rng.random() < 0.5) 1 else -1
            val out = Stereo(n)
            for (i in 0 until n) {
                val tt = t(i); val bell = exp(-((tt - dur / 2) / (dur / 5)).pow(2))
                val x = (rumble[i] * 0.8 + hiss[i] * 0.6 * bell.pow(1.5) + engF[i]) * bell
                val p = tanh((tt - dur / 2) * 1.2) * side * 0.8
                out.l[i] = (x * sqrt((1 - p) / 2)).toFloat(); out.r[i] = (x * sqrt((1 + p) / 2)).toFloat()
            }
            return out
        }

        private fun crosswalk(dur: Double = 3.2): Stereo {
            val n = (dur * SR).toInt()
            val x = DoubleArray(n) { i -> val tt = t(i); val gate = if (tt % 0.16 < 0.07) 1.0 else 0.0
                (0.6 * sin(2 * PI * 1180 * tt) + 0.25 * sin(2 * PI * 2360 * tt)) * gate }
            val y = Dsp.low(x, 3000.0)
            for (i in 0 until n) { val tt = t(i); y[i] *= min(1.0, tt / 0.2) * min(1.0, (dur - tt) / 0.3) }
            return Dsp.pan(y, 0.55)
        }

        private fun hornMono(): DoubleArray {
            val n = (0.42 * SR).toInt()
            val x = DoubleArray(n) { i -> val tt = t(i); sign(sin(2 * PI * 370 * tt)) + sign(sin(2 * PI * 466 * tt)) }
            val y = Dsp.low(x, 1600.0)
            for (i in 0 until n) { val tt = t(i); y[i] *= min(1.0, tt / 0.02) * min(1.0, (0.42 - tt) / 0.06) }
            return y
        }
        private fun horn() = Dsp.pan(hornMono(), -0.5)

        private fun doubleHorn(): Stereo {
            val h = horn(); val m = (0.2 * SR).toInt(); val gap = (0.07 * SR).toInt()
            val out = Stereo(m + gap + m)
            for (i in 0 until m) {
                val w = 1 - 0.3 * i / max(m - 1, 1)
                out.l[i] = (h.l[i] * w).toFloat(); out.r[i] = (h.r[i] * w).toFloat()
                out.l[m + gap + i] = h.l[i]; out.r[m + gap + i] = h.r[i]
            }
            return out
        }

        private val DTMF = mapOf('1' to (697 to 1209), '2' to (697 to 1336), '3' to (697 to 1477), '4' to (770 to 1209), '5' to (770 to 1336),
            '6' to (770 to 1477), '7' to (852 to 1209), '8' to (852 to 1336), '9' to (852 to 1477), '*' to (941 to 1209), '0' to (941 to 1336), '#' to (941 to 1477))

        private fun keypad(rng: NpRandom, d: Char, dur: Double = 0.09): Stereo {
            val n = ((dur + 0.04) * SR).toInt()
            val (lo, hi) = DTMF.getValue(d)
            val click = Dsp.high(Dsp.normalArray(rng, n), 2000.0)
            val x = DoubleArray(n) { i -> val tt = t(i); val gate = min(tt / 0.003, (dur - tt) / 0.006).coerceIn(0.0, 1.0)
                (sin(2 * PI * lo * tt) + sin(2 * PI * hi * tt)) * gate * 0.5 + click[i] * exp(-tt / 0.003) * 0.6 }
            val y = Dsp.band(x, 450.0, 3800.0)
            val th = tanh(2.2)
            for (i in 0 until n) y[i] = tanh(2.2 * y[i]) / th
            return Dsp.pan(y, 0.35)
        }

        private val VOWELS = listOf(Triple(730.0, 1090.0, 2440.0), Triple(530.0, 1840.0, 2480.0), Triple(270.0, 2290.0, 3010.0),
            Triple(570.0, 840.0, 2410.0), Triple(300.0, 870.0, 2240.0), Triple(660.0, 1700.0, 2400.0))
        private fun bp(x: DoubleArray, fc: Double, bw: Double) = Dsp.band(x, max(60.0, fc - bw), fc + bw)

        private fun voice(rng: NpRandom, dur: Double, f0: Double, laugh: Boolean = false): DoubleArray {
            val n = (dur * SR).toInt()
            val x = DoubleArray(n)
            var tt = 0.0
            while (tt < dur - 0.12) {
                val syl: Double; val gap: Double
                if (laugh) { syl = 0.1; gap = 0.06 }
                else { syl = rng.uniform(0.07, 0.2); gap = if (rng.random() < 0.18) rng.uniform(0.25, 0.6) else rng.uniform(0.0, 0.04) }
                val m = (syl * SR).toInt(); val i0 = (tt * SR).toInt()
                if (i0 + m >= n) break
                val jit = 1 + 0.07 * rng.normal()
                var ph = 0.0
                val nz = Dsp.normalArray(rng, m)
                val src = DoubleArray(m) { i -> val s = t(i)
                    ph += f0 * jit * (1 + (if (laugh) 0.18 else 0.06) * sin(PI * s / syl)) / SR
                    2 * (ph % 1) - 1 + (if (laugh) 0.6 else 0.15) * nz[i] }
                val (f1, f2, f3) = VOWELS[if (laugh) 0 else rng.integers(VOWELS.size)]
                val a = bp(src, f1, 90.0); val b = bp(src, f2, 120.0); val c = bp(src, f3, 180.0)
                val y = DoubleArray(m) { i -> (a[i] + 0.6 * b[i] + 0.25 * c[i]) * min(t(i) / 0.015, (syl - t(i)) / 0.03).coerceIn(0.0, 1.0) }
                if (!laugh && rng.random() < 0.35) {
                    val cons = Dsp.band(Dsp.normalArray(rng, m), 2500.0, 7000.0)
                    for (i in 0 until m) y[i] += cons[i] * exp(-t(i) / 0.015) * 0.3
                }
                for (i in 0 until m) x[i0 + i] += y[i]
                tt += syl + gap
            }
            return x
        }

        private fun chatter(rng: NpRandom, dur: Double, voices: Int = 3): Stereo {
            val n = (dur * SR).toInt()
            val out = Stereo(n)
            repeat(voices) {
                val f0 = if (rng.random() < 0.5) rng.uniform(100.0, 140.0) else rng.uniform(185.0, 250.0)
                val st = rng.uniform(0.0, 0.4 * dur)
                val x = voice(rng, dur - st, f0)
                add(out, Dsp.pan(x, rng.uniform(-0.8, 0.8)), (st * SR).toInt())
            }
            if (rng.random() < 0.4) {
                val st = rng.uniform(0.2, 0.7) * dur
                val v = voice(rng, 0.75, rng.uniform(200.0, 260.0), laugh = true).map { it * 1.3 }.toDoubleArray()
                add(out, Dsp.pan(v, rng.uniform(-0.6, 0.6)), (st * SR).toInt())
            }
            val hp = Dsp.butter(2, "high", 150.0); val lp = Dsp.butter(2, "low", 3500.0)
            val y = Dsp.sosfilt(lp, Dsp.sosfilt(hp, out))
            val pk = max(y.peak(), 1e-9)
            for (i in 0 until n) {
                val f = min(i / (0.4 * SR), (n - i) / (0.6 * SR)).coerceIn(0.0, 1.0)
                y.l[i] = (y.l[i] / pk * f).toFloat(); y.r[i] = (y.r[i] / pk * f).toFloat()
            }
            return y
        }

        private fun scaled(x: Stereo, g: Double) = x.scale(g)

        fun bed(song: NewGenres.NgSong, n: Int, seed: Long): Stereo {
            val rng = NpRandom(seed + 77)
            val out = Stereo(n); val pts = Stereo(n)
            val phr = song.phrases
            val starts = phr.indices.map { song.sec(it * 16) } + song.endSec()
            val secs: List<String?> = song.sections ?: List(phr.size) { null }
            val daySteps = if (song.daySteps != 0) song.daySteps else Math.rint(phr.sumOf { it.steps }).toInt()
            fun dial(digits: String, beat: Double, step: Double = 0.5, gain: Double = 0.26) {
                for ((k, d) in digits.withIndex()) if (d in DTMF) add(pts, scaled(keypad(rng, d), gain), (song.sec(beat + k * step) * SR).toInt())
            }
            for ((i, p) in phr.withIndex()) {
                val t0 = starts[i]; val t1 = starts[i + 1]
                val b0 = i * 16
                if (i == 0) dial(daySteps.toString(), b0 + 5.0)
                else if (secs[i] == "브레이크다운" && secs[i - 1] != "브레이크다운") dial(p.clock.replace(":", ""), b0 + 1.0)
                if (p.stop > 0.12 || i == 0 || secs[i] == "브레이크다운" || p.role == "break") {
                    val d = min(t1 - t0, rng.uniform(4.0, 6.5))
                    val c = chatter(rng, d, rng.integers(2L, 5L).toInt())
                    add(out, scaled(c, 0.2), (rng.uniform(t0, max(t0, t1 - d)) * SR).toInt())
                }
                if (secs[i] == "본 구간" && i > 0 && secs[i - 1] != "본 구간") {
                    add(pts, scaled(carPass(rng, 4.0), 0.75), ((t0 - 2.0) * SR).toInt())
                    add(pts, scaled(doubleHorn(), 0.17), (song.sec(b0 - 1.0) * SR).toInt())
                }
            }
            // 먼 차 소리(브라운 노이즈)
            val brown = DoubleArray(n); var acc = 0.0
            for (i in 0 until n) { acc += rng.normal(0.0, 1.0); brown[i] = acc }
            val bf = Dsp.low(Dsp.high(brown, 25.0), 300.0)
            var bm = 1e-9; for (v in bf) bm = max(bm, abs(v))
            val sh = (0.013 * SR).toInt()
            val base = DoubleArray(n) { i -> bf[i] / bm * (0.7 + 0.3 * sin(2 * PI * i / SR / 23.0)) * 0.14 }
            for (i in 0 until n) { out.l[i] += base[i].toFloat(); out.r[i] += base[Math.floorMod(i - sh, n)].toFloat() }
            for ((i, p) in phr.withIndex()) {
                val t0 = starts[i]; val t1 = starts[i + 1]
                val quiet = p.level <= 1 || p.role in listOf("intro", "outro", "break")
                repeat(rng.poisson(0.6 + 1.6 * p.energy)) {
                    val car = carPass(rng, rng.uniform(3.0, 5.0)); val g = rng.uniform(0.35, 0.7)
                    add(out, scaled(car, g), (rng.uniform(t0, t1) * SR).toInt())
                }
                if (p.stop > 0.12 || p.role == "break") add(out, scaled(crosswalk(), 0.22), ((t0 + 0.3 * (t1 - t0)) * SR).toInt())
                val cad = p.cadence?.takeIf { it != 0.0 } ?: 110.0
                val step = 60.0 / cad
                var tt = t0 + rng.uniform(0.0, step); var k = 0
                while (tt < t1 && p.stop < 0.6) {
                    val v = (if (quiet) 0.55 else 0.22) * rng.uniform(0.75, 1.0)
                    add(out, Dsp.pan(footstep(rng, v), if (k % 2 == 1) -0.25 else 0.25), (tt * SR).toInt())
                    tt += step * rng.uniform(0.97, 1.03); k++
                }
            }
            val j = phr.indices.maxBy { phr[it].energy }
            add(pts, scaled(horn(), 0.16), ((starts[j] + 0.6 * (starts[j + 1] - starts[j])) * SR).toInt())
            val far = secs.indices.filter { secs[it] == "브레이크다운" }
            if (far.isNotEmpty()) {
                val i = far[far.size / 2]
                val h = horn(); val fh = Stereo(Dsp.sosfilt(Dsp.butter(2, "low", 900.0), h.l), Dsp.sosfilt(Dsp.butter(2, "low", 900.0), h.r))
                add(out, scaled(fh, 0.1), ((starts[i] + 0.7 * (starts[i + 1] - starts[i])) * SR).toInt())
            }
            var tt = song.endSec(); var k = 0
            val cad = phr.last().cadence?.takeIf { it != 0.0 } ?: 110.0
            val total = n.toDouble() / SR
            while (tt < total - 0.2) {
                val f = max(0.0, 1 - (tt - song.endSec()) / max(total - song.endSec(), 1e-3))
                add(out, Dsp.pan(footstep(rng, 0.5 * f), if (k % 2 == 1) -0.25 else 0.25), (tt * SR).toInt())
                tt += 60.0 / cad; k++
            }
            val gt = arrayListOf(0.0); val gv = arrayListOf(1.0)
            for ((i, p) in phr.withIndex()) {
                val quiet = p.level <= 1 || p.role in listOf("intro", "outro", "break") || secs[i] == "도입" || secs[i] == "브레이크다운"
                gt += starts[i] + 0.5; gt += starts[i + 1] - 0.5
                val v = if (quiet) 0.75 else 0.45; gv += v; gv += v
            }
            gt += song.endSec() + 0.5; gt += total; gv += 1.0; gv += 1.0
            val xp = gt.toDoubleArray(); val fp = gv.toDoubleArray()
            for (i in 0 until n) {
                val g = Dsp.interp(i.toDouble() / SR, xp, fp)
                out.l[i] = (out.l[i] * g + pts.l[i]).toFloat(); out.r[i] = (out.r[i] * g + pts.r[i]).toFloat()
            }
            return out
        }
    }

    // ======================================================================= 사물놀이(korean.py)
    object Korean {
        private fun t(i: Int) = i.toDouble() / SR
        private fun sweep(f: (Int) -> Double, n: Int): DoubleArray { var ph = 0.0; return DoubleArray(n) { ph += f(it); sin(2 * PI * ph / SR) } }

        private fun kkwaenggwari(rng: NpRandom, muted: Boolean = false): DoubleArray {
            val dur = if (muted) 0.07 else 0.5
            val n = (dur * SR).toInt()
            val f0 = 1450 * rng.uniform(0.99, 1.01)
            val x = DoubleArray(n)
            for ((r, a) in listOf(1.0 to 1.0, 1.51 to 0.8, 2.14 to 0.55, 2.79 to 0.45, 3.43 to 0.3, 4.22 to 0.2, 5.1 to 0.12)) {
                val ph = rng.uniform(0.0, 6.28)
                for (i in 0 until n) x[i] += a * sin(2 * PI * f0 * r * t(i) + ph) * exp(-t(i) / (dur * 0.28 / r.pow(0.25)))
            }
            val click = Dsp.high(Dsp.normalArray(rng, n), 3500.0)
            return DoubleArray(n) { (0.5 * x[it] + 0.8 * click[it] * exp(-t(it) / 0.004)) * (if (muted) 0.7 else 1.0) }
        }

        private fun jing(rng: NpRandom): DoubleArray {
            val n = (5.0 * SR).toInt()
            val x = DoubleArray(n)
            for ((r, a, d) in listOf(Triple(1.0, 1.0, 2.6), Triple(1.004, 0.6, 2.6), Triple(2.01, 0.45, 1.6), Triple(2.98, 0.3, 1.1),
                    Triple(4.1, 0.18, 0.7), Triple(5.3, 0.1, 0.5))) {
                val s = sweep({ 112 * (1 + 0.025 * (1 - exp(-t(it) / 0.8))) * r }, n)
                for (i in 0 until n) x[i] += a * s[i] * exp(-t(i) / d)
            }
            val thump = Dsp.low(Dsp.normalArray(rng, n), 300.0)
            return DoubleArray(n) { (x[it] * min(1.0, t(it) / 0.018) + thump[it] * exp(-t(it) / 0.05) * 0.5) * 0.55 }
        }

        private fun drum(rng: NpRandom, fHi: Double, fLo: Double, drop: Double, decay: Double, nb: Pair<Double, Double>, nd: Double, amt: Double): DoubleArray {
            val n = (decay * 5 * SR).toInt()
            val s = sweep({ fLo + (fHi - fLo) * exp(-t(it) / drop) }, n)
            val nz = Dsp.band(Dsp.normalArray(rng, n), nb.first, nb.second)
            return DoubleArray(n) { s[it] * exp(-t(it) / decay) + amt * nz[it] * exp(-t(it) / nd) }
        }
        private fun kung(rng: NpRandom) = drum(rng, 140.0, 86.0, 0.025, 0.28, 80.0 to 900.0, 0.02, 0.5)
        private fun deok(rng: NpRandom) = drum(rng, 520.0, 380.0, 0.01, 0.05, 1800.0 to 7000.0, 0.018, 1.1).map { it * 0.8 }.toDoubleArray()
        private fun buk(rng: NpRandom) = drum(rng, 115.0, 68.0, 0.035, 0.42, 60.0 to 700.0, 0.03, 0.6).map { it * 1.1 }.toDoubleArray()
        private fun bukRim(rng: NpRandom): DoubleArray {
            val n = (0.12 * SR).toInt()
            val click = Dsp.band(Dsp.normalArray(rng, n), 1500.0, 6500.0)
            return DoubleArray(n) { val tt = t(it)
                val body = sin(2 * PI * 640 * tt) * exp(-tt / 0.016) + 0.6 * sin(2 * PI * 1230 * tt) * exp(-tt / 0.01)
                (0.6 * body + 0.9 * click[it] * exp(-tt / 0.007)) * 0.75 }
        }

        private val PAN = mapOf("kkwaeng" to -0.35, "kkwaeng_m" to -0.35, "jing" to 0.4, "kung" to -0.05, "deok" to 0.08, "deong" to 0.0, "buk" to 0.2, "buk_rim" to 0.2)
        private val KIT_GAIN = mapOf("kung" to 0.8, "deok" to 0.75, "deong" to 0.85, "kkwaeng" to 0.42, "kkwaeng_m" to 0.4, "jing" to 0.6, "buk" to 0.8)
        private val BUS = mapOf("kung" to "janggu", "deok" to "janggu", "deong" to "janggu", "kkwaeng" to "kkwaeng", "kkwaeng_m" to "kkwaeng",
            "jing" to "jing", "buk" to "buk", "buk_rim" to "buk")

        fun renderHits(hits: List<NewGenres.Hit>, n: Int, seed: Long, gugak: Gugak?): Stereo {
            val rng = NpRandom(seed + 5)
            val useKit = gugak != null
            val buses = LinkedHashMap<String, Stereo>()
            for (h in hits) {
                var x: DoubleArray? = null
                if (useKit) gugak!!.kitHit(h.kind, h.vel, rng)?.let { s -> val g = (KIT_GAIN[h.kind] ?: 0.7) * 1.9; x = DoubleArray(s.size) { (s.l[it] + s.r[it]) / 2.0 * g } }
                if (x == null) x = when (h.kind) {
                    "deong" -> { val a = kung(rng); val b = deok(rng); DoubleArray(max(a.size, b.size)) { (if (it < a.size) a[it] * 0.92 else 0.0) + (if (it < b.size) b[it] else 0.0) } }
                    "kkwaeng" -> kkwaenggwari(rng); "kkwaeng_m" -> kkwaenggwari(rng, true); "jing" -> jing(rng)
                    "kung" -> kung(rng); "deok" -> deok(rng); "buk" -> buk(rng); else -> bukRim(rng)
                }
                val p = (PAN[h.kind] ?: 0.0) + h.pan
                val i = (h.t * SR).toInt()
                if (i >= n) continue
                val out = buses.getOrPut(if (useKit) BUS[h.kind] ?: h.kind else "all") { Stereo(n) }
                val g = h.vel / 127.0
                val gl = sqrt((1 - p) / 2); val gr = sqrt((1 + p) / 2)
                val xx = x!!
                for (k in 0 until min(xx.size, n - i)) { out.l[i + k] += (xx[k] * g * gl).toFloat(); out.r[i + k] += (xx[k] * g * gr).toFloat() }
            }
            val total = Stereo(n)
            for ((name, x) in buses) {
                if (!useKit) { total.add(x); continue }
                when (name) {
                    "janggu" -> total.add(eq(x, hp = 100.0), 1.05)
                    "kkwaeng" -> total.add(eq(x, hp = 700.0), 1.0)
                    "buk" -> total.add(eq(x, lp = 3500.0, ls = 140.0 to 1.8), 2.0)
                    else -> total.add(x)
                }
            }
            return total
        }
    }

    // ======================================================================= 국악 녹음(sampler.py)
    /** 국악 녹음 묶음(앱에 든 gugak.json + Ogg, 또는 테스트용 원음) */
    interface Gugak {
        /** 선율 악기: 층(약·중·강)마다 [(음높이, 녹음)], 뜯는 악기인지 */
        fun melodic(name: String): Pair<List<List<Pair<Double, Stereo>>>, Boolean>
        /**
         * melodic과 같지만 녹음은 실제로 쓸 때 읽는다(2026-11-26: 국악 녹음을 악기마다 통째로 펼치면 수백 MB라 폰 메모리가 모자랐다).
         * 기본은 melodic을 그대로 감싼다(테스트용 원음).
         */
        fun melodicLazy(name: String): Pair<List<List<Pair<Double, () -> Stereo>>>, Boolean> =
            melodic(name).let { (layers, pluck) -> layers.map { l -> l.map { (m, s) -> m to { s } } } to pluck }
        /** 트랙 하나를 다 그렸을 때: 펼쳐 둔 녹음을 버려 메모리를 비운다 */
        fun release() {}
        /** 타악 한 타격(종류, 층 0~2). 없는 종류면 null */
        fun kitFile(kind: String, layer: Int): Stereo?
        fun hasKit(kind: String): Boolean
        fun kitHit(kind: String, vel: Double, rng: NpRandom): Stereo? {
            if (!hasKit(kind)) return null
            var k = if (vel < 62) 0 else if (vel < 96) 1 else 2
            if (rng.random() < 0.25) k = (k + rng.choice(listOf(-1, 1))).coerceIn(0, 2)
            return kitFile(kind, k)
        }
    }

    object Sampler {
        private val LEGATO_INST = setOf("piri", "taepyeongso")
        private const val LEGATO_GAP = 0.06; private const val LEGATO_XF = 0.05; private const val LEGATO_SKIP = 0.25; private const val GLIDE = 0.035
        private val ALIGN_END = setOf("taepyeongso_fall")

        /** 지속음이 모자라면 가운데를 겹쳐 이어 붙여 늘린다 */
        private fun extend(x: Stereo, need: Int): Stereo {
            if (x.size >= need) return x
            val a = (x.size * 0.35).toInt(); val b = (x.size * 0.85).toInt()
            val loopL = x.l.copyOfRange(a, b); val loopR = x.r.copyOfRange(a, b)
            val fade = min(loopL.size / 4, (0.08 * SR).toInt())
            var l = x.l.copyOf(b); var r = x.r.copyOf(b)
            while (l.size < need + fade) {
                for (k in 0 until fade) {
                    val w = if (fade > 1) k.toDouble() / (fade - 1) else 0.0
                    val i = l.size - fade + k
                    l[i] = (l[i] * (1 - w) + loopL[k] * w).toFloat(); r[i] = (r[i] * (1 - w) + loopR[k] * w).toFloat()
                }
                val nl = l.copyOf(l.size + loopL.size - fade); val nr = r.copyOf(r.size + loopR.size - fade)
                System.arraycopy(loopL, fade, nl, l.size, loopL.size - fade); System.arraycopy(loopR, fade, nr, r.size, loopR.size - fade)
                l = nl; r = nr
            }
            return Stereo(l, r)
        }

        private class Bends(val t: DoubleArray, val v: DoubleArray) {
            fun at(tt: Double): Double {
                if (t.isEmpty()) return 0.0
                var lo = 0; var hi = t.size
                while (lo < hi) { val m = (lo + hi) ushr 1; if (t[m] <= tt) lo = m + 1 else hi = m }
                val k = lo - 1
                return if (k >= 0) v[k] else 0.0
            }
        }

        private fun readAt(src: Stereo, pos: DoubleArray, cnt: Int): Stereo {
            val out = Stereo(cnt)
            for (i in 0 until cnt) {
                val p = pos[i]; val i0 = p.toInt(); val f = p - i0
                out.l[i] = (src.l[i0] * (1 - f) + src.l[min(i0 + 1, src.size - 1)] * f).toFloat()
                out.r[i] = (src.r[i0] * (1 - f) + src.r[min(i0 + 1, src.size - 1)] * f).toFloat()
            }
            return out
        }

        private fun play(src0: Stereo, m: Double, target: Int, s0: Double, len: Int, b: Bends, offset: Int, glideFrom: Int?): Stereo {
            val pos = DoubleArray(len)
            var acc = 0.0; var first = 0.0
            for (i in 0 until len) {
                val tt = s0 + i.toDouble() / SR
                var semis = target - m + b.at(tt)
                if (glideFrom != null) semis += (glideFrom - target) * exp(-(tt - s0) / GLIDE)
                val rate = 2.0.pow(semis / 12.0)
                if (i == 0) first = rate
                acc += rate
                pos[i] = offset + acc - first
            }
            val src = extend(src0, pos[len - 1].toInt() + 2)
            var cnt = 0; while (cnt < len && pos[cnt] < src.size - 1) cnt++
            return readAt(src, pos, cnt)
        }

        private fun <T> layerOf(layers: List<List<Pair<Double, T>>>, vel: Int) =
            layers[if (vel < 62) 0 else if (vel < 96) 1 else 2].ifEmpty { layers[1] }

        fun renderTrack(song: NewGenres.NgSong, track: String, name: String, n: Int, pan: Double, gain: Double, gugak: Gugak): Stereo {
            val (layers, pluck) = gugak.melodicLazy(name)
            val t = song.tracks.getValue(track)
            val notes = t.notes.sortedBy { it.start }
            val raw = t.bendsRaw.sortedBy { it.first }
            val b = Bends(DoubleArray(raw.size) { raw[it].first }, DoubleArray(raw.size) { raw[it].second })
            val gl = sqrt((1 - pan) / 2); val gr = sqrt((1 + pan) / 2)
            val out = Stereo(n)
            if (!pluck && name in LEGATO_INST) {
                val groups = ArrayList<MutableList<Note>>()
                for (nt in notes) if (groups.isNotEmpty() && nt.start - groups.last().last().end < LEGATO_GAP) groups.last() += nt else groups += mutableListOf(nt)
                val xf = (LEGATO_XF * SR).toInt()
                for (grp in groups) for ((k, nt) in grp.withIndex()) {
                    val (m, srcF) = layerOf(layers, nt.velocity).minBy { abs(it.first - nt.pitch) }
                    val src = srcF()
                    val last = k == grp.size - 1
                    val s0 = if (k == 0) nt.start else max(nt.start - LEGATO_XF, grp[k - 1].start)
                    val e0 = if (last) nt.end + 0.12 else grp[k + 1].start + LEGATO_XF
                    val i0 = (s0 * SR).toInt(); var L = ((e0 - s0) * SR).toInt()
                    if (i0 >= n || L <= 8) continue
                    L = min(L, n - i0)
                    val y = play(src, m, nt.pitch, s0, L, b, if (k == 0) 0 else (LEGATO_SKIP * SR).toInt(), if (k == 0) null else grp[k - 1].pitch)
                    val env = DoubleArray(y.size) { 1.0 }
                    if (k > 0) { val f = min(xf, y.size); for (j in 0 until f) env[j] = if (f > 1) j.toDouble() / (f - 1) else 0.0 }
                    if (last) { val r = min((0.12 * SR).toInt(), y.size); for (j in 0 until r) env[y.size - r + j] *= 1 - (if (r > 1) j.toDouble() / (r - 1) else 0.0) }
                    else { val f = min(xf, y.size); for (j in 0 until f) env[y.size - f + j] *= 1 - (if (f > 1) j.toDouble() / (f - 1) else 0.0) }
                    val g = gain * (nt.velocity / 100.0).pow(1.3)
                    for (j in 0 until y.size) { out.l[i0 + j] += (y.l[j] * env[j] * g * gl * 1.41).toFloat(); out.r[i0 + j] += (y.r[j] * env[j] * g * gr * 1.41).toFloat() }
                }
                return out
            }
            for (nt in notes) {
                val (m, src0F) = layerOf(layers, nt.velocity).minBy { abs(it.first - nt.pitch) }
                val src0 = src0F()
                val dur = nt.end - nt.start
                val tail = if (pluck) 0.6 else 0.12
                var L = ((dur + tail) * SR).toInt()
                val i0 = (nt.start * SR).toInt()
                if (i0 >= n || L <= 0) continue
                L = min(L, n - i0)
                val pos = DoubleArray(L)
                var acc = 0.0; var first = 0.0
                for (i in 0 until L) {
                    val tt = nt.start + i.toDouble() / SR
                    val rate = 2.0.pow((nt.pitch - m + b.at(tt)) / 12.0)
                    if (i == 0) first = rate
                    acc += rate; pos[i] = acc - first
                }
                if (name in ALIGN_END) { val sh = max(0.0, src0.size - 2 - pos[L - 1] - 0.05 * SR); for (i in 0 until L) pos[i] += sh }
                val need = pos[L - 1].toInt() + 2
                val src = if (!pluck) extend(src0, need) else src0
                var cnt = 0; while (cnt < L && pos[cnt] < src.size - 1) cnt++
                if (cnt == 0) continue
                val y = readAt(src, pos, cnt)
                val env = DoubleArray(cnt) { 1.0 }
                val rel = (tail * SR).toInt(); val cut = (dur * SR).toInt()
                if (cnt > cut) {
                    val r = min(cnt - cut, rel)
                    for (j in 0 until r) env[cut + j] = if (!pluck) 1 - (if (r > 1) j.toDouble() / (r - 1) else 0.0) else exp(-j / (0.18 * SR))
                    for (j in cut + r until cnt) env[j] = 0.0
                }
                val g = gain * (nt.velocity / 100.0).pow(1.3)
                for (j in 0 until cnt) { out.l[i0 + j] += (y.l[j] * env[j] * g * gl * 1.41).toFloat(); out.r[i0 + j] += (y.r[j] * env[j] * g * gr * 1.41).toFloat() }
            }
            return out
        }
    }
}
