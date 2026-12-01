package com.walkrawing.engine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * pop 신스 엔진(walkmusic/synth.py): pad·lead·air·gapfill을 사운드폰트 대신 직접 합성하고, 딜레이·리버브·덕킹을 건다.
 * 오실레이터(배음 제한 웨이브테이블) → 필터 엔벨로프(시간에 따라 움직이는 공명 로우패스) → 앰프 ADSR → 하스·핑퐁·리버브.
 */
public final class PopSynth {
    private PopSynth() {}

    private static final int SR = Dsp.SR;

    private static final class Osc {
        final String kind; final int semi; final double cents, g;
        Osc(String kind, int semi, double cents, double g) { this.kind = kind; this.semi = semi; this.cents = cents; this.g = g; }
    }

    private static final class Adsr {
        final double a, d, s, r;
        Adsr(double a, double d, double s, double r) { this.a = a; this.d = d; this.s = s; this.r = r; }
    }

    /** 사인 오실레이터 옆에 붙일 짝(종류, ±센트, 크기) */
    private static final class Partner {
        final String kind; final double cents, g;
        Partner(String kind, double cents, double g) { this.kind = kind; this.cents = cents; this.g = g; }
    }

    private static final class Patch {
        List<Osc> oscs; Partner sinePartner; Adsr adsr; Double softFirst;
        double cutoff, envAmt; Adsr envAdsr; double q, keytrack; Double maxCutoff;
        Integer maxPitch; List<Double> formant; double formantShift = 1.0, formantWidth = 0.1;
        double highpass = 1500.0, width, haasMs, sendDelay, sendPlate, sendHall, duck;
        List<String> duckSrc; double duckRelease = 0.14, mixDb;
    }

    private static Patch patch(List<Osc> oscs, Partner partner, Adsr adsr, Double softFirst, double cutoff, double envAmt, Adsr envAdsr,
                               double q, double keytrack) {
        Patch p = new Patch();
        p.oscs = oscs; p.sinePartner = partner; p.adsr = adsr; p.softFirst = softFirst; p.cutoff = cutoff; p.envAmt = envAmt;
        p.envAdsr = envAdsr; p.q = q; p.keytrack = keytrack;
        return p;
    }

    private static Patch mixing(Patch p, double width, double haasMs, double sendDelay, double sendPlate, double sendHall, double duck, double mixDb) {
        p.width = width; p.haasMs = haasMs; p.sendDelay = sendDelay; p.sendPlate = sendPlate; p.sendHall = sendHall; p.duck = duck; p.mixDb = mixDb;
        return p;
    }

    private static final Map<String, Patch> PATCHES = new LinkedHashMap<>();

    static {
        PATCHES.put("pad", mixing(patch(Collections.singletonList(new Osc("sine", 0, 0.0, 1.0)), new Partner("saw", 9.0, 0.38),
            new Adsr(0.35, 1.2, 0.75, 1.1), null, 650.0, 2400.0, new Adsr(0.7, 2.0, 0.2, 1.0), 0.85, 0.3),
            0.85, -14.0, 0.10, 0.0, 0.55, 0.70, -8.0));

        Patch lead = patch(Arrays.asList(new Osc("saw", 0, -8.0, 0.55), new Osc("saw", 0, 8.0, 0.55), new Osc("square", -12, 0.0, 0.22)), null,
            new Adsr(0.005, 0.3, 0.65, 0.3), 0.045, 750.0, 1800.0, new Adsr(0.004, 0.3, 0.15, 0.3), 0.9, 0.2);
        lead.maxCutoff = 4500.0;
        PATCHES.put("lead", mixing(lead, 0.45, 11.0, 0.30, 0.25, 0.08, 0.25, -12.0));

        Patch air = patch(Arrays.asList(new Osc("saw", 24, 7.0, 0.5), new Osc("saw", 24, -7.0, 0.5)), null, new Adsr(0.6, 1.0, 0.85, 1.5), null,
            7000.0, 0.0, new Adsr(0.01, 0.1, 1.0, 0.1), 0.7, 0.0);
        air.maxPitch = 96; air.formant = Arrays.asList(850.0, 1250.0, 2700.0); air.formantShift = 1.6; air.formantWidth = 0.35; air.highpass = 2000.0;
        PATCHES.put("air", mixing(air, 1.0, 19.0, 0.30, 0.0, 0.80, 0.70, -22.0));

        Patch gap = patch(Arrays.asList(new Osc("saw", 0, -6.0, 0.5), new Osc("saw", 0, 6.0, 0.5)), null, new Adsr(0.08, 0.6, 0.85, 0.4), null,
            900.0, 500.0, new Adsr(0.4, 1.2, 0.5, 0.5), 0.7, 0.2);
        gap.maxCutoff = 3000.0; gap.duckSrc = Arrays.asList("keys", "gtr"); gap.duckRelease = 0.10;
        PATCHES.put("gapfill", mixing(gap, 0.9, 8.0, 0.0, 0.12, 0.25, 0.90, -7.0));
    }

