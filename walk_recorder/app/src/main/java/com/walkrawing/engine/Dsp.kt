package com.walkrawing.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** 스테레오 소리(왼쪽·오른쪽). 곡 하나가 수백만 샘플이라 Float로 담는다(파이썬도 float32) */
class Stereo(val l: FloatArray, val r: FloatArray) {
    constructor(n: Int) : this(FloatArray(n), FloatArray(n))
    val size get() = l.size
    fun copy() = Stereo(l.copyOf(), r.copyOf())
    /** 길이를 n으로(늘리면 0, 줄이면 자름) */
    fun resized(n: Int) = Stereo(l.copyOf(n), r.copyOf(n))
    fun scale(g: Double): Stereo { for (i in 0 until size) { l[i] = (l[i] * g).toFloat(); r[i] = (r[i] * g).toFloat() }; return this }
    /** this[i0 + k] += x[k] * g */
    fun addAt(x: Stereo, i0: Int, g: Double = 1.0) {
        if (i0 >= size) return
        val s = max(0, -i0); val m = min(x.size, size - i0)
        for (k in s until m) { l[i0 + k] = (l[i0 + k] + x.l[k] * g).toFloat(); r[i0 + k] = (r[i0 + k] + x.r[k] * g).toFloat() }
    }
    fun add(x: Stereo, g: Double = 1.0) = addAt(x, 0, g)
    fun peak(): Double { var p = 0f; for (i in 0 until size) { p = max(p, abs(l[i])); p = max(p, abs(r[i])) }; return p.toDouble() }
}

/**
 * 신호 처리 기본(scipy.signal과 같은 식): 버터워스 필터(sos), sosfilt, lfilter(1차), FFT 합성곱(겹쳐 더하기).
 * 결과는 파이썬과 부동소수 끝자리까지 같지는 않다(곱셈 순서·구간 나누기). 소리로는 같다.
 */
object Dsp {
    const val SR = 44100

    // ------------------------------------------------------------ 복소수(필터 설계용)
    private data class Cx(val re: Double, val im: Double) {
        operator fun plus(o: Cx) = Cx(re + o.re, im + o.im)
        operator fun minus(o: Cx) = Cx(re - o.re, im - o.im)
        operator fun times(o: Cx) = Cx(re * o.re - im * o.im, re * o.im + im * o.re)
        operator fun times(d: Double) = Cx(re * d, im * d)
        operator fun div(o: Cx): Cx { val d = o.re * o.re + o.im * o.im; return Cx((re * o.re + im * o.im) / d, (im * o.re - re * o.im) / d) }
        fun sqrt(): Cx {
            val m = kotlin.math.sqrt(re * re + im * im)
            val a = kotlin.math.sqrt((m + re) / 2); val b = kotlin.math.sqrt(max(0.0, (m - re) / 2))
            return Cx(a, if (im < 0) -b else b)
        }
    }

    /** 2차 구간들: [b0, b1, b2, a0(=1), a1, a2] */
    class Sos(val sec: List<DoubleArray>)

