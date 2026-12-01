package com.walkrawing.engine;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * 걸음 분석에 쓰는 numpy · scipy 함수를 같은 계산 순서로 옮긴 것.
 *  - butter(설계), filtfilt(앞뒤 두 번, 'odd' 덧대기, lfilter_zi 초기값), lfilter(직접형 II 전치)
 *  - findPeaks(국소 최대 → distance → prominence), interp, median, percentile(linear), std
 * 결과는 파이썬과 부동소수 끝자리 정도만 다르다(EngineAnalysisTest로 확인).
 */
public final class Signal {
    private Signal() {}

    // ---------------------------------------------------------------- 복소수(필터 설계용)
    /** 복소수 하나(바꾸지 않는 값) */
    static final class Cx {
        final double re, im;

        Cx(double re, double im) { this.re = re; this.im = im; }
        Cx(double re) { this(re, 0.0); }

        Cx plus(Cx o) { return new Cx(re + o.re, im + o.im); }
        Cx minus(Cx o) { return new Cx(re - o.re, im - o.im); }
        Cx times(Cx o) { return new Cx(re * o.re - im * o.im, re * o.im + im * o.re); }
        Cx times(double d) { return new Cx(re * d, im * d); }
        Cx neg() { return new Cx(-re, -im); }

        /** numpy(복소 나눗셈)와 같은 Smith 방법 */
        Cx div(Cx o) {
            if (Math.abs(o.re) >= Math.abs(o.im)) {
                if (o.re == 0.0 && o.im == 0.0) return new Cx(re / o.re, im / o.re);
                double r = o.im / o.re, d = o.re + o.im * r;
                return new Cx((re + im * r) / d, (im - re * r) / d);
            }
            double r = o.re / o.im, d = o.re * r + o.im;
            return new Cx((re * r + im) / d, (im * r - re) / d);
        }

        /** 주값 제곱근(numpy sqrt와 같은 가지) */
        Cx sqrt() {
            if (re == 0.0 && im == 0.0) return new Cx(0.0, im);
            double t = Math.sqrt((Math.abs(re) + Math.hypot(re, im)) / 2);
            return re >= 0 ? new Cx(t, im / (2 * t)) : new Cx(Math.abs(im) / (2 * t), im >= 0 ? t : -t);
        }
    }

    /** numpy.poly: 근 → 다항식 계수(앞에서부터 차례로 [1, -r]을 곱함) */
    private static Cx[] poly(List<Cx> roots) {
        Cx[] a = {new Cx(1.0)};
        for (Cx r : roots) {
            Cx[] b = {new Cx(1.0), r.neg()};
            Cx[] out = new Cx[a.length + 1];
            Arrays.fill(out, new Cx(0.0));
            for (int i = 0; i < a.length; i++) for (int j = 0; j < b.length; j++) out[i + j] = out[i + j].plus(a[i].times(b[j]));
            a = out;
        }
        return a;
    }

    /** scipy.signal.butter(order, Wn, btype) → {b, a}. Wn은 나이퀴스트에 대한 비율. */
    public static double[][] butter(int order, double[] wn, String btype) {
        // buttap: 아날로그 원형의 극점
        List<Cx> p0 = new ArrayList<>();
        for (int i = 0; i < order; i++) {
            double m = -order + 1 + 2 * i;
            double th = Math.PI * m / (2 * order);
            p0.add(new Cx(Math.cos(th), Math.sin(th)).neg());
        }
        double fs2 = 4.0;                                             // bilinear(fs=2) → 2*fs
        double[] warped = new double[wn.length];
        for (int i = 0; i < wn.length; i++) warped[i] = 4.0 * Math.tan(Math.PI * wn[i] / 2.0);   // 2*fs*tan(pi*Wn/fs), fs=2
        List<Cx> z = new ArrayList<>();
        List<Cx> p = new ArrayList<>();
        double k;
        switch (btype) {
            case "low": {
                double wo = warped[0];
                for (Cx q : p0) p.add(q.times(wo));
                k = Math.pow(wo, order);
                break;
            }
            case "high": {
                double wo = warped[0];
                for (Cx q : p0) p.add(new Cx(wo).div(q));
                Cx prodNegP = new Cx(1.0);
                for (Cx q : p0) prodNegP = prodNegP.times(q.neg());
                k = new Cx(1.0).div(prodNegP).re;
                for (int i = 0; i < order; i++) z.add(new Cx(0.0));
                break;
            }
            case "band": {
                double bw = warped[1] - warped[0];
                double wo = Math.sqrt(warped[0] * warped[1]);
                List<Cx> pl = new ArrayList<>();
                for (Cx q : p0) pl.add(q.times(bw / 2));
                Cx wo2 = new Cx(wo * wo);
                for (Cx q : pl) p.add(q.plus(q.times(q).minus(wo2).sqrt()));
                for (Cx q : pl) p.add(q.minus(q.times(q).minus(wo2).sqrt()));
                for (int i = 0; i < order; i++) z.add(new Cx(0.0));
                k = Math.pow(bw, order);
                break;
            }
            default:
                throw new IllegalArgumentException("btype");
        }
        // bilinear_zpk(fs=2)
        int degree = p.size() - z.size();
        Cx fs2c = new Cx(fs2);
        Cx num = new Cx(1.0);
        for (Cx q : z) num = num.times(fs2c.minus(q));
        Cx den = new Cx(1.0);
        for (Cx q : p) den = den.times(fs2c.minus(q));
        List<Cx> zz = new ArrayList<>();
        for (Cx q : z) zz.add(fs2c.plus(q).div(fs2c.minus(q)));
        for (int i = 0; i < degree; i++) zz.add(new Cx(-1.0));
        List<Cx> pz = new ArrayList<>();
        for (Cx q : p) pz.add(fs2c.plus(q).div(fs2c.minus(q)));
        double kz = k * num.div(den).re;
        Cx[] pb = poly(zz), pa = poly(pz);
        double[] b = new double[pb.length], a = new double[pa.length];
        for (int i = 0; i < pb.length; i++) b[i] = pb[i].times(kz).re;
        for (int i = 0; i < pa.length; i++) a[i] = pa[i].re;
        return new double[][]{b, a};
    }

