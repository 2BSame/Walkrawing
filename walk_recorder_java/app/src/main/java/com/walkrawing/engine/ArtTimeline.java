package com.walkrawing.engine;

import java.util.ArrayList;
import java.util.List;

import kotlin.Pair;

/**
 * 걸음 3D 작품의 시간 정보(인포그래픽): 걸음 경로 진행도 점(Walk3D.RESAMPLE_N개)마다
 *  - 걸음 템포(분당 걸음): 그 순간이 든 구간(SegRow)의 템포. 멈춘 구간·기록 사이 = 0
 *  - 하루 중 시각(초): 기록 시작 시각 + 기록 안의 시간
 * 시간축은 Walk3D.mergeDay·resampleByTime과 같다(기록을 이어 붙이고 사이는 gapSec초).
 */
public final class ArtTimeline {
    private ArtTimeline() {}

    private static final class R {
        final Period.Record rec;
        final double offsetMs, t0Ms, durMs, startSec;
        R(Period.Record rec, double offsetMs, double t0Ms, double durMs, double startSec) {
            this.rec = rec; this.offsetMs = offsetMs; this.t0Ms = t0Ms; this.durMs = durMs; this.startSec = startSec;
        }
    }

    public static Pair<double[], double[]> build(List<Period.Record> recs) { return build(recs, Walk3D.RESAMPLE_N, 4.0); }

    /** (템포, 시각) 또는 경로가 없으면 null */
    public static Pair<double[], double[]> build(List<Period.Record> recs, int n, double gapSec) {
        List<R> rs = new ArrayList<>();
        double offset = 0.0;
        for (Period.Record r : recs) {
            if (r.getPath().size() < 2) continue;
            List<Walk3D.PathPoint> s = new ArrayList<>(r.getPath());
            s.sort((a, b) -> Double.compare(a.getTMs(), b.getTMs()));
            double t0 = s.get(0).getTMs(), dur = s.get(s.size() - 1).getTMs() - t0;
            int[] hms = {0, 0, 0};
            try {
                String[] p = r.getStart().substring(11, 19).split(":");
                hms = new int[]{Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2])};
            } catch (RuntimeException ignored) {
            }
            rs.add(new R(r, offset, t0, dur, hms[0] * 3600.0 + hms[1] * 60 + hms[2]));
            offset += dur + gapSec * 1000;
        }
        if (rs.isEmpty()) return null;
        R lastR = rs.get(rs.size() - 1);
        double last = lastR.offsetMs + lastR.durMs;
        if (last <= 0) return null;
        double[] tempo = new double[n], clock = new double[n];
        for (int k = 0; k < n; k++) {
            double tm = last * k / (n - 1);
            R r = null;
            for (int i = rs.size() - 1; i >= 0; i--) if (rs.get(i).offsetMs <= tm + 1e-6) { r = rs.get(i); break; }
            if (r == null) r = rs.get(0);
            boolean inGap = tm > r.offsetMs + r.durMs;
            double tSec = (r.t0Ms + Math.min(tm - r.offsetMs, r.durMs)) / 1000;
            clock[k] = r.startSec + tSec;
            if (inGap) { tempo[k] = 0.0; continue; }
            SegRow seg = null;
            for (SegRow sr : r.rec.getSegments()) if (tSec >= sr.getStart() && tSec < sr.getEnd()) { seg = sr; break; }
            if (seg == null) {
                List<SegRow> ss = r.rec.getSegments();
                for (int i = ss.size() - 1; i >= 0; i--) if (tSec >= ss.get(i).getStart()) { seg = ss.get(i); break; }
            }
            tempo[k] = seg == null || seg.getKind().equals("stop") ? 0.0 : (seg.getCadence() != null ? seg.getCadence() : 0.0);
        }
        // 구간 경계가 계단처럼 튀지 않게 살짝 다듬기(5점 이동평균)
        double[] sm = new double[n];
        for (int i = 0; i < n; i++) {
            double s = 0.0;
            int c = 0;
            for (int j = Math.max(0, i - 2); j <= Math.min(n - 1, i + 2); j++) { s += tempo[j]; c++; }
            sm[i] = s / c;
        }
        return new Pair<>(sm, clock);
    }
}