    /** 신스로 합성하는 트랙 이름(pad · lead · air · gapfill) */
    public static final Set<String> NAMES = Collections.unmodifiableSet(PATCHES.keySet());

    public static Set<String> getNAMES() { return NAMES; }

    private static final double DELAY_BEATS = 0.75, DELAY_FB = 0.45, DELAY_OFF_MS = 9.0;
    private static final int DELAY_TAPS = 8;

    /** 리버브 {t60, 프리딜레이} */
    private static double[] reverbOf(String fx) { return fx.equals("plate") ? new double[]{1.6, 0.012} : new double[]{3.4, 0.028}; }

    private static final Map<String, float[]> tables = new HashMap<>();

    private static float[] wavetable(String kind, double f0) {
        final int size = 4096;
        int nh = kind.equals("sine") ? 1 : Math.max(1, (int) (SR * 0.45 / Math.max(f0, 1.0)));
        String key = kind + ":" + nh;
        synchronized (tables) {
            float[] got = tables.get(key);
            if (got != null) return got;
            double[] tab = new double[size];
            if (kind.equals("sine")) for (int i = 0; i < size; i++) tab[i] = Math.sin(i * (2 * Math.PI / size));
            else for (int k = 1; k <= nh; k++) {
                double a;
                if (kind.equals("saw")) a = 1.0 / k;
                else if (kind.equals("square")) a = k % 2 == 1 ? 1.0 / k : 0.0;
                else a = k % 2 == 1 ? Math.pow(-1.0, (k - 1) / 2) / (k * k) : 0.0;
                if (a != 0.0) for (int i = 0; i < size; i++) tab[i] += a * Math.sin(k * (i * (2 * Math.PI / size)));
            }
            double m = 0.0;
            for (double v : tab) m = Math.max(m, Math.abs(v));
            float[] out = new float[size];
            for (int i = 0; i < size; i++) out[i] = (float) (tab[i] / m);
            tables.put(key, out);
            return out;
        }
    }

    private static float[] osc(String kind, double f, int n, double phase0) {
        float[] tab = wavetable(kind, f);
        int size = tab.length;
        float[] out = new float[n];
        for (int i = 0; i < n; i++) {
            double ph = (phase0 + f * i / SR) % 1.0;
            if (ph < 0) ph += 1.0;
            double pos = ph * size;
            int i0 = (int) pos;
            float fr = (float) (pos - i0);
            out[i] = tab[i0] * (1 - fr) + tab[(i0 + 1) % size] * fr;
        }
        return out;
    }

