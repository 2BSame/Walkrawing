package com.walkrawing.engine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import kotlin.Pair;

/**
 * 걸음 3D 영상의 카메라 연출.
 *  - 처음 3초·끝 3초: 작품 전체가 화면에 다 들어오는 모습. 망원(좁은 화각)으로 축측도처럼 보이게(리시츠키의 프라운) 천천히 돈다.
 *    끝 장면은 반대쪽에서 조금 더 위에서(평면도 쪽으로) 본다.
 *  - 그 사이: 흰 공(걸음의 현재 위치, 그리지 않음)을 바라보며 그 둘레를 돈다. 공이 걸은 길을 따라가면 카메라도 따라간다.
 *    공은 3D 선(xy = 걸은 길, z = 시간 높이) 위를 같은 빠르기로 간다: 선 전체 길이를 노래 길이(처음·끝 3초 뺀 시간)에 맞춘다(ArcLength).
 *    방향은 걸어가는 방향의 뒤쪽을 기준으로 옆으로 천천히 흔들리고(70초 주기), 높이·거리도 천천히 바뀐다.
 *  - 가림 대비: 장면마다 카메라 → 공 시선을 막는 구조물·튜브 조각, 카메라가 구조물 안에 들어가는 경우, 바닥 아래를 재서
 *    막히면 둘레의 다른 자리(옆으로 돌기·위로 올리기·다가가기)를 고른다. 고른 값은 시간으로 부드럽게 이어서 튀지 않게 한다.
 *    그래도 남는 가림은 그리기(ArtRenderer)가 막는 것을 반투명하게 만들어 처리한다.
 *  - 전체 ↔ 따라가기 사이는 2.5초 동안 바라보는 곳·방향·거리(로그)·화각을 함께 바꿔 날아 들어간다.
 * 계산은 전부 미리 한다(영상의 모든 장면을 알고 있으므로 앞뒤를 보고 부드럽게 만든다).
 */
public final class ArtCamera {
    private ArtCamera() {}

    public static final double INTRO_SEC = 3.0;
    public static final double OUTRO_SEC = 3.0;
    public static final double TRANS_SEC = 2.5;
    public static final double FOV_FOLLOW = 45.0;
    public static final double FOV_OVER = 26.0;
    public static final double FOV_VIEWER = 34.0;

    private static double clamp(double x, double lo, double hi) { return Math.max(lo, Math.min(hi, x)); }

    /** 곡선의 3D 길이표: 지나온 길이의 비율(0~1) → 곡선 진행도 u. 점 3000개로 재고 그 사이는 직선으로 본다 */
    public static final class ArcLength {
        private final int k;
        private final double[] cum;
        private final double length;

        public ArcLength(Walk3D.Curve curve) { this(curve, 3000); }

        public ArcLength(Walk3D.Curve curve, int k) {
            this.k = k;
            cum = new double[k + 1];
            double[] prev = curve.getPoint(0.0);
            for (int i = 1; i <= k; i++) {
                double[] p = curve.getPoint((double) i / k);
                cum[i] = cum[i - 1] + Math.sqrt((p[0] - prev[0]) * (p[0] - prev[0]) + (p[1] - prev[1]) * (p[1] - prev[1]) + (p[2] - prev[2]) * (p[2] - prev[2]));
                prev = p;
            }
            length = cum[k];
        }

        public double getLength() { return length; }

        public double uAt(double frac) {
            if (length <= 0) return clamp(frac, 0.0, 1.0);
            double s = clamp(frac, 0.0, 1.0) * length;
            int lo = 0, hi = k;
            while (hi - lo > 1) { int mid = (lo + hi) / 2; if (cum[mid] <= s) lo = mid; else hi = mid; }
            double seg = cum[hi] - cum[lo];
            double f = seg > 1e-12 ? (s - cum[lo]) / seg : 0.0;
            return clamp((lo + f) / k, 0.0, 1.0);
        }
    }

    /** overview = 전체 모습 비중(1 = 전체, 0 = 따라가기), u = 흰 공의 진행도(곡선 위 자리) */
    public static final class Shot {
        private final ArtRenderer.Cam cam;
        private final double u, overview, time;

        public Shot(ArtRenderer.Cam cam, double u, double overview, double time) { this.cam = cam; this.u = u; this.overview = overview; this.time = time; }

