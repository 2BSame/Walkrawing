package com.walkrawing.engine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 신호 처리 기본(scipy.signal과 같은 식): 버터워스 필터(sos), sosfilt, FFT 합성곱(겹쳐 더하기).
 * 결과는 파이썬과 부동소수 끝자리까지 같지는 않다(곱셈 순서·구간 나누기). 소리로는 같다.
 */
public final class Dsp {
    private Dsp() {}

    public static final int SR = 44100;

    // ------------------------------------------------------------ 복소수(필터 설계용)
    private static final class Cx {
        final double re, im;
        Cx(double re, double im) { this.re = re; this.im = im; }
        Cx plus(Cx o) { return new Cx(re + o.re, im + o.im); }
        Cx minus(Cx o) { return new Cx(re - o.re, im - o.im); }
        Cx times(Cx o) { return new Cx(re * o.re - im * o.im, re * o.im + im * o.re); }
        Cx times(double d) { return new Cx(re * d, im * d); }
        Cx div(Cx o) { double d = o.re * o.re + o.im * o.im; return new Cx((re * o.re + im * o.im) / d, (im * o.re - re * o.im) / d); }
        Cx sqrt() {
            double m = Math.sqrt(re * re + im * im);
            double a = Math.sqrt((m + re) / 2), b = Math.sqrt(Math.max(0.0, (m - re) / 2));
            return new Cx(a, im < 0 ? -b : b);
        }
    }

    /** 2차 구간들: [b0, b1, b2, a0(=1), a1, a2] */
    public static final class Sos {
        private final List<double[]> sec;
        public Sos(List<double[]> sec) { this.sec = sec; }
        public List<double[]> getSec() { return sec; }
    }

    public static Sos butter(int order, String kind, double f) { return butter(order, kind, f, 0.0, SR); }

    public static Sos butter(int order, String kind, double f, double f2) { return butter(order, kind, f, f2, SR); }

