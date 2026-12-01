package com.walkrawing.engine;

/**
 * 감지한 걸음들: 시각(초) · 세기 · 앞 걸음과의 간격 · 케이던스(분당 걸음, 60~180 밖은 NaN).
 * seg(걸음마다 구간 번호)와 stride(걸음마다 보폭)는 구간을 나눈 뒤 채운다.
 */
public final class Steps {
    private final double[] t;
    private final double[] amp;
    private final double[] interval;
    private final double[] cadence;
    private int[] seg = new int[0];
    private double[] stride = new double[0];

    public Steps(double[] t, double[] amp, double[] interval, double[] cadence) {
        this.t = t;
        this.amp = amp;
        this.interval = interval;
        this.cadence = cadence;
    }

    public double[] getT() { return t; }
    public double[] getAmp() { return amp; }
    public double[] getInterval() { return interval; }
    public double[] getCadence() { return cadence; }
    public int getSize() { return t.length; }

    public int[] getSeg() { return seg; }
    public void setSeg(int[] seg) { this.seg = seg; }
    public double[] getStride() { return stride; }
    public void setStride(double[] stride) { this.stride = stride; }
}