        public ArtRenderer.Cam getCam() { return cam; }
        public double getU() { return u; }
        public double getOverview() { return overview; }
        public double getTime() { return time; }
    }

    public static double[] dirOf(double az, double el) { return new double[]{Math.cos(el) * Math.cos(az), Math.sin(el), Math.cos(el) * Math.sin(az)}; }

    /** 처음·끝 전체 장면의 방향(az = 수평 각, el = 올려 본 각) */
    public static final class Angles {
        private final double az0, el0, az1, el1;

        public Angles(double az0, double el0, double az1, double el1) { this.az0 = az0; this.el0 = el0; this.az1 = az1; this.el1 = el1; }

        public double getAz0() { return az0; }
        public double getEl0() { return el0; }
        public double getAz1() { return az1; }
        public double getEl1() { return el1; }
    }

    private static final class C {
        final double az, el, fill;
        C(double az, double el, double fill) { this.az = az; this.el = el; this.fill = fill; }
    }

    private static double apart(double x, double y) {
        double d = Math.abs(x - y) % (2 * Math.PI);
        if (d > Math.PI) d = 2 * Math.PI - d;
        return d;
    }

    public static Angles angles(ArtScene.Scene sc, long seed) { return angles(sc, seed, 1.0); }

    /**
     * 전체 장면 구도 고르기: 둘레 12방향 × 높이 4가지 중 작품(좌대 포함)이 화면을 가장 잘 채우는 방향.
     * 처음 장면은 잘 채우는 것들 가운데 seed로 하나.
     * 끝 장면은 위에서 거의 곧게 내려다본다: 바닥 그림·평면도·그림자가 한 장의 그림으로 보이게.
     */
    public static Angles angles(ArtScene.Scene sc, long seed, double aspect) {
        Random rng = new Random(seed ^ 0x3C6EF372L);
        List<C> cs = new ArrayList<>();
        for (int k = 0; k < 12; k++) for (double el : new double[]{0.5, 0.62, 0.75, 1.32}) {
            double az = sc.getMainAxis() + k * Math.PI / 6;
            cs.add(new C(az, el, fill(sc, az, el, FOV_OVER, aspect)));
        }
        List<C> introC = new ArrayList<>();
        for (C c : cs) if (c.el <= 0.75) introC.add(c);
        double best = Double.NEGATIVE_INFINITY;
        for (C c : introC) best = Math.max(best, c.fill);
        List<C> good = new ArrayList<>();
        for (C c : introC) if (c.fill >= best * 0.93) good.add(c);
        C a = good.get(rng.nextInt(good.size()));
        C b = null;
        for (C c : cs) if (c.el >= 1.3 && apart(c.az, a.az) >= 1.0 && (b == null || c.fill > b.fill)) b = c;
        if (b == null) b = new C(a.az + Math.PI * 0.72, 1.32, 0.0);
        return new Angles(a.az, a.el, b.az, b.el);
    }

    /** 카메라 축: z = 바라보는 방향의 반대, x = 수평 오른쪽, y = 위 → {x0, x2, y0, y1, y2} */
    private static double[] axes(double[] z) {
        double x0 = z[2], x2 = -z[0];
        double xl = Math.max(Math.hypot(x0, x2), 1e-9);
        x0 /= xl;
        x2 /= xl;
        return new double[]{x0, x2, z[1] * x2, z[2] * x0 - z[0] * x2, -z[1] * x0};
    }

    /** 그 방향에서 맞춘 전체 모습이 화면을 얼마나 채우나(0~1, 화면에 비친 작품 상자의 넓이 비율) */
    public static double fill(ArtScene.Scene sc, double az, double el, double fovDeg, double aspect) {
        Pair<double[], Double> fr = frame(sc, az, el, fovDeg, aspect);
        double[] tgt = fr.getFirst();
        double d = fr.getSecond();
        double[] z = dirOf(az, el);
        double[] xa = axes(z);
        double x0 = xa[0], x2 = xa[1], y0 = xa[2], y1 = xa[3], y2 = xa[4];
        double tv = Math.tan(Math.toRadians(fovDeg) / 2), th = tv * aspect;
        double ex = tgt[0] + z[0] * d, ey = tgt[1] + z[1] * d, ez = tgt[2] + z[2] * d;
        double mnx = 1e9, mxx = -1e9, mny = 1e9, mxy = -1e9;
        for (double[] p : sc.getCloud()) {
            double rx = p[0] - ex, ry = p[1] - ey, rz = p[2] - ez;
            double dep = -(rx * z[0] + ry * z[1] + rz * z[2]);
            if (dep <= 0.1) continue;
            double sx = (rx * x0 + rz * x2) / dep / th, sy = (rx * y0 + ry * y1 + rz * y2) / dep / tv;
            mnx = Math.min(mnx, sx); mxx = Math.max(mxx, sx); mny = Math.min(mny, sy); mxy = Math.max(mxy, sy);
        }
        return mnx > mxx ? 0.0 : (mxx - mnx) / 2 * (mxy - mny) / 2;
    }