    /** scipy.signal.butter(order, f, kind, fs=SR, output="sos"). kind = "low" · "high" · "band"(f = lo, hi) */
    public static Sos butter(int order, String kind, double f, double f2, double fs) {
        final double fsd = 2.0;
        // 아날로그 원형(buttap)
        List<Cx> p = new ArrayList<>();
        for (int m = 0; m < order; m++) { double th = Math.PI * (-order + 1 + 2 * m) / (2.0 * order); p.add(new Cx(-Math.cos(th), -Math.sin(th))); }
        List<Cx> z = new ArrayList<>();
        double k = 1.0;
        switch (kind) {
            case "low": {
                double wo = warp(f, fs, fsd);
                List<Cx> np = new ArrayList<>();
                for (Cx q : p) np.add(q.times(wo));
                p = np;
                k *= Math.pow(wo, order);
                break;
            }
            case "high": {
                double wo = warp(f, fs, fsd);
                Cx num = new Cx(1.0, 0.0);
                for (Cx q : p) num = num.times(new Cx(0.0, 0.0).minus(q));
                k *= new Cx(1.0, 0.0).div(num).re;
                List<Cx> np = new ArrayList<>();
                for (Cx q : p) np.add(new Cx(wo, 0.0).div(q));
                p = np;
                for (int i = 0; i < order; i++) z.add(new Cx(0.0, 0.0));
                break;
            }
            case "band": {
                double lo = warp(f, fs, fsd), hi = warp(f2, fs, fsd), bw = hi - lo, wo = Math.sqrt(lo * hi);
                List<Cx> pl = new ArrayList<>();
                for (Cx q : p) pl.add(q.times(bw / 2));
                List<Cx> np = new ArrayList<>();
                for (Cx q : pl) np.add(q.plus(q.times(q).minus(new Cx(wo * wo, 0.0)).sqrt()));
                for (Cx q : pl) np.add(q.minus(q.times(q).minus(new Cx(wo * wo, 0.0)).sqrt()));
                p = np;
                for (int i = 0; i < order; i++) z.add(new Cx(0.0, 0.0));
                k *= Math.pow(bw, order);
                break;
            }
            default: throw new IllegalStateException(kind);
        }
        // 쌍일차 변환(bilinear_zpk, fs=2)
        Cx fs2 = new Cx(2 * fsd, 0.0);
        Cx num = new Cx(1.0, 0.0), den = new Cx(1.0, 0.0);
        for (Cx q : z) num = num.times(fs2.minus(q));
        for (Cx q : p) den = den.times(fs2.minus(q));
        k *= num.div(den).re;
        List<Cx> zz = new ArrayList<>();
        for (Cx q : z) zz.add(fs2.plus(q).div(fs2.minus(q)));
        for (int i = 0; i < p.size() - z.size(); i++) zz.add(new Cx(-1.0, 0.0));
        List<Cx> pz = new ArrayList<>();
        for (Cx q : p) pz.add(fs2.plus(q).div(fs2.minus(q)));
        // 극점을 켤레끼리 묶어 2차 구간으로(영점은 모두 실수 ±1)
        boolean[] used = new boolean[pz.size()];
        List<List<Cx>> pairs = new ArrayList<>();
        for (int i = 0; i < pz.size(); i++) {
            if (used[i]) continue;
            used[i] = true;
            if (Math.abs(pz.get(i).im) < 1e-12) { pairs.add(Collections.singletonList(pz.get(i))); continue; }
            int best = -1;
            double bd = Double.MAX_VALUE;
            for (int j = 0; j < pz.size(); j++) if (!used[j]) {
                double d = Math.abs(pz.get(j).re - pz.get(i).re) + Math.abs(pz.get(j).im + pz.get(i).im);
                if (d < bd) { bd = d; best = j; }
            }
            used[best] = true;
            pairs.add(Arrays.asList(pz.get(i), pz.get(best)));
        }
        // 실수 극점 두 개는 하나의 구간으로
        List<List<Cx>> singles = new ArrayList<>(), groups = new ArrayList<>();
        for (List<Cx> g : pairs) if (g.size() == 1) singles.add(g);
        for (List<Cx> g : pairs) if (g.size() == 2) groups.add(g);
        while (singles.size() >= 2) groups.add(Arrays.asList(singles.remove(0).get(0), singles.remove(0).get(0)));
        groups.addAll(singles);
        List<Double> zeros = new ArrayList<>();                          // 실수(+1 또는 -1)
        for (Cx q : zz) zeros.add(q.re);
        Collections.sort(zeros);
        List<double[]> sec = new ArrayList<>();
        for (int gi = 0; gi < groups.size(); gi++) {
            List<Cx> g = groups.get(gi);
            double[] a = g.size() == 2
                ? new double[]{1.0, -(g.get(0).re + g.get(1).re), g.get(0).times(g.get(1)).re}
                : new double[]{1.0, -g.get(0).re, 0.0};
            // 영점: 구간마다 극점 수만큼, +1·-1을 고르게(밴드패스는 하나씩)
            List<Double> zs = new ArrayList<>();
            for (int r = 0; r < g.size(); r++) {
                int pick = 0;
                if (kind.equals("band") && !zs.isEmpty()) {
                    for (int q = 0; q < zeros.size(); q++) if (!zeros.get(q).equals(zs.get(0))) { pick = q; break; }
                }
                zs.add(zeros.remove(pick));
            }
            double[] b = zs.size() == 2 ? new double[]{1.0, -(zs.get(0) + zs.get(1)), zs.get(0) * zs.get(1)} : new double[]{1.0, -zs.get(0), 0.0};
            if (gi == 0) for (int i = 0; i < 3; i++) b[i] *= k;
            sec.add(new double[]{b[0], b[1], b[2], 1.0, a[1], a[2]});
        }
        return new Sos(sec);
    }

    private static double warp(double x, double fs, double fsd) { return 2 * fsd * Math.tan(Math.PI * (2 * x / fs) / fsd); }

