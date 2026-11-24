package com.walkrawing.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * pop 신스 엔진(walkmusic/synth.py): pad·lead·air·gapfill을 사운드폰트 대신 직접 합성하고, 딜레이·리버브·덕킹을 건다.
 * 오실레이터(배음 제한 웨이브테이블) → 필터 엔벨로프(시간에 따라 움직이는 공명 로우패스) → 앰프 ADSR → 하스·핑퐁·리버브.
 */
object PopSynth {
    private const val SR = Dsp.SR
    private class Osc(val kind: String, val semi: Int, val cents: Double, val g: Double)
    private class Adsr(val a: Double, val d: Double, val s: Double, val r: Double)
    private class Patch(
        val oscs: List<Osc>, val sinePartner: Triple<String, Double, Double>? = null, val adsr: Adsr, val softFirst: Double? = null,
        val cutoff: Double, val envAmt: Double, val envAdsr: Adsr, val q: Double, val keytrack: Double, val maxCutoff: Double? = null,
        val maxPitch: Int? = null, val formant: List<Double>? = null, val formantShift: Double = 1.0, val formantWidth: Double = 0.1,
        val highpass: Double = 1500.0, val width: Double, val haasMs: Double, val sendDelay: Double, val sendPlate: Double,
        val sendHall: Double, val duck: Double, val duckSrc: List<String>? = null, val duckRelease: Double = 0.14, val mixDb: Double)

    private val PATCHES = mapOf(
        "pad" to Patch(listOf(Osc("sine", 0, 0.0, 1.0)), Triple("saw", 9.0, 0.38), Adsr(0.35, 1.2, 0.75, 1.1), null,
            650.0, 2400.0, Adsr(0.7, 2.0, 0.2, 1.0), 0.85, 0.3, width = 0.85, haasMs = -14.0,
            sendDelay = 0.10, sendPlate = 0.0, sendHall = 0.55, duck = 0.70, mixDb = -8.0),
        "lead" to Patch(listOf(Osc("saw", 0, -8.0, 0.55), Osc("saw", 0, 8.0, 0.55), Osc("square", -12, 0.0, 0.22)), null,
            Adsr(0.005, 0.3, 0.65, 0.3), 0.045, 750.0, 1800.0, Adsr(0.004, 0.3, 0.15, 0.3), 0.9, 0.2, maxCutoff = 4500.0,
            width = 0.45, haasMs = 11.0, sendDelay = 0.30, sendPlate = 0.25, sendHall = 0.08, duck = 0.25, mixDb = -12.0),
        "air" to Patch(listOf(Osc("saw", 24, 7.0, 0.5), Osc("saw", 24, -7.0, 0.5)), null, Adsr(0.6, 1.0, 0.85, 1.5), null,
            7000.0, 0.0, Adsr(0.01, 0.1, 1.0, 0.1), 0.7, 0.0, maxPitch = 96, formant = listOf(850.0, 1250.0, 2700.0),
            formantShift = 1.6, formantWidth = 0.35, highpass = 2000.0, width = 1.0, haasMs = 19.0,
            sendDelay = 0.30, sendPlate = 0.0, sendHall = 0.80, duck = 0.70, mixDb = -22.0),
        "gapfill" to Patch(listOf(Osc("saw", 0, -6.0, 0.5), Osc("saw", 0, 6.0, 0.5)), null, Adsr(0.08, 0.6, 0.85, 0.4), null,
            900.0, 500.0, Adsr(0.4, 1.2, 0.5, 0.5), 0.7, 0.2, maxCutoff = 3000.0, width = 0.9, haasMs = 8.0,
            sendDelay = 0.0, sendPlate = 0.12, sendHall = 0.25, duck = 0.90, duckSrc = listOf("keys", "gtr"), duckRelease = 0.10, mixDb = -7.0),
    )
    val NAMES get() = PATCHES.keys
    private const val DELAY_BEATS = 0.75; private const val DELAY_FB = 0.45; private const val DELAY_OFF_MS = 9.0; private const val DELAY_TAPS = 8
    private val REVERB = mapOf("plate" to (1.6 to 0.012), "hall" to (3.4 to 0.028))

    private val tables = HashMap<Pair<String, Int>, FloatArray>()

