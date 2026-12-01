package com.walkrawing.engine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import kotlin.Pair;

/**
 * 걸음 3D 영상: 걸음 3D 뷰어(walk3d.html)의 변환 로직과 따라가기 카메라를 옮기고,
 * 영상 한 장면을 깊이 버퍼 방식으로 그린다. three.js·OpenGL 없이 정수 배열(ARGB)에 직접 그리므로 JVM에서도 돌고,
 * 파이썬 기준 구현(tools/video/walk3d_ref.py)과 같은 값·같은 그림이 나오는지 Walk3DGoldenTest가 비교한다.
 * 안드로이드는 이 배열을 Bitmap으로 받아 MediaCodec에 넣기만 한다(VideoMaker).
 *
 * 좌표: X = 동, Y = 시간(높이), Z = -북. 입력은 [위도, 경도, 시간(ms)].
 */
public final class Walk3D {
    private Walk3D() {}

    public static final double SIZE = 100.0;
    public static final double HEIGHT_RATIO = 0.6;
    public static final int SMOOTH_WINDOW = 7;
    public static final int RESAMPLE_N = 300;
    public static final int TUBE_SAMPLES = 900;
    public static final double RADIUS_RATIO = 0.012;
    public static final double FOV_DEG = 60.0;
    public static final double NEAR = 0.1;
    private static final double FOG_NEAR = 120.0, FOG_FAR = 420.0;
    private static final int[] BG = {0x0b, 0x0d, 0x14};
    private static final double[] LIGHT;

    static {
        double[] v = {60.0, 120.0, 40.0};
        double n = Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
        LIGHT = new double[]{v[0] / n, v[1] / n, v[2] / n};
    }

    private static final double LIGHT_I = 1.6;
    private static final double[] SKY = {0xbf / 255.0, 0xd4 / 255.0, 1.0};
    private static final double[] GROUND = {0x20 / 255.0, 0x20 / 255.0, 0x2a / 255.0};

    /** GPS 점 하나: 위도, 경도, 시간(ms) */
    public static final class PathPoint {
        private final double lat, lon, tMs;
        public PathPoint(double lat, double lon, double tMs) { this.lat = lat; this.lon = lon; this.tMs = tMs; }
        public double getLat() { return lat; }
        public double getLon() { return lon; }
        public double getTMs() { return tMs; }
    }

    // ------------------------------------------------------------------ 변환(CORE)
    /** 위경도 → 첫 점 기준 동·북 미터, 시간순(안정 정렬). 각 원소 = [x, y, t] */
    public static List<double[]> toLocalMeters(List<PathPoint> pts) {
        if (pts.size() < 2) throw new IllegalArgumentException("좌표가 2개 이상 필요해요");
        double lat0 = pts.get(0).lat, lon0 = pts.get(0).lon;
        double k = Math.cos(lat0 * Math.PI / 180);
        List<double[]> out = new ArrayList<>(pts.size());
        for (PathPoint p : pts) out.add(new double[]{(p.lon - lon0) * 111320 * k, (p.lat - lat0) * 110540, p.tMs});
        out.sort((a, b) -> Double.compare(a[2], b[2]));
        return out;
    }

    public static List<double[]> smooth(List<double[]> pts, int w) {
        int h = w >> 1;
        List<double[]> out = new ArrayList<>(pts.size());
        for (int i = 0; i < pts.size(); i++) {
            int lo = Math.max(0, i - h), hi = Math.min(pts.size() - 1, i + h);
            double sx = 0.0, sy = 0.0;
            for (int j = lo; j <= hi; j++) { sx += pts.get(j)[0]; sy += pts.get(j)[1]; }
            int n = hi - lo + 1;
            out.add(new double[]{sx / n, sy / n, pts.get(i)[2]});
        }
        return out;
    }