    public static double fitDistance(ArtScene.Scene sc, double[] target, double az, double el, double fovDeg, double aspect) {
        return fitDistance(sc, target, az, el, fovDeg, aspect, 0.84);
    }

    /**
     * target을 바라보는 (az, el) 방향의 카메라가 장면 전체(sc.cloud)를 화면 margin 안에 담으려면 얼마나 떨어져야 하나.
     * aspect = 가로/세로. 세로 화각 fovDeg.
     */
    public static double fitDistance(ArtScene.Scene sc, double[] target, double az, double el, double fovDeg, double aspect, double margin) {
        double[] z = dirOf(az, el);
        double[] xa = axes(z);
        double x0 = xa[0], x2 = xa[1], y0 = xa[2], y1 = xa[3], y2 = xa[4];
        double tv = Math.tan(Math.toRadians(fovDeg) / 2) * margin;
        double th = tv * aspect;
        double d = 1.0;
        for (double[] p : sc.getCloud()) {
            double rx = p[0] - target[0], ry = p[1] - target[1], rz = p[2] - target[2];
            double cx = rx * x0 + rz * x2, cy = rx * y0 + ry * y1 + rz * y2, cz = rx * z[0] + ry * z[1] + rz * z[2];
            d = Math.max(d, Math.max(cz + Math.abs(cx) / th, cz + Math.abs(cy) / tv));
            d = Math.max(d, cz + 2.0);
        }
        return d;
    }

    public static Pair<double[], Double> frame(ArtScene.Scene sc, double az, double el, double fovDeg, double aspect) { return frame(sc, az, el, fovDeg, aspect, 0.86); }

    /** 전체 모습 구도: 바라보는 곳을 화면에 비친 작품의 가운데로 옮겨(위아래 빈 곳이 고르게) 다시 거리를 맞춘다 → (바라보는 곳, 거리) */
    public static Pair<double[], Double> frame(ArtScene.Scene sc, double az, double el, double fovDeg, double aspect, double margin) {
        double[] tgt = sc.getCenter().clone();
        double d = fitDistance(sc, tgt, az, el, fovDeg, aspect, margin);
        double[] z = dirOf(az, el);
        double[] xa = axes(z);
        double x0 = xa[0], x2 = xa[1], y0 = xa[2], y1 = xa[3], y2 = xa[4];
        double tv = Math.tan(Math.toRadians(fovDeg) / 2), th = tv * aspect;
        for (int it = 0; it < 2; it++) {
            double ex = tgt[0] + z[0] * d, ey = tgt[1] + z[1] * d, ez = tgt[2] + z[2] * d;
            double mnx = 1e9, mxx = -1e9, mny = 1e9, mxy = -1e9;
            for (double[] p : sc.getCloud()) {
                double rx = p[0] - ex, ry = p[1] - ey, rz = p[2] - ez;
                double dep = -(rx * z[0] + ry * z[1] + rz * z[2]);
                if (dep <= 0.1) continue;
                double sx = (rx * x0 + rz * x2) / dep / th, sy = (rx * y0 + ry * y1 + rz * y2) / dep / tv;
                mnx = Math.min(mnx, sx); mxx = Math.max(mxx, sx); mny = Math.min(mny, sy); mxy = Math.max(mxy, sy);
            }
            if (mnx > mxx) return new Pair<>(tgt, d);
            double mx = (mnx + mxx) / 2 * th * d, my = (mny + mxy) / 2 * tv * d;
            tgt[0] += x0 * mx + y0 * my;
            tgt[1] += y1 * my;
            tgt[2] += x2 * mx + y2 * my;
            d = fitDistance(sc, tgt, az, el, fovDeg, aspect, margin);
        }
        return new Pair<>(tgt, d);
    }

