package com.walkrawing.engine

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * 걸음 분석에 쓰는 numpy · scipy 함수를 같은 계산 순서로 옮긴 것.
 *  - butter(설계), filtfilt(앞뒤 두 번, 'odd' 덧대기, lfilter_zi 초기값), lfilter(직접형 II 전치)
 *  - findPeaks(국소 최대 → distance → prominence), interp, median, percentile(linear), std
 * 결과는 파이썬과 부동소수 끝자리 정도만 다르다(EngineAnalysisTest로 확인).
 */
object Signal {

    // ---------------------------------------------------------------- 복소수(필터 설계용)
    data class Cx(val re: Double, val im: Double = 0.0) {
        operator fun plus(o: Cx) = Cx(re + o.re, im + o.im)
        operator fun minus(o: Cx) = Cx(re - o.re, im - o.im)
        operator fun times(o: Cx) = Cx(re * o.re - im * o.im, re * o.im + im * o.re)
        operator fun times(d: Double) = Cx(re * d, im * d)
        operator fun div(o: Cx): Cx {
            // numpy(복소 나눗셈)와 같은 Smith 방법
            return if (abs(o.re) >= abs(o.im)) {
                if (o.re == 0.0 && o.im == 0.0) Cx(re / o.re, im / o.re) else {
                    val r = o.im / o.re; val d = o.re + o.im * r
                    Cx((re + im * r) / d, (im - re * r) / d)
                }
            } else {
                val r = o.re / o.im; val d = o.re * r + o.im
                Cx((re * r + im) / d, (im * r - re) / d)
            }
        }
        operator fun unaryMinus() = Cx(-re, -im)
        /** 주값 제곱근(numpy sqrt와 같은 가지) */
        fun sqrt(): Cx {
            if (re == 0.0 && im == 0.0) return Cx(0.0, im)
            val t = sqrt((abs(re) + hypot(re, im)) / 2)
            return if (re >= 0) Cx(t, im / (2 * t)) else Cx(abs(im) / (2 * t), if (im >= 0) t else -t)
        }
    }

    /** numpy.poly: 근 → 다항식 계수(앞에서부터 차례로 [1, -r]을 곱함) */
    private fun poly(roots: List<Cx>): Array<Cx> {
        var a = arrayOf(Cx(1.0))
        for (r in roots) {
            val b = arrayOf(Cx(1.0), -r)
            val out = Array(a.size + 1) { Cx(0.0) }
            for (i in a.indices) for (j in b.indices) out[i + j] = out[i + j] + a[i] * b[j]
            a = out
        }
        return a
    }

    /** scipy.signal.butter(order, Wn, btype) → (b, a). Wn은 나이퀴스트에 대한 비율. */
    fun butter(order: Int, wn: DoubleArray, btype: String): Pair<DoubleArray, DoubleArray> {
        // buttap: 아날로그 원형의 극점
        val p0 = (0 until order).map { i ->
            val m = (-order + 1 + 2 * i).toDouble()
            val th = PI * m / (2 * order)
            -Cx(cos(th), sin(th))
        }
        val fs2 = 4.0                                             // bilinear(fs=2) → 2*fs
        val warped = wn.map { 4.0 * tan(PI * it / 2.0) }          // 2*fs*tan(pi*Wn/fs), fs=2
        var z: List<Cx> = emptyList()
        var p: List<Cx>
        var k: Double
        when (btype) {
            "low" -> {
                val wo = warped[0]
                p = p0.map { it * wo }
                k = Math.pow(wo, order.toDouble())
            }
            "high" -> {
                val wo = warped[0]
                p = p0.map { Cx(wo) / it }
                var prodNegP = Cx(1.0)
                for (q in p0) prodNegP = prodNegP * (-q)
                k = (Cx(1.0) / prodNegP).re
                z = List(order) { Cx(0.0) }
            }
            "band" -> {
                val bw = warped[1] - warped[0]
                val wo = sqrt(warped[0] * warped[1])
                val pl = p0.map { it * (bw / 2) }
                val wo2 = Cx(wo * wo)
                p = pl.map { it + (it * it - wo2).sqrt() } + pl.map { it - (it * it - wo2).sqrt() }
                z = List(order) { Cx(0.0) }
                k = Math.pow(bw, order.toDouble())
            }
            else -> error("btype")
        }
        // bilinear_zpk(fs=2)
        val degree = p.size - z.size
        val fs2c = Cx(fs2)
        var num = Cx(1.0)
        for (q in z) num = num * (fs2c - q)
        var den = Cx(1.0)
        for (q in p) den = den * (fs2c - q)
        val zz = z.map { (fs2c + it) / (fs2c - it) } + List(degree) { Cx(-1.0) }
        val pz = p.map { (fs2c + it) / (fs2c - it) }
        val kz = k * (num / den).re
        val b = poly(zz).map { (it * kz).re }.toDoubleArray()
        val a = poly(pz).map { it.re }.toDoubleArray()
        return b to a
    }

