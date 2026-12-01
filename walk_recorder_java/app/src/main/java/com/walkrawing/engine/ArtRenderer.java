package com.walkrawing.engine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * 걸음 3D 작품 그리기(ArtScene): 깊이 버퍼 방식으로 ARGB 배열에 직접 그린다(JVM에서도 돈다).
 *  - 좌대(mat 2) → 좌대 윗면에 부드러운 그림자 → 나머지(걸음 튜브·판·원판·선·점) 순서로 그린다. 그림자가 있어 떠 있는 판·조각이 공간 속 물체로 읽힌다
 *  - 삼각형: 걸음 튜브는 입체감 있게, 색면은 그림처럼 평평하게 칠한다. 카메라 바로 앞에서 걸치는 면은 잘라서 그린다(좌대 바닥이 사라지지 않게)
 *  - 선: 화면 굵기를 원근에 맞추고 가장자리를 부드럽게(안티에일리어싱). 공간에 그은 실처럼 보이게
 *  - 점(구): 작은 공
 *  - 벽 조명(위 → 아래 그러데이션) + 대기 원근(멀수록 바탕색으로)
 *  - 가림 대비: 카메라와 흰 공(숨긴 현재 위치) 사이를 막는 구조물·튜브 조각, 카메라 코앞의 것은 반투명으로 그린다
 *  - 걸음 진행: 아직 걷지 않은 튜브는 연필 밑그림처럼 옅게(fx.inkAmt)
 * 여러 스레드로 화면을 가로 띠로 나눠 그린다(threads). 한 장면을 이어서 그릴 때 가림 투명도는 부드럽게 바뀐다(dt).
 */
public final class ArtRenderer implements AutoCloseable {
    public static final double NEAR = 0.1;

    /** fovDeg = 세로 화각 */
    public static final class Cam {
        private final double[] eye, target;
        private final double fovDeg;

        public Cam(double[] eye, double[] target, double fovDeg) { this.eye = eye; this.target = target; this.fovDeg = fovDeg; }

        public double[] getEye() { return eye; }
        public double[] getTarget() { return target; }
        public double getFovDeg() { return fovDeg; }
    }

    /**
     * inkU = 걸은 곳까지(0~1, 흰 공의 진행도), inkAmt = 아직 안 걸은 곳을 옅게 할 정도(0~1),
     * viewGhost = 시선 가림 처리 세기(0~1, 따라가기 장면에서 1). 흰 공 둘레의 튜브(진행도 ±0.03)는 가림으로 보지 않는다
     */
    public static final class Fx {
        private final double inkU, inkAmt, viewGhost;

        public Fx(double inkU, double inkAmt, double viewGhost) { this.inkU = inkU; this.inkAmt = inkAmt; this.viewGhost = viewGhost; }

        public Fx() { this(1.0, 0.0, 0.0); }

        public double getInkU() { return inkU; }
        public double getInkAmt() { return inkAmt; }
        public double getViewGhost() { return viewGhost; }
    }

    private final int w, h;
    private final float[] zb, mask, mask2;
    private final int[] tmp;
    private final boolean[] top;
    private final ExecutorService pool;
    private final int bands;
    private final int[] bgRow;
    private final int blurR;

    // 장면별 준비 배열
    private ArtScene.Scene scene = null;
    private float[] gAlpha = new float[0];
    private boolean first = true;
    private float[] tsx = new float[0], tsy = new float[0], tiz = new float[0];
    private int[] tcol = new int[0];
    private float[] talpha = new float[0];
    private byte[] tvis = new byte[0];
    // 카메라 바로 앞에서 잘린 삼각형(장면마다 새로)
    private float[] csx = new float[256], csy = new float[256], ciz = new float[256];
    private int[] ccol = new int[86];
    private float[] calpha = new float[86];
    private byte[] cmat = new byte[86];
    private boolean[] ctop = new boolean[86];
    private int nClip = 0;
    // 그림자(좌대 윗면에 드리운 삼각형·선)
    private float[] hsx = new float[0], hsy = new float[0];
    private boolean[] hvis = new boolean[0];
    private float[] gx0 = new float[0], gy0 = new float[0], gx1 = new float[0], gy1 = new float[0], gw0 = new float[0], gw1 = new float[0];
    private boolean[] gvis = new boolean[0];
    private float[] sx0 = new float[0], sy0 = new float[0], sz0 = new float[0], sw0 = new float[0];
    private float[] sx1 = new float[0], sy1 = new float[0], sz1 = new float[0], sw1 = new float[0];
    private int[] scol = new int[0];
    private float[] salpha = new float[0];
    private boolean[] svis = new boolean[0];
    private float[] dmx = new float[0], dmy = new float[0], dmr = new float[0], ddep = new float[0];
    private float[] drad = new float[0], dlin = new float[0], dalpha = new float[0], dfog = new float[0];
    private boolean[] dvis = new boolean[0];
    // 공 그림자(좌대 위 원), 바닥 캔버스 그림(좌대 윗면에만 칠함)
    private float[] hdx = new float[0], hdy = new float[0], hdr = new float[0];
    private boolean[] hdvis = new boolean[0];
    private float[] esx = new float[0], esy = new float[0];
    private int[] ecol = new int[0];
    private boolean[] evis = new boolean[0];
    private int fogR = 0, fogG = 0, fogB = 0;
    private double shadowK = 0.25;
    private final float[] lc = new float[3];          // 빛 방향(카메라 좌표)

    private int triangles = 0;
    private int nSegAll = 0;
    private final double[] tv = new double[9], tn3 = new double[3], tc3 = new double[3];

    // 이번 장면의 카메라(prepare가 정한다)
    private double ex0, ey0, ez0, x0, x1, x2, y0, y1, y2, z0, z1, z2;

    public ArtRenderer(int w, int h) { this(w, h, 1); }

    public ArtRenderer(int w, int h, int threads) {
        this.w = w;
        this.h = h;
        zb = new float[w * h];
        tmp = new int[w * h];
        mask = new float[w * h];
        mask2 = new float[w * h];
        top = new boolean[w * h];
        pool = threads > 1 ? Executors.newFixedThreadPool(threads, r -> { Thread t = new Thread(r, "art-render"); t.setDaemon(true); return t; }) : null;
        bands = threads > 1 ? threads * 2 : 1;
        bgRow = new int[h];
        blurR = Math.max(1, h / 200);
    }

    public int getW() { return w; }
    public int getH() { return h; }
    /** 마지막 장면에서 그린 삼각형 수 */
    public int getTriangles() { return triangles; }

    private void setup(ArtScene.Scene sc) {
        if (scene == sc) return;
        scene = sc;
        int nt = sc.getNTri(), ns = sc.getNSeg() + ArtMotion.EXTRA_MAX, nd = sc.getNDot();   // 선 = 장면의 선 + 움직임이 그 프레임에 더하는 선(물결·핀)
        tsx = new float[nt * 3]; tsy = new float[nt * 3]; tiz = new float[nt * 3]; tcol = new int[nt]; talpha = new float[nt]; tvis = new byte[nt];
        hsx = new float[nt * 3]; hsy = new float[nt * 3]; hvis = new boolean[nt];
        gx0 = new float[ns]; gy0 = new float[ns]; gx1 = new float[ns]; gy1 = new float[ns]; gw0 = new float[ns]; gw1 = new float[ns]; gvis = new boolean[ns];
        sx0 = new float[ns]; sy0 = new float[ns]; sz0 = new float[ns]; sw0 = new float[ns];
        sx1 = new float[ns]; sy1 = new float[ns]; sz1 = new float[ns]; sw1 = new float[ns];
        scol = new int[ns]; salpha = new float[ns]; svis = new boolean[ns];
        dmx = new float[nd]; dmy = new float[nd]; dmr = new float[nd]; ddep = new float[nd]; drad = new float[nd];
        dlin = new float[nd * 3]; dalpha = new float[nd]; dfog = new float[nd]; dvis = new boolean[nd];
        hdx = new float[nd]; hdy = new float[nd]; hdr = new float[nd]; hdvis = new boolean[nd];
        int ne = sc.getNDecal();
        esx = new float[ne * 3]; esy = new float[ne * 3]; ecol = new int[ne]; evis = new boolean[ne];
        int[] dotRgb = sc.getDotRgb();
        for (int d = 0; d < nd; d++) {
            int c = dotRgb[d];
            dlin[d * 3] = ArtScene.SRGB_TO_LIN[(c >> 16) & 255];
            dlin[d * 3 + 1] = ArtScene.SRGB_TO_LIN[(c >> 8) & 255];
            dlin[d * 3 + 2] = ArtScene.SRGB_TO_LIN[c & 255];
        }
        gAlpha = new float[sc.getGroups().size()];
        Arrays.fill(gAlpha, 1f);
        first = true;
        ArtScene.Palette p = sc.getPalette();
        for (int y = 0; y < h; y++) bgRow[y] = 0xFF000000 | ArtScene.mix(p.getBg(), p.getBg2(), (double) y / Math.max(1, h - 1));
        int fc = ArtScene.mix(p.getBg(), p.getBg2(), 0.5);
        fogR = (fc >> 16) & 255; fogG = (fc >> 8) & 255; fogB = fc & 255;
        shadowK = p.getShadow();
    }