    /** 시간 간격이 일정하게 n개로 다시 뽑기(멈춘 구간이 수직 기둥으로 남는다). 각 원소 = [x, y, 0~1], 걸린 시간(초) */
    public static Pair<List<double[]>, Double> resampleByTime(List<double[]> pts, int n) {
        List<double[]> s = new ArrayList<>();
        for (int i = 0; i < pts.size(); i++) if (i == 0 || pts.get(i)[2] > pts.get(i - 1)[2]) s.add(pts.get(i));
        if (s.size() < 2) throw new IllegalArgumentException("시간 값이 서로 다른 좌표가 2개 이상 필요해요");
        double t0 = s.get(0)[2], t1 = s.get(s.size() - 1)[2];
        List<double[]> out = new ArrayList<>(n);
        int j = 0;
        for (int k = 0; k < n; k++) {
            double t = t0 + (t1 - t0) * k / (n - 1);
            while (j < s.size() - 2 && s.get(j + 1)[2] < t) j++;
            double[] a = s.get(j), b = s.get(j + 1);
            double f = Math.min(1.0, Math.max(0.0, (t - a[2]) / (b[2] - a[2])));
            out.add(new double[]{a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f, (double) k / (n - 1)});
        }
        return new Pair<>(out, (t1 - t0) / 1000);
    }

    public static double[][] toScene(List<double[]> r, double size, double heightRatio) {
        double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY, minY = Double.POSITIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
        for (double[] p : r) { minX = Math.min(minX, p[0]); maxX = Math.max(maxX, p[0]); minY = Math.min(minY, p[1]); maxY = Math.max(maxY, p[1]); }
        double m = Math.max(maxX - minX, maxY - minY);
        double s = m > 1e-6 ? size / m : 1.0;
        double cx = (minX + maxX) / 2, cy = (minY + maxY) / 2;
        double[][] out = new double[r.size()][];
        for (int i = 0; i < r.size(); i++) {
            double[] p = r.get(i);
            out[i] = new double[]{(p[0] - cx) * s, p[2] * size * heightRatio, -(p[1] - cy) * s};
        }
        return out;
    }

    /** three.js CatmullRomCurve3(centripetal, 열린 곡선)의 getPoint */
    public static final class Curve {
        private final double[][] p;

        public Curve(double[][] p) { this.p = p; }

        public double[][] getP() { return p; }

        private static double calc(double x0, double x1, double x2, double x3, double dt0, double dt1, double dt2, double w) {
            double t1 = (x1 - x0) / dt0 - (x2 - x0) / (dt0 + dt1) + (x2 - x1) / dt1;
            double t2 = (x2 - x1) / dt1 - (x3 - x1) / (dt1 + dt2) + (x3 - x2) / dt2;
            t1 *= dt1;
            t2 *= dt1;
            double c2 = -3 * x1 + 3 * x2 - 2 * t1 - t2;
            double c3 = 2 * x1 - 2 * x2 + t1 + t2;
            return x1 + t1 * w + c2 * w * w + c3 * w * w * w;
        }

        private static double d2(double[] a, double[] b) {
            double x = a[0] - b[0], y = a[1] - b[1], z = a[2] - b[2];
            return x * x + y * y + z * z;
        }

        public double[] getPoint(double t) {
            int l = p.length;
            double q = (l - 1) * t;
            int ip = (int) Math.floor(q);
            double w = q - ip;
            if (w == 0.0 && ip == l - 1) { ip = l - 2; w = 1.0; }
            double[] p0 = ip > 0 ? p[ip - 1] : new double[]{p[0][0] - p[1][0] + p[0][0], p[0][1] - p[1][1] + p[0][1], p[0][2] - p[1][2] + p[0][2]};
            double[] p1 = p[ip], p2 = p[ip + 1];
            double[] p3 = ip + 2 < l ? p[ip + 2]
                : new double[]{p[l - 1][0] - p[l - 2][0] + p[l - 1][0], p[l - 1][1] - p[l - 2][1] + p[l - 1][1], p[l - 1][2] - p[l - 2][2] + p[l - 1][2]};
            double dt0 = Math.pow(d2(p0, p1), 0.25), dt1 = Math.pow(d2(p1, p2), 0.25), dt2 = Math.pow(d2(p2, p3), 0.25);
            if (dt1 < 1e-4) dt1 = 1.0;
            if (dt0 < 1e-4) dt0 = dt1;
            if (dt2 < 1e-4) dt2 = dt1;
            double[] out = new double[3];
            for (int i = 0; i < 3; i++) out[i] = calc(p0[i], p1[i], p2[i], p3[i], dt0, dt1, dt2, w);
            return out;
        }

