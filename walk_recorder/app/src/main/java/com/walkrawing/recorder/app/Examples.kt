package com.walkrawing.recorder.app

import android.content.Context
import java.io.File

/**
 * 앱에 든 예시 걸음 기록(2026-11-24 사용자 지시): music/data의 실제 Sensor Logger 기록 3개를 빌드할 때 assets/examples에 넣는다.
 *  - 저장소에는 넣지 않는다(GPS). app/build.gradle.kts의 copyExampleRecords가 빌드할 때 복사한다.
 *  - 아직 걷지 않았어도 곡·표지·영상을 만들어 볼 수 있게, 폰의 기록과 똑같이 쓴다(이름은 example_<파일 이름>).
 */
object Examples {
    private const val DIR = "examples"
    const val PREFIX = "example_"

    /** 예시 기록 파일 이름(.zip) */
    fun names(ctx: Context): List<String> =
        runCatching { ctx.assets.list(DIR)?.filter { it.endsWith(".zip") }?.sorted() }.getOrNull() ?: emptyList()

    /** 기록 이름(example_…) — PhoneMaker의 Record.source, 표지 편집기의 /rec/<이름>.zip */
    fun key(name: String) = PREFIX + name.removeSuffix(".zip")

    /** 예시 기록을 파일로(분석·표지 편집기는 파일 경로로 읽는다). 크기가 같으면 다시 풀지 않는다 */
    fun file(ctx: Context, name: String): File {
        val out = File(ctx.filesDir, "$DIR/$name")
        val len = runCatching { ctx.assets.openFd("$DIR/$name").use { it.length } }.getOrDefault(-1L)
        if (!out.isFile || (len >= 0 && out.length() != len)) {
            out.parentFile!!.mkdirs()
            val tmp = File(out.path + ".part")
            ctx.assets.open("$DIR/$name").use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
            tmp.renameTo(out)
        }
        return out
    }

    /** 기록 이름(example_…)으로 파일 찾기. 예시가 아니면 null */
    fun fileForKey(ctx: Context, key: String): File? {
        if (!key.startsWith(PREFIX)) return null
        val name = names(ctx).firstOrNull { key(it) == key } ?: return null
        return file(ctx, name)
    }
}