    private static double[] adsr(int nOn, int nTot, Adsr e, double a0) {
        double a = Math.max(a0, 1e-3);
        double[] out = new double[nTot];
        for (int i = 0; i < nOn; i++) {
            double t = (double) i / SR;
            out[i] = t < a ? Math.pow(Math.sin(0.5 * Math.PI * Math.min(t / a, 1.0)), 2.0)
                : e.s + (1 - e.s) * Math.exp(-Math.max(t - a, 0.0) / Math.max(e.d / 3, 1e-3));
        }
        double last = nOn > 0 ? out[nOn - 1] : 0.0;
        for (int i = nOn; i < nTot; i++) out[i] = last * Math.exp(-((double) (i - nOn) / SR) / Math.max(e.r / 4.6, 1e-3));
        return out;
    }

    private static Dsp.Sos lpSos(double fc, double q) {
        double w0 = 2 * Math.PI * Math.min(fc, 0.45 * SR) / SR;
        double alpha = Math.sin(w0) / (2 * q), c = Math.cos(w0);
        double a0 = 1 + alpha;
        return new Dsp.Sos(Collections.singletonList(new double[]{(1 - c) / 2 / a0, (1 - c) / a0, (1 - c) / 2 / a0, 1.0, -2 * c / a0, (1 - alpha) / a0}));
    }

    private static double clamp(double x, double lo, double hi) { return Math.max(lo, Math.min(hi, x)); }

    /** 컷오프가 움직이는 로우패스: 로그 간격 필터 여러 개의 출력을 컷오프 곡선대로 섞는다 */
    private static Stereo tvLowpass(Stereo x, double[] fc0, double q) {
        double[] fc = new double[fc0.length];
        for (int i = 0; i < fc.length; i++) fc[i] = clamp(fc0[i], 30.0, 0.45 * SR);
        double lo = fc[0], hi = fc[0];
        for (double v : fc) { lo = Math.min(lo, v); hi = Math.max(hi, v); }
        if (hi / lo < 1.05) return Dsp.sosfilt(lpSos(0.5 * (lo + hi), q), x);
        int k = (int) clamp(Math.ceil(Math.log(hi / lo) / Math.log(1.3)) + 1, 2.0, 16.0);
        double[] levels = new double[k];
        for (int j = 0; j < k; j++)
            levels[j] = j == 0 ? lo : j == k - 1 ? hi : Math.pow(10.0, Math.log10(lo) + (Math.log10(hi) - Math.log10(lo)) * j / (k - 1));
        // 필터 k개를 한 샘플씩 나란히 돌린다(k개 출력을 통째로 만들면 긴 패드 음 하나에 수십 MB가 든다).
        // 계산은 sosfilt(직접형 II 전치, 구간 하나)와 같아서 결과도 같다.
        double[][] co = new double[k][];
        for (int j = 0; j < k; j++) co[j] = lpSos(levels[j], q).getSec().get(0);
        double[] zl0 = new double[k], zl1 = new double[k], zr0 = new double[k], zr1 = new double[k];
        double[] yl = new double[k], yr = new double[k];
        Stereo out = new Stereo(x.getSize());
        double lr = Math.log(hi / lo);
        for (int i = 0; i < x.getSize(); i++) {
            double xl = x.l[i], xr = x.r[i];
            for (int j = 0; j < k; j++) {
                double[] c = co[j];
                double a = c[0] * xl + zl0[j]; zl0[j] = c[1] * xl - c[4] * a + zl1[j]; zl1[j] = c[2] * xl - c[5] * a;
                double b = c[0] * xr + zr0[j]; zr0[j] = c[1] * xr - c[4] * b + zr1[j]; zr1[j] = c[2] * xr - c[5] * b;
                yl[j] = (double) (float) a;
                yr[j] = (double) (float) b;
            }
            double pos = Math.log(fc[i] / lo) / lr * (k - 1);
            int i0 = Math.max(0, Math.min(k - 2, (int) pos));
            double w = pos - i0;
            out.l[i] = (float) (yl[i0] * (1 - w) + yl[i0 + 1] * w);
            out.r[i] = (float) (yr[i0] * (1 - w) + yr[i0 + 1] * w);
        }
        return out;
    }