    /** 처음 그리는 것처럼(가림 투명도 상태를 지움) */
    public void reset() { first = true; }

    @Override public void close() { if (pool != null) pool.shutdownNow(); }

    public void render(ArtScene.Scene sc, Cam cam, double time, double dt, Fx fx, int[] out) { render(sc, cam, time, dt, fx, out, null); }

    /**
     * 장면 한 장을 out(ARGB, w*h)에 그린다. time = 초(조각이 도는 각도), dt = 앞 장면과의 시간 차(가림 투명도 변화).
     * mf = 움직임(ArtMotion.update 결과): 있으면 묶음마다 자세·색 물들임을 쓰고 물결 선을 더한다. 없으면 쉬는 자세(조각만 spin으로 돈다)
     */
    public void render(ArtScene.Scene sc, Cam cam, double time, double dt, Fx fx, int[] out, ArtMotion.Frame mf) {
        setup(sc);
        nSegAll = sc.getNSeg() + (mf != null ? mf.getExtraN() : 0);
        prepare(sc, cam, time, dt, fx, mf);
        // 1 좌대 + 그림자 자리 → 2 그림자 가로 흐림 → 3 세로 흐림·좌대 어둡게 → 4 나머지 → 5 가장자리 다듬기
        phase((a, b) -> base(sc, a, b, out));
        phase(this::blurH);
        phase((a, b) -> blurVShade(a, b, out));
        phase((a, b) -> objects(sc, a, b, out));
        System.arraycopy(out, 0, tmp, 0, out.length);
        phase((a, b) -> softenBand(out, a, b));
    }

    private interface Band { void run(int ya, int yb); }

    private void phase(Band f) {
        if (pool == null) { f.run(0, h); return; }
        int step = (h + bands - 1) / bands;
        List<Callable<Object>> tasks = new ArrayList<>();
        for (int k = 0; k < bands; k++) {
            int a = k * step, b = Math.min(h, (k + 1) * step);
            tasks.add(() -> { f.run(a, b); return null; });
        }
        try {
            for (Future<Object> ft : pool.invokeAll(tasks)) ft.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException e) {
            Throwable c = e.getCause();
            if (c instanceof RuntimeException) throw (RuntimeException) c;
            if (c instanceof Error) throw (Error) c;
            throw new IllegalStateException(c);
        }
    }

    // ------------------------------------------------------------------ 준비(한 스레드)
    /** 카메라 좌표로 옮기고 화면에 찍기 전 값: (오른쪽, 위, 앞 깊이) */
    private void proj(double px, double py, double pz, double[] o) {
        double rx = px - ex0, ry = py - ey0, rz = pz - ez0;
        o[0] = rx * x0 + ry * x1 + rz * x2;
        o[1] = rx * y0 + ry * y1 + rz * y2;
        o[2] = -(rx * z0 + ry * z1 + rz * z2);
    }

    private static boolean offscreen(float ax, float bx, float cx, float ay, float by, float cy, int w, int h) {
        return Math.max(ax, Math.max(bx, cx)) < 0 || Math.min(ax, Math.min(bx, cx)) > w || Math.max(ay, Math.max(by, cy)) < 0 || Math.min(ay, Math.min(by, cy)) > h;
    }

