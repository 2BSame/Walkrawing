package com.walkrawing.engine;

import java.io.File;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 걸음 분석: walkmusic의 steps.py · segments.py · summary.py와 period_music/collect.analyze의 순서.
 * 기록 zip → 걸음(시각·세기·간격·케이던스) → GPS 정리 → 구간 경계(멈춤·모퉁이) → 구간 표 + 하루 요약·성격 점수.
 * 숫자는 Config(music/walkmusic/config.py와 같음).
 */
public final class Analysis {
    private Analysis() {}

    /** 걸음 감지 결과: 걸음, 고른 시각 축(tu), 필터 신호(smooth), 감지 정보 */
    public static final class StepResult {
        private final Steps steps;
        private final double[] tu, smooth;
        private final StepInfo info;

        StepResult(Steps steps, double[] tu, double[] smooth, StepInfo info) {
            this.steps = steps; this.tu = tu; this.smooth = smooth; this.info = info;
        }

        public Steps getSteps() { return steps; }
        public double[] getTu() { return tu; }
        public double[] getSmooth() { return smooth; }
        public StepInfo getInfo() { return info; }
    }

    /** 구간 나누기 결과: 경계(초), 멈춤 {시작, 끝}, 모퉁이 */
    public static final class Segmentation {
        final List<Double> bounds;
        final List<double[]> stops;
        final List<Turn> turns;

        Segmentation(List<Double> bounds, List<double[]> stops, List<Turn> turns) {
            this.bounds = bounds; this.stops = stops; this.turns = turns;
        }

        public List<Double> getBounds() { return bounds; }
        public List<double[]> getStops() { return stops; }
        public List<Turn> getTurns() { return turns; }
    }

    /** 요약 결과: 구간 표, 하루 요약 */
    public static final class Summary {
        final List<SegRow> rows;
        final Day day;

        Summary(List<SegRow> rows, Day day) { this.rows = rows; this.day = day; }

        public List<SegRow> getRows() { return rows; }
        public Day getDay() { return day; }
    }

    /** collect.analyze와 같은 순서. 걸음이 10개 미만이면 구간·요약 없이 돌려준다. */
    public static WalkAnalysis analyze(File file) { return analyze(RecordingReader.load(file)); }

