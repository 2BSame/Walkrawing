package com.walkrawing.engine;

/** 걸음 감지 정보: 원래 표본 빈도, 쓴 빈도, 수직 성분 방식, 꼭짓점 기준, 지운 외딴 걸음 수 */
public final class StepInfo {
    private final double fsRaw;
    private final double fs;
    private final String mode;
    private final double prominence;
    private final int isolatedRemoved;

    public StepInfo(double fsRaw, double fs, String mode, double prominence, int isolatedRemoved) {
        this.fsRaw = fsRaw;
        this.fs = fs;
        this.mode = mode;
        this.prominence = prominence;
        this.isolatedRemoved = isolatedRemoved;
    }

    public double getFsRaw() { return fsRaw; }
    public double getFs() { return fs; }
    public String getMode() { return mode; }
    public double getProminence() { return prominence; }
    public int getIsolatedRemoved() { return isolatedRemoved; }
}
