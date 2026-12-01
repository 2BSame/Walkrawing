package com.walkrawing.engine;

/** 정리한 GPS 경로: 시각 · 위도 · 경도 · 걷는 중인지 · 점 사이 거리 · 누적 거리 · 속도 · 속도 출처 */
public final class Gps {
    private final double[] t, lat, lon;
    private final boolean[] moving;
    private final double[] dist, cum, speed;
    private final String speedSrc;

    public Gps(double[] t, double[] lat, double[] lon, boolean[] moving, double[] dist, double[] cum, double[] speed, String speedSrc) {
        this.t = t; this.lat = lat; this.lon = lon; this.moving = moving;
        this.dist = dist; this.cum = cum; this.speed = speed; this.speedSrc = speedSrc;
    }

    public double[] getT() { return t; }
    public double[] getLat() { return lat; }
    public double[] getLon() { return lon; }
    public boolean[] getMoving() { return moving; }
    public double[] getDist() { return dist; }
    public double[] getCum() { return cum; }
    public double[] getSpeed() { return speed; }
    public String getSpeedSrc() { return speedSrc; }
    public int getSize() { return t.length; }
}