    private void prepare(ArtScene.Scene sc, Cam cam, double time, double dt, Fx fx, ArtMotion.Frame mf) {
        double[] eye = cam.eye, tg = cam.target;
        ex0 = eye[0]; ey0 = eye[1]; ez0 = eye[2];
        double zx = eye[0] - tg[0], zy = eye[1] - tg[1], zz = eye[2] - tg[2];
        double zl = Math.max(Math.sqrt(zx * zx + zy * zy + zz * zz), 1e-9);
        z0 = zx / zl; z1 = zy / zl; z2 = zz / zl;
        // x = up × z
        x0 = z2; x1 = 0.0; x2 = -z0;
        double xl = Math.sqrt(x0 * x0 + x2 * x2);
        if (xl < 1e-9) { x0 = 1.0; x1 = 0.0; x2 = 0.0; xl = 1.0; }
        x0 /= xl; x1 /= xl; x2 /= xl;
        y0 = z1 * x2 - z2 * x1; y1 = z2 * x0 - z0 * x2; y2 = z0 * x1 - z1 * x0;
        double f = 1 / Math.tan(Math.toRadians(cam.fovDeg) / 2);
        double S = f * h / 2.0;
        double hw = w / 2.0, hh = h / 2.0;
        double focus = zl;
        double fogNear = focus * 0.85 + 8, fogFar = fogNear + focus * 2.2 + 140, fogMax = 0.7;
        // 빛(위·왼쪽·앞)
        final double L0 = 0.42, L1 = 0.80, L2 = 0.43;
        lc[0] = (float) (L0 * x0 + L1 * x1 + L2 * x2);
        lc[1] = (float) (L0 * y0 + L1 * y1 + L2 * y2);
        lc[2] = (float) (L0 * z0 + L1 * z1 + L2 * z2);
        ArtScene.Palette pal = sc.getPalette();
        float bgLr = ArtScene.SRGB_TO_LIN[(pal.getBg() >> 16) & 255], bgLg = ArtScene.SRGB_TO_LIN[(pal.getBg() >> 8) & 255], bgLb = ArtScene.SRGB_TO_LIN[pal.getBg() & 255];

        // 시선(카메라 → 흰 공): 흰 공 바로 앞 3 만큼은 빼고
        double vlen = zl;
        double vdx = -z0, vdy = -z1, vdz = -z2;
        double vEnd = Math.max(0.0, vlen - 3.0);
        double vg = fx.viewGhost;

        // 묶음 투명도(가림)
        double k = first || dt <= 0 ? 1.0 : 1 - Math.exp(-dt * 7);
        double[] endP = {eye[0] + vdx * vEnd, eye[1] + vdy * vEnd, eye[2] + vdz * vEnd};
        List<ArtScene.Group> groups = sc.getGroups();
        for (int gi = 0; gi < groups.size(); gi++) {
            ArtScene.Group g = groups.get(gi);
            double target = 1.0;
            if (g.getOccluder()) {
                ArtScene.Obb box = g.getBox();
                boolean inside = box != null ? box.contains(eye, 1.2) : dist3(eye, g.getCx(), g.getCy(), g.getCz()) < g.getR() + 1.2;
                boolean blocked = vEnd > 0 && (box != null ? box.hits(eye, endP, 0.4) : segPointDist(eye, endP, g.getCx(), g.getCy(), g.getCz()) < g.getR() * 0.85);
                double ghost = inside ? 0.12 : blocked ? 0.22 : 1.0;
                double amt = inside ? 1.0 : vg;
                target = 1 + (ghost - 1) * amt;
            }
            gAlpha[gi] = (float) (gAlpha[gi] + (target - gAlpha[gi]) * k);
        }
        first = false;

        double[][] cv = new double[3][3];
        ArtMotion.Pose[] poses = mf != null ? mf.getPoses() : null;

        // 삼각형
        double[] P = sc.getTriPos(), N = sc.getTriNrm(), C = sc.getTriCul();
        float[] Lin = sc.getTriLin(), triProg = sc.getTriProg();
        int[] triGrp = sc.getTriGrp();
        byte[] triMat = sc.getTriMat();
        int nTri = sc.getNTri();
        int vis = 0;
        nClip = 0;
        for (int t = 0; t < nTri; t++) {
            tvis[t] = 0;
            int o = t * 9;
            ArtMotion.Pose pose = poses != null ? poses[triGrp[t]] : null;
            // 움직이는 묶음이면 꼭짓점·법선을 자세대로 옮긴다
            if (pose != null) {
                for (int q = 0; q < 3; q++) pose.apply(P[o + q * 3], P[o + q * 3 + 1], P[o + q * 3 + 2], tv, q * 3);
                pose.dir(N[t * 3], N[t * 3 + 1], N[t * 3 + 2], tn3, 0);
                pose.dir(C[t * 3], C[t * 3 + 1], C[t * 3 + 2], tc3, 0);
            } else {
                System.arraycopy(P, o, tv, 0, 9);
                tn3[0] = N[t * 3]; tn3[1] = N[t * 3 + 1]; tn3[2] = N[t * 3 + 2];
                tc3[0] = C[t * 3]; tc3[1] = C[t * 3 + 1]; tc3[2] = C[t * 3 + 2];
            }
            int nearCnt = 0;
            double cxs = 0.0, cys = 0.0, czs = 0.0;
            for (int q = 0; q < 3; q++) {
                double px = tv[q * 3], py = tv[q * 3 + 1], pz = tv[q * 3 + 2];
                proj(px, py, pz, cv[q]);
                if (cv[q][2] <= NEAR) nearCnt++;
                cxs += px - eye[0]; cys += py - eye[1]; czs += pz - eye[2];
            }
            if (nearCnt == 3) continue;
            cxs /= 3; cys /= 3; czs /= 3;                      // 무게중심 - 눈
            double facing = -(tc3[0] * cxs + tc3[1] * cys + tc3[2] * czs);
            if (facing <= 0) continue;
            int mat = triMat[t];
            if (nearCnt == 0) {
                for (int q = 0; q < 3; q++) {
                    tsx[t * 3 + q] = (float) (cv[q][0] * S / cv[q][2] + hw);
                    tsy[t * 3 + q] = (float) (hh - cv[q][1] * S / cv[q][2]);
                    tiz[t * 3 + q] = (float) (1 / cv[q][2]);
                }
                if (offscreen(tsx[t * 3], tsx[t * 3 + 1], tsx[t * 3 + 2], tsy[t * 3], tsy[t * 3 + 1], tsy[t * 3 + 2], w, h)) continue;
            }
            double dist = Math.sqrt(cxs * cxs + cys * cys + czs * czs);
            double a = mat == 2 ? 1.0 : (double) gAlpha[triGrp[t]];
            if (mat != 2 && dist < 4.0) a *= smooth(1.2, 4.0, dist);
            if (mat == 0 && vg > 0 && Math.abs(triProg[t] - fx.inkU) > 0.03) {
                // 흰 공과 멀리 떨어진 튜브 조각이 시선을 막을 때만(튜브 반지름 + 조금)
                double s = cxs * vdx + cys * vdy + czs * vdz;
                if (s > 0 && s < vEnd) {
                    double exx = cxs - vdx * s, eyy = cys - vdy * s, ezz = czs - vdz * s;
                    double d = Math.sqrt(exx * exx + eyy * eyy + ezz * ezz);
                    if (d < 2.0) a *= 1 + (0.2 + 0.8 * smooth(1.0, 2.0, d) - 1) * vg;
                }
            }
            if (a < 0.03) continue;
            // 색(움직이는 묶음은 템포 색으로 물들임)
            double nx = tn3[0], ny = tn3[1], nz = tn3[2];
            double ndl = Math.max(0.0, nx * L0 + ny * L1 + nz * L2);
            double kk = mat == 0 ? 0.40 + 0.66 * ndl + 0.10 * ny : 0.62 + 0.44 * ndl + 0.04 * ny;
            double br = Lin[t * 3], bg = Lin[t * 3 + 1], bb = Lin[t * 3 + 2];
            if (pose != null && pose.getTintAmt() > 0.003) {
                int tc = pose.getTint();
                double k2 = Math.max(0.0, Math.min(1.0, pose.getTintAmt()));
                br += (ArtScene.SRGB_TO_LIN[(tc >> 16) & 255] - br) * k2;
                bg += (ArtScene.SRGB_TO_LIN[(tc >> 8) & 255] - bg) * k2;
                bb += (ArtScene.SRGB_TO_LIN[tc & 255] - bb) * k2;
            }
            double lr = br * kk, lg = bg * kk, lb = bb * kk;
            float prog = triProg[t];
            if (prog >= 0 && fx.inkAmt > 0) {
                double e = smooth(fx.inkU, fx.inkU + 0.004, prog) * fx.inkAmt;
                if (e > 0) {
                    double grey = 0.2126 * lr + 0.7152 * lg + 0.0722 * lb;
                    lr += (grey * 0.3 + bgLr * 0.7 - lr) * e;
                    lg += (grey * 0.3 + bgLg * 0.7 - lg) * e;
                    lb += (grey * 0.3 + bgLb * 0.7 - lb) * e;
                }
            }
            double fog = fogMax * smooth(fogNear, fogFar, dist);
            int col = fogged(toSrgb(lr), toSrgb(lg), toSrgb(lb), fog);
            float alpha = a > 0.985 ? 1f : (float) a;
            boolean isTop = mat == 2 && ny > 0.9;
            if (nearCnt == 0) {
                tcol[t] = col;
                talpha[t] = alpha;
                tvis[t] = (byte) (alpha >= 1f ? 1 : 2);
            } else clipNear(cv, S, hw, hh, col, alpha, mat, isTop);
            vis++;
        }
        triangles = vis;

        // 그림자: 좌대 윗면(y = 0)에 드리운 삼각형
        double[] FL = sc.getTriFloor();
        double[] sp = new double[3];
        double[] fl = new double[6];
        for (int t = 0; t < nTri; t++) {
            hvis[t] = false;
            if (Double.isNaN(FL[t * 6]) || gAlpha[triGrp[t]] < 0.5f) continue;
            ArtMotion.Pose pose = poses != null ? poses[triGrp[t]] : null;
            if (pose != null) {
                // 움직이는 묶음은 옮긴 자리에서 그림자를 다시
                for (int q = 0; q < 3; q++) {
                    pose.apply(P[t * 9 + q * 3], P[t * 9 + q * 3 + 1], P[t * 9 + q * 3 + 2], tv, 0);
                    ArtScene.floorShadow(tv[0], tv[1], tv[2], fl, q * 2);
                }
            } else System.arraycopy(FL, t * 6, fl, 0, 6);
            boolean ok = true;
            for (int q = 0; q < 3; q++) {
                proj(fl[q * 2], 0.0, fl[q * 2 + 1], sp);
                if (sp[2] <= NEAR) { ok = false; break; }
                hsx[t * 3 + q] = (float) (sp[0] * S / sp[2] + hw);
                hsy[t * 3 + q] = (float) (hh - sp[1] * S / sp[2]);
            }
            if (!ok) continue;
            if (offscreen(hsx[t * 3], hsx[t * 3 + 1], hsx[t * 3 + 2], hsy[t * 3], hsy[t * 3 + 1], hsy[t * 3 + 2], w, h)) continue;
            hvis[t] = true;
        }

        // 바닥 캔버스 그림: 좌대 윗면(y = 0)의 납작한 색면. 대기 원근만 받는다
        double[] DC = sc.getDecal();
        int[] decalRgb = sc.getDecalRgb();
        for (int t = 0; t < sc.getNDecal(); t++) {
            evis[t] = false;
            boolean ok = true;
            for (int q = 0; q < 3; q++) {
                proj(DC[t * 6 + q * 2], 0.0, DC[t * 6 + q * 2 + 1], sp);
                if (sp[2] <= NEAR) { ok = false; break; }
                esx[t * 3 + q] = (float) (sp[0] * S / sp[2] + hw);
                esy[t * 3 + q] = (float) (hh - sp[1] * S / sp[2]);
            }
            if (!ok) continue;
            if (offscreen(esx[t * 3], esx[t * 3 + 1], esx[t * 3 + 2], esy[t * 3], esy[t * 3 + 1], esy[t * 3 + 2], w, h)) continue;
            double mx = (DC[t * 6] + DC[t * 6 + 2] + DC[t * 6 + 4]) / 3 - eye[0], mz = (DC[t * 6 + 1] + DC[t * 6 + 3] + DC[t * 6 + 5]) / 3 - eye[2];
            double dist = Math.sqrt(mx * mx + eye[1] * eye[1] + mz * mz);
            int c = decalRgb[t];
            ecol[t] = fogged((c >> 16) & 255, (c >> 8) & 255, c & 255, fogMax * smooth(fogNear, fogFar, dist));
            evis[t] = true;
        }

        // 선(움직이는 묶음은 자세대로, 움직임이 없으면 조각만 spin으로 돌려서) + 그 그림자. sc.nSeg 뒤는 이번 프레임의 물결·핀 선
        double[] SP = sc.getSegPos();
        float[] segW = sc.getSegW(), segA = sc.getSegA();
        int[] segRgb = sc.getSegRgb(), segGrp = sc.getSegGrp();
        boolean[] segCast = sc.getSegCast();
        int nSeg = sc.getNSeg();
        int lastG = -1;
        double cs = 1.0, sn = 0.0, px = 0.0, pz = 0.0;
        ArtMotion.Pose segPose = null;
        double[] fa = new double[2], fb = new double[2];
        double[] e6 = new double[6];
        for (int s = 0; s < nSegAll; s++) {
            svis[s] = false;
            gvis[s] = false;
            boolean extra = s >= nSeg;
            double ax, ay, az, bx, by, bz;
            double wW, baseA;
            int baseRgb;
            boolean cast;
            if (extra) {
                int kx = s - nSeg, o = kx * 6;
                double[] ep = mf.getExtraPos();
                ax = ep[o]; ay = ep[o + 1]; az = ep[o + 2]; bx = ep[o + 3]; by = ep[o + 4]; bz = ep[o + 5];
                wW = mf.getExtraW()[kx];
                baseRgb = mf.getExtraRgb()[kx];
                baseA = mf.getExtraA()[kx];
                cast = false;
            } else {
                int gi = segGrp[s];
                if (gi != lastG) {
                    lastG = gi;
                    ArtScene.Group g = groups.get(gi);
                    segPose = poses != null ? poses[gi] : null;
                    if (mf == null && g.getSpin() != 0.0) { cs = Math.cos(g.getSpin() * time); sn = Math.sin(g.getSpin() * time); }
                    else { cs = 1.0; sn = 0.0; }
                    px = g.getPivotX();
                    pz = g.getPivotZ();
                }
                int o = s * 6;
                ax = SP[o]; ay = SP[o + 1]; az = SP[o + 2]; bx = SP[o + 3]; by = SP[o + 4]; bz = SP[o + 5];
                ArtMotion.Pose sp2 = segPose;
                if (sp2 != null) {
                    sp2.apply(ax, ay, az, e6, 0);
                    sp2.apply(bx, by, bz, e6, 3);
                    ax = e6[0]; ay = e6[1]; az = e6[2]; bx = e6[3]; by = e6[4]; bz = e6[5];
                } else if (sn != 0.0) {
                    double ax2 = px + (ax - px) * cs - (az - pz) * sn;
                    az = pz + (ax - px) * sn + (az - pz) * cs;
                    ax = ax2;
                    double bx2 = px + (bx - px) * cs - (bz - pz) * sn;
                    bz = pz + (bx - px) * sn + (bz - pz) * cs;
                    bx = bx2;
                }
                wW = segW[s];
                baseRgb = segRgb[s];
                baseA = segA[s] * (double) gAlpha[gi];
                cast = segCast[s] && gAlpha[gi] >= 0.5f;
                if (sp2 != null && sp2.getTintAmt() > 0.003) baseRgb = ArtScene.mix(baseRgb, sp2.getTint(), Math.max(0.0, Math.min(1.0, sp2.getTintAmt())));
            }
            if (cast) {
                ArtScene.floorShadow(ax, ay, az, fa, 0);
                ArtScene.floorShadow(bx, by, bz, fb, 0);
                proj(fa[0], 0.0, fa[1], cv[0]);
                proj(fb[0], 0.0, fb[1], cv[1]);
                if (cv[0][2] > NEAR && cv[1][2] > NEAR) {
                    gx0[s] = (float) (cv[0][0] * S / cv[0][2] + hw); gy0[s] = (float) (hh - cv[0][1] * S / cv[0][2]);
                    gx1[s] = (float) (cv[1][0] * S / cv[1][2] + hw); gy1[s] = (float) (hh - cv[1][1] * S / cv[1][2]);
                    gw0[s] = (float) Math.min(20.0, Math.max(0.8, wW * 1.4 * S / cv[0][2]));
                    gw1[s] = (float) Math.min(20.0, Math.max(0.8, wW * 1.4 * S / cv[1][2]));
                    gvis[s] = true;
                }
            }
            // 카메라 좌표
            double arx = ax - eye[0], ary = ay - eye[1], arz = az - eye[2];
            double brx = bx - eye[0], bry = by - eye[1], brz = bz - eye[2];
            double da = -(arx * z0 + ary * z1 + arz * z2), db = -(brx * z0 + bry * z1 + brz * z2);
            if (da <= NEAR && db <= NEAR) continue;
            // 눈에서 선분까지 가장 가까운 거리(코앞의 실은 옅게)
            double ex = brx - arx, ey = bry - ary, ez = brz - arz;
            double el2 = ex * ex + ey * ey + ez * ez;
            double tt = el2 > 1e-12 ? Math.max(0.0, Math.min(1.0, (-arx * ex - ary * ey - arz * ez) / el2)) : 0.0;
            double qx = arx + ex * tt, qy = ary + ey * tt, qz = arz + ez * tt;
            double near = Math.sqrt(qx * qx + qy * qy + qz * qz);
            double a = baseA;
            if (near < 3.0) a *= smooth(0.6, 3.0, near);
            if (a < 0.02) continue;
            if (da <= NEAR) {
                double r = (NEAR + 1e-3 - da) / (db - da);
                arx += (brx - arx) * r; ary += (bry - ary) * r; arz += (brz - arz) * r;
                da = NEAR + 1e-3;
            } else if (db <= NEAR) {
                double r = (NEAR + 1e-3 - db) / (da - db);
                brx += (arx - brx) * r; bry += (ary - bry) * r; brz += (arz - brz) * r;
                db = NEAR + 1e-3;
            }
            sx0[s] = (float) ((arx * x0 + ary * x1 + arz * x2) * S / da + hw); sy0[s] = (float) (hh - (arx * y0 + ary * y1 + arz * y2) * S / da);
            sx1[s] = (float) ((brx * x0 + bry * x1 + brz * x2) * S / db + hw); sy1[s] = (float) (hh - (brx * y0 + bry * y1 + brz * y2) * S / db);
            sz0[s] = (float) (1 / da);
            sz1[s] = (float) (1 / db);
            sw0[s] = (float) Math.min(30.0, Math.max(0.8, wW * S / da));
            sw1[s] = (float) Math.min(30.0, Math.max(0.8, wW * S / db));
            double mxx = (arx + brx) / 2, myy = (ary + bry) / 2, mzz = (arz + brz) / 2;
            double mid = Math.sqrt(mxx * mxx + myy * myy + mzz * mzz);
            int c = baseRgb;
            scol[s] = fogged((c >> 16) & 255, (c >> 8) & 255, c & 255, fogMax * smooth(fogNear, fogFar, mid));
            salpha[s] = (float) a;
            svis[s] = true;
        }

        // 점
        double[] DP = sc.getDotPos();
        float[] dotR = sc.getDotR();
        int[] dotGrp = sc.getDotGrp();
        lastG = -1;
        for (int d = 0; d < sc.getNDot(); d++) {
            dvis[d] = false;
            int gi = dotGrp[d];
            if (gi != lastG) {
                lastG = gi;
                ArtScene.Group g = groups.get(gi);
                segPose = poses != null ? poses[gi] : null;
                if (mf == null && g.getSpin() != 0.0) { cs = Math.cos(g.getSpin() * time); sn = Math.sin(g.getSpin() * time); }
                else { cs = 1.0; sn = 0.0; }
                px = g.getPivotX();
                pz = g.getPivotZ();
            }
            double qx = DP[d * 3], qy = DP[d * 3 + 1], qz = DP[d * 3 + 2];
            ArtMotion.Pose dp2 = segPose;
            if (dp2 != null) { dp2.apply(qx, qy, qz, e6, 0); qx = e6[0]; qy = e6[1]; qz = e6[2]; }
            else if (sn != 0.0) { double q2 = px + (qx - px) * cs - (qz - pz) * sn; qz = pz + (qx - px) * sn + (qz - pz) * cs; qx = q2; }
            // 공의 그림자(좌대 위 둥근 그림자)
            hdvis[d] = false;
            if (qy > 0.6 && gAlpha[gi] >= 0.5f) {
                ArtScene.floorShadow(qx, qy, qz, fa, 0);
                proj(fa[0], 0.0, fa[1], sp);
                if (sp[2] > NEAR) {
                    hdx[d] = (float) (sp[0] * S / sp[2] + hw);
                    hdy[d] = (float) (hh - sp[1] * S / sp[2]);
                    hdr[d] = (float) Math.max(0.8, dotR[d] * S / sp[2]);
                    hdvis[d] = hdx[d] + hdr[d] > 0 && hdx[d] - hdr[d] < w && hdy[d] + hdr[d] > 0 && hdy[d] - hdr[d] < h;
                }
            }
            double rx = qx - eye[0], ry = qy - eye[1], rz = qz - eye[2];
            double r = dotR[d];
            double dep = -(rx * z0 + ry * z1 + rz * z2);
            if (dep <= NEAR + r) continue;
            double dist = Math.sqrt(rx * rx + ry * ry + rz * rz);
            double a = gAlpha[gi];
            if (dist < 4.0) a *= smooth(1.2, 4.0, dist);
            if (a < 0.03) continue;
            dmx[d] = (float) ((rx * x0 + ry * x1 + rz * x2) * S / dep + hw);
            dmy[d] = (float) (hh - (rx * y0 + ry * y1 + rz * y2) * S / dep);
            dmr[d] = (float) Math.max(0.8, r * S / dep);
            ddep[d] = (float) dep;
            drad[d] = (float) r;
            dalpha[d] = (float) a;
            dfog[d] = (float) (fogMax * smooth(fogNear, fogFar, dist));
            dvis[d] = true;
        }
    }

