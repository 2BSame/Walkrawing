package com.walkrawing.recorder;

import android.content.Context;

import java.io.File;

/** 기록 파일이 놓이는 곳 */
public final class RecorderPaths {
    private RecorderPaths() {}

    /** 기록 폴더 위치: /sdcard/Android/data/com.walkrawing.recorder/files/sessions/ (USB·adb로 꺼낼 수 있다) */
    public static File sessionsRoot(Context context) {
        File ext = context.getExternalFilesDir(null);
        return new File(ext != null ? ext : context.getFilesDir(), "sessions");
    }

    /** 공유용 zip을 잠깐 두는 곳(FileProvider가 여기만 내보낸다). */
    public static File exportsDir(Context context) {
        return new File(context.getCacheDir(), "exports");
    }
}
