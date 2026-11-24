package com.walkrawing.recorder.app

import android.content.Context
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import org.json.JSONArray
import org.json.JSONObject

/**
 * 나만의 보관함(폰, 2026-11-24 사용자 지시): 사용자가 이름을 지은 모음집에 앨범의 곡 하나를 따로 담는다.
 * filesDir/mine/<id>/mine.json(PC 보관함과 같은 모양) + 곡 파일·표지를 복사해 두어 원래 앨범을 지워도 남는다.
 */
object LocalMine {
    private fun root(ctx: Context) = File(ctx.filesDir, "mine")
    private fun dir(ctx: Context, id: String) = File(root(ctx), id)
    private fun now() = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
    private fun read(ctx: Context, id: String) = JSONObject(File(dir(ctx, id), "mine.json").readText())
    private fun write(ctx: Context, id: String, j: JSONObject) {
        val f = File(dir(ctx, id), "mine.json")
        val tmp = File(f.path + ".tmp"); tmp.writeText(j.toString()); f.delete(); tmp.renameTo(f)
    }

    fun list(ctx: Context): List<Mine> = root(ctx).listFiles()?.mapNotNull { d ->
        runCatching { Mine.of(JSONObject(File(d, "mine.json").readText())) }.getOrNull()
    }?.sortedByDescending { it.created } ?: emptyList()

    fun create(ctx: Context, name: String): String {
        val id = "m" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss")) + (System.nanoTime() % 1000)
        dir(ctx, id).mkdirs()
        write(ctx, id, JSONObject().put("id", id).put("name", name).put("created", now()).put("songs", JSONArray()))
        return id
    }

    fun rename(ctx: Context, id: String, name: String) = write(ctx, id, read(ctx, id).put("name", name))

    fun delete(ctx: Context, id: String) { dir(ctx, id).deleteRecursively() }

    /** 앨범의 곡 하나를 모음집에 복사해 담는다. 돌려주는 값은 모음집 이름 */
    fun addSong(ctx: Context, id: String, a: Album, t: Track): String {
        val src = Offline.file(ctx, a.id, t.file) ?: error("곡 파일이 폰에 없습니다")
        val d = dir(ctx, id)
        val sid = "s" + System.currentTimeMillis()
        val file = "$sid.mp3"
        src.copyTo(File(d, file), overwrite = true)
        val cover = Offline.file(ctx, a.id, a.cover)?.let { c -> "$sid.jpg".also { c.copyTo(File(d, it), overwrite = true) } } ?: ""
        val j = read(ctx, id)
        j.getJSONArray("songs").put(JSONObject().put("sid", sid).put("title", t.title).put("file", file).put("cover", cover)
            .put("genre", t.genre).put("form", t.form).put("key", t.key).put("bpm", t.bpm).put("bpm_peak", t.bpmPeak)
            .put("seconds", t.seconds).put("progression", t.progression).put("added", now())
            .put("album", JSONObject().put("id", a.id).put("title", a.title)))
        write(ctx, id, j)
        return j.optString("name")
    }

    fun removeSong(ctx: Context, id: String, sid: String) {
        val j = read(ctx, id)
        val arr = j.getJSONArray("songs"); val keep = JSONArray()
        for (i in 0 until arr.length()) {
            val s = arr.getJSONObject(i)
            if (s.optString("sid") == sid) {
                File(dir(ctx, id), s.optString("file")).delete()
                s.optString("cover").takeIf { it.isNotBlank() }?.let { File(dir(ctx, id), it).delete() }
            } else keep.put(s)
        }
        write(ctx, id, j.put("songs", keep))
    }

    fun songFile(ctx: Context, id: String, s: MineSong): File? = File(dir(ctx, id), s.file).takeIf { s.file.isNotBlank() && it.isFile }

    /** 곡(sid)의 표지, 없으면 모음집에서 처음 나오는 표지 */
    fun coverFile(ctx: Context, id: String, sid: String? = null): File? {
        val m = runCatching { Mine.of(read(ctx, id)) }.getOrNull() ?: return null
        val s = m.songs.firstOrNull { it.sid == sid && it.cover.isNotBlank() } ?: m.songs.firstOrNull { it.cover.isNotBlank() } ?: return null
        return File(dir(ctx, id), s.cover).takeIf { it.isFile }
    }
}
