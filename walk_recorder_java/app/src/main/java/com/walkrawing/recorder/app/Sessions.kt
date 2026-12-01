package com.walkrawing.recorder.app

import android.content.Context
import com.walkrawing.recorder.RecorderStatus
import com.walkrawing.recorder.core.SessionInfo
import com.walkrawing.recorder.core.SessionMetadata
import com.walkrawing.recorder.core.SessionStore
import com.walkrawing.recorder.RecorderPaths.sessionsRoot

/** 폰의 걸음 기록 목록(걸음 재기·자동 기록이 sessions 폴더에 남긴 것) */
object Sessions {
    fun all(context: Context): List<SessionInfo> = SessionStore(sessionsRoot(context)).list()

    /** 다 끝난 기록인지(지금 기록 중인 것은 아님) */
    fun finished(s: SessionInfo) = s.meta?.status in listOf(SessionMetadata.COMPLETED, SessionMetadata.INTERRUPTED) &&
        s.name != RecorderStatus.current.sessionName
}
