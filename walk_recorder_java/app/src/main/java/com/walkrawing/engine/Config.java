package com.walkrawing.engine;

/** 걸음 분석 숫자. music/walkmusic/config.py(CONFIG)와 같다. */
public final class Config {
    private Config() {}

    public static final double GRAVITY_LOWPASS_HZ = 0.3;
    public static final double HIGHPASS_HZ = 0.5;
    public static final double LOWPASS_HZ = 4.0;
    public static final double MIN_STEP_GAP_SEC = 0.3;
    public static final double PROMINENCE_RATIO = 0.5;
    public static final double MIN_PROMINENCE = 0.3;
    public static final double ISOLATED_STEP_SEC = 2.0;
    public static final double CADENCE_LO = 60.0;
    public static final double CADENCE_HI = 180.0;
    public static final double PCA_WINDOW_SEC = 10.0;
    public static final double DEFAULT_STRIDE_M = 0.7;
    public static final double MAX_GPS_ACCURACY_M = 25.0;
    public static final int GPS_SMOOTH_POINTS = 5;
    public static final double MOVING_STEP_SEC = 1.5;
    public static final double STOP_GAP_SEC = 5.0;
    public static final double TURN_ANGLE_DEG = 60.0;
    public static final double TURN_WINDOW_M = 15.0;
    public static final double MAX_SEGMENT_SEC = 90.0;
    public static final double MIN_SEGMENT_SEC = 15.0;
    public static final double VARIABILITY_NORM = 0.25;
    public static final double CURVINESS_STEP_M = 20.0;
    public static final double CURVINESS_DEADZONE_DEG = 5.0;
    public static final double CURVINESS_NORM = 2.0;
    public static final int UTC_OFFSET_HOURS = 9;
}
