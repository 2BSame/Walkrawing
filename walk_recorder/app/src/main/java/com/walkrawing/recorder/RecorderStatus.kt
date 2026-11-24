package com.walkrawing.recorder

import android.content.Context
import java.io.File

/**
 * 서비스가 1초마다 갱신하고 화면이 1초마다 읽는 현재 상태.
 * 같은 프로세스 안에서만 공유한다. 앱이 죽으면 기본값(기록 안 함)으로 돌아간다.
 */
object RecorderStatus {
    data class Snapshot(
        val recording: Boolean = false,
        val sessionName: String? = null,
        val elapsedSec: Double = 0.0,
        val accRows: Long = 0,
        val accRateHz: Double = 0.0,
        val accMaxGapSec: Double = 0.0,
        val accGaps: Int = 0,
        /** 가속도 말고 기록 중인 움직임 센서와 빈도. 예: "중력제외 60Hz  자이로 60Hz  방향 60Hz" */
        val otherSensors: String = "",
        val locRows: Long = 0,
        val locAccuracyM: Float? = null,
        val locationProvider: String = "none",
        val phoneSteps: Long? = null,
        val marks: Int = 0,
        val screenOn: Boolean = true,
        val fgsTypes: String = "",
        val warnings: List<String> = emptyList(),
    )

    @Volatile
    var current: Snapshot = Snapshot()

    /** 마지막으로 끝난 기록의 이름과 이유. 화면에 보여 준다. */
    @Volatile
    var lastResult: String? = null

    /** 자동 걸음 기록이 서비스에서 돌고 있는지(앱 프로세스가 죽으면 false로 돌아간다) */
    @Volatile
    var autoRunning: Boolean = false

    /** 자동 걸음 기록 상태 글(예: "기다리는 중", "밖인지 확인하는 중(GPS)", "자동 기록 중 · 34분 남음") */
    @Volatile
    var autoState: String = ""
}

/** 기록 폴더 위치: /sdcard/Android/data/com.walkrawing.recorder/files/sessions/ (USB·adb로 꺼낼 수 있다) */
fun sessionsRoot(context: Context): File =
    File(context.getExternalFilesDir(null) ?: context.filesDir, "sessions")

/** 공유용 zip을 잠깐 두는 곳(FileProvider가 여기만 내보낸다). */
fun exportsDir(context: Context): File = File(context.cacheDir, "exports")