    /** 카메라 바로 앞(가까운 면)에 걸친 삼각형을 잘라 1~2개로 */
    private void clipNear(double[][] cv, double S, double hw, double hh, int col, float alpha, int mat, boolean isTop) {
        List<double[]> poly = new ArrayList<>(4);
        double lim = NEAR + 1e-3;
        for (int i = 0; i < 3; i++) {
            double[] a = cv[i], b = cv[(i + 1) % 3];
            if (a[2] > lim) poly.add(a);
            if ((a[2] > lim) != (b[2] > lim)) {
                double t = (lim - a[2]) / (b[2] - a[2]);
                poly.add(new double[]{a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t});
            }
        }
        if (poly.size() < 3) return;
        for (int k = 1; k < poly.size() - 1; k++) {
            if (nClip * 3 + 3 > csx.length) {
                csx = Arrays.copyOf(csx, csx.length * 2); csy = Arrays.copyOf(csy, csy.length * 2); ciz = Arrays.copyOf(ciz, ciz.length * 2);
                ccol = Arrays.copyOf(ccol, csx.length / 3 + 1); calpha = Arrays.copyOf(calpha, csx.length / 3 + 1);
                cmat = Arrays.copyOf(cmat, csx.length / 3 + 1); ctop = Arrays.copyOf(ctop, csx.length / 3 + 1);
            }
            double[][] tri = {poly.get(0), poly.get(k), poly.get(k + 1)};
            for (int q = 0; q < 3; q++) {
                double[] v = tri[q];
                csx[nClip * 3 + q] = (float) (v[0] * S / v[2] + hw);
                csy[nClip * 3 + q] = (float) (hh - v[1] * S / v[2]);
                ciz[nClip * 3 + q] = (float) (1 / v[2]);
            }
            ccol[nClip] = col; calpha[nClip] = alpha; cmat[nClip] = (byte) mat; ctop[nClip] = isTop;
            nClip++;
        }
    }