    /** scipy lfilter_zi: 계단 입력의 정상 상태 */
    public static double[] lfilterZi(double[] b0, double[] a0) {
        int n = Math.max(a0.length, b0.length);
        double[] a = new double[n], b = new double[n];
        for (int i = 0; i < n; i++) {
            a[i] = i < a0.length ? a0[i] / a0[0] : 0.0;
            b[i] = i < b0.length ? b0[i] / a0[0] : 0.0;
        }
        int m = n - 1;
        // IminusA = I - companion(a).T ; companion(a).T: 첫 열 = -a[1:], 위 대각선 = 1
        double[][] A = new double[m][m];
        for (int i = 0; i < m; i++) for (int j = 0; j < m; j++)
            A[i][j] = (i == j ? 1.0 : 0.0) - (j == 0 ? -a[i + 1] : (j == i + 1 ? 1.0 : 0.0));
        double[] B = new double[m];
        for (int i = 0; i < m; i++) B[i] = b[i + 1] - a[i + 1] * b[0];
        return solve(A, B);
    }

    /** 부분 피벗 가우스 소거(LAPACK gesv와 같은 방식) */
    private static double[] solve(double[][] A0, double[] B0) {
        int n = B0.length;
        double[][] A = new double[n][];
        for (int i = 0; i < n; i++) A[i] = A0[i].clone();
        double[] B = B0.clone();
        for (int c = 0; c < n; c++) {
            int piv = c;
            for (int r = c + 1; r < n; r++) if (Math.abs(A[r][c]) > Math.abs(A[piv][c])) piv = r;
            if (piv != c) { double[] t = A[c]; A[c] = A[piv]; A[piv] = t; double tb = B[c]; B[c] = B[piv]; B[piv] = tb; }
            for (int r = c + 1; r < n; r++) {
                double f = A[r][c] / A[c][c];
                for (int k = c; k < n; k++) A[r][k] -= f * A[c][k];
                B[r] -= f * B[c];
            }
        }
        double[] x = new double[n];
        for (int r = n - 1; r >= 0; r--) {
            double s = B[r];
            for (int k = r + 1; k < n; k++) s -= A[r][k] * x[k];
            x[r] = s / A[r][r];
        }
        return x;
    }

    /** scipy lfilter(b, a, x, zi): 직접형 II 전치 */
    public static double[] lfilter(double[] b0, double[] a0, double[] x, double[] zi) {
        int n = Math.max(a0.length, b0.length);
        double[] a = new double[n], b = new double[n];
        for (int i = 0; i < n; i++) {
            a[i] = i < a0.length ? a0[i] / a0[0] : 0.0;
            b[i] = i < b0.length ? b0[i] / a0[0] : 0.0;
        }
        double[] z = zi.clone();
        double[] y = new double[x.length];
        for (int i = 0; i < x.length; i++) {
            double xi = x[i];
            double yi = z[0] + b[0] * xi;
            for (int k = 0; k < n - 2; k++) z[k] = z[k + 1] + xi * b[k + 1] - yi * a[k + 1];
            z[n - 2] = xi * b[n - 1] - yi * a[n - 1];
            y[i] = yi;
        }
        return y;
    }

