package com.walkrawing.recorder.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.File

/**
 * 앱에 든 기본 데이터(2026-12-06 사용자 지시: 예시 데이터를 빼고, 사용자가 준 기록 중 좋은 것 일부 + 미리 만든 하루 노래·3D 영상 하나).
 *  - assets/starter/walkrawing_starter.zip: 기록 내보내기(Backup)와 같은 모양의 zip(걸음 기록 + 앨범 + 영상).
 *    저장소에는 넣지 않는다(GPS). walk_recorder/starter/에 두면 빌드할 때 app/build.gradle.kts의 copyStarter가 넣는다.
 *  - 앱을 처음 열 때 한 번만 가져온다(Backup.import로 합치기). 그 뒤 사용자가 지운 것은 다시 생기지 않는다.
 *  - 가져온 것은 폰에서 잰 기록·만든 앨범·영상과 똑같이 다룬다(지우기·다시 만들기 모두 됨).
 */
object Starter {
    private const val ASSET = "starter/walkrawing_starter.zip"
    private const val PREFS = "starter"
    private const val KEY = "seeded_v1"

    /** 지금 기본 데이터를 가져오는 중인지(홈 화면 안내) */
    @Volatile var busy = false; private set

    private fun has(ctx: Context) = runCatching { ctx.assets.list("starter")?.contains("walkrawing_starter.zip") == true }.getOrDefault(false)

    /** 처음 열었을 때 한 번: 뒤에서 가져오고, 끝나면 onDone(화면 스레드) */
    fun seedIfNeeded(ctx: Context, onDone: () -> Unit) {
        val app = ctx.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY, false) || busy) return
        if (!has(app)) { prefs.edit().putBoolean(KEY, true).apply(); return }
        busy = true
        Thread({
            val ok = runCatching { app.assets.open(ASSET).use { Backup.import(Backup.roots(app), it) } }.isSuccess
            if (ok) prefs.edit().putBoolean(KEY, true).apply()
            busy = false
            Handler(Looper.getMainLooper()).post(onDone)
        }, "starter").start()
    }

    /**
     * 앱에 든 파일(assets)을 폰 저장소로 풀어 둔다. 앱을 새로 설치·업데이트했을 때만 다시 푼다(옆에 .stamp로 설치 시각을 적어 둠).
     * assets.openFd로 크기를 재지 않는다: APK 안에서 압축된 파일은 openFd로 열 수 없다(2026-11-24 폰에서 곡 만들기 실패 원인).
     */
    fun unpackAsset(ctx: Context, asset: String, out: File): File {
        val stamp = File(out.path + ".stamp")
        val ver = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime.toString() }.getOrDefault("0")
        if (!out.isFile || !stamp.isFile || stamp.readText() != ver) {
            out.parentFile!!.mkdirs()
            val tmp = File(out.path + ".part")
            ctx.assets.open(asset).use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
            out.delete()
            check(tmp.renameTo(out)) { "파일을 풀지 못했습니다: $asset" }
            stamp.writeText(ver)
        }
        return out
    }
}
