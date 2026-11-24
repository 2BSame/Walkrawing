package com.walkrawing.recorder.app

import org.json.JSONArray
import org.json.JSONObject

/** PC 서버의 JSON(album.json, mine.json, /api/sources …)을 화면에서 쓰기 쉬운 모양으로. 원본은 raw에 둔다. */

val GENRE_NAME = linkedMapOf(
    "pop" to "pop", "lofi" to "lofi", "jazz" to "jazz", "ambient" to "앰비언트",
    "citypop" to "밤 시티팝", "bossa" to "보사노바", "dnb" to "DnB", "pungak" to "풍악",
)
fun genreName(g: String?): String = GENRE_NAME[g] ?: (g ?: "")
val SCOPES = mapOf("day" to "하루", "week" to "주간", "month" to "월간")

private fun JSONObject.str(k: String): String = if (isNull(k)) "" else optString(k, "")
private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).map { getJSONObject(it) }

data class Track(
    val order: Int, val title: String, val what: String, val status: String, val file: String,
    val genre: String, val form: String, val key: String, val bpm: Int, val bpmPeak: Int,
    val seconds: Double, val progression: String, val error: String,
) {
    val done get() = status == "done" && file.isNotBlank()
    val line get() = "${genreName(genre)} $form · $key · $bpm→$bpmPeak BPM" + (if (progression.isNotBlank()) " · $progression" else "")

    companion object {
        fun of(j: JSONObject) = Track(
            j.optInt("order"), j.str("title"), j.str("what"), j.str("status"), j.str("file"), j.str("genre"),
            j.str("form"), j.str("key"), j.optInt("bpm"), j.optInt("bpm_peak"), j.optDouble("seconds", 0.0),
            j.str("progression"), j.str("error"),
        )
    }
}

data class Album(
    val id: String, val title: String, val scope: String, val genre: String, val demo: Boolean,
    val status: String, val done: Int, val total: Int, val cover: String, val created: String,
    val tracks: List<Track>, val detail: JSONObject?, val raw: JSONObject,
) {
    val making get() = status !in listOf("done", "partial", "failed")
    val doneTracks get() = tracks.filter { it.done }
    val coverPath get() = if (cover.isNotBlank()) "/library/$id/$cover" else ""
    val progressText get() = when {
        status == "failed" -> "만들지 못함: ${raw.str("error")}"
        !making -> "곡 ${total}개 완성"
        total > 0 -> "곡 만드는 중 $done/$total"
        else -> "준비 중…"
    }

    /** "주간 앨범 · 랜덤(pop 2 · 풍악 1)" */
    val kind: String
        get() {
            val g = if (genre != "random") genreName(genre) else {
                val n = tracks.mapNotNull { it.genre.ifBlank { null } }.groupingBy { it }.eachCount()
                val parts = GENRE_NAME.keys.filter { n.containsKey(it) }.map { "${genreName(it)} ${n[it]}" }
                if (parts.isEmpty()) "랜덤" else "랜덤(${parts.joinToString(" · ")})"
            }
            return "${SCOPES[scope] ?: ""} 앨범 · $g" + if (demo) " · 가짜 기록" else ""
        }

    companion object {
        fun of(j: JSONObject) = Album(
            j.str("id"), j.str("title"), j.str("scope"), j.str("genre"), j.optBoolean("demo"),
            j.str("status"), j.optInt("done"), j.optInt("total"), j.str("cover"), j.str("created"),
            j.optJSONArray("tracks").objects().map { Track.of(it) }, j.optJSONObject("detail"), j,
        )
        fun list(a: JSONArray) = a.objects().map { of(it) }
    }
}

data class MineSong(
    val sid: String, val title: String, val file: String, val cover: String, val genre: String, val form: String,
    val key: String, val bpm: Int, val bpmPeak: Int, val seconds: Double, val progression: String,
    val albumId: String, val albumTitle: String,
) {
    val line get() = "${genreName(genre)} $form · $key · $bpm→$bpmPeak BPM"

    companion object {
        fun of(j: JSONObject): MineSong {
            val a = j.optJSONObject("album") ?: JSONObject()
            return MineSong(j.str("sid"), j.str("title"), j.str("file"), j.str("cover"), j.str("genre"), j.str("form"),
                j.str("key"), j.optInt("bpm"), j.optInt("bpm_peak"), j.optDouble("seconds", 0.0), j.str("progression"),
                a.str("id"), a.str("title"))
        }
    }
}

data class Mine(val id: String, val name: String, val created: String, val songs: List<MineSong>) {
    fun songCover(s: MineSong) = if (s.cover.isNotBlank()) "/library/_mine/$id/${s.cover}" else ""
    val coverPath get() = songs.firstOrNull { it.cover.isNotBlank() }?.let { songCover(it) } ?: ""

    companion object {
        fun of(j: JSONObject) = Mine(j.str("id"), j.str("name"), j.str("created"), j.optJSONArray("songs").objects().map { MineSong.of(it) })
        fun list(a: JSONArray) = a.objects().map { of(it) }
    }
}

/** 곡 만들기 카드: 하루·주간·월간 중 하나 */
data class Source(val id: String, val title: String, val sub: String, val steps: Int, val minutes: Int, val demo: Boolean) {
    companion object {
        fun of(j: JSONObject) = Source(j.str("id"), j.str("title"), j.str("sub"), j.optInt("steps"), j.optInt("minutes"), j.optBoolean("demo"))
        fun scopes(j: JSONObject) = SCOPES.keys.associateWith { k -> j.optJSONArray(k).objects().map { of(it) } }
    }
}

/** PC에 올라간 걸음 기록(music/data)과 점검 판정 */
data class PcRecording(val name: String, val start: String, val date: String, val steps: Int, val minutes: Double,
                       val km: Double, val app: String, val verdict: String) {
    companion object {
        fun list(a: JSONArray) = a.objects().map {
            PcRecording(it.str("name"), it.str("start"), it.str("date"), it.optInt("steps"), it.optDouble("minutes", 0.0),
                it.optDouble("km", 0.0), it.str("app"), it.str("verdict"))
        }
    }
}

/** "2026-11-17 10:11:00" → "11월 17일 10:11" */
fun whenText(start: String): String {
    val d = start.split(" ")
    val ymd = d.getOrNull(0)?.split("-") ?: return start
    if (ymd.size < 3) return start
    return "${ymd[1].toIntOrNull()}월 ${ymd[2].toIntOrNull()}일 ${d.getOrNull(1)?.take(5) ?: ""}".trim()
}

fun mmss(sec: Double): String { val s = sec.toInt().coerceAtLeast(0); return "${s / 60}:${(s % 60).toString().padStart(2, '0')}" }