    // ------------------------------------------------------------------ 띠마다 그리기
    /** 1: 바탕·좌대(윗면 표시) + 그림자 자리(mask) */
    private void base(ArtScene.Scene sc, int ya, int yb, int[] out) {
        if (ya >= yb) return;
        for (int y = ya; y < yb; y++) {
            Arrays.fill(out, y * w, (y + 1) * w, bgRow[y]);
            Arrays.fill(zb, y * w, (y + 1) * w, 0f);
            Arrays.fill(mask, y * w, (y + 1) * w, 0f);
            Arrays.fill(top, y * w, (y + 1) * w, false);
        }
        byte[] triMat = sc.getTriMat();
        double[] triNrm = sc.getTriNrm();
        for (int t = 0; t < sc.getNTri(); t++) if (tvis[t] != 0 && triMat[t] == 2)
            fillTri(tsx, tsy, tiz, t * 3, tcol[t], 1f, ya, yb, out, triNrm[t * 3 + 1] > 0.9 ? 1 : 0);
        for (int k = 0; k < nClip; k++) if (cmat[k] == 2) fillTri(csx, csy, ciz, k * 3, ccol[k], 1f, ya, yb, out, ctop[k] ? 1 : 0);
        for (int t = 0; t < sc.getNDecal(); t++) if (evis[t]) fillDecal(t, ya, yb, out);
        for (int t = 0; t < sc.getNTri(); t++) if (hvis[t]) maskTri(t, ya, yb);
        for (int d = 0; d < sc.getNDot(); d++) if (hdvis[d]) maskDot(d, ya, yb);
        for (int s = 0; s < nSegAll; s++) if (gvis[s]) maskLine(s, ya, yb);
    }

    /** 2: 그림자 가로 흐림(mask → mask2) */
    private void blurH(int ya, int yb) {
        int r = blurR;
        float inv = 1f / (2 * r + 1);
        for (int y = ya; y < yb; y++) {
            int o = y * w;
            float acc = 0f;
            for (int x = -r; x <= r; x++) acc += mask[o + Math.max(0, Math.min(w - 1, x))];
            for (int x = 0; x < w; x++) {
                mask2[o + x] = acc * inv;
                acc += mask[o + Math.min(w - 1, x + r + 1)] - mask[o + Math.max(0, x - r)];
            }
        }
    }

