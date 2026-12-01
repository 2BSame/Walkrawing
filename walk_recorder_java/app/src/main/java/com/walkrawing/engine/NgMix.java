package com.walkrawing.engine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import kotlin.Pair;
import kotlin.jvm.functions.Function0;

/**
 * 새 장르 소리 섞기(newgenres/song.py render): 묶음(드럼·베이스·나머지)별 FluidSynth + 직접 합성한 소리
 * (도시 소음 city.py · 사물놀이 korean.py · 국악 녹음 sampler.py) → 필터 · 덕킹 · 공간 잔향 · 글루 → 정규화.
 * 앱에서는 풍악을 뺐다(국악 녹음 없이 부른다). 작곡 엔진(Kotlin)이 아직 풍악 곡을 만들 수 있어 섞는 법은 남겨 둔다.
 */
public final class NgMix {
    private NgMix() {}

    private static final int SR = Dsp.SR;

    /** 장르별 섞기 값: FluidSynth 리버브(room·level), 묶음 크기, 덕킹(깊이, 회복초), 공간 잔향(t60, wet), 글루 비율 */
    public static final class Mix {
        private final double room, level;
        private final Map<String, Double> gains;
        private final Pair<Double, Double> duck, space;
        private final Double glue;

        public Mix(double room, double level, Map<String, Double> gains, Pair<Double, Double> duck, Pair<Double, Double> space, Double glue) {
            this.room = room; this.level = level; this.gains = gains; this.duck = duck; this.space = space; this.glue = glue;
        }

        public Mix(double room, double level, Map<String, Double> gains, Pair<Double, Double> duck, Pair<Double, Double> space) {
            this(room, level, gains, duck, space, null);
        }

        public double getRoom() { return room; }
        public double getLevel() { return level; }
        public Map<String, Double> getGains() { return gains; }
        public Pair<Double, Double> getDuck() { return duck; }
        public Pair<Double, Double> getSpace() { return space; }
        public Double getGlue() { return glue; }
    }