    /** scipy filtfilt(b, a, x): padtype='odd', padlen=3*max(len(a),len(b)), method='pad' */
    public static double[] filtfilt(double[] b, double[] a, double[] x) {
        int edge = 3 * Math.max(a.length, b.length);
        if (x.length <= edge) throw new IllegalArgumentException("신호가 너무 짧습니다(" + x.length + " ≤ " + edge + ")");
        int n = x.length;
        double[] ext = new double[n + 2 * edge];
        for (int i = 0; i < edge; i++) ext[i] = 2 * x[0] - x[edge - i];
        System.arraycopy(x, 0, ext, edge, n);
        for (int i = 0; i < edge; i++) ext[edge + n + i] = 2 * x[n - 1] - x[n - 2 - i];
        double[] zi = lfilterZi(b, a);
        double[] zi1 = new double[zi.length];
        for (int i = 0; i < zi.length; i++) zi1[i] = zi[i] * ext[0];
        double[] y1 = lfilter(b, a, ext, zi1);
        double[] rev = reversed(y1);
        double[] zi2 = new double[zi.length];
        for (int i = 0; i < zi.length; i++) zi2[i] = zi[i] * rev[0];
        double[] y2 = reversed(lfilter(b, a, rev, zi2));
        return Arrays.copyOfRange(y2, edge, edge + n);
    }

    private static double[] reversed(double[] v) {
        double[] r = new double[v.length];
        for (int i = 0; i < v.length; i++) r[i] = v[v.length - 1 - i];
        return r;
    }

    /** walkmusic.steps.butter_filter: low만 → 고역, high만 → 저역, 둘 다 → 대역(차수 order) */
    public static double[] butterFilter(double[] sig, double fs, Double low, Double high0, int order) {
        double nyq = fs / 2.0;
        Double high = high0 != null ? Math.min(high0, nyq * 0.9) : null;
        double[][] ba;
        if (low != null && low != 0.0 && high != null && high != 0.0) ba = butter(order, new double[]{low / nyq, high / nyq}, "band");
        else if (high != null && high != 0.0) ba = butter(order, new double[]{high / nyq}, "low");
        else if (low != null && low != 0.0) ba = butter(order, new double[]{low / nyq}, "high");
        else return sig;
        return filtfilt(ba[0], ba[1], sig);
    }

    /** 차수 3 */
    public static double[] butterFilter(double[] sig, double fs, Double low, Double high0) {
        return butterFilter(sig, fs, low, high0, 3);
    }

    // ---------------------------------------------------------------- find_peaks
    /** scipy.signal.find_peaks(x, distance, prominence) → 피크 위치 */
    public static int[] findPeaks(double[] x, int distance, double prominence) {
        // 국소 최대(평평한 꼭대기는 가운데)
        List<Integer> peaks = new ArrayList<>();
        int i = 1;
        int iMax = x.length - 1;
        while (i < iMax) {
            if (x[i - 1] < x[i]) {
                int ahead = i + 1;
                while (ahead < iMax && x[ahead] == x[i]) ahead++;
                if (x[ahead] < x[i]) {
                    peaks.add((i + ahead - 1) / 2);
                    i = ahead;
                }
            }
            i++;
        }
        // distance: 높은 피크부터, 가까운 이웃을 지운다
        int[] pk = peaks.stream().mapToInt(Integer::intValue).toArray();
        if (distance > 1 && pk.length > 0) {
            boolean[] keep = new boolean[pk.length];
            Arrays.fill(keep, true);
            final int[] pkf = pk;
            List<Integer> order = new ArrayList<>();
            for (int j = 0; j < pk.length; j++) order.add(j);
            order.sort(Comparator.<Integer>comparingDouble(j -> x[pkf[j]]).thenComparingInt(j -> j));
            for (int oi = order.size() - 1; oi >= 0; oi--) {
                int j = order.get(oi);
                if (!keep[j]) continue;
                int k = j - 1;
                while (k >= 0 && pk[j] - pk[k] < distance) { keep[k] = false; k--; }
                k = j + 1;
                while (k < pk.length && pk[k] - pk[j] < distance) { keep[k] = false; k++; }
            }
            List<Integer> kept = new ArrayList<>();
            for (int j = 0; j < pk.length; j++) if (keep[j]) kept.add(pk[j]);
            pk = kept.stream().mapToInt(Integer::intValue).toArray();
        }
        // prominence
        List<Integer> out = new ArrayList<>();
        for (int p : pk) {
            double leftMin = x[p];
            int j = p;
            while (j >= 0 && x[j] <= x[p]) { if (x[j] < leftMin) leftMin = x[j]; j--; }
            double rightMin = x[p];
            j = p;
            while (j <= iMax && x[j] <= x[p]) { if (x[j] < rightMin) rightMin = x[j]; j++; }
            if (x[p] - Math.max(leftMin, rightMin) >= prominence) out.add(p);
        }
        return out.stream().mapToInt(Integer::intValue).toArray();
    }

