package com.walkrawing.engine;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 인포그래픽 겹침("인포그래픽 느낌을 추상미술과 결합"): 3D 그림 위에 얇은 선과 작은 글자로 데이터를 붙인다.
 *  - 붙임표: 카메라가 가까이 간 구조물에 지시선 + 제목(작게) + 값("멈춤 1분 20초 · 10:21", "방향 전환 112°", "걸음 한 보폭 1.08초 · 3.5 m/s²")
 *  - 데이터 패널(왼쪽 위, 따라가기 동안): 그 순간의 시각, 분당 걸음(템포 색 점), 하루 템포 곡선과 지금 위치, 지나온 거리, 곡 BPM·움직임 성격
 * 글자 그림은 플랫폼이 만든다(TextPainter: 안드로이드 = Canvas, JVM 시험 = AWT). 같은 글자는 다시 만들지 않는다(캐시).
 */
public final class ArtInfo {
    /** 글자 그림(ARGB, 알파 포함) */
    public static final class TextImg {
        private final int[] px;
        private final int w, h;

        public TextImg(int[] px, int w, int h) { this.px = px; this.w = w; this.h = h; }

        public int[] getPx() { return px; }
        public int getW() { return w; }
        public int getH() { return h; }
    }

    @FunctionalInterface
    public interface TextPainter { TextImg paint(String text, float sizePx, int rgb, boolean bold); }

