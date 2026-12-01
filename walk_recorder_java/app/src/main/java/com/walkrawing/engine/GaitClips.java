package com.walkrawing.engine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import kotlin.Pair;
import kotlin.jvm.functions.Function0;

/**
 * 걸음 조각의 재료: 걸음 1~2초(한 보폭 = 두 걸음, 짧으면 네 걸음) 동안의 가속도가 그리는 3D 궤적.
 * 가속도 (x, y, z)를 점으로 찍어 이으면 한 보폭마다 고리 모양이 된다(사람마다·순간마다 모양이 다르다).
 * 중심을 빼고, 가장 크게 흔들린 축을 위로 세우고(주성분), 가장 먼 점이 1이 되게 맞춘다. ArtScene이 이것으로 매듭·실 조각·쌓은 기둥을 만든다.
 */
public final class GaitClips {
    private GaitClips() {}

    public static final int POINTS = 72;

    /** 걸음 시각(초) → 1~2초 창 후보 [t0, t1] */
    public static List<double[]> windows(double[] stepT) {
        List<double[]> out = new ArrayList<>();
        int i = 0;
        while (i + 2 < stepT.length) {
            double d2 = stepT[i + 2] - stepT[i];
            if (d2 >= 1.0 && d2 <= 2.0) { out.add(new double[]{stepT[i], stepT[i + 2]}); i += 2; }
            else if (d2 < 1.0 && i + 4 < stepT.length && stepT[i + 4] - stepT[i] >= 1.0 && stepT[i + 4] - stepT[i] <= 2.0) {
                out.add(new double[]{stepT[i], stepT[i + 4]});
                i += 4;
            } else i++;
        }
        return out;
    }

    private static int clampI(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    /** 고른 창의 가속도 → (정규화한 점 POINTS개, 흔들림 RMS). 표본이 모자라거나 거의 안 흔들렸으면 null */
    public static Pair<double[][], Double> shape(double[] t, double[] x, double[] y, double[] z, double t0, double t1) {
        int lo = Arrays.binarySearch(t, t0);
        if (lo < 0) lo = -lo - 1;
        int hi = Arrays.binarySearch(t, t1);
        if (hi < 0) hi = -hi - 2;
        lo = clampI(lo, 0, t.length - 1);
        hi = clampI(hi, 0, t.length - 1);
        int m = hi - lo + 1;
        if (m < 16) return null;
        double dt = (t[hi] - t[lo]) / (m - 1);
        int k = Math.max(1, (int) Math.round(0.03 / Math.max(dt, 1e-4)));      // 약 0.06초 이동평균(잔떨림만 지운다)
        double[][] raw = new double[m][];
        for (int i = 0; i < m; i++) raw[i] = new double[]{x[lo + i], y[lo + i], z[lo + i]};
        double[][] sm = new double[m][3];
        for (int i = 0; i < m; i++) {
            int a = Math.max(0, i - k), b = Math.min(m - 1, i + k);
            for (int d = 0; d < 3; d++) {
                double s = 0.0;
                for (int j = a; j <= b; j++) s += raw[j][d];
                sm[i][d] = s / (b - a + 1);
            }
        }
        double[] mean = new double[3];
        for (int d = 0; d < 3; d++) { double s = 0.0; for (double[] p : sm) s += p[d]; mean[d] = s / m; }
        for (double[] p : sm) for (int d = 0; d < 3; d++) p[d] -= mean[d];
        double e2 = 0.0;
        for (double[] p : sm) e2 += p[0] * p[0] + p[1] * p[1] + p[2] * p[2];
        double energy = Math.sqrt(e2 / m);
        if (energy < 0.05) return null;
        // 주성분: 가장 크게 흔들린 축 → 위(Y), 둘째 → X, 셋째 → Z
        double[][] cov = new double[3][3];
        for (int a = 0; a < 3; a++) for (int b = 0; b < 3; b++) { double s = 0.0; for (double[] p : sm) s += p[a] * p[b]; cov[a][b] = s / m; }
        Pair<double[], double[][]> ev = eigen3(cov);
        double[] vals = ev.getFirst();
        double[][] vecs = ev.getSecond();
        Integer[] order = {0, 1, 2};
        Arrays.sort(order, (p, q) -> Double.compare(vals[q], vals[p]));        // 큰 것부터(같으면 앞 번호 먼저)
        double[] ey = vecs[order[0]], ex = vecs[order[1]], ez = vecs[order[2]];
        double[][] rot = new double[m][];
        for (int i = 0; i < m; i++) { double[] p = sm[i]; rot[i] = new double[]{dot(p, ex), dot(p, ey), dot(p, ez)}; }
        double r = 0.0;
        for (double[] p : rot) r = Math.max(r, Math.sqrt(p[0] * p[0] + p[1] * p[1] + p[2] * p[2]));
        if (r < 1e-9) return null;
        double[] ts = Arrays.copyOfRange(t, lo, lo + m);
        double[][] out = new double[POINTS][];
        for (int q = 0; q < POINTS; q++) {
            double tq = ts[0] + (ts[m - 1] - ts[0]) * q / (POINTS - 1);
            int j = Arrays.binarySearch(ts, tq);
            if (j < 0) j = -j - 2;
            j = clampI(j, 0, m - 2);
            double f = Math.max(0.0, Math.min(1.0, (tq - ts[j]) / Math.max(ts[j + 1] - ts[j], 1e-9)));
            out[q] = new double[3];
            for (int d = 0; d < 3; d++) out[q][d] = (rot[j][d] + (rot[j + 1][d] - rot[j][d]) * f) / r;
        }
        return new Pair<>(out, energy);
    }

    private static double dot(double[] a, double[] b) { return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]; }

