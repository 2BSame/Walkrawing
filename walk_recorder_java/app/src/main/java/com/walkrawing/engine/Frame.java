package com.walkrawing.engine;

import java.util.Map;

/** 시간 열을 붙인 센서 표 하나(시각 t는 RecordingReader.align 뒤에 채워진다) */
public final class Frame {
    private final double[] tAbs;     // epoch 초(없으면 null)
    private final double[] tRel;     // 기록 시작 기준 초(없으면 null)
    private final Map<String, double[]> cols;
    private double[] t = new double[0];

    public Frame(double[] tAbs, double[] tRel, Map<String, double[]> cols) {
        this.tAbs = tAbs;
        this.tRel = tRel;
        this.cols = cols;
    }

    public double[] getTAbs() { return tAbs; }
    public double[] getTRel() { return tRel; }
    public Map<String, double[]> getCols() { return cols; }

    /** 맞춘 시각(초, 첫 센서 시작 = 0) */
    public double[] getT() { return t; }
    public void setT(double[] t) { this.t = t; }

    /** 행 수 */
    public int getN() { return (tAbs != null ? tAbs : tRel).length; }

    /** 열 하나(없으면 예외) */
    public double[] get(String k) {
        double[] v = cols.get(k);
        if (v == null) throw new IllegalArgumentException("열이 없습니다: " + k);
        return v;
    }

    public boolean has(String k) { return cols.containsKey(k); }
}
