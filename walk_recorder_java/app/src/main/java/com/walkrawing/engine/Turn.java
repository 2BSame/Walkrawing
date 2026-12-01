package com.walkrawing.engine;

/** 모퉁이 하나: 시각 · 위치 · 꺾인 각도(도) */
public final class Turn {
    private final double t, lat, lon, angle;

    public Turn(double t, double lat, double lon, double angle) {
        this.t = t; this.lat = lat; this.lon = lon; this.angle = angle;
    }

    public double getT() { return t; }
    public double getLat() { return lat; }
    public double getLon() { return lon; }
    public double getAngle() { return angle; }
}