    /** scipy lfilter_zi: 계단 입력의 정상 상태 */
    fun lfilterZi(b0: DoubleArray, a0: DoubleArray): DoubleArray {
        val n = max(a0.size, b0.size)
        val a = DoubleArray(n) { if (it < a0.size) a0[it] / a0[0] else 0.0 }
        val b = DoubleArray(n) { if (it < b0.size) b0[it] / a0[0] else 0.0 }
        val m = n - 1
        // IminusA = I - companion(a).T ; companion(a).T: 첫 열 = -a[1:], 위 대각선 = 1
        val A = Array(m) { i -> DoubleArray(m) { j -> (if (i == j) 1.0 else 0.0) - (if (j == 0) -a[i + 1] else if (j == i + 1) 1.0 else 0.0) } }
        val B = DoubleArray(m) { b[it + 1] - a[it + 1] * b[0] }
        return solve(A, B)
    }

    /** 부분 피벗 가우스 소거(LAPACK gesv와 같은 방식) */
    private fun solve(A0: Array<DoubleArray>, B0: DoubleArray): DoubleArray {
        val n = B0.size
        val A = Array(n) { A0[it].copyOf() }
        val B = B0.copyOf()
        for (c in 0 until n) {
            var piv = c
            for (r in c + 1 until n) if (abs(A[r][c]) > abs(A[piv][c])) piv = r
            if (piv != c) { val t = A[c]; A[c] = A[piv]; A[piv] = t; val tb = B[c]; B[c] = B[piv]; B[piv] = tb }
            for (r in c + 1 until n) {
                val f = A[r][c] / A[c][c]
                for (k in c until n) A[r][k] -= f * A[c][k]
                B[r] -= f * B[c]
            }
        }
        val x = DoubleArray(n)
        for (r in n - 1 downTo 0) {
            var s = B[r]
            for (k in r + 1 until n) s -= A[r][k] * x[k]
            x[r] = s / A[r][r]
        }
        return x
    }

    /** scipy lfilter(b, a, x, zi): 직접형 II 전치 */
    fun lfilter(b0: DoubleArray, a0: DoubleArray, x: DoubleArray, zi: DoubleArray): DoubleArray {
        val n = max(a0.size, b0.size)
        val a = DoubleArray(n) { if (it < a0.size) a0[it] / a0[0] else 0.0 }
        val b = DoubleArray(n) { if (it < b0.size) b0[it] / a0[0] else 0.0 }
        val z = zi.copyOf()
        val y = DoubleArray(x.size)
        for (i in x.indices) {
            val xi = x[i]
            val yi = z[0] + b[0] * xi
            for (k in 0 until n - 2) z[k] = z[k + 1] + xi * b[k + 1] - yi * a[k + 1]
            z[n - 2] = xi * b[n - 1] - yi * a[n - 1]
            y[i] = yi
        }
        return y
    }