    public static WalkAnalysis analyze(RecordingReader.Loaded rec) {
        List<Frame> present = new ArrayList<>();
        present.add(rec.getAcc());
        if (rec.getLoc() != null && rec.getLoc().getN() > 0) present.add(rec.getLoc());
        if (rec.getGrav() != null && rec.getGrav().getN() > 0) present.add(rec.getGrav());
        if (rec.getPed() != null && rec.getPed().getN() > 0) present.add(rec.getPed());
        RecordingReader.Aligned al = RecordingReader.align(present);
        List<Frame> aligned = al.getFrames();
        Double origin = al.getOrigin();
        Frame acc = aligned.get(0);
        Frame loc = pickAligned(rec.getLoc(), present, aligned);
        Frame grav = pickAligned(rec.getGrav(), present, aligned);
        Integer startHour = origin != null
            ? Instant.ofEpochMilli((long) (origin * 1000)).atOffset(ZoneOffset.ofHours(Config.UTC_OFFSET_HOURS)).getHour() : null;
        String start = origin != null
            ? DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").format(Instant.ofEpochSecond((long) Math.floor(origin)).atOffset(ZoneOffset.ofHours(Config.UTC_OFFSET_HOURS)))
            : null;
        StepResult sr = detectSteps(acc, grav);
        Steps steps = sr.steps;
        double tStart = sr.tu[0], tEnd = sr.tu[sr.tu.length - 1];
        if (steps.getSize() < 10) {
            return new WalkAnalysis(rec.getLabel(), origin, startHour, start, sr.info, tStart, tEnd, steps, null,
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), null, sr.smooth);
        }
        Gps gps = cleanGps(loc, steps);
        Segmentation sg = segment(steps, gps, tStart, tEnd);
        Summary sum = buildSummaries(steps, gps, sg.bounds, sg.stops, startHour);
        return new WalkAnalysis(rec.getLabel(), origin, startHour, start, sr.info, tStart, tEnd, steps, gps,
            sg.bounds, sg.stops, sg.turns, sum.rows, sum.day, sr.smooth);
    }

    private static Frame pickAligned(Frame f, List<Frame> present, List<Frame> aligned) {
        if (f == null) return null;
        int i = present.indexOf(f);
        return i >= 0 && i < aligned.size() ? aligned.get(i) : null;
    }

    // ---------------------------------------------------------------- 걸음 감지(steps.py)
    public static StepResult detectSteps(Frame acc, Frame grav) {
        double[] t = acc.getT();
        if (t.length < 200) throw new IllegalArgumentException("가속도 행이 " + t.length + "개뿐이라 걸음을 찾을 수 없습니다.");
        double[] dt = new double[t.length - 1];
        for (int i = 0; i < dt.length; i++) dt[i] = t[i + 1] - t[i];
        double fsRaw = 1.0 / Signal.median(dt);
        double fs = clamp(Math.rint(fsRaw), 20.0, 200.0);              // 파이썬 round(): 동점은 짝수
        int n = Signal.arangeCount(t[0], t[t.length - 1], 1.0 / fs);
        double[] tu = Signal.arange(t[0], 1.0 / fs, n);
        List<double[]> cols = Arrays.asList(Signal.interp(tu, t, acc.get("x")), Signal.interp(tu, t, acc.get("y")), Signal.interp(tu, t, acc.get("z")));
        String[] mode = new String[1];
        double[] v = verticalSignal(tu, cols, fs, grav, mode);
        double[] smooth = Signal.butterFilter(v, fs, Config.HIGHPASS_HZ, Config.LOWPASS_HZ);
        double prom = Math.max(Config.PROMINENCE_RATIO * Signal.std(smooth), Config.MIN_PROMINENCE);
        int[] peaks = Signal.findPeaks(smooth, Math.max(1, (int) (fs * Config.MIN_STEP_GAP_SEC)), prom);
        List<Integer> pk = new ArrayList<>();
        for (int p : peaks) if (p > 0 && p < smooth.length - 1) pk.add(p);
        double[] stepT = new double[pk.size()];
        double[] amp = new double[pk.size()];
        for (int i = 0; i < pk.size(); i++) {
            int p = pk.get(i);
            double y0 = smooth[p - 1], y1 = smooth[p], y2 = smooth[p + 1];
            double den = y0 - 2 * y1 + y2;
            double off = Math.abs(den) > 1e-12 ? 0.5 * (y0 - y2) / (den == 0.0 ? 1.0 : den) : 0.0;
            off = clamp(off, -0.5, 0.5);
            stepT[i] = tu[p] + off / fs;
            amp[i] = y1 - 0.25 * (y0 - y2) * off;
        }
        int removed = 0;
        if (stepT.length >= 3) {                                     // 외딴 피크 제거
            boolean[] keep = new boolean[stepT.length];
            int kept = 0;
            for (int i = 0; i < stepT.length; i++) {
                double gp = i == 0 ? Double.POSITIVE_INFINITY : stepT[i] - stepT[i - 1];
                double gn = i == stepT.length - 1 ? Double.POSITIVE_INFINITY : stepT[i + 1] - stepT[i];
                keep[i] = Math.min(gp, gn) <= Config.ISOLATED_STEP_SEC;
                if (keep[i]) kept++;
            }
            removed = stepT.length - kept;
            double[] st2 = new double[kept], am2 = new double[kept];
            int j = 0;
            for (int i = 0; i < stepT.length; i++) if (keep[i]) { st2[j] = stepT[i]; am2[j] = amp[i]; j++; }
            stepT = st2;
            amp = am2;
        }
        double[] interval = new double[stepT.length];
        double[] cadence = new double[stepT.length];
        for (int i = 0; i < stepT.length; i++) {
            interval[i] = i == 0 ? Double.NaN : stepT[i] - stepT[i - 1];
            double c = 60.0 / interval[i];
            cadence[i] = (c >= Config.CADENCE_LO && c <= Config.CADENCE_HI) ? c : Double.NaN;
        }
        StepInfo info = new StepInfo(Signal.pyRound(fsRaw, 2), fs, mode[0], Signal.pyRound(prom, 3), removed);
        return new StepResult(new Steps(stepT, amp, interval, cadence), tu, smooth, info);
    }

    private static double clamp(double x, double lo, double hi) { return Math.max(lo, Math.min(hi, x)); }

    /** 수직 성분과 그 방식(mode[0]에 넣음) */
    private static double[] verticalSignal(double[] t, List<double[]> xyz, double fs, Frame grav, String[] mode) {
        int n = t.length;
        double[] x = xyz.get(0), y = xyz.get(1), z = xyz.get(2);
        double[] mag = new double[n];
        for (int i = 0; i < n; i++) mag[i] = Math.sqrt(x[i] * x[i] + y[i] * y[i] + z[i] * z[i]);
        double[] out = new double[n];
        if (Signal.median(mag) > 5.0) {                            // 중력 포함: 저역 필터로 중력 방향 → 수직 성분
            double[] gx = Signal.butterFilter(x, fs, null, Config.GRAVITY_LOWPASS_HZ);
            double[] gy = Signal.butterFilter(y, fs, null, Config.GRAVITY_LOWPASS_HZ);
            double[] gz = Signal.butterFilter(z, fs, null, Config.GRAVITY_LOWPASS_HZ);
            for (int i = 0; i < n; i++) {
                double gn = Math.max(Math.sqrt(gx[i] * gx[i] + gy[i] * gy[i] + gz[i] * gz[i]), 1e-9);
                out[i] = (x[i] - gx[i]) * (gx[i] / gn) + (y[i] - gy[i]) * (gy[i] / gn) + (z[i] - gz[i]) * (gz[i] / gn);
            }
            mode[0] = "total";
            return out;
        }
        if (grav != null && grav.getT().length > 10) {             // 중력 제외 + Gravity.csv
            double[] gx = Signal.interp(t, grav.getT(), grav.get("x"));
            double[] gy = Signal.interp(t, grav.getT(), grav.get("y"));
            double[] gz = Signal.interp(t, grav.getT(), grav.get("z"));
            for (int i = 0; i < n; i++) {
                double gn = Math.max(Math.sqrt(gx[i] * gx[i] + gy[i] * gy[i] + gz[i] * gz[i]), 1e-9);
                out[i] = x[i] * (gx[i] / gn) + y[i] * (gy[i] / gn) + z[i] * (gz[i] / gn);
            }
            mode[0] = "linear+gravity";
            return out;
        }
        mode[0] = "linear-pca";
        return pcaProjection(xyz, fs, Config.PCA_WINDOW_SEC);
    }

    /**
     * 중력 정보가 없을 때: 창마다 가장 크게 흔들리는 축(공분산의 첫 고유벡터)에 투영.
     * 파이썬(np.linalg.svd)은 축의 부호를 LAPACK이 정해서 첫 창의 부호를 똑같이 맞출 수 없다.
     * 그래서 첫 축은 '가장 큰 성분이 양수'로 정한다(그 뒤 창은 파이썬처럼 앞 창과 같은 쪽).
     * 실제 기록(TotalAcceleration 있음)은 이 길로 오지 않는다.
     */
    private static double[] pcaProjection(List<double[]> xyz, double fs, double winSec) {
        int n = xyz.get(0).length;
        int w = Math.max((int) (winSec * fs), 20);
        double[] out = new double[n];
        double[] prev = null;
        int s = 0;
        while (s < n) {
            int e = Math.min(n, s + w);
            double[] m = new double[3];
            for (int c = 0; c < 3; c++) m[c] = Signal.mean(Arrays.copyOfRange(xyz.get(c), s, e));
            double[] ax = e - s >= 5 ? topEigen(xyz, s, e, m) : (prev != null ? prev : new double[]{0.0, 0.0, 1.0});
            if (prev == null && e - s >= 5) {
                int k = 0;
                for (int i = 1; i < 3; i++) if (Math.abs(ax[i]) > Math.abs(ax[k])) k = i;
                if (ax[k] < 0) ax = new double[]{-ax[0], -ax[1], -ax[2]};
            }
            if (prev != null && ax[0] * prev[0] + ax[1] * prev[1] + ax[2] * prev[2] < 0) ax = new double[]{-ax[0], -ax[1], -ax[2]};
            for (int i = s; i < e; i++) out[i] = (xyz.get(0)[i] - m[0]) * ax[0] + (xyz.get(1)[i] - m[1]) * ax[1] + (xyz.get(2)[i] - m[2]) * ax[2];
            prev = ax;
            s += w;
        }
        return out;
    }

    /** 3×3 공분산의 가장 큰 고유값의 벡터(야코비 회전) */
    private static double[] topEigen(List<double[]> xyz, int s, int e, double[] m) {
        double[][] c = new double[3][3];
        for (int i = s; i < e; i++) for (int a = 0; a < 3; a++) for (int b = 0; b < 3; b++) c[a][b] += (xyz.get(a)[i] - m[a]) * (xyz.get(b)[i] - m[b]);
        double[][] v = {{1, 0, 0}, {0, 1, 0}, {0, 0, 1}};
        for (int it = 0; it < 50; it++) {
            int p = 0, q = 1;
            for (int a = 0; a < 3; a++) for (int b = a + 1; b < 3; b++) if (Math.abs(c[a][b]) > Math.abs(c[p][q])) { p = a; q = b; }
            if (Math.abs(c[p][q]) < 1e-15) continue;
            double th = 0.5 * Math.atan2(2 * c[p][q], c[q][q] - c[p][p]);
            double cs = Math.cos(th), sn = Math.sin(th);
            for (int k = 0; k < 3; k++) { double a = c[k][p], b = c[k][q]; c[k][p] = cs * a - sn * b; c[k][q] = sn * a + cs * b; }
            for (int k = 0; k < 3; k++) { double a = c[p][k], b = c[q][k]; c[p][k] = cs * a - sn * b; c[q][k] = sn * a + cs * b; }
            for (int k = 0; k < 3; k++) { double a = v[k][p], b = v[k][q]; v[k][p] = cs * a - sn * b; v[k][q] = sn * a + cs * b; }
        }
        int top = 0;
        for (int i = 1; i < 3; i++) if (c[i][i] > c[top][top]) top = i;
        return new double[]{v[0][top], v[1][top], v[2][top]};
    }

    // ---------------------------------------------------------------- GPS 정리(segments.py clean_gps)
    private static double rad(double d) { return d * Math.PI / 180.0; }

    public static double haversine(double lat1, double lon1, double lat2, double lon2) {
        double p1 = rad(lat1), p2 = rad(lat2);
        double dphi = p2 - p1, dl = rad(lon2 - lon1);
        double s1 = Math.sin(dphi / 2), s2 = Math.sin(dl / 2);
        double a = s1 * s1 + Math.cos(p1) * Math.cos(p2) * (s2 * s2);
        return 2 * 6371000.0 * Math.asin(Math.sqrt(clamp(a, 0.0, 1.0)));
    }

    public static double bearing(double lat1, double lon1, double lat2, double lon2) {
        double p1 = rad(lat1), p2 = rad(lat2), dl = rad(lon2 - lon1);
        double y = Math.sin(dl) * Math.cos(p2);
        double x = Math.cos(p1) * Math.sin(p2) - Math.sin(p1) * Math.cos(p2) * Math.cos(dl);
        return mod360(Math.toDegrees(Math.atan2(y, x)) + 360);
    }

    /** numpy의 x % 360(결과는 0 이상) */
    private static double mod360(double x) { double r = x % 360.0; return r < 0 ? r + 360.0 : r; }

    public static double angleDiff(double a, double b) { return Math.abs(mod360(a - b + 180) - 180); }

    /** 각 시각 앞뒤 within초 안에 걸음이 있나 */
    private static boolean[] nearStep(double[] times, double[] stepT, double within) {
        boolean[] out = new boolean[times.length];
        if (stepT.length == 0) return out;
        for (int i = 0; i < times.length; i++) {
            double x = times[i];
            int idx = searchLeft(stepT, x);
            double left = Math.abs(x - stepT[Math.max(0, Math.min(stepT.length - 1, idx - 1))]);
            double right = Math.abs(stepT[Math.max(0, Math.min(stepT.length - 1, idx))] - x);
            out[i] = Math.min(left, right) <= within;
        }
        return out;
    }

    /** np.searchsorted(a, v, side='left') */
    public static int searchLeft(double[] a, double v) {
        int lo = 0, hi = a.length;
        while (lo < hi) { int m = (lo + hi) >>> 1; if (a[m] < v) lo = m + 1; else hi = m; }
        return lo;
    }

    /** np.searchsorted(a, v, side='right') */
    public static int searchRight(double[] a, double v) {
        int lo = 0, hi = a.length;
        while (lo < hi) { int m = (lo + hi) >>> 1; if (a[m] <= v) lo = m + 1; else hi = m; }
        return lo;
    }

    public static Gps cleanGps(Frame loc, Steps steps) {
        if (loc == null || loc.getT().length < 2) return null;
        double[] lt = loc.getT();
        List<Integer> idx = new ArrayList<>();
        for (int i = 0; i < lt.length; i++) idx.add(i);
        double[] accm = loc.get("acc");
        boolean anyAcc = false;
        for (int i : idx) if (!Double.isNaN(accm[i])) { anyAcc = true; break; }
        if (anyAcc) idx.removeIf(i -> !(Double.isNaN(accm[i]) || accm[i] <= Config.MAX_GPS_ACCURACY_M));
        double[] la = loc.get("lat"), lo = loc.get("lon");
        idx.removeIf(i -> Double.isNaN(la[i]) || Double.isNaN(lo[i]));
        idx.removeIf(i -> !(Math.abs(la[i]) > 1e-6 || Math.abs(lo[i]) > 1e-6));
        List<Integer> uniq = new ArrayList<>();                      // drop_duplicates(t) 뒤 정렬(이미 정렬됨)
        Set<Double> seen = new HashSet<>();
        for (int k : idx) if (seen.add(lt[k])) uniq.add(k);
        uniq.sort(Comparator.comparingDouble(k -> lt[k]));
        if (uniq.size() < 2) return null;
        int n = uniq.size();
        double[] t = new double[n];
        for (int i = 0; i < n; i++) t[i] = lt[uniq.get(i)];
        double[] lat = smoothGps(la, uniq), lon = smoothGps(lo, uniq);
        boolean[] moving = nearStep(t, steps.getT(), Config.MOVING_STEP_SEC);
        double[] dist = new double[n];
        for (int i = 1; i < n; i++) dist[i] = haversine(lat[i - 1], lon[i - 1], lat[i], lon[i]) * (moving[i - 1] && moving[i] ? 1.0 : 0.0);
        double[] cum = new double[n];
        double acc = 0.0;
        for (int i = 0; i < n; i++) { acc += dist[i]; cum[i] = acc; }
        double[] gsrc = loc.get("gps_speed");
        double[] gs = new double[n];
        int finite = 0;
        for (int i = 0; i < n; i++) {
            double v = gsrc[uniq.get(i)];
            gs[i] = v < 0 ? Double.NaN : v;
            if (Double.isFinite(gs[i])) finite++;
        }
        double[] speed = new double[n];
        String src;
        if ((double) finite / n > 0.5) {
            List<Integer> okI = new ArrayList<>();
            for (int i = 0; i < n; i++) if (Double.isFinite(gs[i])) okI.add(i);
            double[] xp = new double[okI.size()], fp = new double[okI.size()];
            for (int i = 0; i < okI.size(); i++) { xp[i] = okI.get(i); fp[i] = gs[okI.get(i)]; }
            double[] filled = new double[n];
            for (int i = 0; i < n; i++) filled[i] = Double.isFinite(gs[i]) ? gs[i] : Signal.interp(i, xp, fp);   // interpolate(limit_direction='both')
            for (int i = 0; i < n; i++) speed[i] = Signal.median(Arrays.copyOfRange(filled, Math.max(0, i - 1), Math.min(n, i + 2)));
            src = "gps";
        } else {
            for (int i = 0; i < n; i++) {
                int i0 = Math.max(0, Math.min(n - 1, i - 2)), i1 = Math.max(0, Math.min(n - 1, i + 2));
                speed[i] = (cum[i1] - cum[i0]) / Math.max(t[i1] - t[i0], 1e-6);
            }
            src = "position";
        }
        double[] spd = new double[n];
        for (int i = 0; i < n; i++) spd[i] = moving[i] ? speed[i] : 0.0;
        return new Gps(t, lat, lon, moving, dist, cum, spd, src);
    }

    /** rolling(3, center).median 뒤 rolling(5, center).mean */
    private static double[] smoothGps(double[] src, List<Integer> uniq) {
        int n = uniq.size();
        double[] raw = new double[n];
        for (int i = 0; i < n; i++) raw[i] = src[uniq.get(i)];
        double[] med = new double[n];
        for (int i = 0; i < n; i++) med[i] = Signal.median(Arrays.copyOfRange(raw, Math.max(0, i - 1), Math.min(n, i + 2)));
        int k = Config.GPS_SMOOTH_POINTS;
        double[] out = new double[n];
        for (int i = 0; i < n; i++) out[i] = rollingMean(med, Math.max(0, i - k / 2), Math.min(n, i + k / 2 + 1));
        return out;
    }

    /** pandas rolling mean(창마다 새로 더한다) */
    private static double rollingMean(double[] v, int a, int b) {
        double s = 0.0;
        for (int i = a; i < b; i++) s += v[i];
        return s / (b - a);
    }

    // ---------------------------------------------------------------- 구간 나누기
    public static List<Turn> detectTurns(Gps gps) {
        if (gps == null || gps.getSize() < 5) return Collections.emptyList();
        int n = gps.getSize();
        double L = Config.TURN_WINDOW_M;
        double[] cum = gps.getCum(), lat = gps.getLat(), lon = gps.getLon(), t = gps.getT();
        boolean[] moving = gps.getMoving();
        double[] ang = new double[n];
        for (int i = 0; i < n; i++) {
            if (!moving[i]) continue;
            int j = searchRight(cum, cum[i] - L) - 1;
            int k = searchLeft(cum, cum[i] + L);
            if (j < 0 || k >= n) continue;
            double h1 = bearing(lat[j], lon[j], lat[i], lon[i]);
            double h2 = bearing(lat[i], lon[i], lat[k], lon[k]);
            ang[i] = angleDiff(h1, h2);
        }
        List<Turn> turns = new ArrayList<>();
        List<Integer> group = new ArrayList<>();
        for (int i = 0; i < n; i++) if (ang[i] > Config.TURN_ANGLE_DEG) {
            if (!group.isEmpty() && cum[i] - cum[group.get(group.size() - 1)] > L) { flushTurn(group, ang, gps, turns); group = new ArrayList<>(); }
            group.add(i);
        }
        flushTurn(group, ang, gps, turns);
        return turns;
    }

    private static void flushTurn(List<Integer> group, double[] ang, Gps gps, List<Turn> turns) {
        if (group.isEmpty()) return;
        int b = group.get(0);
        for (int i : group) if (ang[i] > ang[b]) b = i;
        turns.add(new Turn(gps.getT()[b], gps.getLat()[b], gps.getLon()[b], Signal.pyRound(ang[b], 1)));
    }

    public static List<double[]> findStops(Steps steps, double tStart, double tEnd) {
        double[] st = steps.getT();
        double[] e = new double[st.length + 2];
        e[0] = tStart;
        System.arraycopy(st, 0, e, 1, st.length);
        e[e.length - 1] = tEnd;
        List<double[]> out = new ArrayList<>();
        for (int i = 0; i < e.length - 1; i++) if (e[i + 1] - e[i] >= Config.STOP_GAP_SEC) out.add(new double[]{e[i], e[i + 1]});
        return out;
    }

    public static double overlap(double a, double b, List<double[]> spans) {
        double s = 0.0;
        for (double[] sp : spans) s += Math.max(0.0, Math.min(b, sp[1]) - Math.max(a, sp[0]));
        return s;
    }

    private static List<Double> mergeShort(List<Double> bounds, double minLen) {
        List<Double> b = new ArrayList<>(bounds);
        while (b.size() > 2) {
            double[] lens = new double[b.size() - 1];
            for (int k = 0; k < lens.length; k++) lens[k] = b.get(k + 1) - b.get(k);
            int i = 0;
            for (int k = 0; k < lens.length; k++) if (lens[k] < lens[i]) i = k;
            if (lens[i] >= minLen) break;
            if (i == 0) b.remove(1);
            else if (i == lens.length - 1) b.remove(b.size() - 2);
            else if (lens[i - 1] <= lens[i + 1]) b.remove(i);
            else b.remove(i + 1);
        }
        return b;
    }

    private static List<Double> splitLong(List<Double> bounds, double maxLen, List<double[]> stops) {
        List<Double> out = new ArrayList<>();
        out.add(bounds.get(0));
        for (int i = 0; i < bounds.size() - 1; i++) {
            double a = bounds.get(i), c = bounds.get(i + 1);
            if (overlap(a, c, stops) < 0.8 * (c - a)) {
                int n = (int) Math.ceil((c - a) / maxLen);
                for (int j = 1; j < n; j++) out.add(a + (c - a) * j / n);
            }
            out.add(c);
        }
        return out;
    }

    public static Segmentation segment(Steps steps, Gps gps, double tStart, double tEnd) {
        List<double[]> stops = findStops(steps, tStart, tEnd);
        List<Turn> turns = detectTurns(gps);
        List<Double> cands = new ArrayList<>();
        for (double[] s : stops) {
            if (s[1] - s[0] >= Config.MIN_SEGMENT_SEC) { cands.add(s[0]); cands.add(s[1]); }
            else cands.add((s[0] + s[1]) / 2);
        }
        for (Turn t : turns) cands.add(t.getT());
        TreeSet<Double> sorted = new TreeSet<>();
        for (double c : cands) if (c > tStart + 1e-6 && c < tEnd - 1e-6) sorted.add(c);
        List<Double> all = new ArrayList<>();
        all.add(tStart);
        all.addAll(sorted);
        all.add(tEnd);
        List<Double> merged = mergeShort(all, Config.MIN_SEGMENT_SEC);
        return new Segmentation(splitLong(merged, Config.MAX_SEGMENT_SEC, stops), stops, turns);
    }

    // ---------------------------------------------------------------- 요약(summary.py)
    private static double clip01(double x) { return clamp(x, 0.0, 1.0); }

    private static double robustCadence(double[] interval, double[] cadence, List<Integer> idx) {
        List<Double> iv = new ArrayList<>();
        for (int i : idx) if (!Double.isNaN(cadence[i])) iv.add(interval[i]);
        if (iv.isEmpty()) return Double.NaN;
        return 60.0 / Signal.median(iv.stream().mapToDouble(Double::doubleValue).toArray());
    }

    private static double curviness(Gps gps) {
        if (gps == null) return 0.0;
        double[] cum = gps.getCum();
        double step = Config.CURVINESS_STEP_M;
        double last = cum[cum.length - 1];
        if (last < 3 * step) return 0.0;
        List<Integer> firstIdx = new ArrayList<>();                    // np.unique(cum, return_index=True)
        for (int i = 0; i < cum.length; i++) if (firstIdx.isEmpty() || cum[i] != cum[firstIdx.get(firstIdx.size() - 1)]) firstIdx.add(i);
        double[] cu = new double[firstIdx.size()], cla = new double[firstIdx.size()], clo = new double[firstIdx.size()];
        for (int i = 0; i < firstIdx.size(); i++) { cu[i] = cum[firstIdx.get(i)]; cla[i] = gps.getLat()[firstIdx.get(i)]; clo[i] = gps.getLon()[firstIdx.get(i)]; }
        int nm = Signal.arangeCount(0.0, cu[cu.length - 1], step);
        double[] marks = Signal.arange(0.0, step, nm);
        double[] la = Signal.interp(marks, cu, cla);
        double[] lo = Signal.interp(marks, cu, clo);
        double[] brg = new double[nm - 1];
        for (int i = 0; i < brg.length; i++) brg[i] = bearing(la[i], lo[i], la[i + 1], lo[i + 1]);
        double[] turns = new double[Math.max(0, brg.length - 1)];
        for (int i = 0; i < turns.length; i++) turns[i] = Math.max(angleDiff(brg[i], brg[i + 1]) - Config.CURVINESS_DEADZONE_DEG, 0.0);
        return Signal.pairwiseSum(turns, 0, turns.length) / last;
    }

    public static Summary buildSummaries(Steps steps, Gps gps, List<Double> bounds, List<double[]> stops, Integer startHour) {
        double[] inner = new double[bounds.size() - 2];
        for (int i = 0; i < inner.length; i++) inner[i] = bounds.get(i + 1);
        double[] st = steps.getT();
        int ns = steps.getSize();
        int[] seg = new int[ns];
        for (int i = 0; i < ns; i++) seg[i] = searchRight(inner, st[i]);
        steps.setSeg(seg);
        double[] absAmp = new double[ns];
        for (int i = 0; i < ns; i++) absAmp[i] = Math.abs(steps.getAmp()[i]);
        double ampRef = ns > 0 ? Signal.nanPercentile(absAmp, 90.0) : 1.0;
        if (ampRef == 0.0) ampRef = 1.0;
        List<SegRow> rows = new ArrayList<>();
        Map<Integer, Double> stridePerSeg = new HashMap<>();
        for (int k = 0; k < bounds.size() - 1; k++) {
            double a = bounds.get(k), b = bounds.get(k + 1);
            List<Integer> idx = new ArrayList<>();
            for (int i = 0; i < ns; i++) if (seg[i] == k) idx.add(i);
            double dur = b - a;
            int n = idx.size();
            double cad = robustCadence(steps.getInterval(), steps.getCadence(), idx);
            double amp = 0.0;
            if (n > 0) {
                double[] sel = new double[n];
                for (int i = 0; i < n; i++) sel[i] = absAmp[idx.get(i)];
                amp = Signal.mean(sel);
            }
            double stopRatio = overlap(a, b, stops) / Math.max(dur, 1e-6);
            double cadN = clip01(((!Double.isNaN(cad) ? cad : 70.0) - 70) / 60.0);
            double ampN = clip01(amp / ampRef);
            double energy = (0.7 * cadN + 0.3 * ampN) * (1 - 0.5 * stopRatio);
            double dist = 0.0;
            if (gps != null) {
                List<Double> sel = new ArrayList<>();
                for (int i = 0; i < gps.getSize(); i++) if (gps.getT()[i] > a && gps.getT()[i] <= b) sel.add(gps.getDist()[i]);
                dist = Signal.pairwiseSum(sel.stream().mapToDouble(Double::doubleValue).toArray(), 0, sel.size());
            }
            double stride = (n >= 10 && dist > 0) ? dist / n : Double.NaN;
            if (Double.isNaN(stride) || stride < 0.3 || stride > 1.4) stride = Config.DEFAULT_STRIDE_M;
            stridePerSeg.put(k, stride);
            rows.add(new SegRow(k, stopRatio >= 0.7 ? "stop" : "walk", Signal.pyRound(a, 1), Signal.pyRound(b, 1), Signal.pyRound(dur, 1), n,
                Double.isNaN(cad) ? null : Signal.pyRound(cad, 1), Signal.pyRound(amp, 3), Signal.pyRound(energy, 3), Signal.pyRound(dist, 1),
                Signal.pyRound(stopRatio, 2), Signal.pyRound(stride, 2)));
        }
        double[] strideArr = new double[ns];
        for (int i = 0; i < ns; i++) strideArr[i] = stridePerSeg.get(seg[i]);
        steps.setStride(strideArr);

        double[] energies = new double[rows.size()];
        for (int i = 0; i < rows.size(); i++) energies[i] = rows.get(i).getEnergy();
        double total = bounds.get(bounds.size() - 1) - bounds.get(0);
        List<Integer> allIdx = new ArrayList<>();
        for (int i = 0; i < ns; i++) allIdx.add(i);
        double cadAll = robustCadence(steps.getInterval(), steps.getCadence(), allIdx);
        if (Double.isNaN(cadAll)) cadAll = 100.0;
        double varRaw = energies.length > 1 ? Signal.std(energies) : 0.0;
        double curvRaw = curviness(gps);
        double stopTotal = overlap(bounds.get(0), bounds.get(bounds.size() - 1), stops) / Math.max(total, 1e-6);
        double energy = Signal.pyRound(Signal.mean(energies), 3);
        double variability = Signal.pyRound(clip01(varRaw / Config.VARIABILITY_NORM), 3);
        double curv = Signal.pyRound(clip01(curvRaw / Config.CURVINESS_NORM), 3);
        double daytime, night;
        if (startHour == null) { daytime = 0.5; night = 0.5; }
        else {
            daytime = (startHour >= 9 && startHour <= 16) ? 1.0 : 0.3;
            night = (startHour >= 19 || startHour < 5) ? 1.0 : 0.2;
        }
        Map<String, Double> mood = new LinkedHashMap<>();
        mood.put("bright", Signal.pyRound(clip01(0.6 * energy + 0.4 * daytime), 3));
        mood.put("calm", Signal.pyRound(clip01(0.5 * (1 - energy) + 0.5 * stopTotal * 3), 3));
        mood.put("sad", Signal.pyRound(clip01(0.5 * night + 0.5 * (1 - energy)), 3));
        mood.put("dreamy", Signal.pyRound(clip01(0.6 * curv + 0.4 * (1 - variability)), 3));
        mood.put("tense", Signal.pyRound(clip01(0.5 * variability + 0.5 * energy), 3));
        Day day = new Day(Signal.pyRound(total, 1), ns, Signal.pyRound(cadAll, 1), energy, variability, Signal.pyRound(varRaw, 3), curv,
            Signal.pyRound(curvRaw, 3), Signal.pyRound(stopTotal, 3),
            gps != null ? Signal.pyRound(Signal.pairwiseSum(gps.getDist(), 0, gps.getSize()), 1) : 0.0, startHour, mood);
        return new Summary(rows, day);
    }
}
