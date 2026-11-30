package com.walkrawing.recorder.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.walkrawing.recorder.R

/**
 * 곡 만들기 진행 알림(2026-11-30 사용자 지시: 어느 곡을 만드는 중인지, 앱을 내려도 위 알림에서 진행을 보게).
 *  - 만들기를 시작하면 포그라운드 서비스로 알림을 띄운다: "곡 3/10 만드는 중" + 지금 곡 이름·장르 + 단계 문구 + 진행 막대.
 *    포그라운드 서비스라 앱을 내려도 안드로이드가 곡 만들기를 멈추지 않는다.
 *  - 다 만들면 서비스를 내리고 "곡을 만들었습니다" 알림(누르면 보관함)을, 실패하면 오류 코드 알림을 남긴다.
 *  - 실제 작업은 화면 쪽 코루틴이 하고, 이 서비스는 알림만 들고 있다.
 */
class WorkService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return START_NOT_STICKY }
        val n = build(this)
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTE_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(NOTE_ID, n)
        return START_NOT_STICKY
    }

    companion object {
        private const val CHANNEL = "work"
        private const val NOTE_ID = 7301
        private const val DONE_ID = 7302
        private const val STOP = "walkrawing.work.stop"

        @Volatile private var title = ""          // "11/26 하루"
        @Volatile private var song = ""           // "07:00 걸음 · 풍악"
        @Volatile private var phrase = ""         // "악기를 조율하고 연주하고 있습니다"
        @Volatile private var eta = ""            // "곡 3/10 · 약 4분 남음"
        @Volatile private var done = 0
        @Volatile private var total = 0
        @Volatile var running = false; private set

        private fun channel(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null)
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "곡 만들기", NotificationManager.IMPORTANCE_LOW))
        }

        private fun openMake(ctx: Context, tab: String) = PendingIntent.getActivity(ctx, if (tab == "make") 11 else 12,
            Intent(ctx, AppActivity::class.java).putExtra("tab", tab).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        private fun build(ctx: Context): Notification {
            channel(ctx)
            val head = if (total > 0) "곡 ${minOf(done + 1, total)}/$total 만드는 중" else "곡 만들기 준비 중"
            val line = listOf(song, phrase).filter { it.isNotBlank() }.joinToString(" · ")
            return NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_walk)
                .setContentTitle(if (title.isNotBlank()) "$head · $title" else head)
                .setContentText(line.ifBlank { "걸음 기록을 펼쳐 보고 있습니다" })
                .setStyle(NotificationCompat.BigTextStyle().bigText(listOf(line, eta).filter { it.isNotBlank() }.joinToString("\n")))
                .setSubText(eta.ifBlank { null })
                .setProgress(maxOf(total, 1), done, total == 0)
                .setOngoing(true).setSilent(true).setOnlyAlertOnce(true)
                .setContentIntent(openMake(ctx, "make"))
                .build()
        }

        /** 만들기 시작(화면에서 버튼을 눌렀을 때: 앱이 앞에 있어서 포그라운드 서비스를 시작할 수 있다) */
        fun start(ctx: Context, albumTitle: String) {
            title = albumTitle; song = ""; phrase = ""; eta = ""; done = 0; total = 0; running = true
            ctx.getSystemService(NotificationManager::class.java).cancel(DONE_ID)
            runCatching { ctx.startForegroundService(Intent(ctx, WorkService::class.java)) }
        }

        /** 진행 바꾸기: 지금 곡(이름·장르), 단계 문구, 남은 시간, 끝낸 곡 수 / 전체 */
        fun update(ctx: Context, songLabel: String?, stepPhrase: String?, etaText: String?, doneSongs: Int?, totalSongs: Int?) {
            if (!running) return
            songLabel?.let { song = it }; stepPhrase?.let { phrase = it }; etaText?.let { eta = it }
            doneSongs?.let { done = it }; totalSongs?.let { total = it }
            runCatching { ctx.getSystemService(NotificationManager::class.java).notify(NOTE_ID, build(ctx)) }
        }

        /** 끝: 진행 알림을 내리고 결과 알림(누르면 보관함 또는 만들기)을 남긴다 */
        fun finish(ctx: Context, ok: Boolean, message: String) {
            running = false
            runCatching { ctx.stopService(Intent(ctx, WorkService::class.java)) }          // 서비스가 내려가며 진행 알림도 사라진다
            runCatching { ctx.getSystemService(NotificationManager::class.java).cancel(NOTE_ID) }
            channel(ctx)
            val n = NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_walk)
                .setContentTitle(if (ok) "곡을 만들었습니다" else "곡을 만들지 못했습니다")
                .setContentText(message).setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setAutoCancel(true)
                .setContentIntent(openMake(ctx, if (ok) "library" else "make"))
                .build()
            runCatching { ctx.getSystemService(NotificationManager::class.java).notify(DONE_ID, n) }
        }
    }
}
