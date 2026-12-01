package com.walkrawing.recorder.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Metadata.csv(머리줄 + 값 한 줄). 앞 10열은 Sensor Logger와 같은 이름이고, 뒤에 이 앱의 열을 더했다.
 *  - status: recording(기록 중) / completed(정지 버튼·최대 시간으로 끝남) / interrupted(앱이 죽어서 끝남)
 *  - stop reason: user, notification, max_duration, write_error, service_destroyed, app_killed
 * 값을 바꿀 때는 새 객체를 만든다(withDeviceName, withStop).
 */
public final class SessionMetadata {
    public static final String RECORDING = "recording";
    public static final String COMPLETED = "completed";
    public static final String INTERRUPTED = "interrupted";

    public static final String FORMAT_VERSION = "1";
    public static final String APP = "walk_recorder";
    public static final String HEADER = "version,device name,recording epoch time,recording time,recording timezone," +
        "platform,appVersion,sensors,sampleRateMs,platform version,app,status,stop epoch time,stop reason";

    private final String name;
    private final String deviceName;
    private final long startEpochMs;
    private final String timezone;
    private final String appVersion;
    private final int platformVersion;
    private final List<String> sensors;
    private final int sampleRateMs;
    private final String status;
    private final Long stopEpochMs;      // 아직 기록 중이면 null
    private final String stopReason;

    public SessionMetadata(String name, String deviceName, long startEpochMs, String timezone, String appVersion,
                           int platformVersion, List<String> sensors, int sampleRateMs,
                           String status, Long stopEpochMs, String stopReason) {
        this.name = name;
        this.deviceName = deviceName;
        this.startEpochMs = startEpochMs;
        this.timezone = timezone;
        this.appVersion = appVersion;
        this.platformVersion = platformVersion;
        this.sensors = sensors;
        this.sampleRateMs = sampleRateMs;
        this.status = status;
        this.stopEpochMs = stopEpochMs;
        this.stopReason = stopReason;
    }

    /** 기록을 막 시작한 세션(상태 recording, 끝난 시각 없음) */
    public SessionMetadata(String name, String deviceName, long startEpochMs, String timezone, String appVersion,
                           int platformVersion, List<String> sensors, int sampleRateMs) {
        this(name, deviceName, startEpochMs, timezone, appVersion, platformVersion, sensors, sampleRateMs, RECORDING, null, "");
    }

    public String getName() { return name; }
    public String getDeviceName() { return deviceName; }
    public long getStartEpochMs() { return startEpochMs; }
    public String getTimezone() { return timezone; }
    public String getAppVersion() { return appVersion; }
    public int getPlatformVersion() { return platformVersion; }
    public List<String> getSensors() { return sensors; }
    public int getSampleRateMs() { return sampleRateMs; }
    public String getStatus() { return status; }
    public Long getStopEpochMs() { return stopEpochMs; }
    public String getStopReason() { return stopReason; }

    /** 기기 이름만 바꾼 새 값 */
    public SessionMetadata withDeviceName(String deviceName) {
        return new SessionMetadata(name, deviceName, startEpochMs, timezone, appVersion, platformVersion, sensors, sampleRateMs, status, stopEpochMs, stopReason);
    }

    /** 끝난 상태(상태·끝난 시각·이유)로 바꾼 새 값 */
    public SessionMetadata withStop(String status, Long stopEpochMs, String stopReason) {
        return new SessionMetadata(name, deviceName, startEpochMs, timezone, appVersion, platformVersion, sensors, sampleRateMs, status, stopEpochMs, stopReason);
    }

    public long durationMs(long nowEpochMs) {
        return (stopEpochMs != null ? stopEpochMs : nowEpochMs) - startEpochMs;
    }

    public String toCsv() {
        List<String> values = Arrays.asList(
            FORMAT_VERSION, deviceName, Long.toString(startEpochMs), name, timezone, "android",
            appVersion, String.join("|", sensors), Integer.toString(sampleRateMs), Integer.toString(platformVersion),
            APP, status, stopEpochMs != null ? stopEpochMs.toString() : "", stopReason);
        StringBuilder sb = new StringBuilder(HEADER).append('\n');
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(SensorLoggerFormat.csvField(values.get(i)));
        }
        return sb.append('\n').toString();
    }

    /** toCsv()로 쓴 내용을 읽는다. 형식이 다르면 null. */
    public static SessionMetadata parse(String text) {
        List<String> lines = new ArrayList<>();
        for (String l : text.split("\r?\n", -1)) if (!l.trim().isEmpty()) lines.add(l);
        if (lines.size() < 2) return null;
        List<String> keys = SensorLoggerFormat.parseCsvLine(lines.get(0));
        List<String> vals = SensorLoggerFormat.parseCsvLine(lines.get(1));
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i < Math.min(keys.size(), vals.size()); i++) m.put(keys.get(i), vals.get(i));
        Long start = toLong(m.get("recording epoch time"));
        if (start == null) return null;
        List<String> sensors = new ArrayList<>();
        for (String s : orEmpty(m.get("sensors")).split("\\|")) if (!s.isEmpty()) sensors.add(s);
        Integer platform = toInt(m.get("platform version"));
        Integer rate = toInt(m.get("sampleRateMs"));
        String status = orEmpty(m.get("status"));
        return new SessionMetadata(
            orEmpty(m.get("recording time")), orEmpty(m.get("device name")), start, orEmpty(m.get("recording timezone")),
            orEmpty(m.get("appVersion")), platform != null ? platform : 0, sensors, rate != null ? rate : 0,
            status.isEmpty() ? RECORDING : status, toLong(m.get("stop epoch time")), orEmpty(m.get("stop reason")));
    }

    private static String orEmpty(String s) { return s != null ? s : ""; }
    private static Long toLong(String s) { try { return s == null ? null : Long.parseLong(s); } catch (NumberFormatException e) { return null; } }
    private static Integer toInt(String s) { try { return s == null ? null : Integer.parseInt(s); } catch (NumberFormatException e) { return null; } }

    @Override public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof SessionMetadata)) return false;
        SessionMetadata t = (SessionMetadata) o;
        return startEpochMs == t.startEpochMs && platformVersion == t.platformVersion && sampleRateMs == t.sampleRateMs &&
            name.equals(t.name) && deviceName.equals(t.deviceName) && timezone.equals(t.timezone) && appVersion.equals(t.appVersion) &&
            sensors.equals(t.sensors) && status.equals(t.status) && Objects.equals(stopEpochMs, t.stopEpochMs) && stopReason.equals(t.stopReason);
    }

    @Override public int hashCode() {
        return Objects.hash(name, deviceName, startEpochMs, timezone, appVersion, platformVersion, sensors, sampleRateMs, status, stopEpochMs, stopReason);
    }
}
