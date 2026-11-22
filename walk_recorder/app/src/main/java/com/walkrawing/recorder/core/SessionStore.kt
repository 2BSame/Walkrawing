package com.walkrawing.recorder.core

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 기록 하나 = 폴더 하나. */
data class SessionInfo(val dir: File, val meta: SessionMetadata?, val sizeBytes: Long) {
    val name: String get() = dir.name
}

/**
 * 기록 폴더 관리: 새 폴더 만들기, 목록, Metadata.csv 읽고 쓰기, zip 내보내기.
 *
 * 폴더 이름은 폰의 현지 시각(한국 시간)이다. 예: walk_2026-11-21_15-30-00
 * Sensor Logger는 파일 이름이 UTC라서 헷갈렸다. 이 이름이 음악 쪽 결과 폴더 이름(output/<이름>/)이 된다.
 */
class SessionStore(val root: File) {

    fun create(startEpochMs: Long, zone: ZoneId): File {
        root.mkdirs()
        val base = sessionName(startEpochMs, zone)
        var dir = File(root, base)
        var i = 2
        while (dir.exists()) {
            dir = File(root, "${base}_$i")
            i++
        }
        check(dir.mkdirs()) { "기록 폴더를 만들 수 없습니다: $dir" }
        return dir
    }

    /** 새 기록부터 오래된 기록 순서. */
    fun list(): List<SessionInfo> =
        (root.listFiles()?.filter { it.isDirectory } ?: emptyList())
            .map { SessionInfo(it, readMetadata(it), sizeOf(it)) }
            .sortedByDescending { it.meta?.startEpochMs ?: it.dir.lastModified() }

    fun readMetadata(dir: File): SessionMetadata? {
        val f = File(dir, SensorLoggerFormat.METADATA)
        return if (f.isFile) SessionMetadata.parse(f.readText(Charsets.UTF_8)) else null
    }

    /** 임시 파일에 쓰고 이름을 바꾼다. 쓰는 도중에 앱이 죽어도 예전 내용이 남는다. */
    fun writeMetadata(dir: File, meta: SessionMetadata) {
        val target = File(dir, SensorLoggerFormat.METADATA)
        val tmp = File(dir, SensorLoggerFormat.METADATA + ".tmp")
        tmp.writeText(meta.toCsv(), Charsets.UTF_8)
        if (!tmp.renameTo(target)) {      // 윈도(단위 테스트)에서는 덮어쓰기 이름 바꾸기가 안 된다
            target.delete()
            check(tmp.renameTo(target)) { "Metadata.csv를 저장할 수 없습니다: $dir" }
        }
    }

    /**
     * status가 recording인데 지금 기록 중이 아닌 세션을 interrupted로 바꾼다(앱이 강제로 죽은 경우).
     * 끝난 시각은 폴더 안에서 가장 늦게 바뀐 파일의 시각으로 둔다. 바꾼 개수를 돌려준다.
     */
    fun markInterrupted(activeName: String?): Int {
        var n = 0
        for (s in list()) {
            val meta = s.meta ?: continue
            if (meta.status != SessionMetadata.RECORDING || s.name == activeName) continue
            val lastWrite = s.dir.listFiles()?.maxOfOrNull { it.lastModified() } ?: meta.startEpochMs
            writeMetadata(s.dir, meta.copy(
                status = SessionMetadata.INTERRUPTED,
                stopEpochMs = maxOf(lastWrite, meta.startEpochMs),
                stopReason = "app_killed",
            ))
            n++
        }
        return n
    }

    /** 세션 폴더를 outDir/<이름>.zip 으로 묶는다. Sensor Logger처럼 파일은 zip 맨 위에 둔다. */
    fun exportZip(dir: File, outDir: File): File {
        outDir.mkdirs()
        val zip = File(outDir, dir.name + ".zip")
        ZipOutputStream(FileOutputStream(zip)).use { zos ->
            val files = dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") }?.sortedBy { it.name }
            for (f in files.orEmpty()) {
                zos.putNextEntry(ZipEntry(f.name).apply { time = f.lastModified() })
                FileInputStream(f).use { it.copyTo(zos, 64 * 1024) }
                zos.closeEntry()
            }
        }
        return zip
    }

    companion object {
        private val NAME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")

        fun sessionName(epochMs: Long, zone: ZoneId): String =
            "walk_" + NAME_FORMAT.withZone(zone).format(Instant.ofEpochMilli(epochMs))

        fun sizeOf(dir: File): Long = dir.listFiles()?.sumOf { if (it.isFile) it.length() else 0L } ?: 0L
    }
}