    /** 3×3 대칭 행렬의 고윳값·고유벡터(야코비 회전). 둘째 값의 j번째 줄 = j번째 고유벡터 */
    public static Pair<double[], double[][]> eigen3(double[][] a0) {
        double[][] a = {a0[0].clone(), a0[1].clone(), a0[2].clone()};
        double[][] v = {{1, 0, 0}, {0, 1, 0}, {0, 0, 1}};
        for (int it = 0; it < 50; it++) {
            int p = 0, q = 1;
            double big = Math.abs(a[0][1]);
            if (Math.abs(a[0][2]) > big) { p = 0; q = 2; big = Math.abs(a[0][2]); }
            if (Math.abs(a[1][2]) > big) { p = 1; q = 2; big = Math.abs(a[1][2]); }
            if (big < 1e-14) continue;
            double th = 0.5 * Math.atan2(2 * a[p][q], a[q][q] - a[p][p]);
            double c = Math.cos(th), s = Math.sin(th);
            for (int k = 0; k < 3; k++) { double akp = a[k][p], akq = a[k][q]; a[k][p] = c * akp - s * akq; a[k][q] = s * akp + c * akq; }
            for (int k = 0; k < 3; k++) { double apk = a[p][k], aqk = a[q][k]; a[p][k] = c * apk - s * aqk; a[q][k] = s * apk + c * aqk; }
            for (int k = 0; k < 3; k++) { double vkp = v[k][p], vkq = v[k][q]; v[k][p] = c * vkp - s * vkq; v[k][q] = s * vkp + c * vkq; }
        }
        // v의 열이 고유벡터
        double[][] vecs = new double[3][3];
        for (int j = 0; j < 3; j++) for (int i = 0; i < 3; i++) vecs[j][i] = v[i][j];
        return new Pair<>(new double[]{a[0][0], a[1][1], a[2][2]}, vecs);
    }

    public static List<ArtScene.Clip> forDay(List<Pair<RecordingReader.Loaded, List<Walk3D.PathPoint>>> recs, int count) { return forDay(recs, count, 4.0); }