    private static Stereo renderNote(Patch p, int pitch, double vel0, double dur, NpRandom rng, boolean soft) {
        double a = p.adsr.a, vel = vel0;
        if (soft && a < 0.02 && p.softFirst != null) { a = p.softFirst; vel *= 0.85; }
        int nOn = Math.max(1, (int) (dur * SR));
        int n = nOn + (int) (p.adsr.r * SR);
        double f0 = 440.0 * Math.pow(2.0, (pitch - 69) / 12.0);
        List<Osc> oscs = new ArrayList<>(p.oscs);
        if (p.sinePartner != null) for (Osc o : p.oscs) if (o.kind.equals("sine")) {
            oscs.add(new Osc(p.sinePartner.kind, o.semi, p.sinePartner.cents, p.sinePartner.g));
            oscs.add(new Osc(p.sinePartner.kind, o.semi, -p.sinePartner.cents, p.sinePartner.g));
        }
        Stereo sig = new Stereo(n);
        int m = oscs.size();
        for (int j = 0; j < m; j++) {
            Osc o = oscs.get(j);
            int semi = o.semi;
            while (p.maxPitch != null && semi > 0 && pitch + semi > p.maxPitch) semi -= 12;
            double f = f0 * Math.pow(2.0, (semi + o.cents / 100) / 12);
            if (f >= 0.45 * SR) continue;
            float[] x = osc(o.kind, f, n, rng.random());
            double pan = m == 1 ? 0.0 : p.width * (2.0 * j / (m - 1) - 1);
            double th = (pan + 1) * Math.PI / 4;
            float gl = (float) (o.g * Math.cos(th)), gr = (float) (o.g * Math.sin(th));
            for (int i = 0; i < n; i++) { sig.l[i] += x[i] * gl; sig.r[i] += x[i] * gr; }
        }
        double[] fenv = adsr(nOn, n, p.envAdsr, p.envAdsr.a);
        double kt = Math.pow(f0 / 261.6, p.keytrack);
        double cap = p.maxCutoff != null ? p.maxCutoff : 0.45 * SR;
        double[] fc = new double[n];
        for (int i = 0; i < n; i++) fc[i] = Math.min(p.cutoff * kt + p.envAmt * (0.55 + 0.45 * vel / 127) * fenv[i], cap);
        Stereo out = tvLowpass(sig, fc, p.q);
        double[] amp = adsr(nOn, n, p.adsr, a);
        double ag = Math.pow(vel / 127, 1.3);
        for (int i = 0; i < n; i++) amp[i] *= ag;
        int fade = Math.min(n, (int) (0.005 * SR));
        for (int i = 0; i < fade; i++) amp[n - fade + i] *= 1.0 - (double) i / Math.max(fade - 1, 1);
        for (int i = 0; i < n; i++) { out.l[i] = (float) (out.l[i] * amp[i]); out.r[i] = (float) (out.r[i] * amp[i]); }
        return out;
    }

    /** 포먼트: 채널마다 따로 계산해 원래 자리에 덮어쓴다(전체 길이 스테레오 사본을 여러 개 만들지 않게) */
    private static Stereo formant(Stereo x, Patch p) {
        Dsp.Sos hp = Dsp.butter(2, "high", p.highpass);
        double[] gains = {0.7, 0.5, 0.3};
        int nb = Math.min(p.formant.size(), gains.length);
        Dsp.Sos[] bands = new Dsp.Sos[nb];
        for (int b = 0; b < nb; b++) {
            double fc = Math.min(p.formant.get(b) * p.formantShift, 0.38 * SR);
            bands[b] = Dsp.butter(2, "band", fc * (1 - p.formantWidth), fc * (1 + p.formantWidth));
        }
        for (float[] c : new float[][]{x.l, x.r}) {
            float[] y = Dsp.sosfilt(hp, c);
            for (int i = 0; i < y.length; i++) y[i] *= 0.35f;
            for (int b = 0; b < nb; b++) Dsp.sosfiltAddInto(bands[b], c, y, (float) gains[b]);
            System.arraycopy(y, 0, c, 0, y.length);
        }
        return x;
    }

