package com.walkrawing.engine;

import java.util.Objects;

/** 구간 표 한 줄(seg_df). 숫자는 파이썬처럼 반올림한 값. 바꾸지 않는 값이라 번호를 바꿀 때는 withSeg로 새로 만든다. */
public final class SegRow {
    private final int seg;
    private final String kind;          // "walk" 또는 "stop"
    private final double start, end, duration;
    private final int steps;
    private final Double cadence;       // 걸음이 없으면 null
    private final double amp, energy, distM, stopRatio, stride;

    public SegRow(int seg, String kind, double start, double end, double duration, int steps,
                  Double cadence, double amp, double energy, double distM, double stopRatio, double stride) {
        this.seg = seg; this.kind = kind; this.start = start; this.end = end; this.duration = duration; this.steps = steps;
        this.cadence = cadence; this.amp = amp; this.energy = energy; this.distM = distM; this.stopRatio = stopRatio; this.stride = stride;
    }

    public int getSeg() { return seg; }
    public String getKind() { return kind; }
    public double getStart() { return start; }
    public double getEnd() { return end; }
    public double getDuration() { return duration; }
    public int getSteps() { return steps; }
    public Double getCadence() { return cadence; }
    public double getAmp() { return amp; }
    public double getEnergy() { return energy; }
    public double getDistM() { return distM; }
    public double getStopRatio() { return stopRatio; }
    public double getStride() { return stride; }

    /** 구간 번호만 바꾼 새 값 */
    public SegRow withSeg(int seg) {
        return new SegRow(seg, kind, start, end, duration, steps, cadence, amp, energy, distM, stopRatio, stride);
    }

    @Override public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof SegRow)) return false;
        SegRow r = (SegRow) o;
        return seg == r.seg && steps == r.steps && kind.equals(r.kind) && Double.compare(start, r.start) == 0 &&
            Double.compare(end, r.end) == 0 && Double.compare(duration, r.duration) == 0 && Objects.equals(cadence, r.cadence) &&
            Double.compare(amp, r.amp) == 0 && Double.compare(energy, r.energy) == 0 && Double.compare(distM, r.distM) == 0 &&
            Double.compare(stopRatio, r.stopRatio) == 0 && Double.compare(stride, r.stride) == 0;
    }

    @Override public int hashCode() {
        return Objects.hash(seg, kind, start, end, duration, steps, cadence, amp, energy, distM, stopRatio, stride);
    }

    @Override public String toString() {
        return "SegRow(seg=" + seg + ", kind=" + kind + ", start=" + start + ", end=" + end + ", steps=" + steps + ", energy=" + energy + ")";
    }
}