    /** scipy.signal.butter(order, f, kind, fs=SR, output="sos"). kind = "low" · "high" · "band"(f = lo, hi) */
    fun butter(order: Int, kind: String, f: Double, f2: Double = 0.0, fs: Double = SR.toDouble()): Sos {
        val fsd = 2.0
        fun warp(x: Double) = 2 * fsd * tan(PI * (2 * x / fs) / fsd)
        // 아날로그 원형(buttap)
        var p = (0 until order).map { m -> val th = PI * (-order + 1 + 2 * m) / (2.0 * order); Cx(-cos(th), -sin(th)) }
        var z = listOf<Cx>(); var k = 1.0
        when (kind) {
            "low" -> { val wo = warp(f); p = p.map { it * wo }; k *= Math.pow(wo, order.toDouble()) }
            "high" -> {
                val wo = warp(f)
                var num = Cx(1.0, 0.0); for (q in p) num = num * (Cx(0.0, 0.0) - q)
                k *= (Cx(1.0, 0.0) / num).re
                p = p.map { Cx(wo, 0.0) / it }; z = List(order) { Cx(0.0, 0.0) }
            }
            "band" -> {
                val lo = warp(f); val hi = warp(f2); val bw = hi - lo; val wo = sqrt(lo * hi)
                val pl = p.map { it * (bw / 2) }
                p = pl.map { it + (it * it - Cx(wo * wo, 0.0)).sqrt() } + pl.map { it - (it * it - Cx(wo * wo, 0.0)).sqrt() }
                z = List(order) { Cx(0.0, 0.0) }; k *= Math.pow(bw, order.toDouble())
            }
            else -> error(kind)
        }
        // 쌍일차 변환(bilinear_zpk, fs=2)
        val fs2 = Cx(2 * fsd, 0.0)
        var num = Cx(1.0, 0.0); var den = Cx(1.0, 0.0)
        for (q in z) num = num * (fs2 - q)
        for (q in p) den = den * (fs2 - q)
        k *= (num / den).re
        val zz = z.map { (fs2 + it) / (fs2 - it) } + List(p.size - z.size) { Cx(-1.0, 0.0) }
        val pz = p.map { (fs2 + it) / (fs2 - it) }
        // 극점을 켤레끼리 묶어 2차 구간으로(영점은 모두 실수 ±1)
        val used = BooleanArray(pz.size)
        val pairs = ArrayList<List<Cx>>()
        for (i in pz.indices) {
            if (used[i]) continue
            used[i] = true
            if (abs(pz[i].im) < 1e-12) { pairs += listOf(pz[i]); continue }
            var best = -1; var bd = Double.MAX_VALUE
            for (j in pz.indices) if (!used[j]) { val d = abs(pz[j].re - pz[i].re) + abs(pz[j].im + pz[i].im); if (d < bd) { bd = d; best = j } }
            used[best] = true; pairs += listOf(pz[i], pz[best])
        }
        // 실수 극점 두 개는 하나의 구간으로
        val singles = pairs.filter { it.size == 1 }.toMutableList()
        val groups = pairs.filter { it.size == 2 }.toMutableList()
        while (singles.size >= 2) { groups += listOf(singles.removeAt(0)[0], singles.removeAt(0)[0]) }
        groups.addAll(singles)
        val zeros = zz.map { it.re }.sorted().toMutableList()        // 실수(+1 또는 -1)
        val sec = ArrayList<DoubleArray>()
        for ((gi, g) in groups.withIndex()) {
            val a = if (g.size == 2) doubleArrayOf(1.0, -(g[0].re + g[1].re), (g[0] * g[1]).re) else doubleArrayOf(1.0, -g[0].re, 0.0)
            // 영점: 구간마다 극점 수만큼, +1·-1을 고르게(밴드패스는 하나씩)
            val zs = ArrayList<Double>()
            repeat(g.size) {
                val pick = if (kind == "band" && zs.isNotEmpty()) zeros.indexOfFirst { it != zs[0] }.takeIf { it >= 0 } ?: 0 else 0
                zs += zeros.removeAt(pick)
            }
            val b = if (zs.size == 2) doubleArrayOf(1.0, -(zs[0] + zs[1]), zs[0] * zs[1]) else doubleArrayOf(1.0, -zs[0], 0.0)
            if (gi == 0) for (i in 0..2) b[i] *= k
            sec += doubleArrayOf(b[0], b[1], b[2], 1.0, a[1], a[2])
        }
        return Sos(sec)
    }

    /** sosfilt(직접형 II 전치, 처음 상태 0). x를 바꾸지 않고 새 배열 */
    fun sosfilt(s: Sos, x: DoubleArray): DoubleArray { val y = x.copyOf(); sosfiltInPlace(s, y); return y }
    fun sosfiltInPlace(s: Sos, y: DoubleArray) {
        for (c in s.sec) {
            val b0 = c[0]; val b1 = c[1]; val b2 = c[2]; val a1 = c[4]; val a2 = c[5]
            var z0 = 0.0; var z1 = 0.0
            for (i in y.indices) {
                val xi = y[i]; val yi = b0 * xi + z0
                z0 = b1 * xi - a1 * yi + z1; z1 = b2 * xi - a2 * yi; y[i] = yi
            }
        }
    }
    fun sosfiltInPlace(s: Sos, y: FloatArray) {
        // 구간 사이 값도 double로 넘기려고 한 샘플씩 모든 구간을 지난다(scipy는 float32 입력이면 float32로 계산)
        val n = s.sec.size
        val z0 = DoubleArray(n); val z1 = DoubleArray(n)
        for (i in y.indices) {
            var v = y[i].toDouble()
            for (j in 0 until n) {
                val c = s.sec[j]
                val yi = c[0] * v + z0[j]
                z0[j] = c[1] * v - c[4] * yi + z1[j]; z1[j] = c[2] * v - c[5] * yi
                v = yi
            }
            y[i] = v.toFloat()
        }
    }
    fun sosfilt(s: Sos, x: FloatArray): FloatArray { val y = x.copyOf(); sosfiltInPlace(s, y); return y }
    /** y[i] += g · sosfilt(s, x)[i] (거른 결과를 따로 만들지 않고 바로 더함: 긴 곡에서 메모리를 아낀다) */
    fun sosfiltAddInto(s: Sos, x: FloatArray, y: FloatArray, g: Float) {
        val n = s.sec.size
        val z0 = DoubleArray(n); val z1 = DoubleArray(n)
        for (i in x.indices) {
            var v = x[i].toDouble()
            for (j in 0 until n) {
                val c = s.sec[j]
                val yi = c[0] * v + z0[j]
                z0[j] = c[1] * v - c[4] * yi + z1[j]; z1[j] = c[2] * v - c[5] * yi
                v = yi
            }
            y[i] += v.toFloat() * g
        }
    }
    fun sosfilt(s: Sos, x: Stereo) = Stereo(sosfilt(s, x.l), sosfilt(s, x.r))

