package com.walkrawing.recorder.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.walkrawing.recorder.R

/**
 * 재생 목록과 지금 곡. 화면(아래 재생 막대·앨범 화면)은 Player.listen으로 바뀐 것을 듣는다.
 * 실제 소리는 PlaybackService(포그라운드 서비스)가 내므로 화면을 꺼도 계속 재생된다.
 * 곡은 폰에 받아 둔 파일(Offline)이 있으면 그것을, 없으면 PC에서 바로 스트리밍한다.
 */
object Player {
    data class Song(
        val key: String, val title: String, val sub: String, val genre: String,
        val serverPath: String,           // /library/... (스트리밍)
        val localPath: String?,           // 폰에 받은 파일
        val coverPath: String,            // /library/... 표지(없으면 "")
        val ownerAlbum: String? = null, val ownerOrder: Int? = null, val ownerMine: String? = null, val ownerSid: String? = null,
    )

    var queue: List<Song> = emptyList(); private set
    var index = -1; private set
    var playing = false; internal set
    var position = 0; internal set
    var duration = 0; internal set
    val current: Song? get() = queue.getOrNull(index)
    private val listeners = mutableListOf<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    fun listen(fn: () -> Unit) { listeners += fn }
    fun unlisten(fn: () -> Unit) { listeners -= fn }
    internal fun changed() = main.post { listeners.toList().forEach { it() } }

    fun songOf(context: Context, a: Album, t: Track) = Song(
        "a:${a.id}:${t.order}", t.title, "${a.title} · ${genreName(t.genre)}", t.genre,
        "/library/${a.id}/${Pc.enc(t.file)}", Offline.file(context, a.id, t.file)?.path, a.coverPath,
        ownerAlbum = a.id, ownerOrder = t.order,
    )
    /** 폰의 나만의 보관함(LocalMine) 곡: 복사해 둔 파일로 재생 */
    fun songOf(context: Context, c: Mine, s: MineSong) = songOf(c, s).copy(localPath = LocalMine.songFile(context, c.id, s)?.path)
    fun songOf(c: Mine, s: MineSong) = Song(
        "m:${c.id}:${s.sid}", s.title, "${c.name} · ${genreName(s.genre)}", s.genre,
        "/library/_mine/${c.id}/${s.file}", null, c.songCover(s), ownerMine = c.id, ownerSid = s.sid,
    )

    fun play(context: Context, songs: List<Song>, start: Int = 0) {
        if (songs.isEmpty()) return
        queue = songs
        index = start.coerceIn(0, songs.size - 1)
        PlaybackService.send(context, PlaybackService.PLAY_CURRENT)
        changed()
    }
    fun isPlaying(key: String) = current?.key == key
    fun toggle(context: Context) = PlaybackService.send(context, PlaybackService.TOGGLE)
    fun next(context: Context) { if (index < queue.size - 1) { index++; PlaybackService.send(context, PlaybackService.PLAY_CURRENT); changed() } }
    fun prev(context: Context) {
        if (position > 3000 || index <= 0) PlaybackService.send(context, PlaybackService.RESTART)
        else { index--; PlaybackService.send(context, PlaybackService.PLAY_CURRENT); changed() }
    }
    fun seek(context: Context, ms: Int) = context.startService(Intent(context, PlaybackService::class.java).setAction(PlaybackService.SEEK).putExtra("ms", ms))

    /** 곡·앨범·모음집을 지웠을 때 재생 목록에서도 뺀다(지금 곡이 빠지면 멈춤). */
    fun drop(context: Context, pred: (Song) -> Boolean) {
        val cur = current
        queue = queue.filterNot(pred)
        if (cur != null && pred(cur)) { index = -1; PlaybackService.send(context, PlaybackService.STOP) }
        else index = queue.indexOf(cur)
        changed()
    }
    internal fun advance(): Boolean { if (index < queue.size - 1) { index++; changed(); return true }; return false }
}

class PlaybackService : Service() {
    private var mp: MediaPlayer? = null
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            mp?.let { runCatching { Player.position = it.currentPosition; Player.duration = it.duration } }
            Player.changed()
            handler.postDelayed(this, 500)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            PLAY_CURRENT -> playCurrent()
            TOGGLE -> mp?.let { if (it.isPlaying) it.pause() else it.start(); Player.playing = it.isPlaying; notifyNow() } ?: playCurrent()
            RESTART -> mp?.seekTo(0)
            SEEK -> mp?.seekTo(intent.getIntExtra("ms", 0))
            NEXT -> { if (Player.advance()) playCurrent() }
            PREV -> Player.prev(this)
            STOP -> { release(); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
        }
        return START_NOT_STICKY
    }

    private fun playCurrent() {
        val s = Player.current ?: return
        release()
        startForegroundNow(s)
        val p = MediaPlayer()
        mp = p
        p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
        try {
            if (s.localPath != null) p.setDataSource(s.localPath)
            else p.setDataSource(this, Uri.parse(Pc.url(s.serverPath)), Pc.headers)
        } catch (e: Exception) {
            Player.playing = false; Player.changed(); return
        }
        p.setOnPreparedListener { it.start(); Player.playing = true; Player.duration = it.duration; Player.changed(); notifyNow() }
        p.setOnCompletionListener { if (Player.advance()) playCurrent() else { Player.playing = false; Player.changed(); notifyNow() } }
        p.setOnErrorListener { _, _, _ -> Player.playing = false; Player.changed(); true }
        p.prepareAsync()
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    private fun release() {
        handler.removeCallbacks(tick)
        mp?.let { runCatching { it.stop() }; it.release() }
        mp = null
        Player.playing = false
    }

    private fun notification(s: Player.Song): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "곡 재생", NotificationManager.IMPORTANCE_LOW))
        fun action(a: String, req: Int) = PendingIntent.getService(this, req, Intent(this, PlaybackService::class.java).setAction(a),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val open = PendingIntent.getActivity(this, 0, Intent(this, AppActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_walk)
            .setContentTitle(s.title).setContentText(s.sub)
            .setContentIntent(open).setOngoing(Player.playing).setSilent(true)
            .addAction(0, "이전", action(PREV, 1))
            .addAction(0, if (Player.playing) "일시정지" else "재생", action(TOGGLE, 2))
            .addAction(0, "다음", action(NEXT, 3))
            .build()
    }

    private fun startForegroundNow(s: Player.Song) {
        val n = notification(s)
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTE_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        else startForeground(NOTE_ID, n)
    }
    private fun notifyNow() { Player.current?.let { getSystemService(NotificationManager::class.java).notify(NOTE_ID, notification(it)) } }

    override fun onDestroy() { release(); super.onDestroy() }

    companion object {
        const val PLAY_CURRENT = "walkrawing.play"
        const val TOGGLE = "walkrawing.toggle"
        const val RESTART = "walkrawing.restart"
        const val SEEK = "walkrawing.seek"
        const val NEXT = "walkrawing.next"
        const val PREV = "walkrawing.prev"
        const val STOP = "walkrawing.stop"
        private const val CHANNEL = "playback"
        private const val NOTE_ID = 7

        fun send(context: Context, action: String) {
            val i = Intent(context, PlaybackService::class.java).setAction(action)
            if (action == PLAY_CURRENT) ContextCompat.startForegroundService(context, i) else context.startService(i)
        }
    }
}
