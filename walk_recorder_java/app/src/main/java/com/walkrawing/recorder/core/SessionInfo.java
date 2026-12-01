package com.walkrawing.recorder.core;

import java.io.File;

/** 기록 하나 = 폴더 하나: 폴더, Metadata.csv 내용(없거나 깨졌으면 null), 폴더 크기 */
public final class SessionInfo {
    private final File dir;
    private final SessionMetadata meta;
    private final long sizeBytes;

    public SessionInfo(File dir, SessionMetadata meta, long sizeBytes) {
        this.dir = dir;
        this.meta = meta;
        this.sizeBytes = sizeBytes;
    }

    public File getDir() { return dir; }
    public SessionMetadata getMeta() { return meta; }
    public long getSizeBytes() { return sizeBytes; }
    /** 폴더 이름(예: walk_2026-11-21_15-30-00) */
    public String getName() { return dir.getName(); }
}