    /** scipy filtfilt(b, a, x): padtype='odd', padlen=3*max(len(a),len(b)), method='pad' */
    fun filtfilt(b: DoubleArray, a: DoubleArray, x: DoubleArray): DoubleArray {
        val edge = 3 * max(a.size, b.size)
        require(x.size > edge) { "신호가 너무 짧습니다(${x.size} ≤ $edge)" }
        val n = x.size
        val ext = DoubleArray(n + 2 * edge)
        for (i in 0 until edge) ext[i] = 2 * x[0] - x[edge - i]
        for (i in 0 until n) ext[edge + i] = x[i]
        for (i in 0 until edge) ext[edge + n + i] = 2 * x[n - 1] - x[n - 2 - i]
        val zi = lfilterZi(b, a)
        val y1 = lfilter(b, a, ext, DoubleArray(zi.size) { zi[it] * ext[0] })
        val rev = y1.reversedArray()
        val y2 = lfilter(b, a, rev, DoubleArray(zi.size) { zi[it] * rev[0] })
        y2.reverse()
        return y2.copyOfRange(edge, edge + n)
    }

    /** walkmusic.steps.butter_filter: low만 → 고역, high만 → 저역, 둘 다 → 대역(차수 3) */
    fun butterFilter(sig: DoubleArray, fs: Double, low: Double?, high0: Double?, order: Int = 3): DoubleArray {
        val nyq = fs / 2.0
        val high = high0?.let { min(it, nyq * 0.9) }
        val (b, a) = when {
            low != null && low != 0.0 && high != null && high != 0.0 -> butter(order, doubleArrayOf(low / nyq, high / nyq), "band")
            high != null && high != 0.0 -> butter(order, doubleArrayOf(high / nyq), "low")
            low != null && low != 0.0 -> butter(order, doubleArrayOf(low / nyq), "high")
            else -> return sig
        }
        return filtfilt(b, a, sig)
    }

    // ---------------------------------------------------------------- find_peaks
    /** scipy.signal.find_peaks(x, distance, prominence) → 피크 위치 */
    fun findPeaks(x: DoubleArray, distance: Int, prominence: Double): IntArray {
        // 국소 최대(평평한 꼭대기는 가운데)
        val peaks = ArrayList<Int>()
        var i = 1
        val iMax = x.size - 1
        while (i < iMax) {
            if (x[i - 1] < x[i]) {
                var ahead = i + 1
                while (ahead < iMax && x[ahead] == x[i]) ahead++
                if (x[ahead] < x[i]) {
                    peaks += (i + ahead - 1) / 2
                    i = ahead
                }
            }
            i++
        }
        // distance: 높은 피크부터, 가까운 이웃을 지운다
        var pk = peaks.toIntArray()
        if (distance > 1 && pk.isNotEmpty()) {
            val keep = BooleanArray(pk.size) { true }
            val order = pk.indices.sortedWith(compareBy({ x[pk[it]] }, { it }))
            for (oi in order.indices.reversed()) {
                val j = order[oi]
                if (!keep[j]) continue
                var k = j - 1
                while (k >= 0 && pk[j] - pk[k] < distance) { keep[k] = false; k-- }
                k = j + 1
                while (k < pk.size && pk[k] - pk[j] < distance) { keep[k] = false; k++ }
            }
            pk = pk.filterIndexed { idx, _ -> keep[idx] }.toIntArray()
        }
        // prominence
        return pk.filter { p ->
            var leftMin = x[p]; var j = p
            while (j >= 0 && x[j] <= x[p]) { if (x[j] < leftMin) leftMin = x[j]; j-- }
            var rightMin = x[p]; j = p
            while (j <= iMax && x[j] <= x[p]) { if (x[j] < rightMin) rightMin = x[j]; j++ }
            x[p] - max(leftMin, rightMin) >= prominence
        }.toIntArray()
    }