    private fun wavetable(kind: String, f0: Double, size: Int = 4096): FloatArray {
        val nh = if (kind == "sine") 1 else max(1, (SR * 0.45 / max(f0, 1.0)).toInt())
        return synchronized(tables) {
            tables.getOrPut(kind to nh) {
                val tab = DoubleArray(size)
                if (kind == "sine") for (i in 0 until size) tab[i] = sin(i * (2 * PI / size))
                else for (k in 1..nh) {
                    val a = when (kind) { "saw" -> 1.0 / k; "square" -> if (k % 2 == 1) 1.0 / k else 0.0
                        else -> if (k % 2 == 1) (-1.0).pow((k - 1) / 2) / (k * k) else 0.0 }
                    if (a != 0.0) for (i in 0 until size) tab[i] += a * sin(k * (i * (2 * PI / size)))
                }
                var m = 0.0; for (v in tab) m = max(m, abs(v))
                FloatArray(size) { (tab[it] / m).toFloat() }
            }
        }
    }

    private fun osc(kind: String, f: Double, n: Int, phase0: Double): FloatArray {
        val tab = wavetable(kind, f); val size = tab.size
        return FloatArray(n) { i ->
            var ph = (phase0 + f * i / SR) % 1.0
            if (ph < 0) ph += 1.0
            val pos = ph * size
            val i0 = pos.toInt(); val fr = (pos - i0).toFloat()
            tab[i0] * (1 - fr) + tab[(i0 + 1) % size] * fr
        }
    }

    private fun adsr(nOn: Int, nTot: Int, e: Adsr, a0: Double = e.a): DoubleArray {
        val a = max(a0, 1e-3)
        val out = DoubleArray(nTot)
        for (i in 0 until nOn) {
            val t = i.toDouble() / SR
            out[i] = if (t < a) sin(0.5 * PI * min(t / a, 1.0)).pow(2) else e.s + (1 - e.s) * exp(-max(t - a, 0.0) / max(e.d / 3, 1e-3))
        }
        val last = if (nOn > 0) out[nOn - 1] else 0.0
        for (i in nOn until nTot) out[i] = last * exp(-((i - nOn).toDouble() / SR) / max(e.r / 4.6, 1e-3))
        return out
    }

    private fun lpSos(fc: Double, q: Double): Dsp.Sos {
        val w0 = 2 * PI * min(fc, 0.45 * SR) / SR
        val alpha = sin(w0) / (2 * q); val c = cos(w0)
        val a0 = 1 + alpha
        return Dsp.Sos(listOf(doubleArrayOf((1 - c) / 2 / a0, (1 - c) / a0, (1 - c) / 2 / a0, 1.0, -2 * c / a0, (1 - alpha) / a0)))
    }

    /** 컷오프가 움직이는 로우패스: 로그 간격 필터 여러 개의 출력을 컷오프 곡선대로 섞는다 */
    private fun tvLowpass(x: Stereo, fc0: DoubleArray, q: Double): Stereo {
        val fc = DoubleArray(fc0.size) { fc0[it].coerceIn(30.0, 0.45 * SR) }
        val lo = fc.min(); val hi = fc.max()
        if (hi / lo < 1.05) return Dsp.sosfilt(lpSos(0.5 * (lo + hi), q), x)
        val k = (ceil(ln(hi / lo) / ln(1.3)) + 1).coerceIn(2.0, 16.0).toInt()
        val levels = DoubleArray(k) { if (it == 0) lo else if (it == k - 1) hi else 10.0.pow(log10(lo) + (log10(hi) - log10(lo)) * it / (k - 1)) }
        // 필터 k개를 한 샘플씩 나란히 돌린다(예전처럼 k개 출력을 통째로 만들면 긴 패드 음 하나에 수십 MB가 든다).
        // 계산은 sosfilt(직접형 II 전치, 구간 하나)와 같아서 결과도 같다.
        val co = levels.map { lpSos(it, q).sec[0] }
        val zl0 = DoubleArray(k); val zl1 = DoubleArray(k); val zr0 = DoubleArray(k); val zr1 = DoubleArray(k)
        val yl = DoubleArray(k); val yr = DoubleArray(k)
        val out = Stereo(x.size)
        val lr = ln(hi / lo)
        for (i in 0 until x.size) {
            val xl = x.l[i].toDouble(); val xr = x.r[i].toDouble()
            for (j in 0 until k) {
                val c = co[j]
                val a = c[0] * xl + zl0[j]; zl0[j] = c[1] * xl - c[4] * a + zl1[j]; zl1[j] = c[2] * xl - c[5] * a
                val b = c[0] * xr + zr0[j]; zr0[j] = c[1] * xr - c[4] * b + zr1[j]; zr1[j] = c[2] * xr - c[5] * b
                yl[j] = a.toFloat().toDouble(); yr[j] = b.toFloat().toDouble()
            }
            val pos = ln(fc[i] / lo) / lr * (k - 1)
            val i0 = pos.toInt().coerceIn(0, k - 2); val w = pos - i0
            out.l[i] = (yl[i0] * (1 - w) + yl[i0 + 1] * w).toFloat()
            out.r[i] = (yr[i0] * (1 - w) + yr[i0 + 1] * w).toFloat()
        }
        return out
    }