    /** sosfilt(직접형 II 전치, 처음 상태 0). x를 바꾸지 않고 새 배열 */
    public static double[] sosfilt(Sos s, double[] x) { double[] y = x.clone(); sosfiltInPlace(s, y); return y; }

    public static void sosfiltInPlace(Sos s, double[] y) {
        for (double[] c : s.sec) {
            double b0 = c[0], b1 = c[1], b2 = c[2], a1 = c[4], a2 = c[5];
            double z0 = 0.0, z1 = 0.0;
            for (int i = 0; i < y.length; i++) {
                double xi = y[i], yi = b0 * xi + z0;
                z0 = b1 * xi - a1 * yi + z1;
                z1 = b2 * xi - a2 * yi;
                y[i] = yi;
            }
        }
    }

    /** 구간 사이 값도 double로 넘기려고 한 샘플씩 모든 구간을 지난다(scipy는 float32 입력이면 float32로 계산) */
    public static void sosfiltInPlace(Sos s, float[] y) {
        int n = s.sec.size();
        double[] z0 = new double[n], z1 = new double[n];
        for (int i = 0; i < y.length; i++) {
            double v = y[i];
            for (int j = 0; j < n; j++) {
                double[] c = s.sec.get(j);
                double yi = c[0] * v + z0[j];
                z0[j] = c[1] * v - c[4] * yi + z1[j];
                z1[j] = c[2] * v - c[5] * yi;
                v = yi;
            }
            y[i] = (float) v;
        }
    }

    public static float[] sosfilt(Sos s, float[] x) { float[] y = x.clone(); sosfiltInPlace(s, y); return y; }

    /** y[i] += g · sosfilt(s, x)[i] (거른 결과를 따로 만들지 않고 바로 더함: 긴 곡에서 메모리를 아낀다) */
    public static void sosfiltAddInto(Sos s, float[] x, float[] y, float g) {
        int n = s.sec.size();
        double[] z0 = new double[n], z1 = new double[n];
        for (int i = 0; i < x.length; i++) {
            double v = x[i];
            for (int j = 0; j < n; j++) {
                double[] c = s.sec.get(j);
                double yi = c[0] * v + z0[j];
                z0[j] = c[1] * v - c[4] * yi + z1[j];
                z1[j] = c[2] * v - c[5] * yi;
                v = yi;
            }
            y[i] += (float) v * g;
        }
    }

    public static Stereo sosfilt(Sos s, Stereo x) { return new Stereo(sosfilt(s, x.l), sosfilt(s, x.r)); }

    public static double[] low(double[] x, double f, int order) { return sosfilt(butter(order, "low", f), x); }
    public static double[] low(double[] x, double f) { return low(x, f, 2); }
    public static double[] high(double[] x, double f, int order) { return sosfilt(butter(order, "high", f), x); }
    public static double[] high(double[] x, double f) { return high(x, f, 2); }
    public static double[] band(double[] x, double lo, double hi, int order) { return sosfilt(butter(order, "band", lo, hi), x); }
    public static double[] band(double[] x, double lo, double hi) { return band(x, lo, hi, 2); }

    // ------------------------------------------------------------ FFT 합성곱
    private static void fft(double[] re, double[] im, boolean inverse) {
        int n = re.length;
        int j = 0;
        for (int i = 1; i < n; i++) {
            int bit = n >> 1;
            while ((j & bit) != 0) { j ^= bit; bit >>= 1; }
            j ^= bit;
            if (i < j) { double t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t; }
        }
        int len = 2;
        while (len <= n) {
            double ang = 2 * Math.PI / len * (inverse ? 1 : -1);
            double wr = Math.cos(ang), wi = Math.sin(ang);
            for (int i = 0; i < n; i += len) {
                double cr = 1.0, ci = 0.0;
                for (int k = 0; k < len / 2; k++) {
                    int a = i + k, b = a + len / 2;
                    double xr = re[b] * cr - im[b] * ci, xi = re[b] * ci + im[b] * cr;
                    re[b] = re[a] - xr; im[b] = im[a] - xi; re[a] += xr; im[a] += xi;
                    double ncr = cr * wr - ci * wi;
                    ci = cr * wi + ci * wr;
                    cr = ncr;
                }
            }
            len <<= 1;
        }
        if (inverse) for (int i = 0; i < n; i++) { re[i] /= n; im[i] /= n; }
    }

