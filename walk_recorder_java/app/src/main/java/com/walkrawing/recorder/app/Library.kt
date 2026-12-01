package com.walkrawing.recorder.app

import android.content.Context
import java.io.File
import org.json.JSONObject

/**
 * 앱 전체가 같이 보는 보관함 상태(앨범·나만의 보관함). 모두 폰 안에 있다.
 *  - 앨범: filesDir/offline/<앨범 id>/ 에 album.json · mp3 · 표지(PhoneMaker가 만든다).
 *  - 나만의 보관함: LocalMine.
 */
object Library {
    var albums: List<Album> = emptyList(); private set
    var mine: List<Mine> = emptyList(); private set
    private val listeners = mutableListOf<() -> Unit>()

    fun listen(fn: () -> Unit) { listeners += fn }
    fun unlisten(fn: () -> Unit) { listeners -= fn }
    private fun changed() = listeners.toList().forEach { it() }

    fun refresh(context: Context) {
        albums = Offline.albums(context); mine = LocalMine.list(context)
        changed()
    }

    fun album(context: Context, id: String): Album? = Offline.album(context, id)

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

    /** 폰에서 만든 앨범의 곡 하나 지우기(파일과 album.json) */
    fun removeTrack(context: Context, a: Album, t: Track) {
        val d = dir(context, a.id)
        File(d, t.file).delete()
        val j = JSONObject(File(d, "album.json").readText())
        val arr = j.getJSONArray("tracks")
        val keep = org.json.JSONArray()
        for (i in 0 until arr.length()) if (arr.getJSONObject(i).optInt("order") != t.order) keep.put(arr.getJSONObject(i))
        j.put("tracks", keep).put("total", keep.length()).put("done", keep.length())
        File(d, "album.json").writeText(j.toString())
    }

    fun remove(context: Context, id: String) { dir(context, id).deleteRecursively() }
    fun removeAll(context: Context) { root(context).deleteRecursively() }
    fun bytes(context: Context): Long = root(context).walkTopDown().filter { it.isFile }.sumOf { it.length() }
}
