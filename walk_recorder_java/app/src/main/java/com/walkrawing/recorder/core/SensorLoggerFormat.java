package com.walkrawing.recorder.core;

import java.util.ArrayList;
import java.util.List;

/**
 * 저장 파일 형식. Sensor Logger(안드로이드 1.68.1) 내보내기와 파일 이름·열 순서가 같다.
 * 그래서 music/walk_music.py --dir 가 코드 수정 없이 읽는다
 * (music/walkmusic/config.py 의 SENSOR_FILES, data_io.py 의 find_col·parse_time).
 *
 * 모든 파일의 앞 두 열은 같다.
 *  - time: epoch 나노초(정수). 음악 쪽은 이 값으로 센서끼리 시간을 맞춘다.
 *  - seconds_elapsed: 기록 시작 기준 초(소수). 시작 전에 잡힌 GPS 점은 음수일 수 있다(Sensor Logger와 같음).
 *
 * 숫자는 Locale과 상관없이 점(.)을 소수점으로 쓴다(Float/Double.toString).
 */
public final class SensorLoggerFormat {
    private SensorLoggerFormat() {}

    /** 중력 포함 가속도(TYPE_ACCELEROMETER). 음악 쪽이 가장 먼저 찾는 파일이다. */
    public static final String TOTAL_ACC = "TotalAcceleration.csv";
    /**
     * 중력을 뺀 가속도(TYPE_LINEAR_ACCELERATION). Sensor Logger의 Accelerometer.csv와 같은 뜻이다.
     * 음악 쪽은 TotalAcceleration.csv가 있으면 이 파일을 쓰지 않는다.
     */
    public static final String ACCELEROMETER = "Accelerometer.csv";
    /** 자이로(TYPE_GYROSCOPE, rad/s). */
    public static final String GYROSCOPE = "Gyroscope.csv";
    /** 방향(회전 벡터 -> 사원수, roll·pitch·yaw 라디안). 값은 Orientation.fromRotationVector를 본다. */
    public static final String ORIENTATION = "Orientation.csv";
    /** 중력 벡터(TYPE_GRAVITY). 기본으로는 기록하지 않는다(RecorderConfig.RECORD_GRAVITY). */
    public static final String GRAVITY = "Gravity.csv";
    public static final String LOCATION = "Location.csv";
    /** 폰 만보기(TYPE_STEP_COUNTER). 기록 시작 뒤 걸음 수, 0부터. 음악 쪽은 감지 걸음과 비교만 한다. */
    public static final String PEDOMETER = "Pedometer.csv";
    /** 이 앱만의 파일: 시작·정지·화면 켜짐/꺼짐·배터리·끊김·표시. 음악 쪽은 읽지 않는다. */
    public static final String EVENTS = "Events.csv";
    /** 세션 정보 한 줄. Sensor Logger Metadata.csv 열에 상태(status) 등을 더했다. */
    public static final String METADATA = "Metadata.csv";

    public static final String XYZ_HEADER = "time,seconds_elapsed,z,y,x";
    public static final String LOCATION_HEADER =
        "time,seconds_elapsed,bearingAccuracy,speedAccuracy,verticalAccuracy," +
            "horizontalAccuracy,speed,bearing,altitude,longitude,latitude";
    public static final String ORIENTATION_HEADER = "time,seconds_elapsed,qz,qy,qx,qw,roll,pitch,yaw";
    public static final String PEDOMETER_HEADER = "time,seconds_elapsed,steps";
    public static final String EVENTS_HEADER = "time,seconds_elapsed,event,detail";

    /** 가속도·중력 한 줄. 열 순서가 z,y,x 인 것은 Sensor Logger와 맞추기 위해서다. */
    public static String xyzRow(long epochNs, long sinceStartNs, float x, float y, float z) {
        return new StringBuilder(96)
            .append(epochNs).append(',').append(seconds(sinceStartNs))
            .append(',').append(z).append(',').append(y).append(',').append(x)
            .toString();
    }

    /** 위치 한 줄. 폰이 주지 않은 값(null)은 빈 칸으로 둔다(음악 쪽에서 NaN). */
    public static String locationRow(long epochNs, long sinceStartNs,
                                     Float bearingAccuracy, Float speedAccuracy, Float verticalAccuracy,
                                     Float horizontalAccuracy, Float speed, Float bearing, Double altitude,
                                     double longitude, double latitude) {
        StringBuilder sb = new StringBuilder(160).append(epochNs).append(',').append(seconds(sinceStartNs));
        Number[] optional = {bearingAccuracy, speedAccuracy, verticalAccuracy, horizontalAccuracy, speed, bearing, altitude};
        for (Number v : optional) {
            sb.append(',');
            if (v != null) sb.append(v);
        }
        return sb.append(',').append(longitude).append(',').append(latitude).toString();
    }

    /** 방향 한 줄. 열 순서 qz,qy,qx,qw,roll,pitch,yaw 는 Sensor Logger와 같다. */
    public static String orientationRow(long epochNs, long sinceStartNs, Orientation o) {
        return new StringBuilder(160)
            .append(epochNs).append(',').append(seconds(sinceStartNs))
            .append(',').append(o.getQz()).append(',').append(o.getQy()).append(',').append(o.getQx()).append(',').append(o.getQw())
            .append(',').append(o.getRoll()).append(',').append(o.getPitch()).append(',').append(o.getYaw())
            .toString();
    }

    public static String pedometerRow(long epochNs, long sinceStartNs, long steps) {
        return epochNs + "," + seconds(sinceStartNs) + "," + steps;
    }

    public static String eventRow(long epochNs, long sinceStartNs, String event, String detail) {
        return epochNs + "," + seconds(sinceStartNs) + "," + csvField(event) + "," + csvField(detail);
    }

    /** 나노초 -> "12.345678901" 처럼 정확한 소수 초. 끝의 0은 지운다. 지수 표기(1.0E-4)는 쓰지 않는다. */
    public static String seconds(long ns) {
        boolean negative = ns < 0;
        long abs = negative ? -ns : ns;
        long whole = abs / 1_000_000_000L;
        StringBuilder frac = new StringBuilder(Long.toString(abs % 1_000_000_000L));
        while (frac.length() < 9) frac.insert(0, '0');
        int end = frac.length();
        while (end > 0 && frac.charAt(end - 1) == '0') end--;
        StringBuilder sb = new StringBuilder(24);
        if (negative) sb.append('-');
        sb.append(whole);
        if (end > 0) sb.append('.').append(frac, 0, end);
        return sb.toString();
    }

    /** CSV 칸 하나. 쉼표·따옴표가 있으면 따옴표로 감싼다. 줄바꿈은 공백으로 바꾼다(한 줄 = 한 행). */
    public static String csvField(String value) {
        String s = value.replace('\r', ' ').replace('\n', ' ');
        return (s.contains(",") || s.contains("\"")) ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }

    /** csvField로 쓴 한 줄을 다시 칸으로 나눈다(Metadata.csv 읽기용). */
    public static List<String> parseCsvLine(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean quoted = false;
        int i = 0;
        while (i < line.length()) {
            char c = line.charAt(i);
            if (quoted && c == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') { cur.append('"'); i++; }
            else if (c == '"') quoted = !quoted;
            else if (c == ',' && !quoted) { out.add(cur.toString()); cur.setLength(0); }
            else cur.append(c);
            i++;
        }
        out.add(cur.toString());
        return out;
    }
}
