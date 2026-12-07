package com.walkrawing.recorder.app

import android.content.Context
import com.walkrawing.recorder.RecorderPaths.sessionsRoot
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.json.JSONObject

/**
 * 기록 내보내기·가져오기(2026-11-25 사용자 지시: 앱을 지웠다 깔아도 기록을 되살릴 수 있게, 설정에 둔다).
 *
 * zip 하나에 담는다:
 *   walkrawing_backup.json   무엇이 든 백업인지(앱 버전·만든 때·개수)
 *   sessions/...             걸음 기록(Android/data/…/files/sessions)
 *   files/offline/...        만든 앨범(곡 MP3·표지·album.json)
 *   files/mine/...           나만의 보관함
 *   files/videos/...         만든 영상
 * 앱에 든 것(사운드폰트)은 다시 깔면 생기므로 넣지 않는다. 앱에 든 기본 데이터(Starter)도 이 모양의 zip이다.
 *
 * 가져오기는 합치기다: 지금 있는 것은 지우지 않고, 같은 이름의 파일만 백업 것으로 바꾼다.
 */
object Backup {
    const val MANIFEST = "walkrawing_backup.json"
    private val FILE_DIRS = listOf("offline", "mine", "videos")

    /** 백업에 넣는 곳: zip 안 앞부분 → 폰의 폴더 */
    fun roots(ctx: Context): Map<String, File> =
        mapOf("sessions" to sessionsRoot(ctx)) + FILE_DIRS.associate { "files/$it" to File(ctx.filesDir, it) }

    class Counts(val sessions: Int, val albums: Int, val mine: Int, val videos: Int, val bytes: Long) {
        override fun toString() = "걸음 기록 ${sessions}개 · 앨범 ${albums}개 · 나만의 보관함 ${mine}개 · 영상 ${videos}개"
    }

    private fun count(roots: Map<String, File>): Counts {
        fun n(k: String, f: (File) -> Boolean) = roots[k]?.listFiles()?.count(f) ?: 0
        val bytes = roots.values.sumOf { r -> r.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
        return Counts(n("sessions") { it.isDirectory }, n("files/offline") { it.isDirectory }, n("files/mine") { it.isDirectory },
            n("files/videos") { it.isFile && it.extension == "mp4" }, bytes)
    }

    /** 모두 zip으로 쓴다. onProgress(지금까지 쓴 바이트, 전체 바이트) */
    fun export(roots: Map<String, File>, out: OutputStream, appVersion: String, onProgress: (Long, Long) -> Unit = { _, _ -> }): Counts {
        val c = count(roots)
        var done = 0L
        ZipOutputStream(out.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST))
            zip.write(JSONObject().put("format", 1).put("app", "Walkrawing").put("app_version", appVersion)
                .put("created", java.time.LocalDateTime.now().withNano(0).toString())
                .put("sessions", c.sessions).put("albums", c.albums).put("mine", c.mine).put("videos", c.videos).put("bytes", c.bytes)
                .toString(1).toByteArray())
            zip.closeEntry()
            for ((prefix, dir) in roots) {
                if (!dir.isDirectory) continue
                dir.walkTopDown().filter { it.isFile }.forEach { f ->
                    val rel = f.relativeTo(dir).invariantSeparatorsPath
                    // MP3·MP4·zip은 이미 압축돼 있어 그대로 담는다(빠르다)
                    val stored = f.extension.lowercase() in setOf("mp3", "mp4", "zip", "png", "jpg", "jpeg", "ogg")
                    zip.setLevel(if (stored) 0 else 6)
                    zip.putNextEntry(ZipEntry("$prefix/$rel").apply { time = f.lastModified() })
                    f.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                    done += f.length(); onProgress(done, c.bytes)
                }
            }
        }
        return c
    }

    class BadBackup(msg: String) : Exception(msg)

    /** zip을 풀어 합친다. Walkrawing 백업이 아니면 BadBackup. 돌려주는 값은 백업에 적힌 개수 */
    fun import(roots: Map<String, File>, input: InputStream, onProgress: (Long) -> Unit = {}): Counts {
        var manifest: JSONObject? = null
        var done = 0L
        val tmp = ArrayList<Pair<File, File>>()                 // (임시 파일, 최종 위치): 전부 다 풀린 뒤에 옮긴다
        try {
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    val name = e.name.replace('\\', '/')
                    if (name == MANIFEST) { manifest = JSONObject(zip.readBytes().toString(Charsets.UTF_8)); continue }
                    if (e.isDirectory) continue
                    val prefix = roots.keys.firstOrNull { name.startsWith("$it/") } ?: continue      // 모르는 것은 건너뛴다
                    val root = roots.getValue(prefix)
                    val target = File(root, name.removePrefix("$prefix/"))
                    // zip 안의 ../ 로 앱 밖에 쓰지 못하게
                    if (!target.canonicalPath.startsWith(root.canonicalPath + File.separator)) throw BadBackup("잘못된 파일 경로: $name")
                    target.parentFile?.mkdirs()
                    val part = File(target.path + ".restoring")
                    part.outputStream().use { o -> done += zip.copyTo(o) }
                    if (e.time > 0) part.setLastModified(e.time)
                    tmp += part to target
                    onProgress(done)
                }
            }
            val m = manifest ?: throw BadBackup("Walkrawing 백업 파일이 아닙니다($MANIFEST 없음).")
            for ((part, target) in tmp) {
                val t = part.lastModified()
                if (target.exists()) target.delete()
                if (!part.renameTo(target)) { part.copyTo(target, overwrite = true); part.delete() }
                target.setLastModified(t)
            }
            return Counts(m.optInt("sessions"), m.optInt("albums"), m.optInt("mine"), m.optInt("videos"), m.optLong("bytes"))
        } finally {
            tmp.forEach { (part, _) -> if (part.exists()) part.delete() }   // 실패하면 반쯤 푼 것은 남기지 않는다
        }
    }

    /** 내보낼 파일 이름: walkrawing_backup_2026-11-25.zip */
    fun fileName() = "walkrawing_backup_${java.time.LocalDate.now()}.zip"
}
