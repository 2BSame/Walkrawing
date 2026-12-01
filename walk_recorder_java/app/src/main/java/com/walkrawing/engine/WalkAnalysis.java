package com.walkrawing.engine;

import java.util.List;

/**
 * 기록 하나를 분석한 결과: 걸음, 정리한 GPS, 구간 경계·멈춤·모퉁이, 구간 표, 하루 요약.
 * 걸음이 10개 미만이면 gps·day는 null이고 구간 목록은 비어 있다.
 */
public final class WalkAnalysis {
    private final String label;
    private final Double origin;              // 기록 시작 epoch 초(모르면 null)
    private final Integer startHour;
    private final String start;               // "yyyy-MM-dd HH:mm:ss"(모르면 null)
    private final StepInfo info;
    private final double tStart, tEnd;
    private final Steps steps;
    private final Gps gps;
    private final List<Double> bounds;
    private final List<double[]> stops;       // {시작, 끝} 초
    private final List<Turn> turns;
    private final List<SegRow> segments;
    private final Day day;
    private final double[] smooth;            // 걸음 감지에 쓴 필터 신호

    public WalkAnalysis(String label, Double origin, Integer startHour, String start, StepInfo info,
                        double tStart, double tEnd, Steps steps, Gps gps, List<Double> bounds,
                        List<double[]> stops, List<Turn> turns, List<SegRow> segments, Day day, double[] smooth) {
        this.label = label; this.origin = origin; this.startHour = startHour; this.start = start; this.info = info;
        this.tStart = tStart; this.tEnd = tEnd; this.steps = steps; this.gps = gps; this.bounds = bounds;
        this.stops = stops; this.turns = turns; this.segments = segments; this.day = day; this.smooth = smooth;
    }

    public String getLabel() { return label; }
    public Double getOrigin() { return origin; }
    public Integer getStartHour() { return startHour; }
    public String getStart() { return start; }
    public StepInfo getInfo() { return info; }
    public double getTStart() { return tStart; }
    public double getTEnd() { return tEnd; }
    public Steps getSteps() { return steps; }
    public Gps getGps() { return gps; }
    public List<Double> getBounds() { return bounds; }
    public List<double[]> getStops() { return stops; }
    public List<Turn> getTurns() { return turns; }
    public List<SegRow> getSegments() { return segments; }
    public Day getDay() { return day; }
    public double[] getSmooth() { return smooth; }
}