    private fun renderNote(p: Patch, pitch: Int, vel0: Double, dur: Double, rng: NpRandom, soft: Boolean): Stereo {
        var a = p.adsr.a; var vel = vel0
        if (soft && a < 0.02 && p.softFirst != null) { a = p.softFirst; vel *= 0.85 }
        val nOn = max(1, (dur * SR).toInt())
        val n = nOn + (p.adsr.r * SR).toInt()
        val f0 = 440.0 * 2.0.pow((pitch - 69) / 12.0)
        val oscs = p.oscs.toMutableList()
        p.sinePartner?.let { (kind, cents, g) -> for (o in p.oscs) if (o.kind == "sine") { oscs += Osc(kind, o.semi, cents, g); oscs += Osc(kind, o.semi, -cents, g) } }
        val sig = Stereo(n)
        val m = oscs.size
        for ((j, o) in oscs.withIndex()) {
            var semi = o.semi
            while (p.maxPitch != null && semi > 0 && pitch + semi > p.maxPitch) semi -= 12
            val f = f0 * 2.0.pow((semi + o.cents / 100) / 12)
            if (f >= 0.45 * SR) continue
            val x = osc(o.kind, f, n, rng.random())
            val pan = if (m == 1) 0.0 else p.width * (2.0 * j / (m - 1) - 1)
            val th = (pan + 1) * PI / 4
            val gl = (o.g * cos(th)).toFloat(); val gr = (o.g * sin(th)).toFloat()
            for (i in 0 until n) { sig.l[i] += x[i] * gl; sig.r[i] += x[i] * gr }
        }
        val fenv = adsr(nOn, n, p.envAdsr)
        val kt = (f0 / 261.6).pow(p.keytrack)
        val cap = p.maxCutoff ?: (0.45 * SR)
        val fc = DoubleArray(n) { min(p.cutoff * kt + p.envAmt * (0.55 + 0.45 * vel / 127) * fenv[it], cap) }
        val out = tvLowpass(sig, fc, p.q)
        val amp = adsr(nOn, n, p.adsr, a)
        val ag = (vel / 127).pow(1.3)
        for (i in 0 until n) amp[i] *= ag
        val fade = min(n, (0.005 * SR).toInt())
        for (i in 0 until fade) amp[n - fade + i] *= 1.0 - i.toDouble() / max(fade - 1, 1)
        for (i in 0 until n) { out.l[i] = (out.l[i] * amp[i]).toFloat(); out.r[i] = (out.r[i] * amp[i]).toFloat() }
        return out
    }

    /** 포먼트: 채널마다 따로 계산해 원래 자리에 덮어쓴다(전체 길이 스테레오 사본을 여러 개 만들지 않게) */
    private fun formant(x: Stereo, p: Patch): Stereo {
        val hp = Dsp.butter(2, "high", p.highpass)
        val bands = p.formant!!.zip(listOf(0.7, 0.5, 0.3)).map { (f, g) ->
            val fc = min(f * p.formantShift, 0.38 * SR)
            Dsp.butter(2, "band", fc * (1 - p.formantWidth), fc * (1 + p.formantWidth)) to g
        }
        fun one(c: FloatArray): FloatArray {
            val y = Dsp.sosfilt(hp, c); for (i in y.indices) y[i] *= 0.35f
            for ((sos, g) in bands) Dsp.sosfiltAddInto(sos, c, y, g.toFloat())
            return y
        }
        val l = one(x.l); System.arraycopy(l, 0, x.l, 0, l.size)
        val r = one(x.r); System.arraycopy(r, 0, x.r, 0, r.size)
        return x
    }

    /** 한쪽 채널을 ms만큼 늦춤(양수 = 오른쪽) */
    private fun haas(x: Stereo, ms: Double): Stereo {
        val k = (abs(ms) * SR / 1000).toInt()
        if (k == 0) return x
        val c = if (ms > 0) x.r else x.l
        System.arraycopy(c, 0, c, k, c.size - k)
        java.util.Arrays.fill(c, 0, k, 0f)
        return x
    }

