package com.walkrawing.recorder.core;

/**
 * 센서 하나의 기록 상태: 행 수, 최근 빈도, 가장 긴 끊김, 기준보다 긴 끊김 횟수.
 * 시각은 센서가 잰 시각(나노초)이다. 화면이 꺼졌을 때 데이터가 비는지 보는 데 쓴다.
 *  - gapWarnNs: 이보다 긴 간격을 "끊김"으로 센다. 가속도는 1초(음악 쪽 점검과 같은 기준), GPS는 10초.
 *  - rateWindowNs: 최근 빈도를 계산하는 창 길이.
 */
public class StreamStats {
    private final long gapWarnNs;
    private final long rateWindowNs;

    private long rows = 0L;
    private long firstNs = 0L;
    private long lastNs = 0L;
    private long maxGapNs = 0L;
    private int gapsOverWarn = 0;
    private double recentRateHz = 0.0;

    private long windowStartNs = 0L;
    private long windowRows = 0L;

    public StreamStats(long gapWarnNs, long rateWindowNs) {
        this.gapWarnNs = gapWarnNs;
        this.rateWindowNs = rateWindowNs;
    }

    public StreamStats(long gapWarnNs) { this(gapWarnNs, 5_000_000_000L); }

    public StreamStats() { this(1_000_000_000L); }

    public long getRows() { return rows; }
    public long getFirstNs() { return firstNs; }
    public long getLastNs() { return lastNs; }
    public long getMaxGapNs() { return maxGapNs; }
    public int getGapsOverWarn() { return gapsOverWarn; }
    /** 최근 창(기본 5초)에서 잰 빈도(Hz). 아직 창이 안 찼으면 0. */
    public double getRecentRateHz() { return recentRateHz; }

    /** 이벤트 하나를 센다. 끊김(gapWarnNs 초과)이었으면 그 길이(나노초)를, 아니면 0을 돌려준다. */
    public long onEvent(long tNs) {
        long gap = 0L;
        if (rows == 0L) {
            firstNs = tNs;
            windowStartNs = tNs;
        } else {
            long dt = tNs - lastNs;
            if (dt > maxGapNs) maxGapNs = dt;
            if (dt > gapWarnNs) {
                gapsOverWarn++;
                gap = dt;
                windowStartNs = tNs;      // 끊김을 빈도 창에 섞지 않는다
                windowRows = 0;
            }
        }
        if (tNs > lastNs || rows == 0L) lastNs = tNs;
        rows++;
        windowRows++;
        long span = tNs - windowStartNs;
        if (span >= rateWindowNs) {
            recentRateHz = (windowRows - 1) * 1e9 / span;
            windowStartNs = tNs;
            windowRows = 1;
        }
        return gap;
    }

    /** 처음부터 지금까지 평균 빈도(Hz). */
    public double meanRateHz() {
        return (rows > 1 && lastNs > firstNs) ? (rows - 1) * 1e9 / (lastNs - firstNs) : 0.0;
    }
}
