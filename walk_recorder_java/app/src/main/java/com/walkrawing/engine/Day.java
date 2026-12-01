package com.walkrawing.engine;

import java.util.Map;
import java.util.Objects;

/** 하루(또는 기간) 요약과 성격 점수(bright·calm·sad·dreamy·tense, 0~1) */
public final class Day {
    private final double durationSec;
    private final int steps;
    private final double meanCadence, energy, variability, variabilityRaw, curviness, curvinessDegPerM, stopRatio, totalDistM;
    private final Integer startHour;               // 시작 시각을 모르면 null
    private final Map<String, Double> mood;

    public Day(double durationSec, int steps, double meanCadence, double energy, double variability, double variabilityRaw,
               double curviness, double curvinessDegPerM, double stopRatio, double totalDistM, Integer startHour, Map<String, Double> mood) {
        this.durationSec = durationSec; this.steps = steps; this.meanCadence = meanCadence; this.energy = energy;
        this.variability = variability; this.variabilityRaw = variabilityRaw; this.curviness = curviness;
        this.curvinessDegPerM = curvinessDegPerM; this.stopRatio = stopRatio; this.totalDistM = totalDistM;
        this.startHour = startHour; this.mood = mood;
    }

    public double getDurationSec() { return durationSec; }
    public int getSteps() { return steps; }
    public double getMeanCadence() { return meanCadence; }
    public double getEnergy() { return energy; }
    public double getVariability() { return variability; }
    public double getVariabilityRaw() { return variabilityRaw; }
    public double getCurviness() { return curviness; }
    public double getCurvinessDegPerM() { return curvinessDegPerM; }
    public double getStopRatio() { return stopRatio; }
    public double getTotalDistM() { return totalDistM; }
    public Integer getStartHour() { return startHour; }
    public Map<String, Double> getMood() { return mood; }

    @Override public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Day)) return false;
        Day d = (Day) o;
        return Double.compare(durationSec, d.durationSec) == 0 && steps == d.steps && Double.compare(meanCadence, d.meanCadence) == 0 &&
            Double.compare(energy, d.energy) == 0 && Double.compare(variability, d.variability) == 0 &&
            Double.compare(variabilityRaw, d.variabilityRaw) == 0 && Double.compare(curviness, d.curviness) == 0 &&
            Double.compare(curvinessDegPerM, d.curvinessDegPerM) == 0 && Double.compare(stopRatio, d.stopRatio) == 0 &&
            Double.compare(totalDistM, d.totalDistM) == 0 && Objects.equals(startHour, d.startHour) && mood.equals(d.mood);
    }

    @Override public int hashCode() {
        return Objects.hash(durationSec, steps, meanCadence, energy, variability, variabilityRaw, curviness, curvinessDegPerM,
            stopRatio, totalDistM, startHour, mood);
    }
}
