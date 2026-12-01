package com.walkrawing.recorder.core;

/**
 * 센서·GPS 시각(부팅 뒤 경과 나노초, SystemClock.elapsedRealtimeNanos 기준)을
 * epoch 나노초와 "기록 시작 뒤 경과"로 바꾼다.
 *
 * 벽시계와 경과 시계는 기록을 시작할 때 한 번만 맞춘다. 그래서 기록 중에 폰 시계가
 * 네트워크 시간으로 바뀌어도 가속도·GPS·만보기 사이의 시간이 어긋나지 않는다.
 */
public class TimeBase {
    private final long startElapsedNs;
    private final long startEpochMs;
    private final long startEpochNs;

    public TimeBase(long startElapsedNs, long startEpochMs) {
        this.startElapsedNs = startElapsedNs;
        this.startEpochMs = startEpochMs;
        this.startEpochNs = startEpochMs * 1_000_000L;
    }

    public long getStartElapsedNs() { return startElapsedNs; }
    public long getStartEpochMs() { return startEpochMs; }

    public long epochNs(long elapsedNs) { return startEpochNs + (elapsedNs - startElapsedNs); }

    public long sinceStartNs(long elapsedNs) { return elapsedNs - startElapsedNs; }
}