    /** 3: 그림자 세로 흐림 + 좌대 윗면 어둡게 */
    private void blurVShade(int ya, int yb, int[] out) {
        if (ya >= yb) return;
        int r = blurR;
        float inv = 1f / (2 * r + 1);
        float k = (float) shadowK;
        // 열마다 누적합을 한 줄씩 밀어 세로 흐림(줄 수만큼만 읽는다). 한 줄 전체를 같이 밀어 메모리를 차례로 읽는다
        float[] acc = new float[w];
        for (int d = -r; d <= r; d++) { int o = Math.max(0, Math.min(h - 1, ya + d)) * w; for (int x = 0; x < w; x++) acc[x] += mask2[o + x]; }
        for (int y = ya; y < yb; y++) {
            int o = y * w;
            for (int x = 0; x < w; x++) {
                int i = o + x;
                if (!top[i]) continue;
                float m = acc[x] * inv;
                if (m <= 0.003f) continue;
                float f = 1f - k * m;
                int c = out[i];
                out[i] = 0xFF000000 | (((int) (((c >> 16) & 255) * f)) << 16) | (((int) (((c >> 8) & 255) * f)) << 8) | ((int) ((c & 255) * f));
            }
            int add = Math.max(0, Math.min(h - 1, y + r + 1)) * w, sub = Math.max(0, Math.min(h - 1, y - r)) * w;
            for (int x = 0; x < w; x++) acc[x] += mask2[add + x] - mask2[sub + x];
        }
    }

    /** 4: 좌대 말고 나머지 */
    private void objects(ArtScene.Scene sc, int ya, int yb, int[] out) {
        if (ya >= yb) return;
        byte[] triMat = sc.getTriMat();
        int nTri = sc.getNTri();
        for (int t = 0; t < nTri; t++) if (tvis[t] == 1 && triMat[t] != 2) fillTri(tsx, tsy, tiz, t * 3, tcol[t], 1f, ya, yb, out, -1);
        for (int k = 0; k < nClip; k++) if (cmat[k] != 2 && calpha[k] >= 1f) fillTri(csx, csy, ciz, k * 3, ccol[k], 1f, ya, yb, out, -1);
        for (int d = 0; d < sc.getNDot(); d++) if (dvis[d]) drawDot(d, ya, yb, out);
        for (int s = 0; s < nSegAll; s++) if (svis[s]) drawLine(s, ya, yb, out);
        for (int t = 0; t < nTri; t++) if (tvis[t] == 2) fillTri(tsx, tsy, tiz, t * 3, tcol[t], talpha[t], ya, yb, out, -1);
        for (int k = 0; k < nClip; k++) if (cmat[k] != 2 && calpha[k] < 1f) fillTri(csx, csy, ciz, k * 3, ccol[k], calpha[k], ya, yb, out, -1);
    }

    /** setTop: 1 = 좌대 윗면으로 표시, 0 = 좌대 옆면(표시 지움), -1 = 그대로 */
    private void fillTri(float[] xs, float[] ys, float[] izs, int o, int col, float alpha, int ya, int yb, int[] out, int setTop) {
        double x0 = xs[o], y0 = ys[o], x1 = xs[o + 1], y1 = ys[o + 1], x2 = xs[o + 2], y2 = ys[o + 2];
        double area = (x1 - x0) * (y2 - y0) - (x2 - x0) * (y1 - y0);
        if (Math.abs(area) < 1e-9) return;
        int xa = Math.max(0, (int) Math.floor(Math.min(x0, Math.min(x1, x2)) - 0.5)), xb = Math.min(w - 1, (int) Math.ceil(Math.max(x0, Math.max(x1, x2)) - 0.5));
        int y0i = Math.max(ya, (int) Math.floor(Math.min(y0, Math.min(y1, y2)) - 0.5)), y1i = Math.min(yb - 1, (int) Math.ceil(Math.max(y0, Math.max(y1, y2)) - 0.5));
        if (xa > xb || y0i > y1i) return;
        double A0 = (y1 - y2) / area, B0 = (x2 - x1) / area, C0 = (x1 * y2 - x2 * y1) / area;
        double A1 = (y2 - y0) / area, B1 = (x0 - x2) / area, C1 = (x2 * y0 - x0 * y2) / area;
        double iz0 = izs[o], iz1 = izs[o + 1], iz2 = izs[o + 2];
        boolean blend = alpha < 0.985f;
        int cr = (col >> 16) & 255, cg = (col >> 8) & 255, cb = col & 255;
        int ai = (int) (alpha * 256);
        for (int yy = y0i; yy <= y1i; yy++) {
            double py = yy + 0.5;
            double px0 = xa + 0.5;
            double w0 = A0 * px0 + B0 * py + C0;
            double w1 = A1 * px0 + B1 * py + C1;
            int i = yy * w + xa;
            for (int xx = xa; xx <= xb; xx++) {
                double w2 = 1.0 - w0 - w1;
                if (w0 >= 0 && w1 >= 0 && w2 >= 0) {
                    float zz = (float) (w0 * iz0 + w1 * iz1 + w2 * iz2);
                    if (zz > zb[i]) {
                        if (!blend) {
                            zb[i] = zz;
                            out[i] = col;
                            if (setTop >= 0) top[i] = setTop == 1;
                        } else {
                            int o2 = out[i];
                            int r = ((o2 >> 16) & 255) + (((cr - ((o2 >> 16) & 255)) * ai) >> 8);
                            int g = ((o2 >> 8) & 255) + (((cg - ((o2 >> 8) & 255)) * ai) >> 8);
                            int b = (o2 & 255) + (((cb - (o2 & 255)) * ai) >> 8);
                            out[i] = 0xFF000000 | (r << 16) | (g << 8) | b;
                        }
                    }
                }
                w0 += A0;
                w1 += A1;
                i++;
            }
        }
    }

    /** 바닥 캔버스 그림 한 조각: 좌대 윗면으로 표시된 화소에만 칠한다(구조물 뒤·좌대 밖은 저절로 가려짐) */
    private void fillDecal(int t, int ya, int yb, int[] out) {
        int o = t * 3;
        double x0 = esx[o], y0 = esy[o], x1 = esx[o + 1], y1 = esy[o + 1], x2 = esx[o + 2], y2 = esy[o + 2];
        double area = (x1 - x0) * (y2 - y0) - (x2 - x0) * (y1 - y0);
        if (Math.abs(area) < 1e-9) return;
        int xa = Math.max(0, (int) Math.floor(Math.min(x0, Math.min(x1, x2)) - 0.5)), xb = Math.min(w - 1, (int) Math.ceil(Math.max(x0, Math.max(x1, x2)) - 0.5));
        int y0i = Math.max(ya, (int) Math.floor(Math.min(y0, Math.min(y1, y2)) - 0.5)), y1i = Math.min(yb - 1, (int) Math.ceil(Math.max(y0, Math.max(y1, y2)) - 0.5));
        if (xa > xb || y0i > y1i) return;
        double A0 = (y1 - y2) / area, B0 = (x2 - x1) / area, C0 = (x1 * y2 - x2 * y1) / area;
        double A1 = (y2 - y0) / area, B1 = (x0 - x2) / area, C1 = (x2 * y0 - x0 * y2) / area;
        int col = ecol[t];
        for (int yy = y0i; yy <= y1i; yy++) {
            double py = yy + 0.5;
            double w0 = A0 * (xa + 0.5) + B0 * py + C0;
            double w1 = A1 * (xa + 0.5) + B1 * py + C1;
            int i = yy * w + xa;
            for (int xx = xa; xx <= xb; xx++) {
                if (w0 >= 0 && w1 >= 0 && 1.0 - w0 - w1 >= 0 && top[i]) out[i] = col;
                w0 += A0;
                w1 += A1;
                i++;
            }
        }
    }

