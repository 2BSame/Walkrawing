package com.walkrawing.recorder.core

import org.junit.Assert.assertEquals
import org.junit.Test

/** 열 이름·순서가 Sensor Logger(= 음악 쪽이 읽는 형식)와 같은지 본다. */
class SensorLoggerFormatTest {

    @Test
    fun headersMatchSensorLoggerExport() {
        // 실제 Sensor Logger 1.68.1 내보내기(data/548-2-2026-11-17_01-11-30.zip)의 머리줄
        assertEquals("time,seconds_elapsed,z,y,x", SensorLoggerFormat.XYZ_HEADER)
        assertEquals("time,seconds_elapsed,steps", SensorLoggerFormat.PEDOMETER_HEADER)
        // Location은 Sensor Logger 열 중 mslAltitude* 두 개만 뺐다(폰이 거의 비워 둠)
        val sensorLogger = "time,seconds_elapsed,mslAltitudeAccuracy,bearingAccuracy,speedAccuracy," +
            "verticalAccuracy,horizontalAccuracy,speed,altitudeAboveMeanSeaLevel,bearing,altitude,longitude,latitude"
        val ours = SensorLoggerFormat.LOCATION_HEADER.split(',')
        assertEquals(sensorLogger.split(',').filter { !it.startsWith("mslAltitude") && it != "altitudeAboveMeanSeaLevel" }, ours)
        assertEquals("TotalAcceleration.csv", SensorLoggerFormat.TOTAL_ACC)
        assertEquals("Location.csv", SensorLoggerFormat.LOCATION)
        assertEquals("Pedometer.csv", SensorLoggerFormat.PEDOMETER)
    }

    @Test
    fun motionSensorFilesMatchSensorLoggerExport() {
        // Sensor Logger 기록의 Accelerometer.csv, Gyroscope.csv, Orientation.csv 머리줄
        assertEquals("Accelerometer.csv", SensorLoggerFormat.ACCELEROMETER)
        assertEquals("Gyroscope.csv", SensorLoggerFormat.GYROSCOPE)
        assertEquals("Orientation.csv", SensorLoggerFormat.ORIENTATION)
        assertEquals("time,seconds_elapsed,qz,qy,qx,qw,roll,pitch,yaw", SensorLoggerFormat.ORIENTATION_HEADER)
    }

    @Test
    fun orientationRowIsSensorLoggerOrder() {
        val o = Orientation(qx = 0.1f, qy = 0.2f, qz = 0.3f, qw = 0.9f, roll = 0.4f, pitch = -0.5f, yaw = 1.5f)
        assertEquals("7,0.5,0.3,0.2,0.1,0.9,0.4,-0.5,1.5", SensorLoggerFormat.orientationRow(7, 500_000_000, o))
        assertEquals(SensorLoggerFormat.ORIENTATION_HEADER.split(',').size,
            SensorLoggerFormat.orientationRow(7, 0, o).split(',').size)
    }

    @Test
    fun xyzRowIsZyxOrder() {
        val row = SensorLoggerFormat.xyzRow(1794877890998342000L, 97_341_796L, -0.93f, 3.62f, 7.88f)
        assertEquals("1794877890998342000,0.097341796,7.88,3.62,-0.93", row)
    }

    @Test
    fun secondsAreExactWithoutExponent() {
        assertEquals("0", SensorLoggerFormat.seconds(0))
        assertEquals("0.0001", SensorLoggerFormat.seconds(100_000))       // Double.toString이면 1.0E-4
        assertEquals("1.5", SensorLoggerFormat.seconds(1_500_000_000))
        assertEquals("902.000000001", SensorLoggerFormat.seconds(902_000_000_001))
        assertEquals("-7.598008789", SensorLoggerFormat.seconds(-7_598_008_789))
    }

    @Test
    fun locationRowLeavesMissingValuesEmpty() {
        val row = SensorLoggerFormat.locationRow(
            epochNs = 10, sinceStartNs = 1_000_000_000,
            bearingAccuracy = null, speedAccuracy = 0.18f, verticalAccuracy = null,
            horizontalAccuracy = 3.09f, speed = 0.28f, bearing = null, altitude = 151.6,
            longitude = 128.7993313, latitude = 36.5401027,
        )
        assertEquals("10,1,,0.18,,3.09,0.28,,151.6,128.7993313,36.5401027", row)
        assertEquals(SensorLoggerFormat.LOCATION_HEADER.split(',').size, row.split(',').size)
    }

    @Test
    fun eventDetailIsQuotedWhenNeeded() {
        assertEquals("1,0,mark,1 button", SensorLoggerFormat.eventRow(1, 0, "mark", "1 button"))
        assertEquals("1,0,note,\"a, \"\"b\"\" c\"", SensorLoggerFormat.eventRow(1, 0, "note", "a, \"b\"\nc"))
    }

    @Test
    fun parseCsvLineUndoesCsvField() {
        val values = listOf("plain", "with, comma", "with \"quote\"", "", "end")
        val line = values.joinToString(",") { SensorLoggerFormat.csvField(it) }
        assertEquals(values, SensorLoggerFormat.parseCsvLine(line))
    }
}
