package com.walkrawing.recorder.app

import android.content.Context
import java.io.File

/**
 * 곡 만들기 진행 단계(2026-11-24: 폰에서 곡 만들기가 아무 말 없이 꺼져서 넣음).
 *  - 지금 하는 단계를 화면에 보여 주고(listener), 파일(filesDir/last_step.txt)에도 적어 둔다.
 *  - 끝나면 파일을 지운다. 앱이 통째로 꺼지면(소리 엔진 C 코드 충돌·메모리 부족) 파일이 남아,
 *    다음에 만들기 화면에서 "지난번에 어느 단계에서 멈췄는지"를 보여 준다.
 *  - 화면에는 단계 이름 대신 알기 쉬운 문구(Friendly)와 남은 시간을 보여 준다(2026-11-24 사용자 지시).
 */
object Step {
    private var file: File? = null
    /** (지금 단계, 시작부터 지난 초) */
    @Volatile var listener: ((String, Long) -> Unit)? = null
    private var t0 = 0L

    /** 지금 몇 번째 곡(1부터)과 전체 곡 수, 그 곡을 시작한 초. "곡 i/n …" 단계에서 정해진다 */
    @Volatile var song = 0; private set
    @Volatile var songs = 0; private set
    @Volatile var songStartSec = 0L; private set
    /** 지금 만드는 곡 이름·장르("07:00 걸음 · 재즈"). PhoneMaker가 곡마다 정한다(2026-11-30: 어느 곡을 만드는 중인지 보이게) */
    @Volatile var songLabel = ""

    private fun f(ctx: Context) = File(ctx.filesDir, "last_step.txt")

    fun begin(ctx: Context) { file = f(ctx); t0 = System.currentTimeMillis(); song = 0; songs = 0; songStartSec = 0; songLabel = ""; set("준비 중") }

    @Volatile var current: String? = null; private set

    fun elapsedSec() = (System.currentTimeMillis() - t0) / 1000

    fun set(text: String) {
        current = text
        val sec = elapsedSec()
        Regex("""곡 (\d+)/(\d+)""").find(text)?.let { m ->
            val i = m.groupValues[1].toInt()
            if (i != song) { song = i; songStartSec = sec }
            songs = m.groupValues[2].toInt()
        }
        runCatching { file?.writeText(text) }
        listener?.invoke(text, sec)
    }

    fun end() { runCatching { file?.delete() }; file = null; listener = null; current = null; songLabel = "" }

    /** 지난번에 끝나지 않은 단계(앱이 꺼졌으면). 없으면 null */
    fun unfinished(ctx: Context): String? = f(ctx).takeIf { it.isFile && file == null }?.readText()
    fun clear(ctx: Context) { f(ctx).delete() }
}

/** 만드는 동안 보여 줄 알기 쉬운 문구와 남은 시간 */
object Friendly {
    /** 단계 이름 → 문구 */
    fun phrase(step: String): String = when {
        "준비" in step -> "걸음 기록을 펼쳐 보고 있습니다"
        "작곡" in step -> "걸음걸이를 음악가에게 들려주고 있습니다"
        "사운드폰트" in step -> "악기를 꺼내 먼지를 털고 있습니다"
        "소리 엔진" in step -> "무대 조명을 켜고 있습니다"
        "국악" in step -> "국악 연주자를 모시고 있습니다"
        "연주 중" in step -> "악기를 조율하고 연주하고 있습니다"
        "읽는 중" in step -> "연주를 녹음해 들어 보고 있습니다"
        "마무리" in step -> "소리를 매만지고 있습니다"
        "MP3" in step -> "앨범에 곡을 담고 있습니다"
        else -> "곡을 만들고 있습니다"
    }

    /** "곡 2/4 · 약 3분 남음". 곡 하나 평균은 끝낸 곡으로 재고, 아직 없으면 75초로 본다 */
    fun progress(sec: Long): String {
        val n = Step.songs; val i = Step.song
        if (n <= 0 || i <= 0) return ""
        val done = i - 1
        val avg = if (done > 0) Step.songStartSec.toDouble() / done else 75.0
        val left = (avg * n - sec).toLong()
        val eta = when {
            left <= 15 -> "곧 끝납니다"
            left < 60 -> "약 ${left}초 남음"
            else -> "약 ${(left + 30) / 60}분 남음"
        }
        return "곡 $i/$n · $eta"
    }
}

/**
 * 오류 코드(2026-11-24 사용자 지시: 오류를 코드로). 화면에는 코드와 짧은 이유만 보여 주고, 자세한 내용은 기록(logcat)에 남긴다.
 *  W-10 걸음 기록을 읽지 못함          W-20 곡 쓰기(작곡) 실패
 *  W-30 악기 소리 파일(사운드폰트·국악 녹음) 문제   W-40 악기 연주(FluidSynth) 실패
 *  W-50 폰 메모리 부족                 W-60 소리 다듬기(믹스) 실패
 *  W-70 저장(MP3·파일) 실패            W-80 앱이 도중에 꺼짐
 *  W-99 알 수 없는 문제
 */
object ErrorCode {
    fun of(e: Throwable?, step: String?): Pair<String, String> {
        val s = step ?: ""
        return when {
            e is OutOfMemoryError -> "W-50" to "폰 메모리가 모자랐습니다. 다른 앱을 닫고 다시 해 보세요"
            "준비" in s || "기록" in s -> "W-10" to "걸음 기록을 읽지 못했습니다"
            "작곡" in s -> "W-20" to "곡을 쓰다가 멈췄습니다"
            "사운드폰트" in s || "국악" in s -> "W-30" to "악기 소리 파일을 열지 못했습니다"
            "소리 엔진" in s || "연주" in s || "읽는 중" in s -> "W-40" to "악기를 연주하지 못했습니다"
            "마무리" in s -> "W-60" to "소리를 다듬다가 멈췄습니다"
            "MP3" in s || e is java.io.IOException -> "W-70" to "곡을 저장하지 못했습니다(저장 공간을 확인해 주세요)"
            e == null -> "W-80" to "곡을 만드는 도중에 앱이 꺼졌습니다"
            else -> "W-99" to "알 수 없는 문제가 생겼습니다"
        }
    }
}
