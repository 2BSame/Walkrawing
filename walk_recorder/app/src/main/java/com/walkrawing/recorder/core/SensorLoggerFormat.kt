package com.walkrawing.recorder.core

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
object SensorLoggerFormat {
    /** 중력 포함 가속도(TYPE_ACCELEROMETER). 음악 쪽이 가장 먼저 찾는 파일이다. */
    const val TOTAL_ACC = "TotalAcceleration.csv"
    /**
     * 중력을 뺀 가속도(TYPE_LINEAR_ACCELERATION). Sensor Logger의 Accelerometer.csv와 같은 뜻이다.
     * 음악 쪽은 TotalAcceleration.csv가 있으면 이 파일을 쓰지 않는다.
     */
    const val ACCELEROMETER = "Accelerometer.csv"
    /** 자이로(TYPE_GYROSCOPE, rad/s). */
    const val GYROSCOPE = "Gyroscope.csv"
    /** 방향(회전 벡터 -> 사원수, roll·pitch·yaw 라디안). 값은 Orientation.fromRotationVector를 본다. */
    const val ORIENTATION = "Orientation.csv"
    /** 중력 벡터(TYPE_GRAVITY). 기본으로는 기록하지 않는다(RecorderConfig.RECORD_GRAVITY). */
    const val GRAVITY = "Gravity.csv"
    const val LOCATION = "Location.csv"
    /** 폰 만보기(TYPE_STEP_COUNTER). 기록 시작 뒤 걸음 수, 0부터. 음악 쪽은 감지 걸음과 비교만 한다. */
    const val PEDOMETER = "Pedometer.csv"
    /** 이 앱만의 파일: 시작·정지·화면 켜짐/꺼짐·배터리·끊김·표시. 음악 쪽은 읽지 않는다. */
    const val EVENTS = "Events.csv"
    /** 세션 정보 한 줄. Sensor Logger Metadata.csv 열에 상태(status) 등을 더했다. */
    const val METADATA = "Metadata.csv"

    const val XYZ_HEADER = "time,seconds_elapsed,z,y,x"
    const val LOCATION_HEADER =
        "time,seconds_elapsed,bearingAccuracy,speedAccuracy,verticalAccuracy," +
            "horizontalAccuracy,speed,bearing,altitude,longitude,latitude"
    const val ORIENTATION_HEADER = "time,seconds_elapsed,qz,qy,qx,qw,roll,pitch,yaw"
    const val PEDOMETER_HEADER = "time,seconds_elapsed,steps"
    const val EVENTS_HEADER = "time,seconds_elapsed,event,detail"

    /** 가속도·중력 한 줄. 열 순서가 z,y,x 인 것은 Sensor Logger와 맞추기 위해서다. */
    fun xyzRow(epochNs: Long, sinceStartNs: Long, x: Float, y: Float, z: Float): String =
        StringBuilder(96)
            .append(epochNs).append(',').append(seconds(sinceStartNs))
            .append(',').append(z).append(',').append(y).append(',').append(x)
            .toString()

    /** 위치 한 줄. 폰이 주지 않은 값(null)은 빈 칸으로 둔다(음악 쪽에서 NaN). */
    fun locationRow(
        epochNs: Long,
        sinceStartNs: Long,
        bearingAccuracy: Float?,
        speedAccuracy: Float?,
        verticalAccuracy: Float?,
        horizontalAccuracy: Float?,
        speed: Float?,
        bearing: Float?,
        altitude: Double?,
        longitude: Double,
        latitude: Double,
    ): String {
        val sb = StringBuilder(160).append(epochNs).append(',').append(seconds(sinceStartNs))
        for (v in arrayOf<Number?>(bearingAccuracy, speedAccuracy, verticalAccuracy,
            horizontalAccuracy, speed, bearing, altitude)) {
            sb.append(',')
            if (v != null) sb.append(v)
        }
        return sb.append(',').append(longitude).append(',').append(latitude).toString()
    }

    /** 방향 한 줄. 열 순서 qz,qy,qx,qw,roll,pitch,yaw 는 Sensor Logger와 같다. */
    fun orientationRow(epochNs: Long, sinceStartNs: Long, o: Orientation): String =
        StringBuilder(160)
            .append(epochNs).append(',').append(seconds(sinceStartNs))
            .append(',').append(o.qz).append(',').append(o.qy).append(',').append(o.qx).append(',').append(o.qw)
            .append(',').append(o.roll).append(',').append(o.pitch).append(',').append(o.yaw)
            .toString()

    fun pedometerRow(epochNs: Long, sinceStartNs: Long, steps: Long): String =
        "$epochNs,${seconds(sinceStartNs)},$steps"

    fun eventRow(epochNs: Long, sinceStartNs: Long, event: String, detail: String): String =
        "$epochNs,${seconds(sinceStartNs)},${csvField(event)},${csvField(detail)}"

    /** 나노초 -> "12.345678901" 처럼 정확한 소수 초. 끝의 0은 지운다. 지수 표기(1.0E-4)는 쓰지 않는다. */
    fun seconds(ns: Long): String {
        val negative = ns < 0
        val abs = if (negative) -ns else ns
        val whole = abs / 1_000_000_000L
        val frac = (abs % 1_000_000_000L).toString().padStart(9, '0').trimEnd('0')
        val sb = StringBuilder(24)
        if (negative) sb.append('-')
        sb.append(whole)
        if (frac.isNotEmpty()) sb.append('.').append(frac)
        return sb.toString()
    }

    /** CSV 칸 하나. 쉼표·따옴표가 있으면 따옴표로 감싼다. 줄바꿈은 공백으로 바꾼다(한 줄 = 한 행). */
    fun csvField(value: String): String {
        val s = value.replace('\r', ' ').replace('\n', ' ')
        return if (s.contains(',') || s.contains('"')) "\"" + s.replace("\"", "\"\"") + "\"" else s
    }

    /** csvField로 쓴 한 줄을 다시 칸으로 나눈다(Metadata.csv 읽기용). */
    fun parseCsvLine(line: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                quoted && c == '"' && i + 1 < line.length && line[i + 1] == '"' -> { cur.append('"'); i++ }
                c == '"' -> quoted = !quoted
                c == ',' && !quoted -> { out.add(cur.toString()); cur.setLength(0) }
                else -> cur.append(c)
            }
            i++
        }
        out.add(cur.toString())
        return out
    }
}