    public static ArtRenderer.Cam orbit(ArtScene.Scene sc, double az, double el, double zoom, double aspect) { return orbit(sc, az, el, zoom, aspect, null); }

    /** 보관함 3D 보기: 작품 가운데를 (az, el)에서 바라보고, zoom = 1이면 전체가 꼭 들어오는 거리 */
    public static ArtRenderer.Cam orbit(ArtScene.Scene sc, double az, double el, double zoom, double aspect, double[] pan) {
        // 화면 가운데에 오게(frame: 비친 작품의 가운데로 바라보는 곳을 옮김) + 두 손가락으로 옮긴 만큼
        Pair<double[], Double> fr = frame(sc, az, el, FOV_VIEWER, aspect, 0.9);
        double[] c = fr.getFirst();
        if (pan != null) for (int k = 0; k < 3; k++) c[k] += pan[k];
        double d = fr.getSecond() * zoom;
        double[] dir = dirOf(az, el);
        return new ArtRenderer.Cam(new double[]{c[0] + dir[0] * d, c[1] + dir[1] * d, c[2] + dir[2] * d}, c, FOV_VIEWER);
    }

    private static double smoother(double t) { double x = clamp(t, 0.0, 1.0); return x * x * x * (x * (x * 6 - 15) + 10); }

    private static double lerpAngle(double a, double b, double t) {
        double d = (b - a) % (2 * Math.PI);
        if (d > Math.PI) d -= 2 * Math.PI;
        if (d < -Math.PI) d += 2 * Math.PI;
        return a + d * t;
    }

    /** 0이 아닌 σ(프레임)로 앞뒤를 같이 보는 가우스 다듬기(끝은 반사) */
    public static double[] gaussian(double[] a, double sigma) {
        if (sigma < 0.5 || a.length < 3) return a.clone();
        int r = (int) (sigma * 3);
        double[] k = new double[2 * r + 1];
        for (int i = 0; i < k.length; i++) { double x = (i - r) / sigma; k[i] = Math.exp(-0.5 * x * x); }
        double ks = 0.0;
        for (double x : k) ks += x;
        int n = a.length;
        double[] out = new double[n];
        for (int i = 0; i < n; i++) {
            double s = 0.0;
            for (int j = -r; j <= r; j++) {
                int q = i + j;
                if (q < 0) q = -q;
                if (q >= n) q = 2 * (n - 1) - q;
                s += a[Math.max(0, Math.min(n - 1, q))] * k[j + r];
            }
            out[i] = s / ks;
        }
        return out;
    }

    private static double sq(double x) { return x * x; }

    /**
     * 카메라 eye → 흰 공 target 시선이 얼마나 막혔나(0 = 깨끗). ballIdx = 공이 있는 경로 점 번호(그 둘레 튜브는 빼고 잰다).
     * 구조물(판·원판·조각) 시선 가림, 카메라가 구조물 안, 튜브 조각 가림, 카메라 코앞의 튜브, 바닥 아래.
     */
    public static double occlusion(ArtScene.Scene sc, double[] eye, double[] target, int ballIdx) {
        double c = 0.0;
        if (eye[1] < 1.5) c += 3 + (1.5 - eye[1]);
        double L = Math.sqrt(sq(target[0] - eye[0]) + sq(target[1] - eye[1]) + sq(target[2] - eye[2]));
        if (L < 1e-6) return 10.0;
        double dx = (target[0] - eye[0]) / L, dy = (target[1] - eye[1]) / L, dz = (target[2] - eye[2]) / L;
        double[] end = {eye[0] + dx * Math.max(0.0, L - 2.5), eye[1] + dy * Math.max(0.0, L - 2.5), eye[2] + dz * Math.max(0.0, L - 2.5)};
        for (ArtScene.Group g : sc.getGroups()) {
            if (!g.getOccluder()) continue;
            ArtScene.Obb b = g.getBox();
            if (b != null) {
                if (b.contains(eye, 1.5)) c += 6;
                else if (b.hits(eye, end, 0.5)) c += g.getWeight();
            } else {
                double de = Math.sqrt(sq(eye[0] - g.getCx()) + sq(eye[1] - g.getCy()) + sq(eye[2] - g.getCz()));
                if (de < g.getR() + 1.5) c += 6;
                else if (ArtRenderer.segPointDist(eye, end, g.getCx(), g.getCy(), g.getCz()) < g.getR() * 0.85) c += g.getWeight();
            }
        }
        double tube = 0.0;
        double[][] v = sc.getVecs();
        double lim = L - 3.0;
        for (int i = 0; i < v.length; i++) {
            double[] p = v[i];
            double rx = p[0] - eye[0], ry = p[1] - eye[1], rz = p[2] - eye[2];
            double de = Math.sqrt(rx * rx + ry * ry + rz * rz);
            if (de < 2.5) { tube += 2.0; continue; }
            if (Math.abs(i - ballIdx) <= 10) continue;
            double s = rx * dx + ry * dy + rz * dz;
            if (s <= 0 || s >= lim) continue;
            double ex = rx - dx * s, ey = ry - dy * s, ez = rz - dz * s;
            double d = Math.sqrt(ex * ex + ey * ey + ez * ez);
            if (d < 2.2) tube += 0.35 * (1 - d / 2.2);
        }
        return c + Math.min(tube, 4.0);
    }