    /** 한쪽 채널을 ms만큼 늦춤(양수 = 오른쪽) */
    private static Stereo haas(Stereo x, double ms) {
        int k = (int) (Math.abs(ms) * SR / 1000);
        if (k == 0) return x;
        float[] c = ms > 0 ? x.r : x.l;
        System.arraycopy(c, 0, c, k, c.length - k);
        Arrays.fill(c, 0, k, 0f);
        return x;
    }

    /** 샘플 i에 곱할 게인(덕킹) */
    private interface Env { float at(int i); }

    /**
     * 핑퐁 딜레이를 mix에 바로 더한다: 반복음이 좌우를 번갈아, 오른쪽 탭은 offsetMs만큼 더 밀림. 반복될수록 어두워짐.
     * send는 좌우 평균(모노, 파이썬도 평균만 씀)이고 이 함수가 덮어쓴다. env(i)를 곱해 더한다(덕킹).
     */
    private static void pingpongInto(Stereo mix, float[] send, double delayS, double feedback, double offsetMs, int taps, Env env) {
        int n = send.length;
        float[] tap = send;
        Dsp.sosfiltInPlace(Dsp.butter(2, "high", 250.0), tap);
        for (int i = 0; i < n; i++) tap[i] *= 0.7f;
        Dsp.Sos lp = Dsp.butter(1, "low", 4200.0);
        int off = (int) (offsetMs * SR / 1000);
        for (int k = 1; k <= taps; k++) {
            if (k > 1) {
                Dsp.sosfiltInPlace(lp, tap);
                float fb = (float) feedback;
                for (int i = 0; i < n; i++) tap[i] *= fb;
            }
            int dly = (int) Math.rint(k * delayS * SR) + (k % 2 == 0 ? off : 0);
            if (dly >= n) break;
            float[] ch = k % 2 == 1 ? mix.l : mix.r;
            int end = Math.min(n, mix.getSize());
            for (int i = dly; i < end; i++) ch[i] += tap[i - dly] * env.at(i);
        }
    }

    /** 핑퐁 딜레이(스테레오 입력, 결과를 새로) */
    public static Stereo pingpong(Stereo x, double delayS, double feedback, double offsetMs, int taps) {
        Stereo out = new Stereo(x.getSize());
        float[] send = new float[x.getSize()];
        for (int i = 0; i < send.length; i++) send[i] = (float) ((x.l[i] + x.r[i]) / 2.0);
        pingpongInto(out, send, delayS, feedback, offsetMs, taps, i -> 1f);
        return out;
    }

    /** 합성한 잔향(고음이 더 빨리 사라지는 잡음)으로 컨볼루션 리버브를 mix에 바로 더한다. send(모노)는 이 함수가 덮어쓴다 */
    private static void reverbInto(Stereo mix, float[] send, double t60, double predelay, long seed, Env env) {
        NpRandom rng = new NpRandom(seed);
        int nIr = (int) (t60 * SR);
        int pre = (int) (predelay * SR);
        float[] src = send;
        Dsp.sosfiltInPlace(Dsp.butter(2, "high", 200.0), src);
        for (int c = 0; c < 2; c++) {
            double[] noise = new double[nIr];
            for (int i = 0; i < nIr; i++) noise[i] = rng.standardNormal();
            double[] low = Dsp.low(noise, 2500.0);
            double[] ir = new double[pre + nIr];
            double e = 0.0;
            for (int i = 0; i < nIr; i++) {
                double t = (double) i / SR;
                double v = (low[i] * Math.exp(-6.91 * t / t60) + (noise[i] - low[i]) * Math.exp(-6.91 * t / (0.45 * t60))) * Math.min(t / 0.01, 1.0);
                ir[pre + i] = v;
                e += v * v;
            }
            double s = Math.sqrt(e);
            for (int i = 0; i < ir.length; i++) ir[i] = (double) (float) (ir[i] / s);
            float[] y = Dsp.convolve(src, ir, mix.getSize());
            float[] ch = c == 0 ? mix.l : mix.r;
            for (int i = 0; i < mix.getSize(); i++) ch[i] += y[i] * env.at(i);
        }
    }