    /**
     * 핑퐁 딜레이를 mix에 바로 더한다: 반복음이 좌우를 번갈아, 오른쪽 탭은 offsetMs만큼 더 밀림. 반복될수록 어두워짐.
     * send는 좌우 평균(모노, 파이썬도 평균만 씀)이고 이 함수가 덮어쓴다. env(i)를 곱해 더한다(덕킹).
     */
    private fun pingpongInto(mix: Stereo, send: FloatArray, delayS: Double, feedback: Double, offsetMs: Double, taps: Int, env: (Int) -> Float) {
        val n = send.size
        val tap = send
        Dsp.sosfiltInPlace(Dsp.butter(2, "high", 250.0), tap)
        for (i in 0 until n) tap[i] *= 0.7f
        val lp = Dsp.butter(1, "low", 4200.0)
        val off = (offsetMs * SR / 1000).toInt()
        for (k in 1..taps) {
            if (k > 1) { Dsp.sosfiltInPlace(lp, tap); val fb = feedback.toFloat(); for (i in 0 until n) tap[i] *= fb }
            val dly = Math.rint(k * delayS * SR).toInt() + (if (k % 2 == 0) off else 0)
            if (dly >= n) break
            val ch = if (k % 2 == 1) mix.l else mix.r
            for (i in dly until min(n, mix.size)) ch[i] += tap[i - dly] * env(i)
        }
    }

    /** 핑퐁 딜레이(스테레오 입력, 결과를 새로) */
    fun pingpong(x: Stereo, delayS: Double, feedback: Double, offsetMs: Double, taps: Int): Stereo {
        val out = Stereo(x.size)
        pingpongInto(out, FloatArray(x.size) { ((x.l[it] + x.r[it]) / 2.0).toFloat() }, delayS, feedback, offsetMs, taps) { 1f }
        return out
    }

    /** 합성한 잔향(고음이 더 빨리 사라지는 잡음)으로 컨볼루션 리버브를 mix에 바로 더한다. send(모노)는 이 함수가 덮어쓴다 */
    private fun reverbInto(mix: Stereo, send: FloatArray, t60: Double, predelay: Double, seed: Long, env: (Int) -> Float) {
        val rng = NpRandom(seed)
        val nIr = (t60 * SR).toInt()
        val pre = (predelay * SR).toInt()
        val src = send
        Dsp.sosfiltInPlace(Dsp.butter(2, "high", 200.0), src)
        for (c in 0 until 2) {
            val noise = DoubleArray(nIr) { rng.standardNormal() }
            val low = Dsp.low(noise, 2500.0)
            val ir = DoubleArray(pre + nIr)
            var e = 0.0
            for (i in 0 until nIr) {
                val t = i.toDouble() / SR
                val v = (low[i] * exp(-6.91 * t / t60) + (noise[i] - low[i]) * exp(-6.91 * t / (0.45 * t60))) * min(t / 0.01, 1.0)
                ir[pre + i] = v; e += v * v
            }
            val s = sqrt(e); for (i in ir.indices) ir[i] = (ir[i] / s).toFloat().toDouble()
            val y = Dsp.convolve(src, ir, mix.size)
            val ch = if (c == 0) mix.l else mix.r
            for (i in 0 until mix.size) ch[i] += y[i] * env(i)
        }
    }

    /** 덕킹 커널(attack 뒤 release초에 걸쳐 돌아옴)의 누적(최대 1). 킥 덕킹은 여러 번 쓰여 한 번만 만든다 */
    private fun duckAcc(trig: List<Double>, n: Int, release: Double, attack: Double = 0.004): FloatArray {
        val idx = trig.map { (it * SR).toInt() }.filter { it in 0 until n }.toSortedSet()
        val kl = (release * 5 * SR).toInt()
        val ker = FloatArray(kl) { val t = it.toDouble() / SR; (min(t / attack, 1.0) * exp(-max(t - attack, 0.0) / release)).toFloat() }
        val acc = FloatArray(n)
        for (i in idx) { val m = min(kl, n - i); for (k in 0 until m) acc[i + k] += ker[k] }
        for (i in 0 until n) if (acc[i] > 1f) acc[i] = 1f
        return acc
    }

    /** 킥(trig)마다 depth만큼 내려갔다 release초에 걸쳐 돌아오는 게인(사이드체인 덕킹) */
    fun duckEnv(trig: List<Double>, n: Int, depth: Double, release: Double = 0.14, attack: Double = 0.004): FloatArray {
        val acc = duckAcc(trig, n, release, attack)
        val d = depth.toFloat()
        for (i in 0 until n) acc[i] = 1f - d * acc[i]
        return acc
    }

    private fun activeRms(x: Stereo): Double {
        var s = 0.0; var c = 0
        for (i in 0 until x.size) if (max(abs(x.l[i]), abs(x.r[i])) > 1e-4) { s += x.l[i].toDouble() * x.l[i] + x.r[i].toDouble() * x.r[i]; c += 2 }
        return if (c > 0) sqrt(s / c) else 0.0
    }