    fun low(x: DoubleArray, f: Double, order: Int = 2) = sosfilt(butter(order, "low", f), x)
    fun high(x: DoubleArray, f: Double, order: Int = 2) = sosfilt(butter(order, "high", f), x)
    fun band(x: DoubleArray, lo: Double, hi: Double, order: Int = 2) = sosfilt(butter(order, "band", lo, hi), x)

    // ------------------------------------------------------------ FFT 합성곱
    private fun fft(re: DoubleArray, im: DoubleArray, inverse: Boolean) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t }
        }
        var len = 2
        while (len <= n) {
            val ang = 2 * PI / len * (if (inverse) 1 else -1)
            val wr = cos(ang); val wi = sin(ang)
            var i = 0
            while (i < n) {
                var cr = 1.0; var ci = 0.0
                for (k in 0 until len / 2) {
                    val a = i + k; val b = a + len / 2
                    val xr = re[b] * cr - im[b] * ci; val xi = re[b] * ci + im[b] * cr
                    re[b] = re[a] - xr; im[b] = im[a] - xi; re[a] += xr; im[a] += xi
                    val ncr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = ncr
                }
                i += len
            }
            len = len shl 1
        }
        if (inverse) for (i in 0 until n) { re[i] /= n; im[i] /= n }
    }

    /** 전체 합성곱(fftconvolve/oaconvolve, 길이 len(x)+len(h)-1 중 앞 outLen개). 겹쳐 더하기로 블록마다 */
    fun convolve(x: FloatArray, h: DoubleArray, outLen: Int = x.size + h.size - 1): FloatArray {
        val out = FloatArray(outLen)
        if (x.isEmpty() || h.isEmpty()) return out
        var nfft = 1
        while (nfft < 2 * h.size) nfft = nfft shl 1
        nfft = max(nfft, 1 shl 15)
        val block = nfft - h.size + 1
        val hr = DoubleArray(nfft); val hi = DoubleArray(nfft)
        for (i in h.indices) hr[i] = h[i]
        fft(hr, hi, false)
        val re = DoubleArray(nfft); val im = DoubleArray(nfft)
        var s = 0
        while (s < x.size && s < outLen) {
            java.util.Arrays.fill(re, 0.0); java.util.Arrays.fill(im, 0.0)
            val m = min(block, x.size - s)
            for (i in 0 until m) re[i] = x[s + i].toDouble()
            fft(re, im, false)
            for (i in 0 until nfft) { val a = re[i] * hr[i] - im[i] * hi[i]; im[i] = re[i] * hi[i] + im[i] * hr[i]; re[i] = a }
            fft(re, im, true)
            val lim = min(nfft, outLen - s)
            for (i in 0 until lim) out[s + i] += re[i].toFloat()
            s += block
        }
        return out
    }

    /** np.interp(x, xp, fp) — xp는 오름차순 */
    fun interp(x: Double, xp: DoubleArray, fp: DoubleArray): Double {
        if (x <= xp[0]) return fp[0]
        if (x >= xp[xp.size - 1]) return fp[fp.size - 1]
        var lo = 0; var hi = xp.size - 1
        while (hi - lo > 1) { val m = (lo + hi) ushr 1; if (xp[m] <= x) lo = m else hi = m }
        val d = xp[hi] - xp[lo]
        return if (d == 0.0) fp[hi] else fp[lo] + (x - xp[lo]) * (fp[hi] - fp[lo]) / d
    }

    fun normalArray(rng: NpRandom, n: Int, loc: Double = 0.0, scale: Double = 1.0) = DoubleArray(n) { rng.normal(loc, scale) }

    /** 좌우 놓기: (x·√((1-p)/2), x·√((1+p)/2)) */
    fun pan(x: DoubleArray, p: Double): Stereo {
        val gl = sqrt((1 - p) / 2); val gr = sqrt((1 + p) / 2)
        return Stereo(FloatArray(x.size) { (x[it] * gl).toFloat() }, FloatArray(x.size) { (x[it] * gr).toFloat() })
    }

    fun tanhNorm(x: Stereo, drive: Double) {
        val d = kotlin.math.tanh(drive)
        for (i in 0 until x.size) { x.l[i] = (kotlin.math.tanh(drive * x.l[i]) / d).toFloat(); x.r[i] = (kotlin.math.tanh(drive * x.r[i]) / d).toFloat() }
    }

    fun expDecay(n: Int, tau: Double) = DoubleArray(n) { exp(-it / SR.toDouble() / tau) }
}
