package com.walkrawing.recorder;

import java.util.Collections;
import java.util.List;

/**
 * 서비스가 1초마다 갱신하고 화면이 1초마다 읽는 현재 상태.
 * 같은 프로세스 안에서만 공유한다. 앱이 죽으면 기본값(기록 안 함)으로 돌아간다.
 */
public final class RecorderStatus {
    private RecorderStatus() {}

    /** 기록 중인 세션의 한 시점 상태(바꾸지 않는 값). 기록하지 않을 때는 new Snapshot() */
    public static final class Snapshot {
        private final boolean recording;
        private final String sessionName;
        private final double elapsedSec;
        private final long accRows;
        private final double accRateHz;
        private final double accMaxGapSec;
        private final int accGaps;
        private final String otherSensors;
        private final long locRows;
        private final Float locAccuracyM;
        private final String locationProvider;
        private final Long phoneSteps;
        private final int marks;
        private final boolean screenOn;
        private final String fgsTypes;
        private final List<String> warnings;

        public Snapshot(boolean recording, String sessionName, double elapsedSec, long accRows, double accRateHz,
                        double accMaxGapSec, int accGaps, String otherSensors, long locRows, Float locAccuracyM,
                        String locationProvider, Long phoneSteps, int marks, boolean screenOn, String fgsTypes,
                        List<String> warnings) {
            this.recording = recording;
            this.sessionName = sessionName;
            this.elapsedSec = elapsedSec;
            this.accRows = accRows;
            this.accRateHz = accRateHz;
            this.accMaxGapSec = accMaxGapSec;
            this.accGaps = accGaps;
            this.otherSensors = otherSensors;
            this.locRows = locRows;
            this.locAccuracyM = locAccuracyM;
            this.locationProvider = locationProvider;
            this.phoneSteps = phoneSteps;
            this.marks = marks;
            this.screenOn = screenOn;
            this.fgsTypes = fgsTypes;
            this.warnings = warnings;
        }

        /** 기록하지 않는 상태 */
        public Snapshot() {
            this(false, null, 0.0, 0, 0.0, 0.0, 0, "", 0, null, "none", null, 0, true, "", Collections.emptyList());
        }

        public boolean getRecording() { return recording; }
        public String getSessionName() { return sessionName; }
        public double getElapsedSec() { return elapsedSec; }
        public long getAccRows() { return accRows; }
        public double getAccRateHz() { return accRateHz; }
        public double getAccMaxGapSec() { return accMaxGapSec; }
        public int getAccGaps() { return accGaps; }
        /** 가속도 말고 기록 중인 움직임 센서와 빈도. 예: "중력제외 60Hz  자이로 60Hz  방향 60Hz" */
        public String getOtherSensors() { return otherSensors; }
        public long getLocRows() { return locRows; }
        public Float getLocAccuracyM() { return locAccuracyM; }
        public String getLocationProvider() { return locationProvider; }
        public Long getPhoneSteps() { return phoneSteps; }
        public int getMarks() { return marks; }
        public boolean getScreenOn() { return screenOn; }
        public String getFgsTypes() { return fgsTypes; }
        public List<String> getWarnings() { return warnings; }
    }

    /** 지금 상태 */
    public static volatile Snapshot current = new Snapshot();

    /** 마지막으로 끝난 기록의 이름과 이유. 화면에 보여 준다. */
    public static volatile String lastResult = null;

    /** 자동 걸음 기록이 서비스에서 돌고 있는지(앱 프로세스가 죽으면 false로 돌아간다) */
    public static volatile boolean autoRunning = false;

    /** 자동 걸음 기록 상태 글(예: "기다리는 중", "밖인지 확인하는 중(GPS)", "자동 기록 중 · 34분 남음") */
    public static volatile String autoState = "";
}