    public static float[] convolve(float[] x, double[] h) { return convolve(x, h, x.length + h.length - 1); }

    /** 전체 합성곱(fftconvolve/oaconvolve, 길이 len(x)+len(h)-1 중 앞 outLen개). 겹쳐 더하기로 블록마다 */
    public static float[] convolve(float[] x, double[] h, int outLen) {
        float[] out = new float[outLen];
        if (x.length == 0 || h.length == 0) return out;
        int nfft = 1;
        while (nfft < 2 * h.length) nfft <<= 1;
        nfft = Math.max(nfft, 1 << 15);
        int block = nfft - h.length + 1;
        double[] hr = new double[nfft], hi = new double[nfft];
        System.arraycopy(h, 0, hr, 0, h.length);
        fft(hr, hi, false);
        double[] re = new double[nfft], im = new double[nfft];
        int s = 0;
        while (s < x.length && s < outLen) {
            Arrays.fill(re, 0.0);
            Arrays.fill(im, 0.0);
            int m = Math.min(block, x.length - s);
            for (int i = 0; i < m; i++) re[i] = x[s + i];
            fft(re, im, false);
            for (int i = 0; i < nfft; i++) { double a = re[i] * hr[i] - im[i] * hi[i]; im[i] = re[i] * hi[i] + im[i] * hr[i]; re[i] = a; }
            fft(re, im, true);
            int lim = Math.min(nfft, outLen - s);
            for (int i = 0; i < lim; i++) out[s + i] += (float) re[i];
            s += block;
        }
        return out;
    }

    /** np.interp(x, xp, fp) — xp는 오름차순 */
    public static double interp(double x, double[] xp, double[] fp) {
        if (x <= xp[0]) return fp[0];
        if (x >= xp[xp.length - 1]) return fp[fp.length - 1];
        int lo = 0, hi = xp.length - 1;
        while (hi - lo > 1) { int m = (lo + hi) >>> 1; if (xp[m] <= x) lo = m; else hi = m; }
        double d = xp[hi] - xp[lo];
        return d == 0.0 ? fp[hi] : fp[lo] + (x - xp[lo]) * (fp[hi] - fp[lo]) / d;
    }

    public static double[] normalArray(NpRandom rng, int n, double loc, double scale) {
        double[] out = new double[n];
        for (int i = 0; i < n; i++) out[i] = rng.normal(loc, scale);
        return out;
    }

    public static double[] normalArray(NpRandom rng, int n) { return normalArray(rng, n, 0.0, 1.0); }

    /** 좌우 놓기: (x·√((1-p)/2), x·√((1+p)/2)) */
    public static Stereo pan(double[] x, double p) {
        double gl = Math.sqrt((1 - p) / 2), gr = Math.sqrt((1 + p) / 2);
        float[] l = new float[x.length], r = new float[x.length];
        for (int i = 0; i < x.length; i++) { l[i] = (float) (x[i] * gl); r[i] = (float) (x[i] * gr); }
        return new Stereo(l, r);
    }

    public static void tanhNorm(Stereo x, double drive) {
        double d = Math.tanh(drive);
        for (int i = 0; i < x.l.length; i++) {
            x.l[i] = (float) (Math.tanh(drive * x.l[i]) / d);
            x.r[i] = (float) (Math.tanh(drive * x.r[i]) / d);
        }
    }

    public static double[] expDecay(int n, double tau) {
        double[] out = new double[n];
        for (int i = 0; i < n; i++) out[i] = Math.exp(-i / (double) SR / tau);
        return out;
    }
}
