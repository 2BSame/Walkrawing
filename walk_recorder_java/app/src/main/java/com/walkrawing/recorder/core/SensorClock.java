package com.walkrawing.recorder.core;

/**
 * SensorEvent.timestamp 보정. 요즘 기종은 거의 elapsedRealtimeNanos 기준이지만, 일부 기종은
 * 다른 기준(부팅 뒤 깨어 있던 시간 등)을 쓴다. 첫 이벤트가 지금 시각과 maxSkewNs 넘게 차이 나면
 * 그 차이를 보정값으로 두고 이후 모든 이벤트에 더한다. 배치 전송(최대 1초 지연)은 차이로 보지 않는다.
 *
 * 한 폰의 센서는 모두 같은 시계를 쓰므로 하나만 만들어 같이 쓴다. 보정값은 계속 들어오는 센서
 * (가속도 등)로만 정한다(correct). 만보기처럼 첫 값의 시각이 "마지막 걸음 시각"이라 오래됐을 수 있는
 * 센서는 정해진 보정값만 더한다(apply).
 */
public class SensorClock {
    private final long maxSkewNs;
    private long offsetNs = 0L;
    private boolean decided = false;

    public SensorClock(long maxSkewNs) { this.maxSkewNs = maxSkewNs; }

    public SensorClock() { this(10_000_000_000L); }

    public long getOffsetNs() { return offsetNs; }
    public boolean getDecided() { return decided; }

    public long correct(long eventNs, long nowElapsedNs) {
        if (!decided) {
            decided = true;
            long skew = nowElapsedNs - eventNs;
            if (Math.abs(skew) > maxSkewNs) offsetNs = skew;
        }
        return eventNs + offsetNs;
    }

    /** 보정값을 정하지 않고 지금까지 정해진 보정값만 더한다. */
    public long apply(long eventNs) { return eventNs + offsetNs; }
}