    /** plan의 시간 구간: a = 처음 전체 끝, b = 날아 들어가기 끝, c = 날아 나가기 시작, d = 끝 전체 시작 */
    private static final class Timing {
        final double T, a, b, c, d, tr, total;
        final boolean follow;

        Timing(double T) {
            this.T = T;
            double intro = Math.min(INTRO_SEC, T / 2), outro = Math.min(OUTRO_SEC, T / 2);
            tr = clamp((T - intro - outro) / 4, 0.0, TRANS_SEC);
            a = intro;
            b = a + tr;
            d = T - outro;
            c = d - tr;
            follow = d - a > 1.0;
            total = tr > 0 ? (d - a) - tr : (d - a);
        }

        /** 흰 공 진행도: 처음 3초 0 → (속도를 천천히 올려) → 끝 3초 전에 1 */
        double uAt(double t) {
            if (!follow) return T > 0 ? t / T : 0.0;
            if (t <= a) return 0.0;
            if (t >= d) return 1.0;
            double f;
            if (tr <= 0) f = t - a;
            else if (t < b) f = (t - a) * (t - a) / (2 * tr);
            else if (t < c) f = tr / 2 + (t - b);
            else f = tr / 2 + (c - b) + (tr / 2 - (d - t) * (d - t) / (2 * tr));
            return clamp(f / total, 0.0, 1.0);
        }

        double overAt(double t) {
            if (!follow) return 1.0;
            if (t <= a) return 1.0;
            if (t < b) return 1 - smoother((t - a) / tr);
            if (t <= c) return 0.0;
            if (t < d) return smoother((t - c) / tr);
            return 1.0;
        }
    }

    /** 빠르기 제한: 앞에서 뒤로, 뒤에서 앞으로 한 번씩(앞을 내다보고 미리 돈다) */
    private static void limit(double[] a, double perSec, int fps) {
        int n = a.length;
        double m = perSec / fps;
        for (int i = 1; i < n; i++) a[i] = clamp(a[i], a[i - 1] - m, a[i - 1] + m);
        for (int i = n - 2; i >= 0; i--) a[i] = clamp(a[i], a[i + 1] - m, a[i + 1] + m);
    }

