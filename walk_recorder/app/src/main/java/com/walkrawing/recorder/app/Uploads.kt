package com.walkrawing.recorder.app

import android.content.Context
import com.walkrawing.recorder.RecorderStatus
import com.walkrawing.recorder.core.SessionInfo
import com.walkrawing.recorder.core.SessionMetadata
import com.walkrawing.recorder.core.SessionStore
import com.walkrawing.recorder.exportsDir
import com.walkrawing.recorder.sessionsRoot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 폰에서 잰 걸음 기록(걸음 기록 화면 = MainActivity, RecordingService)을 PC로 올린다.
 * 기록은 그대로 두고 zip으로 묶어 POST /api/recordings 로 보낸다 → PC가 music/data에 넣고 점검한다.
 * '기록이 끝나면 자동으로 올리기'가 켜져 있으면 앱을 열 때마다 아직 안 올린 끝난 기록을 올린다.
 */
object Uploads {
    var auto: Boolean
        get() = Pc.p.getBoolean("auto_upload", true)
        set(v) = Pc.p.edit().putBoolean("auto_upload", v).apply()

    fun uploaded(): Set<String> = Pc.p.getStringSet("uploaded", emptySet()) ?: emptySet()
    private fun mark(name: String) = Pc.p.edit().putStringSet("uploaded", uploaded() + name).apply()

    fun sessions(context: Context): List<SessionInfo> = SessionStore(sessionsRoot(context)).list()
    fun finished(s: SessionInfo) = s.meta?.status in listOf(SessionMetadata.COMPLETED, SessionMetadata.INTERRUPTED) &&
        s.name != RecorderStatus.current.sessionName

    suspend fun upload(context: Context, s: SessionInfo): JSONObject {
        val zip = withContext(Dispatchers.IO) { SessionStore(sessionsRoot(context)).exportZip(s.dir, exportsDir(context)) }
        try {
            val r = Pc.upload("/api/recordings?name=${Pc.enc(zip.name)}", zip, "application/zip")
            mark(s.name)
            return r
        } finally {
            zip.delete()
        }
    }

    private var busy = false
    fun autoUpload(act: AppActivity, scope: CoroutineScope) {
        if (!PC_FEATURES || !auto || busy || !Library.online) return
        val todo = sessions(act).filter { finished(it) && it.name !in uploaded() }
        if (todo.isEmpty()) return
        busy = true
        scope.launch {
            try {
                for (s in todo) {
                    val r = runCatching { upload(act, s) }
                    act.toast(r.fold({ "걸음 기록을 PC로 올렸습니다: ${s.name} · 점검 ${it.optJSONObject("check")?.optString("verdict") ?: ""}" },
                        { "올리지 못했습니다(${s.name}): ${it.message}" }))
                    if (r.isFailure) break
                }
            } finally { busy = false }
        }
    }
}
