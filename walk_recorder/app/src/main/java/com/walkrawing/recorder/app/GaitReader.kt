package com.walkrawing.recorder.app

import android.content.Context
import com.walkrawing.engine.ArtScene
import com.walkrawing.engine.GaitClips
import com.walkrawing.engine.Period
import com.walkrawing.engine.RecordingReader
import java.io.File
import java.util.zip.ZipFile

/**
 * 걸음 조각 재료 읽기(2026-11-25): 그날 기록의 가속도 원본을 다시 열어 1~2초 창 몇 개를 고른다(계산은 engine.GaitClips).
 * 기록은 폰의 기록(세션 폴더) 또는 앱에 든 예시 기록(zip)이다. 못 읽으면 빈 목록(조각 없이도 작품은 만들어진다).
 * 2026-11-26: 기록이 많아도 메모리가 모자라지 않게 한 번에 하나씩 열고 바로 놓는다(GaitClips.forDayLazy).
 */
object GaitReader {
    /** 그날 걸은 시간에 맞춘 조각 수: 3분에 하나쯤, 3~6개 */
    fun count(durationSec: Double) = (durationSec / 180).toInt().coerceIn(3, 6)

    /** 기록의 원본 파일(폰 기록 = 세션 폴더, 예시 = zip). 없으면 null */
    fun file(ctx: Context, r: Period.Record, sessions: List<com.walkrawing.recorder.core.SessionInfo>? = null): File? =
        Examples.fileForKey(ctx, r.source) ?: (sessions ?: Uploads.sessions(ctx)).firstOrNull { it.name == r.source }?.dir

    /** 걸음 조각을 뽑을 때 읽는 CSV(가속도·중력·위치·만보기)의 풀어진 크기(바이트). 메모리 예측에 쓴다. 모르면 0 */
    fun csvBytes(ctx: Context, r: Period.Record, sessions: List<com.walkrawing.recorder.core.SessionInfo>? = null): Long = runCatching {
        val f = file(ctx, r, sessions) ?: return 0L
        val wanted = listOf("accelerometer", "totalacceleration", "gravity", "location", "pedometer")
        fun ok(name: String) = name.substringAfterLast('/').substringAfterLast('\\').lowercase().let { n -> n.endsWith(".csv") && wanted.any { n.startsWith(it) } }
        if (f.isDirectory) f.walkTopDown().filter { it.isFile && ok(it.name) }.sumOf { it.length() }
        else ZipFile(f).use { z -> z.entries().asSequence().filter { !it.isDirectory && ok(it.name) }.sumOf { maxOf(0L, it.size) } }
    }.getOrDefault(0L)

    fun clips(ctx: Context, todays: List<Period.Record>, count: Int): List<ArtScene.Clip> = runCatching {
        val sessions = Uploads.sessions(ctx)
        val loaders = todays.filter { it.path.size >= 2 }.map { r ->
            ({ file(ctx, r, sessions)?.let { runCatching { RecordingReader.load(it) }.getOrNull() } }) to r.path
        }
        GaitClips.forDayLazy(loaders, count)
    }.getOrDefault(emptyList())
}
