package com.walkrawing.recorder.app

import android.content.Context
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 앱 전체가 같이 보는 보관함 상태(앨범·모음집·설정)와 '폰에 받기'(오프라인).
 *
 *  - PC에 연결되면 서버의 앨범 목록을 쓰고, 안 되면 폰에 받아 둔 앨범만 보여 준다(산책 중에도 듣기).
 *  - 폰에 받은 앨범: filesDir/offline/<앨범 id>/ 에 album.json · mp3 · 표지. 재생할 때 이 파일을 먼저 쓴다.
 */
object Library {
    var albums: List<Album> = emptyList(); private set
    var mine: List<Mine> = emptyList(); private set
    var online = false; private set
    var lastError: String? = null; private set
    var settings = JSONObject(); private set
    private val listeners = mutableListOf<() -> Unit>()

    fun listen(fn: () -> Unit) { listeners += fn }
    fun unlisten(fn: () -> Unit) { listeners -= fn }
    private fun changed() = listeners.toList().forEach { it() }

    suspend fun refresh(context: Context) {
        try {
            albums = Album.list(Pc.getArray("/api/albums"))
            mine = Mine.list(Pc.getArray("/api/mine"))
            online = true
            lastError = null
        } catch (e: Exception) {
            online = false
            lastError = e.message
            albums = Offline.albums(context)
            mine = emptyList()
        }
        changed()
    }

    suspend fun refreshSettings(): JSONObject {
        settings = runCatching { Pc.getJson("/api/settings") }.getOrElse { JSONObject() }
        return settings
    }

    suspend fun album(context: Context, id: String): Album? =
        runCatching { Album.of(Pc.getJson("/api/albums/$id")) }.getOrNull() ?: Offline.album(context, id)

    fun replace(a: Album) { albums = albums.map { if (it.id == a.id) a else it }; changed() }
    fun drop(id: String) { albums = albums.filter { it.id != id }; changed() }
    val makingCount get() = albums.count { it.making }
}

object Offline {
    private fun root(context: Context) = File(context.filesDir, "offline")
    fun dir(context: Context, id: String) = File(root(context), id)
    fun has(context: Context, id: String) = File(dir(context, id), "album.json").isFile

    /** 폰에 받아 둔 곡 파일(없으면 null) */
    fun file(context: Context, albumId: String, name: String): File? =
        File(dir(context, albumId), name).takeIf { name.isNotBlank() && it.isFile }

    fun albums(context: Context): List<Album> =
        root(context).listFiles()?.mapNotNull { d -> runCatching { Album.of(JSONObject(File(d, "album.json").readText())) }.getOrNull() }
            ?.sortedByDescending { it.created } ?: emptyList()

    fun album(context: Context, id: String): Album? =
        runCatching { Album.of(JSONObject(File(dir(context, id), "album.json").readText())) }.getOrNull()

    /** 다 만들어진 곡과 표지를 받는다. onProgress(받은 개수, 전체). */
    suspend fun download(context: Context, a: Album, onProgress: (Int, Int) -> Unit) = withContext(Dispatchers.IO) {
        val d = dir(context, a.id)
        d.mkdirs()
        val files = a.doneTracks.map { it.file } + listOfNotNull(a.cover.ifBlank { null })
        files.forEachIndexed { i, name ->
            val f = File(d, name)
            if (!f.isFile) Pc.download("/library/${a.id}/${Pc.enc(name)}", f)
            withContext(Dispatchers.Main) { onProgress(i + 1, files.size) }
        }
        File(d, "album.json").writeText(a.raw.toString())          // 마지막에 써야 '다 받음'으로 본다
    }

    fun remove(context: Context, id: String) { dir(context, id).deleteRecursively() }
    fun removeAll(context: Context) { root(context).deleteRecursively() }
    fun bytes(context: Context): Long = root(context).walkTopDown().filter { it.isFile }.sumOf { it.length() }
}