    private static Map<String, Double> gains(Object... kv) {
        Map<String, Double> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], (Double) kv[i + 1]);
        return m;
    }

    private static Pair<Double, Double> pr(double a, double b) { return new Pair<>(a, b); }

    public static final Map<String, Mix> MIX;

    static {
        Map<String, Mix> m = new LinkedHashMap<>();
        m.put("ambient", new Mix(0.9, 0.7, gains("bass", 2.2, "music", 1.0), null, pr(3.8, 0.35)));
        m.put("citypop", new Mix(0.5, 0.4, gains("drums", 1.1, "bass", 0.95, "music", 0.8, "city", 0.42), pr(0.15, 0.1), pr(1.2, 0.08)));
        m.put("pungak", new Mix(0.5, 0.4, gains("drums", 0.24, "bass", 3.0, "music", 1.0), null, pr(2.2, 0.2), 2.0));
        m.put("bossa", new Mix(0.4, 0.35, gains("drums", 2.2, "bass", 0.75, "music", 1.0), null, pr(1.6, 0.12)));
        m.put("dnb", new Mix(0.6, 0.5, gains("drums", 1.0, "bass", 0.9, "music", 0.75), pr(0.3, 0.12), null));
        MIX = Collections.unmodifiableMap(m);
    }

    private static double clamp(double x, double lo, double hi) { return Math.max(lo, Math.min(hi, x)); }

    private static double sq(double x) { return Math.pow(x, 2.0); }

    /** song.py eq: 고역·저역 차단(2차), 고역·저역 선반(배율). hs·ls = {주파수, 배율} */
    static Stereo eq(Stereo x, Double hp, Double lp, double[] hs, double[] ls) {
        Stereo y = x;
        if (hp != null) y = Dsp.sosfilt(Dsp.butter(2, "high", hp), y);
        if (lp != null) y = Dsp.sosfilt(Dsp.butter(2, "low", lp), y);
        if (hs != null) { Stereo h = Dsp.sosfilt(Dsp.butter(2, "high", hs[0]), y); y = y.copy(); y.add(h, hs[1] - 1); }
        if (ls != null) { Stereo h = Dsp.sosfilt(Dsp.butter(2, "low", ls[0]), y); y = y.copy(); y.add(h, ls[1] - 1); }
        return y;
    }

    static Stereo hp(Stereo x, double f) { return eq(x, f, null, null, null); }

    /** 묶음 압축(문턱 = 곡 소리 크기 상위 30%) */
    private static void glue(Stereo x, double ratio) {
        final double att = 0.01, rel = 0.18;
        int n = x.getSize();
        double c = Math.exp(-1 / (0.02 * SR));
        float[] lv = new float[n];
        double y = 0.0, lmax = -1e9;
        for (int i = 0; i < n; i++) {
            double m = (x.l[i] + x.r[i]) / 2.0;
            y = (1 - c) * m * m + c * y;
            double v = 20 * Math.log10(Math.sqrt(y + 1e-12) + 1e-9);
            lv[i] = (float) v;
            lmax = Math.max(lmax, v);
        }
        int cnt = 0;
        for (float v : lv) if (v > lmax - 40) cnt++;
        float[] sel = new float[cnt];
        int j = 0;
        for (float v : lv) if (v > lmax - 40) sel[j++] = v;
        Arrays.sort(sel);
        double pos = 0.7 * (sel.length - 1);
        int i0 = (int) pos;
        double th = sel.length == 0 ? 0.0 : sel[i0] + (pos - i0) * (sel[Math.min(i0 + 1, sel.length - 1)] - sel[i0]);
        double a = Math.pow(Math.exp(-1 / (att * SR)), 64.0), r = Math.pow(Math.exp(-1 / (rel * SR)), 64.0);
        double g = 0.0;
        for (int i = 0; i < n; i += 64) {
            double t = -Math.max(0.0, lv[i] - th) * (1 - 1 / ratio);
            double cc = t < g ? a : r;
            g = cc * g + (1 - cc) * t;
            float gain = (float) Math.pow(10.0, g / 20);
            int end = Math.min(n, i + 64);
            for (int k = i; k < end; k++) { x.l[k] *= gain; x.r[k] *= gain; }
        }
    }

    private static float[] duck(List<Double> kicks, int n, double depth, double release) {
        float[] env = new float[n];
        Arrays.fill(env, 1f);
        int L = (int) (release * 5 * SR);
        float[] curve = new float[L];
        for (int i = 0; i < L; i++) curve[i] = (float) (1.0 - depth * Math.exp(-i / (release * SR)));
        for (double k : kicks) {
            int i = (int) (k * SR);
            if (i >= n) continue;
            int m = Math.min(L, n - i);
            for (int j = 0; j < m; j++) env[i + j] = Math.min(env[i + j], curve[j]);
        }
        return env;
    }

    /** 긴 잔향(잡음 임펄스 합성곱): dry + wet·잔향, 길이는 len(x) + 1초 */
    private static Stereo space(Stereo x, double t60, double wet) {
        NpRandom rng = new NpRandom(1);
        int n = (int) (t60 * SR);
        int outLen = x.getSize() + SR;
        Stereo out = new Stereo(outLen);
        System.arraycopy(x.l, 0, out.l, 0, x.getSize());
        System.arraycopy(x.r, 0, out.r, 0, x.getSize());
        for (int c = 0; c < 2; c++) {
            double[] ir = new double[n];
            for (int i = 0; i < n; i++) ir[i] = rng.normal(0.0, 1.0) * Math.exp(-6.9 * ((double) i / SR) / t60);
            int z = (int) (0.02 * SR);
            for (int i = 0; i < z; i++) ir[i] = 0.0;
            double e = 0.0;
            for (double v : ir) e += v * v;
            double s = Math.sqrt(e);
            for (int i = 0; i < n; i++) ir[i] /= s;
            float[] w = Dsp.convolve(c == 0 ? x.l : x.r, ir, outLen);
            float[] dst = c == 0 ? out.l : out.r;
            for (int i = 0; i < outLen; i++) dst[i] = (float) (dst[i] + wet * w[i]);
        }
        return out;
    }

    /** FluidSynth 연주(묶음 MIDI → -1~1 스테레오). 폰은 NativeAudio, 테스트는 미리 만든 WAV */
    @FunctionalInterface
    public interface Fluid { Stereo render(byte[] midi, double[] reverb); }

    private static void addExtra(Map<String, Stereo> stems, String name, Stereo a) {
        Stereo cur = stems.get(name);
        if (cur == null) stems.put(name, a);
        else cur.addAt(a.resized(Math.min(a.getSize(), cur.getSize())), 0);
    }

    /** 섞은 결과(-1dBFS 정규화, 아직 16비트 아님). gugak은 풍악일 때만(앱은 null) */
    public static Stereo render(NewGenres.NgSong song, Fluid fluid, Gugak gugak) {
        Mix mix = Objects.requireNonNull(song.getMix());
        double[] reverb = {mix.room, mix.level, 0.8, 0.4};
        Map<String, Stereo> stems = new LinkedHashMap<>();
        for (String st : song.getStems()) stems.put(st, fluid.render(song.stemMidi(st), reverb));
        int maxStem = 0;
        for (Stereo s : stems.values()) maxStem = Math.max(maxStem, s.getSize());
        int n = Math.max(maxStem, (int) ((song.endSec() + song.getTail()) * SR));
        switch (song.getGenre()) {
            case "citypop":
                addExtra(stems, "city", City.bed(song, n, song.getSeed()));
                break;
            case "pungak": {
                addExtra(stems, "drums", Korean.renderHits(song.getHits(), n, song.getSeed(), gugak));
                if (gugak != null) gugak.release();                     // 트랙마다 쓴 녹음만 펼치고, 다 그리면 버린다
                if (gugak != null && !song.getSampled().isEmpty()) {
                    Stereo music = new Stereo(n);
                    String[][] mel = {{"gayageum", "gayageum"}, {"haegeum", "haegeum"}, {"taepyeongso", "taepyeongso"}, {"piri", "piri"},
                        {"tp_vib", "taepyeongso_vib"}, {"tp_fall", "taepyeongso_fall"}};
                    double[][] pg = {{-0.3, 0.43}, {0.35, 0.34}, {0.2, 0.42}, {-0.1, 0.3}, {0.2, 0.42}, {0.2, 0.42}};
                    for (int k = 0; k < mel.length; k++) {
                        Stereo y = Sampler.renderTrack(song, mel[k][0], mel[k][1], n, pg[k][0], pg[k][1], gugak);
                        music.add(melEq(mel[k][0], y));
                        gugak.release();
                    }
                    addExtra(stems, "music", music);
                    addExtra(stems, "bass", hp(Sampler.renderTrack(song, "geomungo", "geomungo", n, 0.1, 0.17, gugak), 55.0));
                    gugak.release();
                }
                break;
            }
            default:
                break;
        }
        for (Map.Entry<String, List<Pair<Double, Double>>> fe : song.getFilters().entrySet()) {
            Stereo a = stems.get(fe.getKey());
            if (a == null) continue;
            List<Pair<Double, Double>> pts0 = fe.getValue();
            if (pts0.isEmpty()) continue;
            Pair<Integer, Integer> fb = song.getFilterBand();
            Dsp.Sos sos = fb != null ? Dsp.butter(3, "band", fb.getFirst(), fb.getSecond()) : Dsp.butter(4, "low", 420.0);
            Stereo lp = Dsp.sosfilt(sos, a);
            List<Pair<Double, Double>> pts = new ArrayList<>(pts0);
            pts.sort((p, q) -> {
                int c = Double.compare(p.getFirst(), q.getFirst());
                return c != 0 ? c : Double.compare(p.getSecond(), q.getSecond());
            });
            double[] xp = new double[pts.size()], fp = new double[pts.size()];
            for (int i = 0; i < pts.size(); i++) { xp[i] = pts.get(i).getFirst(); fp[i] = pts.get(i).getSecond(); }
            for (int i = 0; i < a.getSize(); i++) {
                double amt = Dsp.interp((double) i / SR, xp, fp);
                a.l[i] = (float) (amt * lp.l[i] + (1 - amt) * a.l[i]);
                a.r[i] = (float) (amt * lp.r[i] + (1 - amt) * a.r[i]);
            }
        }
        Stereo out = new Stereo(n);
        float[] env = mix.duck != null ? duck(song.kicks(), n, mix.duck.getFirst(), mix.duck.getSecond()) : null;
        for (Map.Entry<String, Stereo> se : stems.entrySet()) {
            String stem = se.getKey();
            Stereo a = se.getValue().resized(n);
            Double gg = mix.gains.get(stem);
            double g = gg != null ? gg : 1.0;
            boolean useEnv = env != null && !stem.equals("drums") && !stem.equals("city");
            for (int i = 0; i < n; i++) {
                float e = useEnv ? env[i] : 1f;
                out.l[i] += (float) (a.l[i] * g) * e;
                out.r[i] += (float) (a.r[i] * g) * e;
            }
        }
        if (mix.space != null) out = space(out, mix.space.getFirst(), mix.space.getSecond());
        if (mix.glue != null) glue(out, mix.glue);
        out.scale(1 / Math.max(out.peak(), 1e-9));
        Dsp.tanhNorm(out, 1.25);
        int fade = 2 * SR;
        for (int k = 0; k < fade; k++) {
            int i = out.getSize() - fade + k;
            if (i < 0) continue;
            float w = (float) (1.0 - (double) k / (fade - 1));
            out.l[i] *= w;
            out.r[i] *= w;
        }
        out.scale(0.89 / Math.max(out.peak(), 1e-9));
        return out;
    }

    /** 국악 선율 악기별 소리 다듬기 */
    private static Stereo melEq(String track, Stereo x) {
        switch (track) {
            case "gayageum": return eq(x, 140.0, null, null, null);
            case "haegeum": return eq(x, 200.0, null, new double[]{5000.0, 0.6}, null);
            case "piri": return eq(x, 220.0, null, new double[]{4500.0, 0.45}, null);
            default: return eq(x, 300.0, null, new double[]{4000.0, 0.5}, null);   // taepyeongso와 그 변형
        }
    }

    // ======================================================================= 도시 소음(city.py)
    static final class City {
        private City() {}

        private static double t(int i) { return (double) i / SR; }

        private static void add(Stereo out, Stereo x, int i) { if (i < out.getSize()) out.addAt(x, i); }

        private static double[] footstep(NpRandom rng, double vel) {
            int n = (int) (0.12 * SR);
            double[] s1 = Dsp.band(Dsp.normalArray(rng, n), 900.0, 4500.0);
            double[] s2 = Dsp.high(Dsp.normalArray(rng, n), 3000.0);
            double[] out = new double[n];
            for (int i = 0; i < n; i++) {
                double tt = t(i);
                double thud = Math.sin(2 * Math.PI * (62 + 30 * Math.exp(-tt / 0.015)) * tt) * Math.exp(-tt / 0.03);
                out[i] = (0.9 * thud + 0.45 * s1[i] * Math.exp(-tt / 0.018) + s2[i] * Math.exp(-sq((tt - 0.035) / 0.012)) * 0.35) * vel;
            }
            return out;
        }

        private static Stereo carPass(NpRandom rng, double dur) {
            int n = (int) (dur * SR);
            double[] rumble = Dsp.low(Dsp.normalArray(rng, n), 380.0);
            double[] hiss = Dsp.band(Dsp.normalArray(rng, n), 700.0, 3200.0);
            double ph = 0.0;
            double[] eng = new double[n];
            for (int i = 0; i < n; i++) {
                ph += 85 * (1 + 0.06 * Math.tanh((dur / 2 - t(i)) * 2));
                eng[i] = Math.signum(Math.sin(2 * Math.PI * ph / SR)) * 0.15;
            }
            double[] engF = Dsp.low(eng, 500.0);
            int side = rng.random() < 0.5 ? 1 : -1;
            Stereo out = new Stereo(n);
            for (int i = 0; i < n; i++) {
                double tt = t(i), bell = Math.exp(-sq((tt - dur / 2) / (dur / 5)));
                double x = (rumble[i] * 0.8 + hiss[i] * 0.6 * Math.pow(bell, 1.5) + engF[i]) * bell;
                double p = Math.tanh((tt - dur / 2) * 1.2) * side * 0.8;
                out.l[i] = (float) (x * Math.sqrt((1 - p) / 2));
                out.r[i] = (float) (x * Math.sqrt((1 + p) / 2));
            }
            return out;
        }

        private static Stereo crosswalk() {
            final double dur = 3.2;
            int n = (int) (dur * SR);
            double[] x = new double[n];
            for (int i = 0; i < n; i++) {
                double tt = t(i), gate = tt % 0.16 < 0.07 ? 1.0 : 0.0;
                x[i] = (0.6 * Math.sin(2 * Math.PI * 1180 * tt) + 0.25 * Math.sin(2 * Math.PI * 2360 * tt)) * gate;
            }
            double[] y = Dsp.low(x, 3000.0);
            for (int i = 0; i < n; i++) { double tt = t(i); y[i] *= Math.min(1.0, tt / 0.2) * Math.min(1.0, (dur - tt) / 0.3); }
            return Dsp.pan(y, 0.55);
        }

        private static double[] hornMono() {
            int n = (int) (0.42 * SR);
            double[] x = new double[n];
            for (int i = 0; i < n; i++) {
                double tt = t(i);
                x[i] = Math.signum(Math.sin(2 * Math.PI * 370 * tt)) + Math.signum(Math.sin(2 * Math.PI * 466 * tt));
            }
            double[] y = Dsp.low(x, 1600.0);
            for (int i = 0; i < n; i++) { double tt = t(i); y[i] *= Math.min(1.0, tt / 0.02) * Math.min(1.0, (0.42 - tt) / 0.06); }
            return y;
        }

        private static Stereo horn() { return Dsp.pan(hornMono(), -0.5); }

        private static Stereo doubleHorn() {
            Stereo h = horn();
            int m = (int) (0.2 * SR), gap = (int) (0.07 * SR);
            Stereo out = new Stereo(m + gap + m);
            for (int i = 0; i < m; i++) {
                double w = 1 - 0.3 * i / Math.max(m - 1, 1);
                out.l[i] = (float) (h.l[i] * w);
                out.r[i] = (float) (h.r[i] * w);
                out.l[m + gap + i] = h.l[i];
                out.r[m + gap + i] = h.r[i];
            }
            return out;
        }

        private static final Map<Character, int[]> DTMF = new HashMap<>();

        static {
            String keys = "123456789*0#";
            int[] lows = {697, 697, 697, 770, 770, 770, 852, 852, 852, 941, 941, 941};
            int[] highs = {1209, 1336, 1477, 1209, 1336, 1477, 1209, 1336, 1477, 1209, 1336, 1477};
            for (int i = 0; i < keys.length(); i++) DTMF.put(keys.charAt(i), new int[]{lows[i], highs[i]});
        }

        private static Stereo keypad(NpRandom rng, char d) {
            final double dur = 0.09;
            int n = (int) ((dur + 0.04) * SR);
            int[] f = DTMF.get(d);
            int lo = f[0], hi = f[1];
            double[] click = Dsp.high(Dsp.normalArray(rng, n), 2000.0);
            double[] x = new double[n];
            for (int i = 0; i < n; i++) {
                double tt = t(i), gate = clamp(Math.min(tt / 0.003, (dur - tt) / 0.006), 0.0, 1.0);
                x[i] = (Math.sin(2 * Math.PI * lo * tt) + Math.sin(2 * Math.PI * hi * tt)) * gate * 0.5 + click[i] * Math.exp(-tt / 0.003) * 0.6;
            }
            double[] y = Dsp.band(x, 450.0, 3800.0);
            double th = Math.tanh(2.2);
            for (int i = 0; i < n; i++) y[i] = Math.tanh(2.2 * y[i]) / th;
            return Dsp.pan(y, 0.35);
        }

        private static final double[][] VOWELS = {{730.0, 1090.0, 2440.0}, {530.0, 1840.0, 2480.0}, {270.0, 2290.0, 3010.0},
            {570.0, 840.0, 2410.0}, {300.0, 870.0, 2240.0}, {660.0, 1700.0, 2400.0}};

        private static double[] bp(double[] x, double fc, double bw) { return Dsp.band(x, Math.max(60.0, fc - bw), fc + bw); }

        private static double[] voice(NpRandom rng, double dur, double f0, boolean laugh) {
            int n = (int) (dur * SR);
            double[] x = new double[n];
            double tt = 0.0;
            while (tt < dur - 0.12) {
                double syl, gap;
                if (laugh) { syl = 0.1; gap = 0.06; }
                else { syl = rng.uniform(0.07, 0.2); gap = rng.random() < 0.18 ? rng.uniform(0.25, 0.6) : rng.uniform(0.0, 0.04); }
                int m = (int) (syl * SR), i0 = (int) (tt * SR);
                if (i0 + m >= n) break;
                double jit = 1 + 0.07 * rng.normal();
                double ph = 0.0;
                double[] nz = Dsp.normalArray(rng, m);
                double[] src = new double[m];
                for (int i = 0; i < m; i++) {
                    double s = t(i);
                    ph += f0 * jit * (1 + (laugh ? 0.18 : 0.06) * Math.sin(Math.PI * s / syl)) / SR;
                    src[i] = 2 * (ph % 1) - 1 + (laugh ? 0.6 : 0.15) * nz[i];
                }
                double[] v = VOWELS[laugh ? 0 : rng.integers(VOWELS.length)];
                double[] a = bp(src, v[0], 90.0), b = bp(src, v[1], 120.0), c = bp(src, v[2], 180.0);
                double[] y = new double[m];
                for (int i = 0; i < m; i++) y[i] = (a[i] + 0.6 * b[i] + 0.25 * c[i]) * clamp(Math.min(t(i) / 0.015, (syl - t(i)) / 0.03), 0.0, 1.0);
                if (!laugh && rng.random() < 0.35) {
                    double[] cons = Dsp.band(Dsp.normalArray(rng, m), 2500.0, 7000.0);
                    for (int i = 0; i < m; i++) y[i] += cons[i] * Math.exp(-t(i) / 0.015) * 0.3;
                }
                for (int i = 0; i < m; i++) x[i0 + i] += y[i];
                tt += syl + gap;
            }
            return x;
        }

        private static Stereo chatter(NpRandom rng, double dur, int voices) {
            int n = (int) (dur * SR);
            Stereo out = new Stereo(n);
            for (int v = 0; v < voices; v++) {
                double f0 = rng.random() < 0.5 ? rng.uniform(100.0, 140.0) : rng.uniform(185.0, 250.0);
                double st = rng.uniform(0.0, 0.4 * dur);
                double[] x = voice(rng, dur - st, f0, false);
                add(out, Dsp.pan(x, rng.uniform(-0.8, 0.8)), (int) (st * SR));
            }
            if (rng.random() < 0.4) {
                double st = rng.uniform(0.2, 0.7) * dur;
                double f0 = rng.uniform(200.0, 260.0);
                double[] v = voice(rng, 0.75, f0, true);
                for (int i = 0; i < v.length; i++) v[i] = v[i] * 1.3;
                add(out, Dsp.pan(v, rng.uniform(-0.6, 0.6)), (int) (st * SR));
            }
            Dsp.Sos hp = Dsp.butter(2, "high", 150.0), lp = Dsp.butter(2, "low", 3500.0);
            Stereo y = Dsp.sosfilt(lp, Dsp.sosfilt(hp, out));
            double pk = Math.max(y.peak(), 1e-9);
            for (int i = 0; i < n; i++) {
                double f = clamp(Math.min(i / (0.4 * SR), (n - i) / (0.6 * SR)), 0.0, 1.0);
                y.l[i] = (float) (y.l[i] / pk * f);
                y.r[i] = (float) (y.r[i] / pk * f);
            }
            return y;
        }

        private static Stereo scaled(Stereo x, double g) { return x.scale(g); }

        private static void dial(Stereo pts, NpRandom rng, NewGenres.NgSong song, String digits, double beat) {
            final double step = 0.5, gain = 0.26;
            for (int k = 0; k < digits.length(); k++) {
                char d = digits.charAt(k);
                if (DTMF.containsKey(d)) add(pts, scaled(keypad(rng, d), gain), (int) (song.sec(beat + k * step) * SR));
            }
        }

        private static boolean in(String s, String... opts) { for (String o : opts) if (o.equals(s)) return true; return false; }

        static Stereo bed(NewGenres.NgSong song, int n, long seed) {
            NpRandom rng = new NpRandom(seed + 77);
            Stereo out = new Stereo(n), pts = new Stereo(n);
            List<NewGenres.Phrase> phr = song.getPhrases();
            double[] starts = new double[phr.size() + 1];
            for (int i = 0; i < phr.size(); i++) starts[i] = song.sec(i * 16);
            starts[phr.size()] = song.endSec();
            List<String> secs = song.getSections() != null ? song.getSections() : Collections.nCopies(phr.size(), null);
            int daySteps;
            if (song.getDaySteps() != 0) daySteps = song.getDaySteps();
            else {
                double sum = 0.0;
                for (NewGenres.Phrase p : phr) sum += p.getSteps();
                daySteps = (int) Math.rint(sum);
            }
            for (int i = 0; i < phr.size(); i++) {
                NewGenres.Phrase p = phr.get(i);
                double t0 = starts[i], t1 = starts[i + 1];
                int b0 = i * 16;
                if (i == 0) dial(pts, rng, song, Integer.toString(daySteps), b0 + 5.0);
                else if ("브레이크다운".equals(secs.get(i)) && !"브레이크다운".equals(secs.get(i - 1))) dial(pts, rng, song, p.getClock().replace(":", ""), b0 + 1.0);
                if (p.getStop() > 0.12 || i == 0 || "브레이크다운".equals(secs.get(i)) || p.getRole().equals("break")) {
                    double d = Math.min(t1 - t0, rng.uniform(4.0, 6.5));
                    Stereo c = chatter(rng, d, (int) rng.integers(2L, 5L));
                    add(out, scaled(c, 0.2), (int) (rng.uniform(t0, Math.max(t0, t1 - d)) * SR));
                }
                if ("본 구간".equals(secs.get(i)) && i > 0 && !"본 구간".equals(secs.get(i - 1))) {
                    add(pts, scaled(carPass(rng, 4.0), 0.75), (int) ((t0 - 2.0) * SR));
                    add(pts, scaled(doubleHorn(), 0.17), (int) (song.sec(b0 - 1.0) * SR));
                }
            }
            // 먼 차 소리(브라운 노이즈)
            double[] brown = new double[n];
            double acc = 0.0;
            for (int i = 0; i < n; i++) { acc += rng.normal(0.0, 1.0); brown[i] = acc; }
            double[] bf = Dsp.low(Dsp.high(brown, 25.0), 300.0);
            double bm = 1e-9;
            for (double v : bf) bm = Math.max(bm, Math.abs(v));
            int sh = (int) (0.013 * SR);
            double[] base = new double[n];
            for (int i = 0; i < n; i++) base[i] = bf[i] / bm * (0.7 + 0.3 * Math.sin(2 * Math.PI * i / SR / 23.0)) * 0.14;
            for (int i = 0; i < n; i++) { out.l[i] += (float) base[i]; out.r[i] += (float) base[Math.floorMod(i - sh, n)]; }
            for (int i = 0; i < phr.size(); i++) {
                NewGenres.Phrase p = phr.get(i);
                double t0 = starts[i], t1 = starts[i + 1];
                boolean quiet = p.getLevel() <= 1 || in(p.getRole(), "intro", "outro", "break");
                int cars = rng.poisson(0.6 + 1.6 * p.getEnergy());
                for (int c = 0; c < cars; c++) {
                    Stereo car = carPass(rng, rng.uniform(3.0, 5.0));
                    double g = rng.uniform(0.35, 0.7);
                    add(out, scaled(car, g), (int) (rng.uniform(t0, t1) * SR));
                }
                if (p.getStop() > 0.12 || p.getRole().equals("break")) add(out, scaled(crosswalk(), 0.22), (int) ((t0 + 0.3 * (t1 - t0)) * SR));
                Double pc = p.getCadence();
                double cad = pc != null && pc != 0.0 ? pc : 110.0;
                double step = 60.0 / cad;
                double tt = t0 + rng.uniform(0.0, step);
                int k = 0;
                while (tt < t1 && p.getStop() < 0.6) {
                    double v = (quiet ? 0.55 : 0.22) * rng.uniform(0.75, 1.0);
                    add(out, Dsp.pan(footstep(rng, v), k % 2 == 1 ? -0.25 : 0.25), (int) (tt * SR));
                    tt += step * rng.uniform(0.97, 1.03);
                    k++;
                }
            }
            int j = 0;
            for (int i = 1; i < phr.size(); i++) if (phr.get(i).getEnergy() > phr.get(j).getEnergy()) j = i;
            add(pts, scaled(horn(), 0.16), (int) ((starts[j] + 0.6 * (starts[j + 1] - starts[j])) * SR));
            List<Integer> far = new ArrayList<>();
            for (int i = 0; i < secs.size(); i++) if ("브레이크다운".equals(secs.get(i))) far.add(i);
            if (!far.isEmpty()) {
                int i = far.get(far.size() / 2);
                Stereo h = horn();
                Stereo fh = new Stereo(Dsp.sosfilt(Dsp.butter(2, "low", 900.0), h.l), Dsp.sosfilt(Dsp.butter(2, "low", 900.0), h.r));
                add(out, scaled(fh, 0.1), (int) ((starts[i] + 0.7 * (starts[i + 1] - starts[i])) * SR));
            }
            double tt = song.endSec();
            int k = 0;
            Double lc = phr.get(phr.size() - 1).getCadence();
            double cad = lc != null && lc != 0.0 ? lc : 110.0;
            double total = (double) n / SR;
            while (tt < total - 0.2) {
                double f = Math.max(0.0, 1 - (tt - song.endSec()) / Math.max(total - song.endSec(), 1e-3));
                add(out, Dsp.pan(footstep(rng, 0.5 * f), k % 2 == 1 ? -0.25 : 0.25), (int) (tt * SR));
                tt += 60.0 / cad;
                k++;
            }
            List<Double> gt = new ArrayList<>(), gv = new ArrayList<>();
            gt.add(0.0);
            gv.add(1.0);
            for (int i = 0; i < phr.size(); i++) {
                NewGenres.Phrase p = phr.get(i);
                boolean quiet = p.getLevel() <= 1 || in(p.getRole(), "intro", "outro", "break") || "도입".equals(secs.get(i)) || "브레이크다운".equals(secs.get(i));
                gt.add(starts[i] + 0.5);
                gt.add(starts[i + 1] - 0.5);
                double v = quiet ? 0.75 : 0.45;
                gv.add(v);
                gv.add(v);
            }
            gt.add(song.endSec() + 0.5);
            gt.add(total);
            gv.add(1.0);
            gv.add(1.0);
            double[] xp = new double[gt.size()], fp = new double[gv.size()];
            for (int i = 0; i < xp.length; i++) { xp[i] = gt.get(i); fp[i] = gv.get(i); }
            for (int i = 0; i < n; i++) {
                double g = Dsp.interp((double) i / SR, xp, fp);
                out.l[i] = (float) (out.l[i] * g + pts.l[i]);
                out.r[i] = (float) (out.r[i] * g + pts.r[i]);
            }
            return out;
        }
    }

    // ======================================================================= 사물놀이(korean.py)
    static final class Korean {
        private Korean() {}

        private static double t(int i) { return (double) i / SR; }

        private interface Freq { double at(int i); }

        private static double[] sweep(Freq f, int n) {
            double ph = 0.0;
            double[] out = new double[n];
            for (int i = 0; i < n; i++) { ph += f.at(i); out[i] = Math.sin(2 * Math.PI * ph / SR); }
            return out;
        }

        private static double[] kkwaenggwari(NpRandom rng, boolean muted) {
            double dur = muted ? 0.07 : 0.5;
            int n = (int) (dur * SR);
            double f0 = 1450 * rng.uniform(0.99, 1.01);
            double[] x = new double[n];
            double[][] parts = {{1.0, 1.0}, {1.51, 0.8}, {2.14, 0.55}, {2.79, 0.45}, {3.43, 0.3}, {4.22, 0.2}, {5.1, 0.12}};
            for (double[] ra : parts) {
                double r = ra[0], a = ra[1];
                double ph = rng.uniform(0.0, 6.28);
                for (int i = 0; i < n; i++) x[i] += a * Math.sin(2 * Math.PI * f0 * r * t(i) + ph) * Math.exp(-t(i) / (dur * 0.28 / Math.pow(r, 0.25)));
            }
            double[] click = Dsp.high(Dsp.normalArray(rng, n), 3500.0);
            double[] out = new double[n];
            for (int i = 0; i < n; i++) out[i] = (0.5 * x[i] + 0.8 * click[i] * Math.exp(-t(i) / 0.004)) * (muted ? 0.7 : 1.0);
            return out;
        }

        private static double[] jing(NpRandom rng) {
            int n = (int) (5.0 * SR);
            double[] x = new double[n];
            double[][] parts = {{1.0, 1.0, 2.6}, {1.004, 0.6, 2.6}, {2.01, 0.45, 1.6}, {2.98, 0.3, 1.1}, {4.1, 0.18, 0.7}, {5.3, 0.1, 0.5}};
            for (double[] rad : parts) {
                double r = rad[0], a = rad[1], d = rad[2];
                double[] s = sweep(i -> 112 * (1 + 0.025 * (1 - Math.exp(-t(i) / 0.8))) * r, n);
                for (int i = 0; i < n; i++) x[i] += a * s[i] * Math.exp(-t(i) / d);
            }
            double[] thump = Dsp.low(Dsp.normalArray(rng, n), 300.0);
            double[] out = new double[n];
            for (int i = 0; i < n; i++) out[i] = (x[i] * Math.min(1.0, t(i) / 0.018) + thump[i] * Math.exp(-t(i) / 0.05) * 0.5) * 0.55;
            return out;
        }

        private static double[] drum(NpRandom rng, double fHi, double fLo, double drop, double decay, double nbLo, double nbHi, double nd, double amt) {
            int n = (int) (decay * 5 * SR);
            double[] s = sweep(i -> fLo + (fHi - fLo) * Math.exp(-t(i) / drop), n);
            double[] nz = Dsp.band(Dsp.normalArray(rng, n), nbLo, nbHi);
            double[] out = new double[n];
            for (int i = 0; i < n; i++) out[i] = s[i] * Math.exp(-t(i) / decay) + amt * nz[i] * Math.exp(-t(i) / nd);
            return out;
        }

        private static double[] times(double[] x, double g) { double[] o = new double[x.length]; for (int i = 0; i < x.length; i++) o[i] = x[i] * g; return o; }

        private static double[] kung(NpRandom rng) { return drum(rng, 140.0, 86.0, 0.025, 0.28, 80.0, 900.0, 0.02, 0.5); }

        private static double[] deok(NpRandom rng) { return times(drum(rng, 520.0, 380.0, 0.01, 0.05, 1800.0, 7000.0, 0.018, 1.1), 0.8); }

        private static double[] buk(NpRandom rng) { return times(drum(rng, 115.0, 68.0, 0.035, 0.42, 60.0, 700.0, 0.03, 0.6), 1.1); }

        private static double[] bukRim(NpRandom rng) {
            int n = (int) (0.12 * SR);
            double[] click = Dsp.band(Dsp.normalArray(rng, n), 1500.0, 6500.0);
            double[] out = new double[n];
            for (int i = 0; i < n; i++) {
                double tt = t(i);
                double body = Math.sin(2 * Math.PI * 640 * tt) * Math.exp(-tt / 0.016) + 0.6 * Math.sin(2 * Math.PI * 1230 * tt) * Math.exp(-tt / 0.01);
                out[i] = (0.6 * body + 0.9 * click[i] * Math.exp(-tt / 0.007)) * 0.75;
            }
            return out;
        }

        private static final Map<String, Double> PAN = gains("kkwaeng", -0.35, "kkwaeng_m", -0.35, "jing", 0.4, "kung", -0.05, "deok", 0.08,
            "deong", 0.0, "buk", 0.2, "buk_rim", 0.2);
        private static final Map<String, Double> KIT_GAIN = gains("kung", 0.8, "deok", 0.75, "deong", 0.85, "kkwaeng", 0.42, "kkwaeng_m", 0.4,
            "jing", 0.6, "buk", 0.8);
        private static final Map<String, String> BUS = new HashMap<>();

        static {
            String[] kv = {"kung", "janggu", "deok", "janggu", "deong", "janggu", "kkwaeng", "kkwaeng", "kkwaeng_m", "kkwaeng",
                "jing", "jing", "buk", "buk", "buk_rim", "buk"};
            for (int i = 0; i < kv.length; i += 2) BUS.put(kv[i], kv[i + 1]);
        }

        private static double[] synth(String kind, NpRandom rng) {
            switch (kind) {
                case "deong": {
                    double[] a = kung(rng), b = deok(rng);
                    double[] o = new double[Math.max(a.length, b.length)];
                    for (int i = 0; i < o.length; i++) o[i] = (i < a.length ? a[i] * 0.92 : 0.0) + (i < b.length ? b[i] : 0.0);
                    return o;
                }
                case "kkwaeng": return kkwaenggwari(rng, false);
                case "kkwaeng_m": return kkwaenggwari(rng, true);
                case "jing": return jing(rng);
                case "kung": return kung(rng);
                case "deok": return deok(rng);
                case "buk": return buk(rng);
                default: return bukRim(rng);
            }
        }

        static Stereo renderHits(List<NewGenres.Hit> hits, int n, long seed, Gugak gugak) {
            NpRandom rng = new NpRandom(seed + 5);
            boolean useKit = gugak != null;
            Map<String, Stereo> buses = new LinkedHashMap<>();
            for (NewGenres.Hit h : hits) {
                double[] x = null;
                if (useKit) {
                    Stereo s = gugak.kitHit(h.getKind(), h.getVel(), rng);
                    if (s != null) {
                        Double kg = KIT_GAIN.get(h.getKind());
                        double g = (kg != null ? kg : 0.7) * 1.9;
                        x = new double[s.getSize()];
                        for (int i = 0; i < x.length; i++) x[i] = (s.l[i] + s.r[i]) / 2.0 * g;
                    }
                }
                if (x == null) x = synth(h.getKind(), rng);
                Double pp = PAN.get(h.getKind());
                double p = (pp != null ? pp : 0.0) + h.getPan();
                int i = (int) (h.getT() * SR);
                if (i >= n) continue;
                String busName = useKit ? BUS.getOrDefault(h.getKind(), h.getKind()) : "all";
                Stereo out = buses.computeIfAbsent(busName, k -> new Stereo(n));
                double g = h.getVel() / 127.0;
                double gl = Math.sqrt((1 - p) / 2), gr = Math.sqrt((1 + p) / 2);
                int m = Math.min(x.length, n - i);
                for (int k = 0; k < m; k++) { out.l[i + k] += (float) (x[k] * g * gl); out.r[i + k] += (float) (x[k] * g * gr); }
            }
            Stereo total = new Stereo(n);
            for (Map.Entry<String, Stereo> e : buses.entrySet()) {
                Stereo x = e.getValue();
                if (!useKit) { total.add(x); continue; }
                switch (e.getKey()) {
                    case "janggu": total.add(eq(x, 100.0, null, null, null), 1.05); break;
                    case "kkwaeng": total.add(eq(x, 700.0, null, null, null), 1.0); break;
                    case "buk": total.add(eq(x, null, 3500.0, null, new double[]{140.0, 1.8}), 2.0); break;
                    default: total.add(x); break;
                }
            }
            return total;
        }
    }

    // ======================================================================= 국악 녹음(sampler.py)
    /** 국악 녹음 묶음(gugak.json + Ogg, 또는 테스트용 원음). 앱에서는 풍악을 빼서 쓰지 않는다 */
    public interface Gugak {
        /** 선율 악기: 층(약·중·강)마다 [(음높이, 녹음)], 뜯는 악기인지 */
        Pair<List<List<Pair<Double, Stereo>>>, Boolean> melodic(String name);

        /** melodic과 같지만 녹음은 실제로 쓸 때 읽는다. 기본은 melodic을 그대로 감싼다(테스트용 원음) */
        default Pair<List<List<Pair<Double, Function0<Stereo>>>>, Boolean> melodicLazy(String name) {
            Pair<List<List<Pair<Double, Stereo>>>, Boolean> m = melodic(name);
            List<List<Pair<Double, Function0<Stereo>>>> out = new ArrayList<>();
            for (List<Pair<Double, Stereo>> layer : m.getFirst()) {
                List<Pair<Double, Function0<Stereo>>> l = new ArrayList<>();
                for (Pair<Double, Stereo> ms : layer) { Stereo s = ms.getSecond(); l.add(new Pair<>(ms.getFirst(), () -> s)); }
                out.add(l);
            }
            return new Pair<>(out, m.getSecond());
        }

        /** 트랙 하나를 다 그렸을 때: 펼쳐 둔 녹음을 버려 메모리를 비운다 */
        default void release() {}

        /** 타악 한 타격(종류, 층 0~2). 없는 종류면 null */
        Stereo kitFile(String kind, int layer);

        boolean hasKit(String kind);

        default Stereo kitHit(String kind, double vel, NpRandom rng) {
            if (!hasKit(kind)) return null;
            int k = vel < 62 ? 0 : vel < 96 ? 1 : 2;
            if (rng.random() < 0.25) k = Math.max(0, Math.min(2, k + rng.choice(Arrays.asList(-1, 1))));
            return kitFile(kind, k);
        }
    }

    static final class Sampler {
        private Sampler() {}

        private static final Set<String> LEGATO_INST = new HashSet<>(Arrays.asList("piri", "taepyeongso"));
        private static final double LEGATO_GAP = 0.06, LEGATO_XF = 0.05, LEGATO_SKIP = 0.25, GLIDE = 0.035;
        private static final Set<String> ALIGN_END = Collections.singleton("taepyeongso_fall");

        /** 지속음이 모자라면 가운데를 겹쳐 이어 붙여 늘린다 */
        private static Stereo extend(Stereo x, int need) {
            if (x.getSize() >= need) return x;
            int a = (int) (x.getSize() * 0.35), b = (int) (x.getSize() * 0.85);
            float[] loopL = Arrays.copyOfRange(x.l, a, b), loopR = Arrays.copyOfRange(x.r, a, b);
            int fade = Math.min(loopL.length / 4, (int) (0.08 * SR));
            float[] l = Arrays.copyOf(x.l, b), r = Arrays.copyOf(x.r, b);
            while (l.length < need + fade) {
                for (int k = 0; k < fade; k++) {
                    double w = fade > 1 ? (double) k / (fade - 1) : 0.0;
                    int i = l.length - fade + k;
                    l[i] = (float) (l[i] * (1 - w) + loopL[k] * w);
                    r[i] = (float) (r[i] * (1 - w) + loopR[k] * w);
                }
                float[] nl = Arrays.copyOf(l, l.length + loopL.length - fade), nr = Arrays.copyOf(r, r.length + loopR.length - fade);
                System.arraycopy(loopL, fade, nl, l.length, loopL.length - fade);
                System.arraycopy(loopR, fade, nr, r.length, loopR.length - fade);
                l = nl;
                r = nr;
            }
            return new Stereo(l, r);
        }

        private static final class Bends {
            final double[] t, v;
            Bends(double[] t, double[] v) { this.t = t; this.v = v; }
            double at(double tt) {
                if (t.length == 0) return 0.0;
                int lo = 0, hi = t.length;
                while (lo < hi) { int m = (lo + hi) >>> 1; if (t[m] <= tt) lo = m + 1; else hi = m; }
                int k = lo - 1;
                return k >= 0 ? v[k] : 0.0;
            }
        }

        private static Stereo readAt(Stereo src, double[] pos, int cnt) {
            Stereo out = new Stereo(cnt);
            int last = src.getSize() - 1;
            for (int i = 0; i < cnt; i++) {
                double p = pos[i];
                int i0 = (int) p;
                double f = p - i0;
                out.l[i] = (float) (src.l[i0] * (1 - f) + src.l[Math.min(i0 + 1, last)] * f);
                out.r[i] = (float) (src.r[i0] * (1 - f) + src.r[Math.min(i0 + 1, last)] * f);
            }
            return out;
        }

        private static Stereo play(Stereo src0, double m, int target, double s0, int len, Bends b, int offset, Integer glideFrom) {
            double[] pos = new double[len];
            double acc = 0.0, first = 0.0;
            for (int i = 0; i < len; i++) {
                double tt = s0 + (double) i / SR;
                double semis = target - m + b.at(tt);
                if (glideFrom != null) semis += (glideFrom - target) * Math.exp(-(tt - s0) / GLIDE);
                double rate = Math.pow(2.0, semis / 12.0);
                if (i == 0) first = rate;
                acc += rate;
                pos[i] = offset + acc - first;
            }
            Stereo src = extend(src0, (int) pos[len - 1] + 2);
            int cnt = 0;
            while (cnt < len && pos[cnt] < src.getSize() - 1) cnt++;
            return readAt(src, pos, cnt);
        }

        private static <T> List<Pair<Double, T>> layerOf(List<List<Pair<Double, T>>> layers, int vel) {
            List<Pair<Double, T>> l = layers.get(vel < 62 ? 0 : vel < 96 ? 1 : 2);
            return l.isEmpty() ? layers.get(1) : l;
        }

        /** 음높이가 가장 가까운 녹음(처음 것) */
        private static Pair<Double, Function0<Stereo>> nearest(List<Pair<Double, Function0<Stereo>>> layer, int pitch) {
            Pair<Double, Function0<Stereo>> best = layer.get(0);
            double bd = Math.abs(best.getFirst() - pitch);
            for (Pair<Double, Function0<Stereo>> c : layer) {
                double d = Math.abs(c.getFirst() - pitch);
                if (d < bd) { bd = d; best = c; }
            }
            return best;
        }

        static Stereo renderTrack(NewGenres.NgSong song, String track, String name, int n, double pan, double gain, Gugak gugak) {
            Pair<List<List<Pair<Double, Function0<Stereo>>>>, Boolean> lz = gugak.melodicLazy(name);
            List<List<Pair<Double, Function0<Stereo>>>> layers = lz.getFirst();
            boolean pluck = lz.getSecond();
            NewGenres.Track t = song.getTracks().get(track);
            if (t == null) throw new java.util.NoSuchElementException("트랙 없음: " + track);
            List<Note> notes = new ArrayList<>(t.getNotes());
            notes.sort((p, q) -> Double.compare(p.getStart(), q.getStart()));
            List<Pair<Double, Double>> raw = new ArrayList<>(t.getBendsRaw());
            raw.sort((p, q) -> Double.compare(p.getFirst(), q.getFirst()));
            double[] bt = new double[raw.size()], bv = new double[raw.size()];
            for (int i = 0; i < raw.size(); i++) { bt[i] = raw.get(i).getFirst(); bv[i] = raw.get(i).getSecond(); }
            Bends b = new Bends(bt, bv);
            double gl = Math.sqrt((1 - pan) / 2), gr = Math.sqrt((1 + pan) / 2);
            Stereo out = new Stereo(n);
            if (!pluck && LEGATO_INST.contains(name)) {
                List<List<Note>> groups = new ArrayList<>();
                for (Note nt : notes) {
                    if (!groups.isEmpty()) {
                        List<Note> lg = groups.get(groups.size() - 1);
                        if (nt.getStart() - lg.get(lg.size() - 1).getEnd() < LEGATO_GAP) { lg.add(nt); continue; }
                    }
                    List<Note> g = new ArrayList<>();
                    g.add(nt);
                    groups.add(g);
                }
                int xf = (int) (LEGATO_XF * SR);
                for (List<Note> grp : groups) for (int k = 0; k < grp.size(); k++) {
                    Note nt = grp.get(k);
                    Pair<Double, Function0<Stereo>> ms = nearest(layerOf(layers, nt.getVelocity()), nt.getPitch());
                    double m = ms.getFirst();
                    Stereo src = ms.getSecond().invoke();
                    boolean last = k == grp.size() - 1;
                    double s0 = k == 0 ? nt.getStart() : Math.max(nt.getStart() - LEGATO_XF, grp.get(k - 1).getStart());
                    double e0 = last ? nt.getEnd() + 0.12 : grp.get(k + 1).getStart() + LEGATO_XF;
                    int i0 = (int) (s0 * SR), L = (int) ((e0 - s0) * SR);
                    if (i0 >= n || L <= 8) continue;
                    L = Math.min(L, n - i0);
                    Stereo y = play(src, m, nt.getPitch(), s0, L, b, k == 0 ? 0 : (int) (LEGATO_SKIP * SR), k == 0 ? null : grp.get(k - 1).getPitch());
                    int ys = y.getSize();
                    double[] env = new double[ys];
                    Arrays.fill(env, 1.0);
                    if (k > 0) { int f = Math.min(xf, ys); for (int j = 0; j < f; j++) env[j] = f > 1 ? (double) j / (f - 1) : 0.0; }
                    if (last) { int r = Math.min((int) (0.12 * SR), ys); for (int j = 0; j < r; j++) env[ys - r + j] *= 1 - (r > 1 ? (double) j / (r - 1) : 0.0); }
                    else { int f = Math.min(xf, ys); for (int j = 0; j < f; j++) env[ys - f + j] *= 1 - (f > 1 ? (double) j / (f - 1) : 0.0); }
                    double g = gain * Math.pow(nt.getVelocity() / 100.0, 1.3);
                    for (int j = 0; j < ys; j++) {
                        out.l[i0 + j] += (float) (y.l[j] * env[j] * g * gl * 1.41);
                        out.r[i0 + j] += (float) (y.r[j] * env[j] * g * gr * 1.41);
                    }
                }
                return out;
            }
            for (Note nt : notes) {
                Pair<Double, Function0<Stereo>> ms = nearest(layerOf(layers, nt.getVelocity()), nt.getPitch());
                double m = ms.getFirst();
                Stereo src0 = ms.getSecond().invoke();
                double dur = nt.getEnd() - nt.getStart();
                double tail = pluck ? 0.6 : 0.12;
                int L = (int) ((dur + tail) * SR);
                int i0 = (int) (nt.getStart() * SR);
                if (i0 >= n || L <= 0) continue;
                L = Math.min(L, n - i0);
                double[] pos = new double[L];
                double acc = 0.0, first = 0.0;
                for (int i = 0; i < L; i++) {
                    double tt = nt.getStart() + (double) i / SR;
                    double rate = Math.pow(2.0, (nt.getPitch() - m + b.at(tt)) / 12.0);
                    if (i == 0) first = rate;
                    acc += rate;
                    pos[i] = acc - first;
                }
                if (ALIGN_END.contains(name)) {
                    double sh = Math.max(0.0, src0.getSize() - 2 - pos[L - 1] - 0.05 * SR);
                    for (int i = 0; i < L; i++) pos[i] += sh;
                }
                int need = (int) pos[L - 1] + 2;
                Stereo src = !pluck ? extend(src0, need) : src0;
                int cnt = 0;
                while (cnt < L && pos[cnt] < src.getSize() - 1) cnt++;
                if (cnt == 0) continue;
                Stereo y = readAt(src, pos, cnt);
                double[] env = new double[cnt];
                Arrays.fill(env, 1.0);
                int rel = (int) (tail * SR), cut = (int) (dur * SR);
                if (cnt > cut) {
                    int r = Math.min(cnt - cut, rel);
                    for (int j = 0; j < r; j++) env[cut + j] = !pluck ? 1 - (r > 1 ? (double) j / (r - 1) : 0.0) : Math.exp(-j / (0.18 * SR));
                    for (int j = cut + r; j < cnt; j++) env[j] = 0.0;
                }
                double g = gain * Math.pow(nt.getVelocity() / 100.0, 1.3);
                for (int j = 0; j < cnt; j++) {
                    out.l[i0 + j] += (float) (y.l[j] * env[j] * g * gl * 1.41);
                    out.r[i0 + j] += (float) (y.r[j] * env[j] * g * gr * 1.41);
                }
            }
            return out;
        }
    }
}