    /**
     * 하루 기록들 → 걸음 조각 재료 count개. recs = (불러온 기록, 그 기록의 GPS 경로)를 Walk3D.mergeDay에 넣는 순서 그대로.
     * 시간은 Analysis.analyze와 같은 기준(align)으로 맞춰, 조각이 걸음 경로의 그 순간(u) 옆에 놓이게 한다.
     */
    public static List<ArtScene.Clip> forDay(List<Pair<RecordingReader.Loaded, List<Walk3D.PathPoint>>> recs, int count, double gapSec) {
        List<Pair<Function0<RecordingReader.Loaded>, List<Walk3D.PathPoint>>> lazy = new ArrayList<>();
        for (Pair<RecordingReader.Loaded, List<Walk3D.PathPoint>> p : recs) {
            RecordingReader.Loaded l = p.getFirst();
            lazy.add(new Pair<>(() -> l, p.getSecond()));
        }
        return forDayLazy(lazy, count, gapSec);
    }

    private static final class Acc {
        final double[] t, x, y, z, steps;
        Acc(double[] t, double[] x, double[] y, double[] z, double[] steps) { this.t = t; this.x = x; this.y = y; this.z = z; this.steps = steps; }
    }

    private static Acc accOf(RecordingReader.Loaded rec) {
        List<Frame> present = new ArrayList<>();
        present.add(rec.getAcc());
        if (rec.getLoc() != null && rec.getLoc().getN() > 0) present.add(rec.getLoc());
        if (rec.getGrav() != null && rec.getGrav().getN() > 0) present.add(rec.getGrav());
        if (rec.getPed() != null && rec.getPed().getN() > 0) present.add(rec.getPed());
        List<Frame> aligned = RecordingReader.align(present).getFrames();
        Frame acc = aligned.get(0);
        Frame grav = null;
        if (rec.getGrav() != null) {
            int i = present.indexOf(rec.getGrav());
            if (i >= 0 && i < aligned.size()) grav = aligned.get(i);
        }
        return new Acc(acc.getT(), acc.get("x"), acc.get("y"), acc.get("z"), Analysis.detectSteps(acc, grav).getSteps().getT());
    }

    private static final class Cand {
        final double u;
        final int rec;
        final double[] w;
        Cand(double u, int rec, double[] w) { this.u = u; this.rec = rec; this.w = w; }
    }

    public static List<ArtScene.Clip> forDayLazy(List<Pair<Function0<RecordingReader.Loaded>, List<Walk3D.PathPoint>>> recs, int count) {
        return forDayLazy(recs, count, 4.0);
    }