    /** 덕킹 커널(attack 뒤 release초에 걸쳐 돌아옴)의 누적(최대 1). 킥 덕킹은 여러 번 쓰여 한 번만 만든다 */
    private static float[] duckAcc(List<Double> trig, int n, double release, double attack) {
        TreeSet<Integer> idx = new TreeSet<>();
        for (double t : trig) { int i = (int) (t * SR); if (i >= 0 && i < n) idx.add(i); }
        int kl = (int) (release * 5 * SR);
        float[] ker = new float[kl];
        for (int i = 0; i < kl; i++) {
            double t = (double) i / SR;
            ker[i] = (float) (Math.min(t / attack, 1.0) * Math.exp(-Math.max(t - attack, 0.0) / release));
        }
        float[] acc = new float[n];
        for (int i : idx) { int m = Math.min(kl, n - i); for (int k = 0; k < m; k++) acc[i + k] += ker[k]; }
        for (int i = 0; i < n; i++) if (acc[i] > 1f) acc[i] = 1f;
        return acc;
    }

    public static float[] duckEnv(List<Double> trig, int n, double depth) { return duckEnv(trig, n, depth, 0.14, 0.004); }

    public static float[] duckEnv(List<Double> trig, int n, double depth, double release) { return duckEnv(trig, n, depth, release, 0.004); }

    /** 킥(trig)마다 depth만큼 내려갔다 release초에 걸쳐 돌아오는 게인(사이드체인 덕킹) */
    public static float[] duckEnv(List<Double> trig, int n, double depth, double release, double attack) {
        float[] acc = duckAcc(trig, n, release, attack);
        float d = (float) depth;
        for (int i = 0; i < n; i++) acc[i] = 1f - d * acc[i];
        return acc;
    }

    private static double activeRms(Stereo x) {
        double s = 0.0;
        int c = 0;
        for (int i = 0; i < x.getSize(); i++) if (Math.max(Math.abs(x.l[i]), Math.abs(x.r[i])) > 1e-4) {
            s += (double) x.l[i] * x.l[i] + (double) x.r[i] * x.r[i];
            c += 2;
        }
        return c > 0 ? Math.sqrt(s / c) : 0.0;
    }

    private static Stereo renderTrack(Inst inst, Patch p, int n, NpRandom rng) {
        Stereo bus = new Stereo(n);
        double prevEnd = -1.0;
        List<Note> notes = new ArrayList<>(inst.getNotes());
        notes.sort((a, b) -> Double.compare(a.getStart(), b.getStart()));
        for (Note nt : notes) {
            boolean soft = nt.getStart() - prevEnd > 0.25;
            prevEnd = Math.max(prevEnd, nt.getEnd());
            Stereo y = renderNote(p, nt.getPitch(), nt.getVelocity(), nt.getEnd() - nt.getStart(), rng, soft);
            bus.addAt(y, (int) (nt.getStart() * SR));
        }
        return p.formant != null ? formant(bus, p) : bus;
    }

    /** 보내기 버스(모노)에 bus의 좌우 평균 × g를 더한다(없으면 새로 만든다) */
    private static float[] send(float[] arr, Stereo bus, double g, int n) {
        float[] s = arr != null ? arr : new float[n];
        float gf = (float) g * 0.5f;
        for (int i = 0; i < n; i++) s[i] += (bus.l[i] + bus.r[i]) * gf;
        return s;
    }