        public double[][] getPoints(int m) {
            double[][] out = new double[m + 1][];
            for (int i = 0; i <= m; i++) out[i] = getPoint((double) i / m);
            return out;
        }
    }

    /** 걸음 경로 → 곡선·이동 거리(m)·걸린 시간(초). */
    public static final class Path {
        private final Curve curve;
        private final double[][] vecs;
        private final double distanceM, durationSec;

        public Path(Curve curve, double[][] vecs, double distanceM, double durationSec) {
            this.curve = curve; this.vecs = vecs; this.distanceM = distanceM; this.durationSec = durationSec;
        }

        public Curve getCurve() { return curve; }
        public double[][] getVecs() { return vecs; }
        public double getDistanceM() { return distanceM; }
        public double getDurationSec() { return durationSec; }
    }

    public static Path pathTo3D(List<PathPoint> raw) { return pathTo3D(raw, HEIGHT_RATIO); }

    public static Path pathTo3D(List<PathPoint> raw, double heightRatio) {
        List<double[]> sm = smooth(toLocalMeters(raw), SMOOTH_WINDOW);
        double dist = 0.0;
        for (int i = 1; i < sm.size(); i++) dist += Math.hypot(sm.get(i)[0] - sm.get(i - 1)[0], sm.get(i)[1] - sm.get(i - 1)[1]);
        Pair<List<double[]>, Double> rd = resampleByTime(sm, RESAMPLE_N);
        double[][] vecs = toScene(rd.getFirst(), SIZE, heightRatio);
        return new Path(new Curve(vecs), vecs, dist, rd.getSecond());
    }

    public static List<PathPoint> mergeDay(List<List<PathPoint>> paths) { return mergeDay(paths, 4.0); }

    /** 하루의 기록 여러 개를 이어 붙인다: 각 기록의 시간을 0부터로 옮기고, 기록 사이는 gapSec초 멈춘 것으로 본다 */
    public static List<PathPoint> mergeDay(List<List<PathPoint>> paths, double gapSec) {
        List<PathPoint> out = new ArrayList<>();
        double offset = 0.0;
        for (List<PathPoint> p : paths) {
            if (p.size() < 2) continue;
            List<PathPoint> s = new ArrayList<>(p);
            s.sort((a, b) -> Double.compare(a.tMs, b.tMs));
            double t0 = s.get(0).tMs;
            for (PathPoint q : s) out.add(new PathPoint(q.lat, q.lon, offset + (q.tMs - t0)));
            offset += s.get(s.size() - 1).tMs - t0 + gapSec * 1000;
        }
        return out;
    }

