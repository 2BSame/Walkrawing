package com.walkrawing.engine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 카메라 둘레 구조물의 움직임(사용자 지시: "움직이는 게 카메라뿐 → 둘레의 원·구조체도 움직이게, 다 움직이면 오래 걸리니 카메라 둘레만,
 * 그날의 움직임 템포에 따라 색을 바꾸고 음악에 맞게, 인포그래픽 느낌을 추상미술과 결합". 참고: 반복 형태의 물결, 굴러가는 공·미끄러지는 고리·그림자).
 *
 *  - 가까움: 흰 공(숨긴 현재 위치)에서 14 안쪽은 다 움직이고 40 바깥은 멈춘다(사이는 부드럽게). 먼 구조물은 계산도 하지 않는다.
 *  - 박자: 곡 소리에서 뽑은 타격(hit)·음량(level) + BPM으로 센 박(beatPos). 곡이 없으면(보관함 3D 보기) 걸음 템포를 박으로 쓴다.
 *  - 색: 가까이 온 중성색 구조물은 그 순간의 걸음 템포 색(느림 파랑 → 보통 노랑 → 빠름 빨강)으로 물든다. 템포 막대는 자기 템포 색, 지금 막대는 빨강.
 *  - 장르마다 움직임 성격(Style): 앰비언트 = 숨 쉬듯 느리게, DnB = 짧고 딱딱 끊어, 보사노바 = 흔들흔들 …
 *  - 위치 알림: 흰 공 바로 아래 좌대에 박마다 퍼지는 물결(템포 색) + 가는 핀 선. 공은 그리지 않는다.
 * 계산은 장면 순서대로(update를 프레임마다 한 번) 한다. 결과(Frame)는 ArtRenderer·ArtInfo가 쓴다.
 */
public final class ArtMotion {
    public static final int EXTRA_MAX = 600;

    /** amp = 움직임 크기, decay = 박 뒤 사그라드는 빠르기(클수록 짧고 딱딱), sway = 좌우 흔들림, snap = 각도를 끊어 움직임, wave = 물결 촘촘함 */
    public static final class Style {
        private final String name;
        private final double amp, decay, sway, wave;
        private final boolean snap;

        public Style(String name, double amp, double decay, double sway, boolean snap, double wave) {
            this.name = name; this.amp = amp; this.decay = decay; this.sway = sway; this.snap = snap; this.wave = wave;
        }

        public String getName() { return name; }
        public double getAmp() { return amp; }
        public double getDecay() { return decay; }
        public double getSway() { return sway; }
        public boolean getSnap() { return snap; }
        public double getWave() { return wave; }
    }

    /** 프레임마다 곡의 음량(0~1)과 타격(0~1) */
    public static final class Audio {
        private final float[] level, hit;

        public Audio(float[] level, float[] hit) { this.level = level; this.hit = hit; }

        public float[] getLevel() { return level; }
        public float[] getHit() { return hit; }
    }

    /** 묶음 하나의 자세: p' = pivot + M·(p - pivot) + t, 색 = 원래 색과 tint를 tintAmt만큼 섞음 */
    public static final class Pose {
        final double[] pivot = new double[3], m = new double[9], t = new double[3];
        int tint = 0;
        double tintAmt = 0.0;

        public int getTint() { return tint; }
        public double getTintAmt() { return tintAmt; }

        void identity() {
            for (int k = 0; k < 9; k++) m[k] = k % 4 == 0 ? 1.0 : 0.0;
            Arrays.fill(t, 0.0);
            tintAmt = 0.0;
        }

        public void apply(double x, double y, double z, double[] o, int off) {
            double dx = x - pivot[0], dy = y - pivot[1], dz = z - pivot[2];
            o[off] = pivot[0] + m[0] * dx + m[1] * dy + m[2] * dz + t[0];
            o[off + 1] = pivot[1] + m[3] * dx + m[4] * dy + m[5] * dz + t[1];
            o[off + 2] = pivot[2] + m[6] * dx + m[7] * dy + m[8] * dz + t[2];
        }

        public void apply(double x, double y, double z, double[] o) { apply(x, y, z, o, 0); }

        /** 방향(법선) 돌리기(길이 1로) */
        public void dir(double x, double y, double z, double[] o, int off) {
            double a = m[0] * x + m[1] * y + m[2] * z, b = m[3] * x + m[4] * y + m[5] * z, c = m[6] * x + m[7] * y + m[8] * z;
            double l = Math.max(Math.sqrt(a * a + b * b + c * c), 1e-12);
            o[off] = a / l; o[off + 1] = b / l; o[off + 2] = c / l;
        }
    }

    /**
     * 한 프레임의 결과. poses[g] = null이면 그 묶음은 쉬는 자세(움직임 없음).
     * extra* = 이번 프레임에만 있는 선(물결·핀), near[g] = 묶음의 가까움(0~1, 붙임표가 쓴다)
     */
    public static final class Frame {
        final Pose[] poses;
        final double[] near;
        int extraN = 0;
        final double[] extraPos = new double[EXTRA_MAX * 6];
        final int[] extraRgb = new int[EXTRA_MAX];
        final float[] extraW = new float[EXTRA_MAX], extraA = new float[EXTRA_MAX];
        double tempo = 0.0, tempoNorm = 0.0, pulse = 0.0, level = 0.0, beatPos = 0.0;
        int tempoColor = 0;

        public Frame(int n) { poses = new Pose[n]; near = new double[n]; }

        public Pose[] getPoses() { return poses; }
        public double[] getNear() { return near; }
        public int getExtraN() { return extraN; }
        public double[] getExtraPos() { return extraPos; }
        public int[] getExtraRgb() { return extraRgb; }
        public float[] getExtraW() { return extraW; }
        public float[] getExtraA() { return extraA; }
        public double getTempo() { return tempo; }
        public double getTempoNorm() { return tempoNorm; }
        public int getTempoColor() { return tempoColor; }
        public double getPulse() { return pulse; }
        public double getLevel() { return level; }
        public double getBeatPos() { return beatPos; }

        public void addLine(double[] a, double[] b, int rgb, double w, double alpha) {
            if (extraN >= EXTRA_MAX) return;
            int o = extraN * 6;
            for (int k = 0; k < 3; k++) { extraPos[o + k] = a[k]; extraPos[o + 3 + k] = b[k]; }
            extraRgb[extraN] = rgb; extraW[extraN] = (float) w; extraA[extraN] = (float) alpha;
            extraN++;
        }
    }

    private final ArtScene.Scene sc;
    private final Style style;
    private final Audio audio;
    private final double bpm;
    private final boolean allNear;
    private final Frame frame;
    private final Pose[] pool;
    private final double[] spinAngle;
    private double beatPos = 0.0;
    private int lastBeat = -1;
    private double env = 0.0;
    private double lastHitT = -10.0;
    private final List<double[]> ripples = new ArrayList<>();          // [생긴 시각, x, z, 최대 반지름, 색]
    private final int nBars;
    private final double meanTempo;

    public ArtMotion(ArtScene.Scene sc, Style style) { this(sc, style, null, 0.0, false); }

    public ArtMotion(ArtScene.Scene sc, Style style, Audio audio, double bpm) { this(sc, style, audio, bpm, false); }

    /** audio = 곡 분석(없으면 걸음 템포로 박), bpm = 곡 템포(0이면 걸음 템포), allNear = 모든 묶음을 가까운 것처럼(보관함 3D 보기) */
    public ArtMotion(ArtScene.Scene sc, Style style, Audio audio, double bpm, boolean allNear) {
        this.sc = sc; this.style = style; this.audio = audio; this.bpm = bpm; this.allNear = allNear;
        int ng = sc.getGroups().size();
        frame = new Frame(ng);
        pool = new Pose[ng];
        for (int i = 0; i < ng; i++) pool[i] = new Pose();
        spinAngle = new double[ng];
        int bars = 0;
        for (ArtScene.Group g : sc.getGroups()) if (g.getKind().equals("bar")) bars++;
        nBars = bars;
        double mean = 105.0;
        if (sc.getTempo() != null) {
            double s = 0.0;
            int c = 0;
            for (double v : sc.getTempo()) if (v > 1) { s += v; c++; }
            if (c > 0) mean = s / c;
        }
        meanTempo = mean;
    }

    public Style getStyle() { return style; }

    private static double snapTo(double yaw, double step) { return Math.rint(yaw / step) * step; }

    /** i = 프레임 번호(곡 분석 값), t = 초, dt = 프레임 간격, u = 흰 공 진행도, focus = 따라가기 비중(1 - 전체 모습 비중) */
    public Frame update(int i, double t, double dt, double u, double focus) {
        Frame f = frame;
        ArtScene.Palette pal = sc.getPalette();
        double[] tempoArr = sc.getTempo();
        double spm = tempoArr != null ? ArtScene.sample(tempoArr, u) : meanTempo;
        f.tempo = spm;
        f.tempoNorm = ArtScene.tempoNorm(spm);
        f.tempoColor = ArtScene.tempoColor(pal, f.tempoNorm);
        // 박: 곡 BPM(없으면 걸음 템포, 멈춰 있으면 느리게)
        double bpmNow = bpm > 0 ? bpm : Math.max(56.0, tempoArr != null ? spm : meanTempo);
        beatPos += dt * bpmNow / 60;
        int beatNo = (int) Math.floor(beatPos);
        double hit = 0.0;
        Audio a = audio;
        if (a != null && i >= 0 && i < a.hit.length) {
            hit = a.hit[i];
            f.level = a.level[i];
        } else {
            if (beatNo != lastBeat) hit = beatNo % 4 == 0 ? 1.0 : 0.6;
            f.level = 0.6;
        }
        lastBeat = beatNo;
        env = Math.max(hit, env * Math.exp(-style.decay * dt));
        f.pulse = env;
        f.beatPos = beatPos;
        double[] ball = sc.getCurve().getPoint(Math.max(0.0, Math.min(1.0, u)));
        int jCur = nBars > 0 ? Math.min(nBars - 1, (int) (u * nBars)) : -1;

        // 묶음마다
        List<ArtScene.Group> groups = sc.getGroups();
        for (int g = 0; g < groups.size(); g++) {
            ArtScene.Group gr = groups.get(g);
            double dx0 = gr.getCx() - ball[0], dy0 = gr.getCy() - ball[1], dz0 = gr.getCz() - ball[2];
            double d = Math.sqrt(dx0 * dx0 + dy0 * dy0 + dz0 * dz0);
            double w = (allNear ? 0.75 : ArtRenderer.smooth(40.0, 14.0, d)) * focus;
            f.near[g] = w;
            String kind = gr.getKind();
            boolean spinning = kind.equals("knot") || kind.equals("strings");
            if (spinning) {
                // 매듭·실 조각: 늘 돈다. 가까우면 템포가 빠를수록 더 빨리
                spinAngle[g] += dt * (gr.getSpin() + (gr.getSpin() >= 0 ? 1 : -1) * w * style.amp * (0.4 + 2.2 * f.tempoNorm));
            }
            if (w < 0.01 && !spinning) { f.poses[g] = null; continue; }
            Pose p = pool[g];
            p.identity();
            p.pivot[0] = gr.getPivotX(); p.pivot[1] = gr.getPivotY(); p.pivot[2] = gr.getPivotZ();
            double A = style.amp * w;
            double tintAmt = gr.getTint() ? w : 0.0;
            p.tint = f.tempoColor;
            int idx = gr.getIndex();
            switch (kind) {
                case "stop": {
                    // 고리: 기울며 돌고 박에 맞춰 커졌다 작아짐(칸딘스키의 원이 숨 쉼)
                    double tilt = 0.45 * A * Math.sin(2 * Math.PI * beatPos / 8 + idx);
                    double yaw = 0.5 * A * Math.sin(2 * Math.PI * beatPos / 16 + idx * 2.0);
                    rot(p.m, yaw, tilt, 1 + 0.18 * A * env);
                    p.tintAmt = 0.8 * tintAmt;
                    break;
                }
                case "disc": {
                    double s = 1 + 0.25 * A * env;
                    p.m[0] = s; p.m[8] = s;
                    p.tintAmt = 0.85 * tintAmt;
                    break;
                }
                case "slab": {
                    // 떠 있는 판: 위아래로 떠오르고 살짝 돈다. snap이면 15°씩 끊어서
                    p.t[1] = 1.3 * A * Math.sin(2 * Math.PI * beatPos / 4 + idx * 1.3) + 0.4 * A * env;
                    double yaw = 0.35 * A * Math.sin(2 * Math.PI * beatPos / 8 + idx) + style.sway * 0.2 * A * Math.sin(2 * Math.PI * beatPos / 2);
                    if (style.snap) yaw = snapTo(yaw, Math.PI / 12);
                    rot(p.m, yaw, 0.0, 1.0);
                    p.tintAmt = 0.85 * tintAmt;
                    break;
                }
                case "knot":
                case "strings":
                    rot(p.m, spinAngle[g], 0.0, 1 + 0.12 * A * env);
                    p.tintAmt = 0.7 * tintAmt;
                    break;
                case "slice": {
                    // 쌓은 기둥: 층마다 박을 따라 올라가는 물결
                    double ph = 2 * Math.PI * beatPos / 4 - idx * 0.45 * style.wave;
                    double yaw = 0.7 * A * Math.sin(ph);
                    if (style.snap) yaw = snapTo(yaw, Math.PI / 12);
                    rot(p.m, yaw, 0.0, 1 + 0.08 * A * env * (0.5 + 0.5 * Math.cos(ph)));
                    p.tintAmt = tintAmt * 0.85 * (0.5 + 0.5 * Math.sin(ph));
                    break;
                }
                case "cube": {
                    // 열린 정육면체: 마디(4박)마다 딸깍 반대쪽으로 45° 돈다
                    int bar = (int) Math.floor(beatPos / 4);
                    double fr = beatPos / 4 - bar;
                    double e = easeOutBack(Math.min(1.0, fr * 3));
                    double from = bar % 2 == 0 ? -1.0 : 1.0;
                    rot(p.m, w * (Math.PI / 4) * (from + (-from - from) * e), 0.0, 1.0);
                    p.tintAmt = 0.8 * tintAmt;
                    break;
                }
                case "bar": {
                    // 템포 막대: 지금 막대에서 퍼지는 물결로 박에 맞춰 솟는다. 자기 템포 색으로 물들고 지금 막대는 빨강
                    double dj = Math.abs(idx - jCur);
                    double wave = 0.5 + 0.5 * Math.cos(2 * Math.PI * beatPos / 2 - dj * 0.8 * style.wave);
                    double sy = 1 + A * (0.5 * env * Math.exp(-dj * 0.35) + 0.22 * wave);
                    p.m[4] = sy;
                    boolean cur = idx == jCur;
                    p.tint = cur ? pal.getAccents()[0] : ArtScene.tempoColor(pal, ArtScene.tempoNorm(gr.getValue()));
                    p.tintAmt = cur ? w : 0.9 * w;
                    break;
                }
                case "sphere": {
                    // 공: 박마다 통통 튄다
                    p.t[1] = 1.6 * A * Math.abs(Math.sin(Math.PI * beatPos / 2 + idx));
                    double s = 1 + 0.1 * A * env;
                    p.m[0] = s; p.m[4] = s; p.m[8] = s;
                    p.tintAmt = 0.8 * tintAmt;
                    break;
                }
                case "block": {
                    p.t[1] = 0.8 * A * Math.sin(2 * Math.PI * beatPos / 4 + idx * 1.7);
                    double yaw = 0.4 * A * Math.sin(2 * Math.PI * beatPos / 8 + idx);
                    if (style.snap) yaw = snapTo(yaw, Math.PI / 12);
                    rot(p.m, yaw, 0.0, 1.0);
                    p.tintAmt = 0.85 * tintAmt;
                    break;
                }
                case "column":
                    p.m[4] = 1 + A * (0.25 * env + 0.12 * Math.sin(2 * Math.PI * beatPos / 2 + idx));
                    p.tintAmt = 0.85 * tintAmt;
                    break;
                case "frame": {
                    double yaw = 0.9 * A * Math.sin(2 * Math.PI * beatPos / 8 + idx);
                    if (style.snap) yaw = snapTo(yaw, Math.PI / 8);
                    rot(p.m, yaw, 0.0, 1.0);
                    p.tintAmt = 0.8 * tintAmt;
                    break;
                }
                case "pin": {
                    double ph = 2 * Math.PI * beatPos / 2 - idx * 0.6 * style.wave;
                    p.m[4] = 1 + A * 0.8 * (0.5 + 0.5 * Math.sin(ph));
                    p.tintAmt = tintAmt * (0.5 + 0.5 * Math.sin(ph));
                    break;
                }
                default:
                    f.poses[g] = null;
                    continue;
            }
            f.poses[g] = p;
        }

        // 위치 알림: 흰 공 아래 좌대에 퍼지는 물결 + 가는 핀 선(보관함 3D 보기는 흰 공이 없으므로 없음)
        f.extraN = 0;
        if (allNear) return f;
        if (hit > 0.45 && t - lastHitT > 0.28 && focus > 0.5) {
            lastHitT = t;
            ripples.add(new double[]{t, ball[0], ball[2], 2.5 + 5.0 * f.tempoNorm + 2.0 * hit, f.tempoColor});
        }
        double life = 1.6;
        ripples.removeIf(r -> t - r[0] > life);
        for (double[] r : ripples) {
            double age = (t - r[0]) / life;
            double rad = r[3] * (1 - (1 - age) * (1 - age));
            double al = 0.85 * (1 - age) * (1 - age) * focus;
            ring(f, r[1], 0.32, r[2], Math.max(0.2, rad), (int) r[4], 0.16, al, 48);
        }
        if (focus > 0.02) {
            f.addLine(new double[]{ball[0], ball[1] - 1.0, ball[2]}, new double[]{ball[0], 0.32, ball[2]}, pal.getLine(), 0.05, 0.35 * focus);
            ring(f, ball[0], 0.32, ball[2], 0.9, f.tempoColor, 0.14, 0.8 * focus, 24);
        }
        return f;
    }

    private static void ring(Frame f, double cx, double y, double cz, double r, int rgb, double w, double alpha, int n) {
        if (alpha < 0.01) return;
        double px = cx + r, pz = cz;
        for (int k = 1; k <= n; k++) {
            double a = 2 * Math.PI * k / n;
            double nx = cx + Math.cos(a) * r, nz = cz + Math.sin(a) * r;
            f.addLine(new double[]{px, y, pz}, new double[]{nx, y, nz}, rgb, w, alpha);
            px = nx;
            pz = nz;
        }
    }

    /** 장르 → 움직임 성격 */
    public static Style style(String genre) {
        if (genre == null) return new Style("통통 튀게", 1.0, 7.0, 0.2, false, 1.0);
        switch (genre) {
            case "ambient": return new Style("숨 쉬듯", 0.55, 2.5, 0.0, false, 0.6);
            case "lofi": return new Style("느긋하게", 0.7, 4.0, 0.2, false, 0.8);
            case "jazz": return new Style("엇박으로", 0.8, 5.0, 0.4, false, 1.0);
            case "bossa": return new Style("흔들흔들", 0.75, 4.0, 0.8, false, 0.9);
            case "citypop": return new Style("통통 튀게", 0.95, 6.0, 0.3, false, 1.0);
            case "dnb": return new Style("딱딱 끊어", 1.15, 12.0, 0.0, true, 1.4);
            default: return new Style("통통 튀게", 1.0, 7.0, 0.2, false, 1.0);
        }
    }

    /** y축으로 yaw, x축으로 tilt 돌리고 s배 */
    public static void rot(double[] m, double yaw, double tilt, double s) {
        double cy = Math.cos(yaw), sy = Math.sin(yaw), ct = Math.cos(tilt), st = Math.sin(tilt);
        // Ry * Rx
        m[0] = cy * s; m[1] = sy * st * s; m[2] = sy * ct * s;
        m[3] = 0.0; m[4] = ct * s; m[5] = -st * s;
        m[6] = -sy * s; m[7] = cy * st * s; m[8] = cy * ct * s;
    }

    private static double easeOutBack(double x) {
        double c1 = 1.70158, c3 = c1 + 1;
        return 1 + c3 * (x - 1) * (x - 1) * (x - 1) + c1 * (x - 1) * (x - 1);
    }

    /**
     * 곡 소리(스테레오 16비트) → 프레임마다 음량·타격. 타격 = 저음(약 150Hz 아래) 세기가 갑자기 커지는 정도 + 전체 음량 상승(절반 비중).
     * 둘 다 곡 안의 95% 값으로 나눠 0~1로 맞춘다.
     */
    public static Audio analyzeAudio(short[] pcm, int rate, int fps, int frames) {
        int total = pcm.length / 2;
        double spf = (double) rate / fps;
        double[] lvl = new double[frames], bass = new double[frames];
        double lp = 0.0;
        double k = 1 - Math.exp(-2 * Math.PI * 150 / rate);
        for (int fi = 0; fi < frames; fi++) {
            int s0 = Math.min(total, (int) (fi * spf)), s1 = Math.min(total, (int) ((fi + 1) * spf));
            double a2 = 0.0, b2 = 0.0;
            for (int s = s0; s < s1; s++) {
                double m = (pcm[2 * s] + pcm[2 * s + 1]) / 65536.0;
                lp += k * (m - lp);
                a2 += m * m;
                b2 += lp * lp;
            }
            int c = Math.max(1, s1 - s0);
            lvl[fi] = Math.sqrt(a2 / c);
            bass[fi] = Math.sqrt(b2 / c);
        }
        double[] flux = new double[frames];
        for (int fi = 0; fi < frames; fi++) {
            double pb = 0.0, pl = 0.0;
            int c = 0;
            for (int q = Math.max(0, fi - 4); q < fi; q++) { pb += bass[q]; pl += lvl[q]; c++; }
            flux[fi] = c == 0 ? 0.0 : Math.max(0.0, bass[fi] - pb / c) + 0.5 * Math.max(0.0, lvl[fi] - pl / c);
        }
        double fl = p95(flux), lv = p95(lvl);
        float[] hit = new float[frames];
        for (int fi = 0; fi < frames; fi++) {
            double h = Math.max(0.0, Math.min(1.0, flux[fi] / fl));
            hit[fi] = (float) (h < 0.3 ? 0.0 : h);
        }
        // 음량은 빨리 오르고 천천히 내리게
        float[] level = new float[frames];
        double e = 0.0;
        for (int fi = 0; fi < frames; fi++) {
            double x = Math.max(0.0, Math.min(1.0, lvl[fi] / lv));
            e = x > e ? e + (x - e) * 0.5 : e + (x - e) * 0.08;
            level[fi] = (float) e;
        }
        return new Audio(level, hit);
    }

    private static double p95(double[] a) {
        if (a.length == 0) return 1.0;
        double[] s = a.clone();
        Arrays.sort(s);
        return Math.max(1e-6, s[Math.min((int) (s.length * 0.95), s.length - 1)]);
    }
}