    private final ArtScene.Scene sc;
    private final int w, h;
    private final TextPainter painter;
    private final double bpm;
    private final String styleName;
    private final double s;
    private final ArtScene.Palette pal;
    private final double[] cumDist;
    private final Map<String, TextImg> cache = new LinkedHashMap<String, TextImg>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, TextImg> e) { return size() > 160; }
    };

    public ArtInfo(ArtScene.Scene sc, int w, int h, TextPainter painter) { this(sc, w, h, painter, 0.0, ""); }

    public ArtInfo(ArtScene.Scene sc, int w, int h, TextPainter painter, double bpm, String styleName) {
        this.sc = sc; this.w = w; this.h = h; this.painter = painter; this.bpm = bpm; this.styleName = styleName;
        s = Math.min(w, h);
        pal = sc.getPalette();
        // 경로 점마다 지나온 수평 길이 비율(지나온 거리 = 비율 × 전체 거리)
        double[][] v = sc.getVecs();
        double[] c = new double[v.length];
        for (int i = 1; i < v.length; i++) c[i] = c[i - 1] + Math.hypot(v[i][0] - v[i - 1][0], v[i][2] - v[i - 1][2]);
        double tot = c[c.length - 1] > 0 ? c[c.length - 1] : 1.0;
        cumDist = new double[v.length];
        for (int i = 0; i < v.length; i++) cumDist[i] = c[i] / tot;
    }

    private TextImg text(String t, double size, int rgb, boolean bold) {
        String key = t + "|" + (int) size + "|" + rgb + "|" + bold;
        TextImg got = cache.get(key);
        if (got == null) {
            got = painter.paint(t, (float) size, rgb, bold);
            cache.put(key, got);
        }
        return got;
    }

    /** focus = 따라가기 비중(전체 모습에서는 0 → 아무것도 안 그림), mf = 움직임(가까움·템포 색) */
    public void draw(int[] out, ArtRenderer.Cam cam, double u, double focus, ArtMotion.Frame mf) {
        if (focus < 0.02) return;
        int[] card = panel(out, u, focus, mf);
        labels(out, cam, focus, mf, card);
    }

    // ------------------------------------------------------------------ 붙임표
    private void labels(int[] out, ArtRenderer.Cam cam, double focus, ArtMotion.Frame mf, int[] avoid) {
        List<int[]> placed = new ArrayList<>();
        if (avoid != null) placed.add(avoid);
        Projector P = new Projector(cam, w, h);
        double[] sp = new double[3];
        List<ArtScene.Label> sorted = new ArrayList<>(sc.getLabels());
        double[] eye = cam.getEye();
        sorted.sort((p, q) -> Double.compare(dist2(p.getAnchor(), eye), dist2(q.getAnchor(), eye)));
        for (ArtScene.Label lb : sorted) {
            double near = 0.0;
            if (mf != null && lb.getGroup() >= 0 && lb.getGroup() < mf.getNear().length) near = mf.getNear()[lb.getGroup()];
            double a = ArtRenderer.smooth(0.3, 0.75, near) * focus;
            if (a < 0.03) continue;
            if (!P.project(lb.getAnchor(), sp)) continue;
            double ax = sp[0], ay = sp[1];
            if (ax < -50 || ax > w + 50 || ay < -50 || ay > h + 50) continue;
            TextImg t1 = text(lb.getTitle(), s / 50, pal.getMuted(), false);
            if (t1 == null) continue;
            TextImg t2 = text(lb.getValue(), s / 38, pal.getText(), true);
            if (t2 == null) continue;
            int bw = Math.max(t1.w, t2.w) + 6;
            int bh = t1.h + t2.h + 4;
            // 오른쪽 위로 꺾는 지시선, 자리가 없거나 겹치면 왼쪽으로
            double dx = s * 0.07, dy = s * 0.08;
            double lx = ax + dx, ly = ay - dy;
            int[] rect = {(int) lx, (int) (ly - bh), (int) (lx + bw), (int) ly};
            if (rect[2] > w - 8 || anyOverlap(placed, rect)) {
                dx = -dx;
                lx = ax + dx - bw;
                rect = new int[]{(int) lx, (int) (ly - bh), (int) (lx + bw), (int) ly};
                if (rect[0] < 8 || anyOverlap(placed, rect)) continue;
            }
            placed.add(rect);
            int lineCol = pal.getLine();
            dot2d(out, ax, ay, Math.max(1.6, s / 380), lineCol, a);
            line2d(out, ax, ay, ax + dx, ly, lineCol, 0.8 * a, Math.max(1.0, s / 900));
            line2d(out, rect[0], ly, rect[2], ly, lineCol, 0.8 * a, Math.max(1.0, s / 900));
            ArtRenderer.overlay(out, w, h, t1.px, t1.w, t1.h, rect[0] + 3, (int) ly - bh, a);
            ArtRenderer.overlay(out, w, h, t2.px, t2.w, t2.h, rect[0] + 3, (int) ly - t2.h - 2, a);
        }
    }

    private static boolean anyOverlap(List<int[]> placed, int[] rect) {
        for (int[] p : placed) if (overlap(p, rect)) return true;
        return false;
    }

    // ------------------------------------------------------------------ 데이터 패널(왼쪽 위). 돌려주는 값 = 패널 자리(붙임표가 피한다)
    private int[] panel(int[] out, double u, double focus, ArtMotion.Frame mf) {
        double a = 0.95 * ArtRenderer.smooth(0.4, 0.9, focus);
        if (a < 0.03) return null;
        int x0 = (int) (s * 0.06);
        int y = (int) (s * 0.06);
        // 뒤에 바탕색 카드(반투명 + 가는 테두리): 지나가는 구조물 위에서도 글자가 읽히게
        int pad = (int) (s * 0.018);
        int cardW = (int) (s * 0.34);
        int cardH = (int) ((s / 20) * 1.35 + (s / 34) * 1.45 + s * 0.012 + s * 0.055 + s * 0.012 + (s / 44) * 1.45
            + (bpm > 0 || !styleName.isEmpty() ? (s / 48) * 1.45 : 0.0));
        int[] card = {x0 - pad, y - pad, x0 + cardW + pad, y + cardH + pad};
        fillRect(out, card, pal.getBg(), 0.62 * a);
        line2d(out, card[0], card[1], card[2], card[1], pal.getLine(), 0.18 * a, 1.0);
        line2d(out, card[0], card[3], card[2], card[3], pal.getLine(), 0.18 * a, 1.0);
        line2d(out, card[0], card[1], card[0], card[3], pal.getLine(), 0.45 * a, Math.max(1.5, s / 500));
        double[] clock = sc.getClock();
        if (clock != null) {
            TextImg t = text(ArtScene.hhmm(ArtScene.sample(clock, u)), s / 20, pal.getText(), true);
            if (t != null) { ArtRenderer.overlay(out, w, h, t.px, t.w, t.h, x0, y, a); y += t.h + (int) (s * 0.004); }
        }
        double[] tempo = sc.getTempo();
        if (tempo != null) {
            double spm = ArtScene.sample(tempo, u);
            int col = mf != null ? mf.getTempoColor() : ArtScene.tempoColor(pal, ArtScene.tempoNorm(spm));
            TextImg t = text(spm < 40 ? "멈춤" : Math.round(spm) + " 걸음/분", s / 34, pal.getText(), false);
            double r = s / 110;
            double pulse = 1 + 0.35 * (mf != null ? mf.getPulse() : 0.0);
            if (t != null) {
                dot2d(out, x0 + r, y + t.h / 2.0, r * pulse, col, a);
                ArtRenderer.overlay(out, w, h, t.px, t.w, t.h, (int) (x0 + r * 3), y, a);
                y += t.h + (int) (s * 0.012);
            }
            // 하루 템포 곡선(스파크라인) + 지금 위치
            double gw = s * 0.3, gh = s * 0.055;
            double gy = y + gh;
            double tmax = Double.NEGATIVE_INFINITY;
            for (double v : tempo) tmax = Math.max(tmax, v);
            double mx = Math.max(120.0, tempo.length > 0 ? tmax : 120.0);
            double px = x0, py = gy - gh * (tempo[0] / mx);
            int step = Math.max(1, tempo.length / 100);
            int k = step;
            while (k < tempo.length) {
                double nx = x0 + gw * k / (tempo.length - 1), ny = gy - gh * (tempo[k] / mx);
                line2d(out, px, py, nx, ny, pal.getLine(), 0.55 * a, Math.max(1.0, s / 700));
                px = nx;
                py = ny;
                k += step;
            }
            line2d(out, x0, gy, x0 + gw, gy, pal.getLine(), 0.25 * a, 1.0);
            double cx = x0 + gw * Math.max(0.0, Math.min(1.0, u)), cy = gy - gh * (spm / mx);
            line2d(out, cx, gy - gh, cx, gy, col, 0.6 * a, 1.0);
            dot2d(out, cx, cy, Math.max(2.0, s / 260), col, a);
            y = (int) (gy + s * 0.012);
        }
        double dist = sc.getDistanceM() * ArtScene.sample(cumDist, u);
        TextImg t3 = text(String.format("%.2f / %.2f km", dist / 1000, sc.getDistanceM() / 1000), s / 44, pal.getMuted(), false);
        if (t3 != null) { ArtRenderer.overlay(out, w, h, t3.px, t3.w, t3.h, x0, y, a); y += t3.h + 2; }
        if (bpm > 0 || !styleName.isEmpty()) {
            List<String> parts = new ArrayList<>();
            if (bpm > 0) parts.add("♪ " + Math.round(bpm) + " BPM");
            if (!styleName.isEmpty()) parts.add(styleName);
            TextImg t4 = text(String.join(" · ", parts), s / 48, pal.getMuted(), false);
            if (t4 != null) ArtRenderer.overlay(out, w, h, t4.px, t4.w, t4.h, x0, y, a);
        }
        return card;
    }

    private void fillRect(int[] out, int[] r, int rgb, double alpha) {
        for (int yy = Math.max(0, r[1]); yy < Math.min(h, r[3]); yy++)
            for (int xx = Math.max(0, r[0]); xx < Math.min(w, r[2]); xx++) out[yy * w + xx] = ArtRenderer.blendPx(out[yy * w + xx], rgb, alpha);
    }

    private static boolean overlap(int[] a, int[] b) { return a[0] < b[2] + 6 && b[0] < a[2] + 6 && a[1] < b[3] + 6 && b[1] < a[3] + 6; }

    private static double dist2(double[] p, double[] q) { return (p[0] - q[0]) * (p[0] - q[0]) + (p[1] - q[1]) * (p[1] - q[1]) + (p[2] - q[2]) * (p[2] - q[2]); }

    // ------------------------------------------------------------------ 2D 그리기(부드러운 가장자리)
    private void line2d(int[] out, double x0, double y0, double x1, double y1, int rgb, double alpha, double width) {
        if (alpha < 0.01) return;
        double hw = width / 2;
        int xa = Math.max(0, (int) Math.floor(Math.min(x0, x1) - hw - 1)), xb = Math.min(w - 1, (int) Math.ceil(Math.max(x0, x1) + hw + 1));
        int ya = Math.max(0, (int) Math.floor(Math.min(y0, y1) - hw - 1)), yb = Math.min(h - 1, (int) Math.ceil(Math.max(y0, y1) + hw + 1));
        double dx = x1 - x0, dy = y1 - y0, l2 = dx * dx + dy * dy;
        for (int yy = ya; yy <= yb; yy++) for (int xx = xa; xx <= xb; xx++) {
            double px = xx + 0.5 - x0, py = yy + 0.5 - y0;
            double t = l2 > 1e-9 ? Math.max(0.0, Math.min(1.0, (px * dx + py * dy) / l2)) : 0.0;
            double ex = px - dx * t, ey = py - dy * t;
            double d = Math.sqrt(ex * ex + ey * ey);
            double cov = Math.max(0.0, Math.min(1.0, hw + 0.5 - d));
            if (cov > 0.01) out[yy * w + xx] = ArtRenderer.blendPx(out[yy * w + xx], rgb, cov * alpha);
        }
    }

    private void dot2d(int[] out, double cx, double cy, double r, int rgb, double alpha) {
        int xa = Math.max(0, (int) Math.floor(cx - r - 1)), xb = Math.min(w - 1, (int) Math.ceil(cx + r + 1));
        int ya = Math.max(0, (int) Math.floor(cy - r - 1)), yb = Math.min(h - 1, (int) Math.ceil(cy + r + 1));
        for (int yy = ya; yy <= yb; yy++) for (int xx = xa; xx <= xb; xx++) {
            double d = Math.sqrt((xx + 0.5 - cx) * (xx + 0.5 - cx) + (yy + 0.5 - cy) * (yy + 0.5 - cy));
            double cov = Math.max(0.0, Math.min(1.0, r + 0.5 - d));
            if (cov > 0.01) out[yy * w + xx] = ArtRenderer.blendPx(out[yy * w + xx], rgb, cov * alpha);
        }
    }

    /** 3D 점 → 화면(ArtRenderer와 같은 카메라 계산) */
    public static final class Projector {
        private final int w, h;
        private final double[] e, z, x, y;
        private final double S;

        public Projector(ArtRenderer.Cam cam, int w, int h) {
            this.w = w;
            this.h = h;
            e = cam.getEye();
            double[] tg = cam.getTarget();
            double zx = e[0] - tg[0], zy = e[1] - tg[1], zz = e[2] - tg[2];
            double zl = Math.max(Math.sqrt(zx * zx + zy * zy + zz * zz), 1e-9);
            z = new double[]{zx / zl, zy / zl, zz / zl};
            double[] xx = {z[2], 0.0, -z[0]};
            double xl = Math.sqrt(xx[0] * xx[0] + xx[2] * xx[2]);
            x = xl < 1e-9 ? new double[]{1.0, 0.0, 0.0} : new double[]{xx[0] / xl, 0.0, xx[2] / xl};
            y = new double[]{z[1] * x[2] - z[2] * x[1], z[2] * x[0] - z[0] * x[2], z[0] * x[1] - z[1] * x[0]};
            S = 1 / Math.tan(Math.toRadians(cam.getFovDeg()) / 2) * h / 2.0;
        }

        public boolean project(double[] p, double[] o) {
            double rx = p[0] - e[0], ry = p[1] - e[1], rz = p[2] - e[2];
            double dep = -(rx * z[0] + ry * z[1] + rz * z[2]);
            if (dep <= 0.5) return false;
            o[0] = (rx * x[0] + ry * x[1] + rz * x[2]) * S / dep + w / 2.0;
            o[1] = h / 2.0 - (rx * y[0] + ry * y[1] + rz * y[2]) * S / dep;
            o[2] = dep;
            return Math.abs(o[0]) < 1e6 && Math.abs(o[1]) < 1e6;
        }
    }
}