    /**
     * 영상 전체의 카메라. frames = 장면 수, aspect = 가로/세로.
     * 반환: 장면마다 카메라·흰 공 진행도·전체 모습 비중.
     */
    public static Shot[] plan(ArtScene.Scene sc, int frames, int fps, double aspect, long seed) {
        int n = Math.max(1, frames);
        double T = (double) (n - 1) / fps;
        Random rng = new Random(seed ^ 0x1B873593L);
        Timing tm = new Timing(T);
        double b = tm.b, c = tm.c, d = tm.d, a = tm.a;
        boolean follow = tm.follow;

        double[] ts = new double[n];
        for (int i = 0; i < n; i++) ts[i] = (double) i / fps;
        // 3D 길이 기준 등속: uAt(시간 진행 0~1)을 '3D 선 위에서 지나온 길이의 비율'로 보고, 그 길이에 닿는 u를 찾는다 → 공이 선 위를 같은 빠르기로 간다
        Walk3D.Curve curve = sc.getCurve();
        ArcLength arc = new ArcLength(curve);
        double[] us = new double[n], os = new double[n];
        double[][] balls = new double[n][];
        for (int i = 0; i < n; i++) { us[i] = arc.uAt(tm.uAt(ts[i])); os[i] = tm.overAt(ts[i]); }
        for (int i = 0; i < n; i++) balls[i] = curve.getPoint(us[i]);

        // 걸어가는 방향(수평), 멈춘 곳(세로 기둥)에서는 앞의 방향을 이어 쓴다
        double[] head = new double[n];
        Arrays.fill(head, Double.NaN);
        for (int i = 0; i < n; i++) {
            double[] p = curve.getPoint(Math.min(1.0, us[i] + 0.004)), q = curve.getPoint(Math.max(0.0, us[i] - 0.004));
            if (Math.hypot(p[0] - q[0], p[2] - q[2]) > 0.05) head[i] = Math.atan2(p[2] - q[2], p[0] - q[0]);
        }
        int firstOk = -1;
        for (int i = 0; i < n; i++) if (!Double.isNaN(head[i])) { firstOk = i; break; }
        if (firstOk < 0) Arrays.fill(head, sc.getMainAxis());
        else {
            for (int i = 0; i < firstOk; i++) head[i] = head[firstOk];
            for (int i = firstOk + 1; i < n; i++) if (Double.isNaN(head[i])) head[i] = head[i - 1];
        }
        for (int i = 1; i < n; i++) {
            while (head[i] - head[i - 1] > Math.PI) head[i] -= 2 * Math.PI;
            while (head[i] - head[i - 1] < -Math.PI) head[i] += 2 * Math.PI;
        }
        double[] headS = gaussian(head, 1.2 * fps);

        // 따라가기 기본 자리: 뒤쪽 + 옆으로 흔들림, 높이·거리도 천천히
        double p1 = rng.nextDouble() * 2 * Math.PI, p2 = rng.nextDouble() * 2 * Math.PI, p3 = rng.nextDouble() * 2 * Math.PI;
        double[] azB = new double[n], elB = new double[n], dB = new double[n];
        for (int i = 0; i < n; i++) {
            azB[i] = headS[i] + Math.PI + 0.95 * Math.sin(2 * Math.PI * ts[i] / 70 + p1);
            elB[i] = 0.45 + 0.18 * Math.sin(2 * Math.PI * ts[i] / 53 + p2);
            dB[i] = 30 + 7 * Math.sin(2 * Math.PI * ts[i] / 41 + p3);
        }
        // 위에서 내려다보기: 따라가는 동안 25~35초마다 6초쯤 카메라가 높이 올라 거의 곧게 내려다본다
        // (바닥 그림·평면도·그림자·막대그래프가 한 장으로 보이게). 1.6초 동안 오르고 내린다
        if (follow) {
            double tk = b + 12 + rng.nextDouble() * 6;
            while (tk + 8.5 < c) {
                double hold = 3.2 + rng.nextDouble() * 1.5;
                double up = 55 + rng.nextDouble() * 25;
                for (int i = 0; i < n; i++) {
                    double t = ts[i];
                    if (t < tk || t > tk + hold + 5.2) continue;
                    double e = smoother((t - tk) / 2.6) * (1 - smoother((t - tk - hold - 2.6) / 2.6));
                    elB[i] = elB[i] + (1.42 - elB[i]) * e;
                    dB[i] = Math.exp(Math.log(dB[i]) + (Math.log(up) - Math.log(dB[i])) * e);
                }
                tk += 25 + rng.nextDouble() * 10;
            }
        }

        // 가림 피하기: 둘레 후보 중 덜 막히고 기본 자리에서 덜 벗어난 곳
        List<double[]> cand = new ArrayList<>();          // [dAz, dEl, dScale]
        for (double dz : new double[]{0.0, 0.45, -0.45, 0.9, -0.9, 1.4, -1.4, Math.PI})
            for (double de : new double[]{0.0, 0.28, 0.55}) for (double ds : new double[]{1.0, 0.72}) cand.add(new double[]{dz, de, ds});
        double[] dAz = new double[n], dEl = new double[n], dS = new double[n];
        Arrays.fill(dS, 1.0);
        int nv = sc.getVecs().length;
        int prev = 0;
        double[] eye = new double[3];
        for (int i = 0; i < n; i++) {
            if (os[i] >= 0.999) { prev = 0; continue; }
            double[] ball = balls[i];
            int bi = (int) Math.round(us[i] * (nv - 1));
            double base = score(sc, cand, 0, prev, i, azB, elB, dB, balls, eye, ball, bi);
            int best = 0;
            double bestS = base;
            if (base > 0.6 || prev != 0) {
                for (int k = 1; k < cand.size(); k++) {
                    double s = score(sc, cand, k, prev, i, azB, elB, dB, balls, eye, ball, bi);
                    if (s < bestS) { bestS = s; best = k; }
                }
            }
            prev = best;
            dAz[i] = cand.get(best)[0];
            dEl[i] = cand.get(best)[1];
            dS[i] = cand.get(best)[2];
        }
        double[] dAzS = gaussian(dAz, 0.7 * fps), dElS = gaussian(dEl, 0.7 * fps), dSS = gaussian(dS, 0.7 * fps);
        // 따라가기 자리의 빠르기 제한("뛰어갈 때 카메라가 못 따라간다"): 방향 0.9 rad/s, 높이 0.55 rad/s, 거리는 초당 35%까지
        double[] azL = new double[n], elL = new double[n], dL = new double[n];
        for (int i = 0; i < n; i++) {
            azL[i] = azB[i] + dAzS[i];
            elL[i] = clamp(elB[i] + dElS[i], -0.15, 1.48);
            dL[i] = Math.log(dB[i] * dSS[i]);
        }
        limit(azL, 0.9, fps);
        limit(elL, 0.55, fps);
        limit(dL, 0.35, fps);

        // 전체 모습
        Angles ang = angles(sc, seed, aspect);
        double omega = 0.06;                                   // 전체 장면에서 도는 빠르기(rad/s)
        Shot[] out = new Shot[n];
        for (int i = 0; i < n; i++) {
            double t = ts[i], o = os[i];
            // 따라가기
            double azF = azL[i], elF = elL[i], dF = Math.exp(dL[i]);
            if (o <= 1e-4) {
                double[] dir = dirOf(azF, elF);
                double[] e = {balls[i][0] + dir[0] * dF, balls[i][1] + dir[1] * dF, balls[i][2] + dir[2] * dF};
                e[1] = Math.max(e[1], 1.2);
                out[i] = new Shot(new ArtRenderer.Cam(e, balls[i].clone(), FOV_FOLLOW), us[i], 0.0, t);
                continue;
            }
            boolean outroSide = follow && t > (a + d) / 2 || (!follow && t > T / 2);
            double azO = outroSide ? ang.az1 + omega * (t - c) : ang.az0 + omega * t;
            double elO = outroSide ? ang.el1 : ang.el0;
            Pair<double[], Double> fr = frame(sc, azO, elO, FOV_OVER, aspect);
            double[] cO = fr.getFirst();
            double dO = fr.getSecond();
            double tw = 1 - o * o;                               // 바라보는 곳은 공 쪽으로 먼저 옮겨 간다
            double[] target = new double[3];
            for (int k = 0; k < 3; k++) target[k] = cO[k] + (balls[i][k] - cO[k]) * tw;
            double az = lerpAngle(azO, azF, 1 - o);
            double el = elO + (elF - elO) * (1 - o);
            double dist = Math.exp(Math.log(dO) + (Math.log(dF) - Math.log(dO)) * (1 - o));
            double fov = FOV_OVER + (FOV_FOLLOW - FOV_OVER) * (1 - o);
            double[] dir = dirOf(az, el);
            double[] e = {target[0] + dir[0] * dist, target[1] + dir[1] * dist, target[2] + dir[2] * dist};
            e[1] = Math.max(e[1], 1.2);
            out[i] = new Shot(new ArtRenderer.Cam(e, target, fov), us[i], o, t);
        }
        return out;
    }

    /** 후보 자리 k의 점수(가림 + 기본 자리에서 벗어난 정도 + 자리를 바꾼 벌점) */
    private static double score(ArtScene.Scene sc, List<double[]> cand, int k, int prev, int i, double[] azB, double[] elB, double[] dB,
                                double[][] balls, double[] eye, double[] ball, int bi) {
        double[] cd = cand.get(k);
        double[] dir = dirOf(azB[i] + cd[0], clamp(elB[i] + cd[1], -0.15, 1.48));
        double dist = dB[i] * cd[2];
        for (int q = 0; q < 3; q++) eye[q] = balls[i][q] + dir[q] * dist;
        double occ = occlusion(sc, eye, ball, bi);
        return occ * 4 + Math.abs(cd[0]) * 0.5 + cd[1] * 0.6 + (1 - cd[2]) * 0.8 + (k != prev ? 0.6 : 0.0);
    }
}