    private fun renderTrack(inst: Inst, p: Patch, n: Int, rng: NpRandom): Stereo {
        val bus = Stereo(n)
        var prevEnd = -1.0
        for (nt in inst.notes.sortedBy { it.start }) {
            val soft = nt.start - prevEnd > 0.25
            prevEnd = max(prevEnd, nt.end)
            val y = renderNote(p, nt.pitch, nt.velocity.toDouble(), nt.end - nt.start, rng, soft)
            bus.addAt(y, (nt.start * SR).toInt())
        }
        return if (p.formant != null) formant(bus, p) else bus
    }

    /**
     * FluidSynth로 연주한 나머지(fs, -1~1)에 신스 트랙을 합성해 섞는다(synth_mix). midi = 다시 읽은 전체 MIDI.
     * fs가 충분히 길면(끝 + 4초) 그 배열에 바로 섞는다(폰 메모리: 곡 하나 스테레오가 약 50MB라 사본을 줄인다).
     * 보내기(딜레이·플레이트·홀)는 좌우 평균만 쓰이므로 모노로 모은다.
     */
    fun mix(midi: MidiFile, fs: Stereo): Stereo {
        val rng = NpRandom(7)
        val n = max(fs.size, ((midi.endTime + 4.0) * SR).toInt())
        val ref = activeRms(fs).takeIf { it > 0 } ?: 0.1
        val mix = if (fs.size >= n) fs else fs.resized(n)
        val kicks = midi.insts.filter { it.drum }.flatMap { i -> i.notes.filter { it.pitch == 35 || it.pitch == 36 }.map { it.start } }
        val tempi = midi.tempi
        val beat = if (tempi.isNotEmpty()) 60.0 / Signal.mean(tempi.toDoubleArray()) else 0.5
        var delay: FloatArray? = null; var plate: FloatArray? = null; var hall: FloatArray? = null
        fun send(arr: FloatArray?, bus: Stereo, g: Double): FloatArray {
            val s = arr ?: FloatArray(n)
            val gf = g.toFloat() * 0.5f
            for (i in 0 until n) s[i] += (bus.l[i] + bus.r[i]) * gf
            return s
        }
        var hallDuck = 0.0
        var made = 0
        for (inst in midi.insts) {
            val p = PATCHES[inst.name] ?: continue
            if (inst.notes.isEmpty()) continue
            val bus = haas(renderTrack(inst, p, n, rng), p.haasMs)
            val rms = activeRms(bus)
            if (rms <= 0) continue
            bus.scale((ref * 10.0.pow(p.mixDb / 20) / rms).toFloat().toDouble())
            val trig = if (p.duckSrc == null) kicks else midi.insts.filter { it.name in p.duckSrc }
                .flatMap { i -> i.notes.map { Signal.pyRound(it.start, 3) } }.toSortedSet().toList()
            val env = duckEnv(trig, n, p.duck, p.duckRelease)
            for (i in 0 until n) { bus.l[i] *= env[i]; bus.r[i] *= env[i] }
            mix.add(bus)
            if (p.sendDelay != 0.0) delay = send(delay, bus, p.sendDelay.toFloat().toDouble())
            if (p.sendPlate != 0.0) plate = send(plate, bus, p.sendPlate.toFloat().toDouble())
            if (p.sendHall != 0.0) { hall = send(hall, bus, p.sendHall.toFloat().toDouble()); hallDuck = max(hallDuck, p.duck * 0.6) }
            made++
        }
        if (made == 0) return fs
        val acc = duckAcc(kicks, n, 0.14)                          // 킥 덕킹(딜레이 0.3, 홀 hallDuck)
        delay?.let { d -> pingpongInto(mix, d, DELAY_BEATS * beat, DELAY_FB, DELAY_OFF_MS, DELAY_TAPS) { i -> 1f - 0.3f * acc[i] } }
        delay = null
        for ((i, fx) in listOf("plate", "hall").withIndex()) {
            val s = (if (fx == "plate") plate else hall) ?: continue
            if (s.any { it != 0f }) {
                val (t60, pre) = REVERB.getValue(fx)
                val hd = if (fx == "hall") hallDuck.toFloat() else 0f
                reverbInto(mix, s, t60, pre, 11L + i) { k -> 1f - hd * acc[k] }
            }
            if (fx == "plate") plate = null else hall = null
        }
        var last = -1
        for (i in n - 1 downTo 0) if (max(abs(mix.l[i]), abs(mix.r[i])) > 1e-4) { last = i; break }
        return if (last >= 0) mix.resized(min(n, last + (0.05 * SR).toInt())) else mix
    }
}