    private void maskDot(int d, int ya, int yb) {
        double cx = hdx[d], cy = hdy[d], r = hdr[d];
        int xa = Math.max(0, (int) Math.floor(cx - r - 1)), xb = Math.min(w - 1, (int) Math.ceil(cx + r + 1));
        int y0 = Math.max(ya, (int) Math.floor(cy - r - 1)), y1 = Math.min(yb - 1, (int) Math.ceil(cy + r + 1));
        for (int yy = y0; yy <= y1; yy++) for (int xx = xa; xx <= xb; xx++) {
            double dd = Math.sqrt((xx + 0.5 - cx) * (xx + 0.5 - cx) + (yy + 0.5 - cy) * (yy + 0.5 - cy));
            float cov = (float) Math.max(0.0, Math.min(1.0, r + 0.5 - dd));
            int i = yy * w + xx;
            if (cov > mask[i]) mask[i] = cov;
        }
    }

    private void maskTri(int t, int ya, int yb) {
        int o = t * 3;
        double x0 = hsx[o], y0 = hsy[o], x1 = hsx[o + 1], y1 = hsy[o + 1], x2 = hsx[o + 2], y2 = hsy[o + 2];
        double area = (x1 - x0) * (y2 - y0) - (x2 - x0) * (y1 - y0);
        if (Math.abs(area) < 1e-9) return;
        int xa = Math.max(0, (int) Math.floor(Math.min(x0, Math.min(x1, x2)) - 0.5)), xb = Math.min(w - 1, (int) Math.ceil(Math.max(x0, Math.max(x1, x2)) - 0.5));
        int y0i = Math.max(ya, (int) Math.floor(Math.min(y0, Math.min(y1, y2)) - 0.5)), y1i = Math.min(yb - 1, (int) Math.ceil(Math.max(y0, Math.max(y1, y2)) - 0.5));
        if (xa > xb || y0i > y1i) return;
        double A0 = (y1 - y2) / area, B0 = (x2 - x1) / area, C0 = (x1 * y2 - x2 * y1) / area;
        double A1 = (y2 - y0) / area, B1 = (x0 - x2) / area, C1 = (x2 * y0 - x0 * y2) / area;
        for (int yy = y0i; yy <= y1i; yy++) {
            double py = yy + 0.5;
            double w0 = A0 * (xa + 0.5) + B0 * py + C0;
            double w1 = A1 * (xa + 0.5) + B1 * py + C1;
            int i = yy * w + xa;
            for (int xx = xa; xx <= xb; xx++) {
                if (w0 >= 0 && w1 >= 0 && 1.0 - w0 - w1 >= 0) mask[i] = 1f;
                w0 += A0;
                w1 += A1;
                i++;
            }
        }
    }

    private void maskLine(int s, int ya, int yb) {
        double x0 = gx0[s], y0 = gy0[s], x1 = gx1[s], y1 = gy1[s];
        double hw0 = gw0[s] / 2.0, hw1 = gw1[s] / 2.0;
        double pad = Math.max(hw0, hw1) + 1.5;
        int xs = Math.max(0, (int) Math.floor(Math.min(x0, x1) - pad)), xe = Math.min(w - 1, (int) Math.ceil(Math.max(x0, x1) + pad));
        int ys = Math.max(ya, (int) Math.floor(Math.min(y0, y1) - pad)), ye = Math.min(yb - 1, (int) Math.ceil(Math.max(y0, y1) + pad));
        if (xs > xe || ys > ye) return;
        double dx = x1 - x0, dy = y1 - y0;
        double l2 = dx * dx + dy * dy;
        if (l2 < 0.25) return;
        // 짧은 선분만 화면 상자 안에서 다 훑는다(그림자 선은 대개 짧다). 너무 길면 건너뛴다
        if ((long) (xe - xs + 1) * (ye - ys + 1) > 400_000L) return;
        for (int yy = ys; yy <= ye; yy++) for (int xx = xs; xx <= xe; xx++) {
            double px = xx + 0.5 - x0, py = yy + 0.5 - y0;
            double t = Math.max(0.0, Math.min(1.0, (px * dx + py * dy) / l2));
            double ex = px - dx * t, ey = py - dy * t;
            double d = Math.sqrt(ex * ex + ey * ey);
            double hwv = hw0 + (hw1 - hw0) * t;
            float cov = (float) Math.max(0.0, Math.min(1.0, hwv + 0.5 - d));
            int i = yy * w + xx;
            if (cov > mask[i]) mask[i] = cov;
        }
    }

    private void drawDot(int d, int ya, int yb, int[] out) {
        double mx = dmx[d], my = dmy[d], mr = dmr[d];
        int xa = Math.max(0, (int) Math.floor(mx - mr - 1)), xb = Math.min(w - 1, (int) Math.ceil(mx + mr + 1));
        int y0 = Math.max(ya, (int) Math.floor(my - mr - 1)), y1 = Math.min(yb - 1, (int) Math.ceil(my + mr + 1));
        if (xa > xb || y0 > y1) return;
        double dep = ddep[d], big = drad[d];
        float lr = dlin[d * 3], lg = dlin[d * 3 + 1], lb = dlin[d * 3 + 2];
        double fog = dfog[d];
        float a0 = dalpha[d];
        for (int yy = y0; yy <= y1; yy++) for (int xx = xa; xx <= xb; xx++) {
            double dx = xx + 0.5 - mx, dy = yy + 0.5 - my;
            double q = Math.sqrt(dx * dx + dy * dy);
            double cov = Math.max(0.0, Math.min(1.0, mr - q + 0.5));
            if (cov <= 0) continue;
            double qq = Math.min(1.0, q / mr);
            double nz = Math.sqrt(1 - qq * qq);
            float zz = (float) (1.0 / (dep - big * nz));
            int i = yy * w + xx;
            if (zz <= zb[i]) continue;
            double ndl = Math.max(0.0, (dx / mr) * lc[0] - (dy / mr) * lc[1] + nz * lc[2]);
            double k = 0.5 + 0.6 * ndl;
            int col = fogged(toSrgb(lr * k), toSrgb(lg * k), toSrgb(lb * k), fog);
            double a = cov * a0;
            if (a > 0.985) { out[i] = col; zb[i] = zz; }
            else { out[i] = blendPx(out[i], col, a); if (a > 0.6) zb[i] = zz; }
        }
    }

    /** 굵기가 있는 부드러운 선(긴 축을 따라 한 칸씩) */
    private void drawLine(int s, int ya, int yb, int[] out) {
        double x0 = sx0[s], y0 = sy0[s], x1 = sx1[s], y1 = sy1[s];
        double wa = sw0[s], wb = sw1[s];
        double pad = Math.max(wa, wb) / 2 + 2;
        if (Math.max(y0, y1) + pad < ya || Math.min(y0, y1) - pad > yb || Math.max(x0, x1) + pad < 0 || Math.min(x0, x1) - pad > w) return;
        double dx = x1 - x0, dy = y1 - y0;
        double len = Math.sqrt(dx * dx + dy * dy);
        double za = sz0[s], zbv = sz1[s];
        int col = scol[s];
        double a0 = salpha[s];
        if (len < 0.5) return;
        double ux = dx / len, uy = dy / len;
        if (Math.abs(dx) >= Math.abs(dy)) {
            double cosA = Math.abs(dx) / len;
            int xs = Math.max(0, (int) Math.floor(Math.min(x0, x1) - pad)), xe = Math.min(w - 1, (int) Math.ceil(Math.max(x0, x1) + pad));
            for (int xx = xs; xx <= xe; xx++) {
                double px = xx + 0.5;
                double t = Math.max(0.0, Math.min(1.0, (px - x0) / dx));
                double yc = y0 + dy * t;
                double hw = (wa + (wb - wa) * t) / 2;
                double ext = hw / cosA + 1.5;
                int ys = Math.max(ya, (int) Math.floor(yc - ext)), ye = Math.min(yb - 1, (int) Math.floor(yc + ext));
                if (ys > ye) continue;
                float zz = (float) (za + (zbv - za) * t);
                for (int yy = ys; yy <= ye; yy++) {
                    double rx = px - x0, ry = yy + 0.5 - y0;
                    plot(out, yy * w + xx, Math.abs(-rx * uy + ry * ux), rx * ux + ry * uy, len, hw, zz, col, a0);
                }
            }
        } else {
            double sinA = Math.abs(dy) / len;
            int ys = Math.max(ya, (int) Math.floor(Math.min(y0, y1) - pad)), ye = Math.min(yb - 1, (int) Math.ceil(Math.max(y0, y1) + pad));
            for (int yy = ys; yy <= ye; yy++) {
                double py = yy + 0.5;
                double t = Math.max(0.0, Math.min(1.0, (py - y0) / dy));
                double xc = x0 + dx * t;
                double hw = (wa + (wb - wa) * t) / 2;
                double ext = hw / sinA + 1.5;
                int xs = Math.max(0, (int) Math.floor(xc - ext)), xe = Math.min(w - 1, (int) Math.floor(xc + ext));
                if (xs > xe) continue;
                float zz = (float) (za + (zbv - za) * t);
                for (int xx = xs; xx <= xe; xx++) {
                    double rx = xx + 0.5 - x0, ry = py - y0;
                    plot(out, yy * w + xx, Math.abs(-rx * uy + ry * ux), rx * ux + ry * uy, len, hw, zz, col, a0);
                }
            }
        }
    }