    // ---------------------------------------------------------------- numpy 작은 도구
    /** np.interp(x, xp, fp): 범위 밖은 끝값 */
    public static double interp(double x, double[] xp, double[] fp) {
        int n = xp.length;
        if (n == 1) return fp[0];
        if (x <= xp[0]) return fp[0];
        if (x >= xp[n - 1]) return fp[n - 1];
        int lo = 0, hi = n - 1;
        while (hi - lo > 1) { int mid = (lo + hi) >>> 1; if (xp[mid] <= x) lo = mid; else hi = mid; }
        double slope = (fp[lo + 1] - fp[lo]) / (xp[lo + 1] - xp[lo]);
        return slope * (x - xp[lo]) + fp[lo];
    }

    public static double[] interp(double[] x, double[] xp, double[] fp) {
        double[] out = new double[x.length];
        for (int i = 0; i < x.length; i++) out[i] = interp(x[i], xp, fp);
        return out;
    }

    public static double median(double[] v) {
        if (v.length == 0) return Double.NaN;
        double[] s = v.clone();
        Arrays.sort(s);
        int n = s.length;
        return n % 2 == 1 ? s[n / 2] : (s[n / 2 - 1] + s[n / 2]) / 2.0;
    }

    public static double mean(double[] v) { return v.length == 0 ? Double.NaN : pairwiseSum(v, 0, v.length) / v.length; }

    /** numpy std(ddof=0) */
    public static double std(double[] v) {
        if (v.length == 0) return Double.NaN;
        double m = mean(v);
        double[] d = new double[v.length];
        for (int i = 0; i < v.length; i++) d[i] = (v[i] - m) * (v[i] - m);
        return Math.sqrt(pairwiseSum(d, 0, d.length) / v.length);
    }

    /** numpy percentile(method='linear'), NaN은 뺀다 */
    public static double nanPercentile(double[] v0, double q) {
        double[] v = Arrays.stream(v0).filter(d -> !Double.isNaN(d)).sorted().toArray();
        if (v.length == 0) return Double.NaN;
        double h = (v.length - 1) * q / 100.0;
        int lo = (int) Math.floor(h), hi = (int) Math.ceil(h);
        double g = h - lo;
        return lo == hi ? v[lo] : v[lo] + (v[hi] - v[lo]) * g;
    }

    /** numpy의 덧셈(8개씩 나눠 더하는 pairwise sum)과 같은 순서 */
    public static double pairwiseSum(double[] a, int start, int n) {
        if (n < 8) { double s = 0.0; for (int i = start; i < start + n; i++) s += a[i]; return s; }
        if (n <= 128) {
            double[] r = new double[8];
            for (int k = 0; k < 8; k++) r[k] = a[start + k];
            int i = 8;
            while (i < n - (n % 8)) { for (int k = 0; k < 8; k++) r[k] += a[start + i + k]; i += 8; }
            double res = ((r[0] + r[1]) + (r[2] + r[3])) + ((r[4] + r[5]) + (r[6] + r[7]));
            while (i < n) { res += a[start + i]; i++; }
            return res;
        }
        int n2 = n / 2;
        n2 -= n2 % 8;
        return pairwiseSum(a, start, n2) + pairwiseSum(a, start + n2, n - n2);
    }

    /** 파이썬 round(x, n): 이진 값 그대로 반올림(동점은 짝수) */
    public static double pyRound(double x, int n) {
        return (Double.isNaN(x) || Double.isInfinite(x)) ? x : new BigDecimal(x).setScale(n, RoundingMode.HALF_EVEN).doubleValue();
    }

    /** numpy arange(start, stop, step)의 원소 수 */
    public static int arangeCount(double start, double stop, double step) {
        return Math.max(0, (int) Math.ceil((stop - start) / step));
    }

    /** numpy arange의 값: 첫 두 값(start, start+step)의 차를 delta로 삼아 start + i*delta */
    public static double[] arange(double start, double step, int n) {
        double delta = (start + step) - start;
        double[] out = new double[n];
        for (int i = 0; i < n; i++) out[i] = i == 0 ? start : (i == 1 ? start + step : start + i * delta);
        return out;
    }
}
