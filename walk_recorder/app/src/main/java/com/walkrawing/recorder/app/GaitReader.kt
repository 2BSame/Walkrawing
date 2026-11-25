package com.walkrawing.recorder.app

import android.content.Context
import com.walkrawing.engine.ArtScene
import com.walkrawing.engine.GaitClips
import com.walkrawing.engine.Period
import com.walkrawing.engine.RecordingReader
import java.io.File

/**
 * 걸음 조각 재료 읽기(2026-11-25): 그날 기록의 가속도 원본을 다시 열어 1~2초 창 몇 개를 고른다(계산은 engine.GaitClips).
 * 기록은 폰의 기록(세션 폴더) 또는 앱에 든 예시 기록(zip)이다. 못 읽으면 빈 목록(조각 없이도 작품은 만들어진다).
 */
object GaitReader {
    /** 그날 걸은 시간에 맞춘 조각 수: 3분에 하나쯤, 3~6개 */
    fun count(durationSec: Double) = (durationSec / 180).toInt().coerceIn(3, 6)

    fun clips(ctx: Context, todays: List<Period.Record>, count: Int): List<ArtScene.Clip> = runCatching {
        val sessions by lazy { Uploads.sessions(ctx) }
        val pairs = todays.filter { it.path.size >= 2 }.mapNotNull { r ->
            val f: File? = Examples.fileForKey(ctx, r.source) ?: sessions.firstOrNull { it.name == r.source }?.dir
            f?.let { file -> runCatching { RecordingReader.load(file) to r.path }.getOrNull() }
        }
        // 기록 하나를 못 읽으면 진행도가 어긋나므로, 모두 읽었을 때만 쓴다
        if (pairs.size != todays.count { it.path.size >= 2 }) emptyList() else GaitClips.forDay(pairs, count)
    }.getOrDefault(emptyList())
}
