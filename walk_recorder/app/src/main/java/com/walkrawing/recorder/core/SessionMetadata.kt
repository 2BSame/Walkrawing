package com.walkrawing.recorder.core

import com.walkrawing.recorder.core.SensorLoggerFormat.csvField
import com.walkrawing.recorder.core.SensorLoggerFormat.parseCsvLine

/**
 * Metadata.csv(머리줄 + 값 한 줄). 앞 10열은 Sensor Logger와 같은 이름이고, 뒤에 이 앱의 열을 더했다.
 *  - status: recording(기록 중) / completed(정지 버튼·최대 시간으로 끝남) / interrupted(앱이 죽어서 끝남)
 *  - stop reason: user, notification, max_duration, write_error, service_destroyed, app_killed
 */
data class SessionMetadata(
    val name: String,
    val deviceName: String,
    val startEpochMs: Long,
    val timezone: String,
    val appVersion: String,
    val platformVersion: Int,
    val sensors: List<String>,
    val sampleRateMs: Int,
    val status: String = RECORDING,
    val stopEpochMs: Long? = null,
    val stopReason: String = "",
) {
    fun durationMs(nowEpochMs: Long): Long = (stopEpochMs ?: nowEpochMs) - startEpochMs

    fun toCsv(): String {
        val values = listOf(
            FORMAT_VERSION, deviceName, startEpochMs.toString(), name, timezone, "android",
            appVersion, sensors.joinToString("|"), sampleRateMs.toString(), platformVersion.toString(),
            APP, status, stopEpochMs?.toString() ?: "", stopReason,
        )
        return HEADER + "\n" + values.joinToString(",") { csvField(it) } + "\n"
    }

    companion object {
        const val RECORDING = "recording"
        const val COMPLETED = "completed"
        const val INTERRUPTED = "interrupted"

        const val FORMAT_VERSION = "1"
        const val APP = "walk_recorder"
        const val HEADER = "version,device name,recording epoch time,recording time,recording timezone," +
            "platform,appVersion,sensors,sampleRateMs,platform version,app,status,stop epoch time,stop reason"

        /** toCsv()로 쓴 내용을 읽는다. 형식이 다르면 null. */
        fun parse(text: String): SessionMetadata? {
            val lines = text.lines().filter { it.isNotBlank() }
            if (lines.size < 2) return null
            val keys = parseCsvLine(lines[0])
            val vals = parseCsvLine(lines[1])
            val m = keys.zip(vals).toMap()
            val start = m["recording epoch time"]?.toLongOrNull() ?: return null
            return SessionMetadata(
                name = m["recording time"].orEmpty(),
                deviceName = m["device name"].orEmpty(),
                startEpochMs = start,
                timezone = m["recording timezone"].orEmpty(),
                appVersion = m["appVersion"].orEmpty(),
                platformVersion = m["platform version"]?.toIntOrNull() ?: 0,
                sensors = m["sensors"].orEmpty().split('|').filter { it.isNotEmpty() },
                sampleRateMs = m["sampleRateMs"]?.toIntOrNull() ?: 0,
                status = m["status"].orEmpty().ifEmpty { RECORDING },
                stopEpochMs = m["stop epoch time"]?.toLongOrNull(),
                stopReason = m["stop reason"].orEmpty(),
            )
        }
    }
}