    /**
     * FluidSynth로 연주한 나머지(fs, -1~1)에 신스 트랙을 합성해 섞는다(synth_mix). midi = 다시 읽은 전체 MIDI.
     * fs가 충분히 길면(끝 + 4초) 그 배열에 바로 섞는다(폰 메모리: 곡 하나 스테레오가 약 50MB라 사본을 줄인다).
     * 보내기(딜레이·플레이트·홀)는 좌우 평균만 쓰이므로 모노로 모은다.
     */
    public static Stereo mix(MidiFile midi, Stereo fs) {
        NpRandom rng = new NpRandom(7);
        int n = Math.max(fs.getSize(), (int) ((midi.getEndTime() + 4.0) * SR));
        double ref = activeRms(fs);
        if (!(ref > 0)) ref = 0.1;
        Stereo mix = fs.getSize() >= n ? fs : fs.resized(n);
        List<Double> kicks = new ArrayList<>();
        for (Inst i : midi.getInsts()) if (i.getDrum())
            for (Note nt : i.getNotes()) if (nt.getPitch() == 35 || nt.getPitch() == 36) kicks.add(nt.getStart());
        List<Double> tempi = midi.getTempi();
        double beat = 0.5;
        if (!tempi.isEmpty()) {
            double[] ta = new double[tempi.size()];
            for (int i = 0; i < ta.length; i++) ta[i] = tempi.get(i);
            beat = 60.0 / Signal.mean(ta);
        }
        float[] delay = null, plate = null, hall = null;
        double hallDuck = 0.0;
        int made = 0;
        for (Inst inst : midi.getInsts()) {
            Patch p = PATCHES.get(inst.getName());
            if (p == null || inst.getNotes().isEmpty()) continue;
            Stereo bus = haas(renderTrack(inst, p, n, rng), p.haasMs);
            double rms = activeRms(bus);
            if (rms <= 0) continue;
            bus.scale((double) (float) (ref * Math.pow(10.0, p.mixDb / 20) / rms));
            List<Double> trig;
            if (p.duckSrc == null) trig = kicks;
            else {
                TreeSet<Double> ts = new TreeSet<>();
                for (Inst i : midi.getInsts()) if (p.duckSrc.contains(i.getName()))
                    for (Note nt : i.getNotes()) ts.add(Signal.pyRound(nt.getStart(), 3));
                trig = new ArrayList<>(ts);
            }
            float[] env = duckEnv(trig, n, p.duck, p.duckRelease);
            for (int i = 0; i < n; i++) { bus.l[i] *= env[i]; bus.r[i] *= env[i]; }
            mix.add(bus);
            if (p.sendDelay != 0.0) delay = send(delay, bus, (double) (float) p.sendDelay, n);
            if (p.sendPlate != 0.0) plate = send(plate, bus, (double) (float) p.sendPlate, n);
            if (p.sendHall != 0.0) { hall = send(hall, bus, (double) (float) p.sendHall, n); hallDuck = Math.max(hallDuck, p.duck * 0.6); }
            made++;
        }
        if (made == 0) return fs;
        float[] acc = duckAcc(kicks, n, 0.14, 0.004);                 // 킥 덕킹(딜레이 0.3, 홀 hallDuck)
        if (delay != null) pingpongInto(mix, delay, DELAY_BEATS * beat, DELAY_FB, DELAY_OFF_MS, DELAY_TAPS, i -> 1f - 0.3f * acc[i]);
        delay = null;
        String[] fxs = {"plate", "hall"};
        for (int i = 0; i < fxs.length; i++) {
            String fx = fxs[i];
            float[] s = fx.equals("plate") ? plate : hall;
            if (s == null) continue;
            boolean any = false;
            for (float v : s) if (v != 0f) { any = true; break; }
            if (any) {
                double[] rv = reverbOf(fx);
                float hd = fx.equals("hall") ? (float) hallDuck : 0f;
                reverbInto(mix, s, rv[0], rv[1], 11L + i, k -> 1f - hd * acc[k]);
            }
            if (fx.equals("plate")) plate = null; else hall = null;
        }
        int last = -1;
        for (int i = n - 1; i >= 0; i--) if (Math.max(Math.abs(mix.l[i]), Math.abs(mix.r[i])) > 1e-4) { last = i; break; }
        return last >= 0 ? mix.resized(Math.min(n, last + (int) (0.05 * SR))) : mix;
    }
}