    // ------------------------------------------------------------------ 튜브 메시
    private static double[] cross(double[] a, double[] b) { return new double[]{a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]}; }

    private static double dot(double[] a, double[] b) { return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]; }

    private static double norm(double[] a) { return Math.sqrt(dot(a, a)); }

    private static double[] unit(double[] a) { double n = norm(a); return new double[]{a[0] / n, a[1] / n, a[2] / n}; }

    /** 튜브 메시: 꼭짓점 위치·색, 삼각형 번호, 법선(three.js 식), 바깥쪽 법선, 면 법선 */
    public static final class Tube {
        private final double[] pos, col, nrmJs, nrm, fn;
        private final int[] idx;

        public Tube(double[] pos, double[] col, int[] idx, double[] nrmJs, double[] nrm, double[] fn) {
            this.pos = pos; this.col = col; this.idx = idx; this.nrmJs = nrmJs; this.nrm = nrm; this.fn = fn;
        }

        public double[] getPos() { return pos; }
        public double[] getCol() { return col; }
        public int[] getIdx() { return idx; }
        public double[] getNrmJs() { return nrmJs; }
        public double[] getNrm() { return nrm; }
        public double[] getFn() { return fn; }
    }

    private static double hue(double p, double q, double t0) {
        double t = t0;
        if (t < 0) t += 1;
        if (t > 1) t -= 1;
        if (t < 1.0 / 6) return p + (q - p) * 6 * t;
        if (t < 1.0 / 2) return q;
        if (t < 2.0 / 3) return p + (q - p) * 6 * (2.0 / 3 - t);
        return p;
    }

    private static double[] hsl(double h, double s, double l) {
        double q = l <= 0.5 ? l * (1 + s) : l + s - l * s;
        double p = 2 * l - q;
        return new double[]{hue(p, q, h + 1.0 / 3), hue(p, q, h), hue(p, q, h - 1.0 / 3)};
    }

    /** 곡선을 따라 단면(사각 'square' / 원 'circle')을 훑어 튜브를 만든다. 색은 진행도에 따라 파랑→빨강 */
    public static Tube buildTube(Curve curve, String shape, double radius, int m) {
        double[][] P = curve.getPoints(m);
        double[][] T = new double[m + 1][];
        for (int i = 0; i <= m; i++) {
            double[] a = P[Math.min(m, i + 1)], b = P[Math.max(0, i - 1)];
            T[i] = unit(new double[]{a[0] - b[0], a[1] - b[1], a[2] - b[2]});
        }
        // 평행 이동 프레임
        List<double[]> N = new ArrayList<>(), B = new ArrayList<>();
        double[] ref = Math.abs(T[0][1]) < 0.9 ? new double[]{0.0, 1.0, 0.0} : new double[]{1.0, 0.0, 0.0};
        double[] n = unit(cross(T[0], ref));
        N.add(n.clone());
        B.add(unit(cross(T[0], n)));
        for (int i = 1; i <= m; i++) {
            double[] a = T[i - 1], b = T[i];
            double[] axis = cross(a, b);
            double ln = norm(axis);
            if (ln > 1e-6) {
                double[] ax = {axis[0] / ln, axis[1] / ln, axis[2] / ln};
                double ang = Math.acos(Math.max(-1.0, Math.min(1.0, dot(a, b))));
                double c = Math.cos(ang), s = Math.sin(ang), an = dot(ax, n);
                double[] cr = cross(ax, n);
                double[] nn = new double[3];
                for (int d = 0; d < 3; d++) nn[d] = n[d] * c + cr[d] * s + ax[d] * an * (1 - c);
                n = nn;
            }
            double nb = dot(n, b);
            n = unit(new double[]{n[0] - b[0] * nb, n[1] - b[1] * nb, n[2] - b[2] * nb});
            N.add(n.clone());
            B.add(unit(cross(b, n)));
        }
        List<double[]> prof = new ArrayList<>();
        boolean flat;
        if (shape.equals("circle")) {
            int k = 14;
            for (int j = 0; j < k; j++) { double a = (double) j / k * 2 * Math.PI; prof.add(new double[]{Math.cos(a) * radius, Math.sin(a) * radius}); }
            flat = false;
        } else {
            double s = radius * 0.9;
            prof.add(new double[]{-s, -s});
            prof.add(new double[]{s, -s});
            prof.add(new double[]{s, s});
            prof.add(new double[]{-s, s});
            flat = true;
        }
        int k = prof.size();
        List<double[]> ring;
        if (flat) {
            ring = new ArrayList<>();
            for (int j = 0; j < k; j++) { ring.add(prof.get(j)); ring.add(prof.get((j + 1) % k)); }
        } else ring = prof;
        int rs = ring.size();
        int nv = (m + 1) * rs;
        double[] pos = new double[nv * 3], col = new double[nv * 3];
        for (int i = 0; i <= m; i++) {
            double[] c = hsl(0.58 + (0.0 - 0.58) * i / m, 0.8, 0.55);
            for (int q = 0; q < rs; q++) {
                double u = ring.get(q)[0], v = ring.get(q)[1];
                int o = (i * rs + q) * 3;
                for (int d = 0; d < 3; d++) { pos[o + d] = P[i][d] + N.get(i)[d] * u + B.get(i)[d] * v; col[o + d] = c[d]; }
            }
        }
        int[] ix = new int[m * k * 6];
        int w = 0;
        for (int i = 0; i < m; i++) for (int j = 0; j < k; j++) {
            int a = flat ? 2 * j : j;
            int b = flat ? 2 * j + 1 : (j + 1) % k;
            int v00 = i * rs + a, v01 = i * rs + b, v10 = (i + 1) * rs + a, v11 = (i + 1) * rs + b;
            ix[w++] = v00; ix[w++] = v10; ix[w++] = v01; ix[w++] = v01; ix[w++] = v10; ix[w++] = v11;
        }
        int nt = ix.length / 3;
        double[] fn = new double[nt * 3], nrm = new double[nv * 3];
        for (int t = 0; t < nt; t++) {
            int a = ix[3 * t], b = ix[3 * t + 1], c = ix[3 * t + 2];
            double[] cb = new double[3], ab = new double[3];
            for (int d = 0; d < 3; d++) { cb[d] = pos[c * 3 + d] - pos[b * 3 + d]; ab[d] = pos[a * 3 + d] - pos[b * 3 + d]; }
            double[] f = cross(cb, ab);
            for (int d = 0; d < 3; d++) { fn[t * 3 + d] = f[d]; nrm[a * 3 + d] += f[d]; nrm[b * 3 + d] += f[d]; nrm[c * 3 + d] += f[d]; }
        }
        for (int v = 0; v < nv; v++) {
            double l = Math.sqrt(nrm[v * 3] * nrm[v * 3] + nrm[v * 3 + 1] * nrm[v * 3 + 1] + nrm[v * 3 + 2] * nrm[v * 3 + 2]);
            if (l != 0.0) for (int d = 0; d < 3; d++) nrm[v * 3 + d] /= l;
        }
        // 영상용: 바깥쪽을 향하게 뒤집은 법선·면 법선(안쪽 면은 그리지 않는다)
        double[] out = nrm.clone();
        for (int v = 0; v < nv; v++) {
            int i = v / rs;
            double s = 0.0;
            for (int d = 0; d < 3; d++) s += nrm[v * 3 + d] * (pos[v * 3 + d] - P[i][d]);
            if (s < 0) for (int d = 0; d < 3; d++) out[v * 3 + d] = -nrm[v * 3 + d];
        }
        double[] fo = new double[nt * 3];
        for (int t = 0; t < nt; t++) {
            int a = ix[3 * t], b = ix[3 * t + 1], c = ix[3 * t + 2];
            double s = 0.0;
            for (int d = 0; d < 3; d++) {
                double cen = (pos[a * 3 + d] + pos[b * 3 + d] + pos[c * 3 + d]) / 3 - P[a / rs][d];
                s += fn[t * 3 + d] * cen;
            }
            double sg = s < 0 ? -1.0 : 1.0;
            double l = Math.max(Math.sqrt(fn[t * 3] * fn[t * 3] + fn[t * 3 + 1] * fn[t * 3 + 1] + fn[t * 3 + 2] * fn[t * 3 + 2]), 1e-12);
            for (int d = 0; d < 3; d++) fo[t * 3 + d] = sg * fn[t * 3 + d] / l;
        }
        return new Tube(pos, col, ix, nrm, out, fo);
    }

    // ------------------------------------------------------------------ 따라가기 카메라(updateFly)
    public static final class FlyCamera {
        private final Curve curve;
        private final double size;
        private boolean snap = true;
        private double[] pos = new double[3], target = new double[3];

        public FlyCamera(Curve curve, double size) { this.curve = curve; this.size = size; }

        public FlyCamera(Curve curve) { this(curve, SIZE); }

        public double[] getPos() { return pos; }
        public double[] getTarget() { return target; }

        /** u = 진행도(0~1), dt = 지난 시간(초). 영상은 dt = 1/fps 로 고정해 같은 결과가 나온다 */
        public void update(double u, double dt) {
            double[] cur = curve.getPoint(u);
            double[] a = curve.getPoint(Math.min(1.0, u + 0.002)), b = curve.getPoint(Math.max(0.0, u - 0.002));
            double[] tan = unit(new double[]{a[0] - b[0], a[1] - b[1], a[2] - b[2]});
            double[] ahead = curve.getPoint(Math.min(1.0, u + 0.03));
            double[] desired = {cur[0] - tan[0] * size * 0.08, cur[1] - tan[1] * size * 0.08 + size * 0.04, cur[2] - tan[2] * size * 0.08};
            if (snap) { pos = desired.clone(); target = ahead.clone(); snap = false; }
            else {
                double kp = 1 - Math.exp(-dt * 4), kt = 1 - Math.exp(-dt * 6);
                double[] np = new double[3], nt = new double[3];
                for (int i = 0; i < 3; i++) { np[i] = pos[i] + (desired[i] - pos[i]) * kp; nt[i] = target[i] + (ahead[i] - target[i]) * kt; }
                pos = np;
                target = nt;
            }
        }
    }

    // ------------------------------------------------------------------ 그리기
    private static double srgbToLin(double c) { return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4); }

    private static double linToSrgb(double c0) {
        double c = Math.min(1.0, Math.max(0.0, c0));
        return c <= 0.0031308 ? c * 12.92 : 1.055 * Math.pow(c, 1 / 2.4) - 0.055;
    }

    /** 장면 한 장을 out(ARGB, w*h)에 그린다. out은 배경으로 지우고 시작한다 */
    public static final class Renderer {
        private final int w, h;
        private final double[] zb;
        private int triangles = 0;

        public Renderer(int w, int h) { this.w = w; this.h = h; this.zb = new double[w * h]; }

        public int getW() { return w; }
        public int getH() { return h; }
        /** 마지막으로 그린 삼각형 수 */
        public int getTriangles() { return triangles; }

        public void render(Tube tube, Curve curve, double[] eye, double[] target, double u, int[] out) {
            Arrays.fill(out, 0xFF000000 | (BG[0] << 16) | (BG[1] << 8) | BG[2]);
            Arrays.fill(zb, 0.0);
            // 카메라 기저(three.js lookAt)
            double[] z = unit(new double[]{eye[0] - target[0], eye[1] - target[1], eye[2] - target[2]});
            double[] x = cross(new double[]{0.0, 1.0, 0.0}, z);
            if (norm(x) < 1e-9) x = cross(new double[]{0.0, 0.0, 1.0}, z);
            x = unit(x);
            double[] y = cross(z, x);
            double f = 1 / Math.tan(Math.toRadians(FOV_DEG) / 2);
            double[] tp = tube.pos;
            int nv = tp.length / 3;
            double[] cx = new double[nv], cy = new double[nv], cz = new double[nv];
            for (int v = 0; v < nv; v++) {
                double rx = tp[v * 3] - eye[0], ry = tp[v * 3 + 1] - eye[1], rz = tp[v * 3 + 2] - eye[2];
                cx[v] = rx * x[0] + ry * x[1] + rz * x[2];
                cy[v] = rx * y[0] + ry * y[1] + rz * y[2];
                cz[v] = rx * z[0] + ry * z[1] + rz * z[2];
            }
            int nt = tube.idx.length / 3;
            double[] sx = new double[3], sy = new double[3], iz = new double[3];
            int drawn = 0;
            for (int t = 0; t < nt; t++) {
                int a = tube.idx[3 * t], b = tube.idx[3 * t + 1], c = tube.idx[3 * t + 2];
                double d0 = -cz[a], d1 = -cz[b], d2 = -cz[c];
                if (!(d0 > NEAR && d1 > NEAR && d2 > NEAR)) continue;
                double facing = 0.0, dist2 = 0.0;
                for (int d = 0; d < 3; d++) {
                    double cen = (tp[a * 3 + d] + tp[b * 3 + d] + tp[c * 3 + d]) / 3;
                    double tw = eye[d] - cen;
                    facing += tube.fn[t * 3 + d] * tw;
                    dist2 += tw * tw;
                }
                if (!(facing > 0)) continue;
                int[] vs = {a, b, c};
                double[] ds = {d0, d1, d2};
                for (int q = 0; q < 3; q++) {
                    sx[q] = cx[vs[q]] * f / ds[q] * (h / 2.0) + w / 2.0;
                    sy[q] = h / 2.0 - cy[vs[q]] * f / ds[q] * (h / 2.0);
                    iz[q] = 1.0 / ds[q];
                }
                // 색
                double[] n = new double[3], base = new double[3];
                for (int d = 0; d < 3; d++) {
                    n[d] = (tube.nrm[a * 3 + d] + tube.nrm[b * 3 + d] + tube.nrm[c * 3 + d]) / 3;
                    base[d] = (tube.col[a * 3 + d] + tube.col[b * 3 + d] + tube.col[c * 3 + d]) / 3;
                }
                double nl = Math.max(norm(n), 1e-12);
                for (int d = 0; d < 3; d++) n[d] /= nl;
                double ndl = Math.max(0.0, dot(n, LIGHT));
                double dist = Math.sqrt(dist2);
                double fog = Math.min(1.0, Math.max(0.0, (dist - FOG_NEAR) / (FOG_FAR - FOG_NEAR)));
                int rgb = 0;
                for (int d = 0; d < 3; d++) {
                    double diffuse = srgbToLin(base[d]) * (1 - 0.25);
                    double hemi = GROUND[d] + (SKY[d] - GROUND[d]) * (0.5 + 0.5 * n[1]);
                    double lin = diffuse / Math.PI * (hemi + LIGHT_I * ndl);
                    double s = linToSrgb(lin) * (1 - fog) + (BG[d] / 255.0) * fog;
                    int v = (int) Math.min(255.0, Math.max(0.0, Math.rint(s * 255)));
                    rgb = (rgb << 8) | v;
                }
                fill(sx, sy, iz, 0xFF000000 | rgb, out);
                drawn++;
            }
            triangles = drawn;
            // 위치 표시 구슬
            double[] p = curve.getPoint(u);
            double rx = p[0] - eye[0], ry = p[1] - eye[1], rz = p[2] - eye[2];
            double depth = -(rx * z[0] + ry * z[1] + rz * z[2]);
            double big = SIZE * RADIUS_RATIO * 2.2;
            if (depth > NEAR) {
                double mx = (rx * x[0] + ry * x[1] + rz * x[2]) * f / depth * (h / 2.0) + w / 2.0;
                double my = h / 2.0 - (rx * y[0] + ry * y[1] + rz * y[2]) * f / depth * (h / 2.0);
                double mr = big * f / depth * (h / 2.0);
                int xa = Math.max(0, (int) Math.floor(mx - mr)), xb = Math.min(w - 1, (int) Math.ceil(mx + mr));
                int ya = Math.max(0, (int) Math.floor(my - mr)), yb = Math.min(h - 1, (int) Math.ceil(my + mr));
                for (int yy = ya; yy <= yb; yy++) for (int xx = xa; xx <= xb; xx++) {
                    double dx = xx + 0.5 - mx, dy = yy + 0.5 - my;
                    double q = dx * dx + dy * dy;
                    if (q > mr * mr) continue;
                    double nz = Math.sqrt(1 - q / (mr * mr));
                    double zz = 1.0 / (depth - big * nz);
                    if (zz > zb[yy * w + xx]) {
                        zb[yy * w + xx] = zz;
                        int v = (int) Math.rint(255 * (0.6 + 0.4 * nz));
                        out[yy * w + xx] = 0xFF000000 | (v << 16) | (v << 8) | v;
                    }
                }
            }
        }

        private void fill(double[] sx, double[] sy, double[] iz, int color, int[] out) {
            double x0 = sx[0], y0 = sy[0], x1 = sx[1], y1 = sy[1], x2 = sx[2], y2 = sy[2];
            double area = (x1 - x0) * (y2 - y0) - (x2 - x0) * (y1 - y0);
            if (Math.abs(area) < 1e-12) return;
            int xa = Math.max(0, (int) Math.floor(Math.min(x0, Math.min(x1, x2)) - 0.5)), xb = Math.min(w - 1, (int) Math.ceil(Math.max(x0, Math.max(x1, x2)) - 0.5));
            int ya = Math.max(0, (int) Math.floor(Math.min(y0, Math.min(y1, y2)) - 0.5)), yb = Math.min(h - 1, (int) Math.ceil(Math.max(y0, Math.max(y1, y2)) - 0.5));
            if (xa > xb || ya > yb) return;
            for (int yy = ya; yy <= yb; yy++) {
                double py = yy + 0.5;
                for (int xx = xa; xx <= xb; xx++) {
                    double px = xx + 0.5;
                    double w0 = ((x1 - px) * (y2 - py) - (x2 - px) * (y1 - py)) / area;
                    double w1 = ((x2 - px) * (y0 - py) - (x0 - px) * (y2 - py)) / area;
                    double w2 = 1.0 - w0 - w1;
                    if (w0 >= 0 && w1 >= 0 && w2 >= 0) {
                        double zz = w0 * iz[0] + w1 * iz[1] + w2 * iz[2];
                        int i = yy * w + xx;
                        if (zz > zb[i]) { zb[i] = zz; out[i] = color; }
                    }
                }
            }
        }
    }
}