    // ---------------------------------------------------------------- numpy 작은 도구
    /** np.interp(x, xp, fp): 범위 밖은 끝값 */
    fun interp(x: Double, xp: DoubleArray, fp: DoubleArray): Double {
        val n = xp.size
        if (n == 1) return fp[0]
        if (x <= xp[0]) return if (x == xp[0] || x < xp[0]) fp[0] else fp[0]
        if (x >= xp[n - 1]) return fp[n - 1]
        var lo = 0; var hi = n - 1
        while (hi - lo > 1) { val mid = (lo + hi) ushr 1; if (xp[mid] <= x) lo = mid else hi = mid }
        val slope = (fp[lo + 1] - fp[lo]) / (xp[lo + 1] - xp[lo])
        return slope * (x - xp[lo]) + fp[lo]
    }
    fun interp(x: DoubleArray, xp: DoubleArray, fp: DoubleArray) = DoubleArray(x.size) { interp(x[it], xp, fp) }

    fun median(v: DoubleArray): Double {
        if (v.isEmpty()) return Double.NaN
        val s = v.sortedArray(); val n = s.size
        return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2.0
    }
    fun mean(v: DoubleArray): Double = if (v.isEmpty()) Double.NaN else pairwiseSum(v, 0, v.size) / v.size
    /** numpy std(ddof=0) */
    fun std(v: DoubleArray): Double {
        if (v.isEmpty()) return Double.NaN
        val m = mean(v)
        val d = DoubleArray(v.size) { (v[it] - m) * (v[it] - m) }
        return sqrt(pairwiseSum(d, 0, d.size) / v.size)
    }
    /** numpy percentile(method='linear'), NaN은 뺀다 */
    fun nanPercentile(v0: DoubleArray, q: Double): Double {
        val v = v0.filter { !it.isNaN() }.sorted()
        if (v.isEmpty()) return Double.NaN
        val h = (v.size - 1) * q / 100.0
        val lo = floor(h).toInt(); val hi = ceil(h).toInt()
        val g = h - lo
        return if (lo == hi) v[lo] else v[lo] + (v[hi] - v[lo]) * g
    }

    /** numpy의 덧셈(8개씩 나눠 더하는 pairwise sum)과 같은 순서 */
    fun pairwiseSum(a: DoubleArray, start: Int, n: Int): Double {
        if (n < 8) { var s = 0.0; for (i in start until start + n) s += a[i]; return s }
        if (n <= 128) {
            val r = DoubleArray(8) { a[start + it] }
            var i = 8
            while (i < n - (n % 8)) { for (k in 0 until 8) r[k] += a[start + i + k]; i += 8 }
            var res = ((r[0] + r[1]) + (r[2] + r[3])) + ((r[4] + r[5]) + (r[6] + r[7]))
            while (i < n) { res += a[start + i]; i++ }
            return res
        }
        var n2 = n / 2
        n2 -= n2 % 8
        return pairwiseSum(a, start, n2) + pairwiseSum(a, start + n2, n - n2)
    }

    /** 파이썬 round(x, n): 이진 값 그대로 반올림(동점은 짝수) */
    fun pyRound(x: Double, n: Int): Double =
        if (x.isNaN() || x.isInfinite()) x else BigDecimal(x).setScale(n, RoundingMode.HALF_EVEN).toDouble()

    /** numpy arange(start, stop, step)의 원소 수 */
    fun arangeCount(start: Double, stop: Double, step: Double): Int = max(0, ceil((stop - start) / step).toInt())

    /** numpy arange의 값: 첫 두 값(start, start+step)의 차를 delta로 삼아 start + i*delta */
    fun arange(start: Double, step: Double, n: Int): DoubleArray {
        val delta = (start + step) - start
        return DoubleArray(n) { if (it == 0) start else if (it == 1) start + step else start + it * delta }
    }

    fun exp1(x: Double) = exp(x)
}