    private void plot(int[] out, int i, double perp, double along, double len, double hw, float zz, int col, double a0) {
        double cov = hw >= 0.5 ? Math.max(0.0, Math.min(1.0, hw + 0.5 - perp)) : Math.max(0.0, Math.min(1.0, 1 - perp)) * hw * 2;
        cov *= Math.max(0.0, Math.min(1.0, along + 0.5)) * Math.max(0.0, Math.min(1.0, len - along + 0.5));
        if (cov <= 0.004) return;
        if (zz < zb[i] * 0.9995f) return;
        double a = cov * a0;
        if (a > 0.985) out[i] = col; else out[i] = blendPx(out[i], col, a);
        if (a > 0.6) zb[i] = Math.max(zb[i], zz);
    }

    // ------------------------------------------------------------------ 가장자리 다듬기(계단 줄이기). tmp = 다듬기 전 그림
    private void softenBand(int[] out, int ya, int yb) {
        int[] src = tmp;
        for (int y = Math.max(1, ya); y < Math.min(h - 1, yb); y++) {
            int i = y * w + 1;
            for (int x = 1; x < w - 1; x++) {
                int c = src[i], n = src[i - w], s = src[i + w], e = src[i + 1], wv = src[i - 1];
                int lc0 = luma(c), ln = luma(n), ls = luma(s), le = luma(e), lw = luma(wv);
                int mx = Math.max(lc0, Math.max(Math.max(ln, ls), Math.max(le, lw))), mn = Math.min(lc0, Math.min(Math.min(ln, ls), Math.min(le, lw)));
                if (mx - mn > 26) {
                    int r = (((c >> 16) & 255) * 4 + ((n >> 16) & 255) + ((s >> 16) & 255) + ((e >> 16) & 255) + ((wv >> 16) & 255)) >> 3;
                    int g = (((c >> 8) & 255) * 4 + ((n >> 8) & 255) + ((s >> 8) & 255) + ((e >> 8) & 255) + ((wv >> 8) & 255)) >> 3;
                    int b = ((c & 255) * 4 + (n & 255) + (s & 255) + (e & 255) + (wv & 255)) >> 3;
                    out[i] = 0xFF000000 | (r << 16) | (g << 8) | b;
                }
                i++;
            }
        }
    }

    private static int luma(int c) { return (((c >> 16) & 255) * 2 + ((c >> 8) & 255) * 5 + (c & 255)) >> 3; }

    private int fogged(int r, int g, int b, double fog) {
        int rr = (int) (r + (fogR - r) * fog), gg = (int) (g + (fogG - g) * fog), bb = (int) (b + (fogB - b) * fog);
        return 0xFF000000 | (rr << 16) | (gg << 8) | bb;
    }

    // ------------------------------------------------------------------ 함께 쓰는 도구
    private static final int[] LIN_TO_SRGB = new int[4097];

    static {
        for (int i = 0; i <= 4096; i++) {
            double c = i / 4096.0;
            LIN_TO_SRGB[i] = Math.max(0, Math.min(255, (int) Math.rint(255 * (c <= 0.0031308 ? c * 12.92 : 1.055 * Math.pow(c, 1 / 2.4) - 0.055))));
        }
    }

    static int toSrgb(double l) { return LIN_TO_SRGB[(int) (Math.max(0.0, Math.min(1.0, l)) * 4096)]; }

    static int toSrgb(float l) { return LIN_TO_SRGB[(int) (Math.max(0f, Math.min(1f, l)) * 4096)]; }

    public static double smooth(double a, double b, double x) {
        double t = Math.max(0.0, Math.min(1.0, (x - a) / (b - a)));
        return t * t * (3 - 2 * t);
    }

    private static double dist3(double[] p, double x, double y, double z) {
        return Math.sqrt((p[0] - x) * (p[0] - x) + (p[1] - y) * (p[1] - y) + (p[2] - z) * (p[2] - z));
    }

    /** 선분 a→b 와 점의 거리 */
    public static double segPointDist(double[] a, double[] b, double x, double y, double z) {
        double ex = b[0] - a[0], ey = b[1] - a[1], ez = b[2] - a[2];
        double l2 = ex * ex + ey * ey + ez * ez;
        double t = l2 > 1e-12 ? Math.max(0.0, Math.min(1.0, ((x - a[0]) * ex + (y - a[1]) * ey + (z - a[2]) * ez) / l2)) : 0.0;
        double qx = a[0] + ex * t - x, qy = a[1] + ey * t - y, qz = a[2] + ez * t - z;
        return Math.sqrt(qx * qx + qy * qy + qz * qz);
    }

    public static int blendPx(int o, int c, double a) {
        int ai = Math.max(0, Math.min(256, (int) (a * 256)));
        int r = ((o >> 16) & 255) + (((((c >> 16) & 255) - ((o >> 16) & 255)) * ai) >> 8);
        int g = ((o >> 8) & 255) + (((((c >> 8) & 255) - ((o >> 8) & 255)) * ai) >> 8);
        int b = (o & 255) + ((((c & 255) - (o & 255)) * ai) >> 8);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /** 글자 그림(ARGB, 알파 포함)을 out의 (ox, oy)에 alpha만큼 얹는다 */
    public static void overlay(int[] out, int w, int h, int[] ov, int ow, int oh, int ox, int oy, double alpha) {
        if (alpha <= 0.004) return;
        for (int y = 0; y < oh; y++) {
            int yy = oy + y;
            if (yy < 0 || yy >= h) continue;
            for (int x = 0; x < ow; x++) {
                int xx = ox + x;
                if (xx < 0 || xx >= w) continue;
                int c = ov[y * ow + x];
                double a = ((c >>> 24) / 255.0) * alpha;
                if (a > 0.004) out[yy * w + xx] = blendPx(out[yy * w + xx], c, a);
            }
        }
    }

    public static void hairline(int[] out, int w, int h, double u, int rgb, double alpha) { hairline(out, w, h, u, rgb, alpha, 2); }

    /** 맨 아래 가는 진행 선 */
    public static void hairline(int[] out, int w, int h, double u, int rgb, double alpha, int thick) {
        if (alpha <= 0.004) return;
        int xe = (int) (w * Math.max(0.0, Math.min(1.0, u)));
        for (int y = h - thick; y < h; y++) for (int x = 0; x < xe; x++) out[y * w + x] = blendPx(out[y * w + x], rgb, alpha);
    }
}