    /**
     * 메모리를 아끼는 판: 기록을 한 번에 다 열어 두지 않고, 하나씩 열어 쓰고 바로 놓는다.
     *  1) 기록마다 열어 걸음을 찾고 1~2초 창 후보만 남긴다(가속도 원본은 놓음)
     *  2) 걸음 전체에 고르게 고른 창(+ 못 쓰면 대신할 옆 창들)이 든 기록만 다시 열어 모양을 뽑는다
     * load가 null을 돌려주거나 실패한 기록은 건너뛴다(진행도 계산은 경로로 하므로 다른 기록의 자리는 맞다).
     */
    public static List<ArtScene.Clip> forDayLazy(List<Pair<Function0<RecordingReader.Loaded>, List<Walk3D.PathPoint>>> recs, int count, double gapSec) {
        List<Pair<Function0<RecordingReader.Loaded>, List<Walk3D.PathPoint>>> use = new ArrayList<>();
        for (Pair<Function0<RecordingReader.Loaded>, List<Walk3D.PathPoint>> p : recs) if (p.getSecond().size() >= 2) use.add(p);
        double[] offsets = new double[use.size()], t0s = new double[use.size()];
        double offset = 0.0, lastMs = 0.0;
        for (int k = 0; k < use.size(); k++) {
            List<Walk3D.PathPoint> s = new ArrayList<>(use.get(k).getSecond());
            s.sort((a, b) -> Double.compare(a.getTMs(), b.getTMs()));
            double first = s.get(0).getTMs(), last = s.get(s.size() - 1).getTMs();
            offsets[k] = offset;
            t0s[k] = first;
            lastMs = offset + (last - first);
            offset += last - first + gapSec * 1000;
        }
        if (lastMs <= 0) return new ArrayList<>();
        // 1) 후보
        List<Cand> cands = new ArrayList<>();
        for (int k = 0; k < use.size(); k++) {
            try {
                RecordingReader.Loaded rec = use.get(k).getFirst().invoke();
                if (rec != null) {
                    Acc a = accOf(rec);
                    for (double[] w : windows(a.steps)) {
                        double u = (offsets[k] + ((w[0] + w[1]) / 2 * 1000 - t0s[k])) / lastMs;
                        if (u >= 0.02 && u <= 0.98) cands.add(new Cand(u, k, w));
                    }
                }
            } catch (Throwable ignored) {             // runCatching처럼 메모리 부족도 건너뛴다
            }
            System.gc();
        }
        if (cands.isEmpty()) return new ArrayList<>();
        List<Cand> sorted = new ArrayList<>(cands);
        sorted.sort((a, b) -> Double.compare(a.u, b.u));
        List<Pair<Double, Cand>> keyed = new ArrayList<>();
        for (Cand c : sorted) keyed.add(new Pair<>(c.u, c));
        List<List<Cand>> picks = new ArrayList<>();
        for (Pair<Double, Cand> pc : spread(keyed, count)) {
            int i = sorted.indexOf(pc.getSecond());
            picks.add(sorted.subList(i, Math.min(sorted.size(), i + 12)));
        }
        // 2) 고른 창이 든 기록만 다시 열어 모양 뽑기
        Map<Cand, Pair<double[][], Double>> shapes = new HashMap<>();
        TreeSet<Integer> recIdx = new TreeSet<>();
        for (List<Cand> alts : picks) for (Cand c : alts) recIdx.add(c.rec);
        for (int k : recIdx) {
            try {
                RecordingReader.Loaded rec = use.get(k).getFirst().invoke();
                if (rec != null) {
                    Acc a = accOf(rec);
                    for (List<Cand> alts : picks) for (Cand c : alts)
                        if (c.rec == k && !shapes.containsKey(c)) shapes.put(c, shape(a.t, a.x, a.y, a.z, c.w[0], c.w[1]));
                }
            } catch (Throwable ignored) {             // runCatching처럼 메모리 부족도 건너뛴다
            }
            System.gc();
        }
        List<ArtScene.Clip> out = new ArrayList<>();
        Set<Double> seen = new HashSet<>();
        for (List<Cand> alts : picks) {
            Cand c = null;
            for (Cand a : alts) if (shapes.get(a) != null) { c = a; break; }
            if (c == null) continue;
            Pair<double[][], Double> sh = shapes.get(c);
            if (seen.add(c.u)) out.add(new ArtScene.Clip(c.u, c.w[1] - c.w[0], sh.getSecond(), sh.getFirst()));
        }
        return out;
    }

    /** 후보(진행도 u, 창) 중 count개를 걸음 전체에 고르게(진행도 분위수) 고른다 */
    public static <T> List<Pair<Double, T>> spread(List<Pair<Double, T>> cands, int count) {
        List<Pair<Double, T>> out = new ArrayList<>();
        if (cands.isEmpty() || count <= 0) return out;
        List<Pair<Double, T>> s = new ArrayList<>(cands);
        s.sort((a, b) -> Double.compare(a.getFirst(), b.getFirst()));
        for (int k = 0; k < count; k++) {
            double want = (k + 0.5) / count;
            Pair<Double, T> best = s.get(0);
            double bd = Math.abs(best.getFirst() - want);
            for (Pair<Double, T> c : s) { double d = Math.abs(c.getFirst() - want); if (d < bd) { bd = d; best = c; } }
            boolean dup = false;
            for (Pair<Double, T> o : out) if (o == best) { dup = true; break; }
            if (!dup) out.add(best);
        }
        return out;
    }
}
