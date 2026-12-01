package com.walkrawing.recorder.core;

/**
 * TYPE_STEP_COUNTER는 부팅 뒤 누적 걸음 수를 준다. 이것을 기록 시작 뒤 걸음 수(0부터)로 바꾼다.
 * Sensor Logger의 Pedometer.csv steps 열과 같은 뜻이다.
 * 값이 줄어들면(센서가 0으로 리셋) 그때까지 센 걸음에 이어서 더한다.
 */
public class StepBaseline {
    private long base = -1L;
    private long last = -1L;
    private long carried = 0L;

    public long toSession(long cumulative) {
        if (base < 0) {
            base = cumulative;
            last = cumulative;
            return 0L;
        }
        if (cumulative < last) {         // 리셋: 리셋 전까지 센 걸음을 남기고 0부터 다시 센다
            carried += last - base;
            base = 0L;
        }
        last = cumulative;
        return carried + (cumulative - base);
    }
}
