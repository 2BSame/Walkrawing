package com.walkrawing.recorder.app

import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Spinner
import androidx.appcompat.app.AlertDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 보관함 일: 곡 삭제 · 앨범 삭제 · 나만의 보관함으로(옮기기/앨범에도 남기기) · 모음집 이름·삭제 · 폰에 받기.
 * 서버 규칙은 PC와 같다(walkrawing_app/library_store.py): 곡을 만드는 중인 앨범은 지우거나 옮길 수 없다.
 */
object Actions {
    private fun AppActivity.run(okMsg: String?, block: suspend () -> Unit) = scope.launch {
        try { block(); okMsg?.let { toast(it) }; Library.refresh(this@run) } catch (e: Exception) { toast(e.message ?: "실패했습니다") }
    }

    fun albumMenu(act: AppActivity, a: Album): List<Pair<String, () -> Unit>> = listOf(
        (if (a.doneTracks.isEmpty()) "!" else "") + "▶ 전체 재생" to { act.let { Player.play(it, a.doneTracks.map { t -> Player.songOf(it, a, t) }) } },
        "앨범 열기" to { act.push(AlbumScreen(act, a.id)) },
    ) + (if (PC_FEATURES && !a.id.startsWith("phone_"))
        listOf((if (Offline.has(act, a.id)) "폰에서 지우기(받은 곡)" else "폰에 받기") to { if (Offline.has(act, a.id)) removeOffline(act, a) else download(act, a) })
        else emptyList()) + listOf(
        (if (a.making || !(Library.online || a.id.startsWith("phone_"))) "!" else "") + "앨범 삭제" to { deleteAlbum(act, a) },
    )

    fun trackMenu(act: AppActivity, a: Album, t: Track): List<Pair<String, () -> Unit>> = listOf(
        (if (!t.done) "!" else "") + "▶ 재생" to { Player.play(act, listOf(Player.songOf(act, a, t))) },
    ) + (if (PC_FEATURES) listOf((if (!t.done || !Library.online || a.id.startsWith("phone_")) "!" else "") + "나만의 보관함으로…" to { toMine(act, a, t) })
        else listOf((if (!t.done) "!" else "") + "나만의 보관함에 담기…" to { toLocalMine(act, a, t) })) + listOf(
        (if (a.making || !(Library.online || a.id.startsWith("phone_"))) "!" else "") + "곡 삭제" to { deleteTrack(act, a, t) },
    )

    fun mineMenu(act: AppActivity, c: Mine): List<Pair<String, () -> Unit>> = listOf(
        (if (c.songs.isEmpty()) "!" else "") + "▶ 전체 재생" to { Player.play(act, c.songs.map { Player.songOf(c, it) }) },
        "이름 바꾸기" to { renameMine(act, c) },
        "모음집 삭제" to { deleteMine(act, c) },
    )

    fun deleteTrack(act: AppActivity, a: Album, t: Track) =
        confirm(act, "곡을 지울까요?", if (a.id.startsWith("phone_")) "'${t.title}' 곡 파일을 폰에서 지웁니다. 되돌릴 수 없습니다." else "'${t.title}' 곡 파일을 PC에서 지웁니다. 되돌릴 수 없습니다. 나만의 보관함에 담아 둔 같은 곡은 남습니다.", "곡 삭제", true) {
            act.run("곡을 지웠습니다.") {
                if (a.id.startsWith("phone_")) Offline.removeTrack(act, a, t) else Pc.delete("/api/albums/${a.id}/tracks/${t.order}")
                Player.drop(act) { it.ownerAlbum == a.id && it.ownerOrder == t.order }
            }
        }

    fun deleteAlbum(act: AppActivity, a: Album) =
        confirm(act, "앨범을 지울까요?", if (a.id.startsWith("phone_")) "'${a.title}' 앨범의 곡 ${a.tracks.size}개와 표지를 폰에서 모두 지웁니다. 되돌릴 수 없습니다." else "'${a.title}' 앨범의 곡 ${a.tracks.size}개와 표지를 PC에서 모두 지웁니다(폰에 받은 곡도 지움). 되돌릴 수 없습니다. 나만의 보관함에 담아 둔 곡은 남습니다.", "앨범 삭제", true) {
            act.run("앨범을 지웠습니다.") {
                if (!a.id.startsWith("phone_")) Pc.delete("/api/albums/${a.id}")
                Offline.remove(act, a.id)
                Player.drop(act) { it.ownerAlbum == a.id }
                Library.drop(a.id)
                if (act.current() is AlbumScreen) act.pop()
            }
        }

    /** 폰의 나만의 보관함에 담기: 모음집을 고르거나 새 이름을 지어 곡 하나를 복사해 둔다(원래 앨범에도 남음) */
    fun toLocalMine(act: AppActivity, a: Album, t: Track) {
        val names = Library.mine.map { "${it.name} (${it.songs.size}곡)" } + "＋ 새 보관함 만들기…"
        val spinner = Spinner(act).apply { adapter = ArrayAdapter(act, android.R.layout.simple_spinner_dropdown_item, names) }
        val newName = EditText(act).apply { hint = "새 보관함 이름(예: 출근길 노래)"; setSingleLine() }
        val box = vbox(act, padDp = 20, gapDp = 8) {
            add(text(act, "'${t.title}'을(를) 담을 보관함을 고르거나, 새 보관함 이름을 지으세요. 곡은 복사해 두므로 원래 앨범을 지워도 남습니다.", 14f, C.MUTED))
            add(spinner); add(newName)
        }
        AlertDialog.Builder(act).setTitle("나만의 보관함에 담기").setView(box)
            .setNegativeButton("취소", null)
            .setPositiveButton("담기") { _, _ ->
                act.run(null) {
                    val idx = spinner.selectedItemPosition
                    val typed = newName.text.toString().trim()
                    val id = if (idx < Library.mine.size && typed.isEmpty()) Library.mine[idx].id
                             else LocalMine.create(act, typed.ifBlank { "나의 보관함" })
                    val name = withContext(Dispatchers.IO) { LocalMine.addSong(act, id, a, t) }
                    act.toast("'$name'에 담았습니다.")
                }
            }.show()
    }

    /** 나만의 보관함으로: 모음집 고르기(또는 새로) + 옮기기 / 앨범에도 남기기 */
    fun toMine(act: AppActivity, a: Album, t: Track) {
        val names = Library.mine.map { "${it.name} (${it.songs.size}곡)" } + "＋ 새 모음집 만들기…"
        val spinner = Spinner(act).apply { adapter = ArrayAdapter(act, android.R.layout.simple_spinner_dropdown_item, names) }
        val newName = EditText(act).apply { hint = "새 모음집 이름"; setSingleLine() }
        val box = vbox(act, padDp = 20, gapDp = 8) {
            add(text(act, "'${t.title}'을(를) 담을 모음집을 고르세요. 옮기기는 앨범에서 빠지고, 앨범에도 남기기는 복사해 둡니다.", 14f, C.MUTED))
            add(spinner); add(newName)
        }
        fun go(move: Boolean) = act.run(null) {
            if (move && a.making) throw IllegalStateException("곡을 만드는 중인 앨범에서는 옮길 수 없습니다. '앨범에도 남기기'를 쓰세요")
            val idx = spinner.selectedItemPosition
            val cid = if (idx < Library.mine.size) Library.mine[idx].id
            else Pc.post("/api/mine", JSONObject().put("name", newName.text.toString().trim().ifBlank { "내 모음집" })).getString("id")
            val c = Pc.post("/api/mine/$cid/songs", JSONObject().put("album", a.id).put("order", t.order).put("move", move))
            if (move) Player.drop(act) { it.ownerAlbum == a.id && it.ownerOrder == t.order }
            act.toast("'${c.optString("name")}'에 ${if (move) "옮겼습니다" else "담았습니다"}.")
        }
        AlertDialog.Builder(act).setTitle("나만의 보관함으로").setView(box)
            .setNegativeButton("취소", null)
            .setNeutralButton("앨범에도 남기기") { _, _ -> go(false) }
            .setPositiveButton("옮기기") { _, _ -> go(true) }
            .show()
    }

    fun newMine(act: AppActivity) = prompt(act, if (PC_FEATURES) "새 모음집" else "새 보관함 이름", "", "만들기") { name ->
        act.run(if (PC_FEATURES) "모음집을 만들었습니다." else "보관함을 만들었습니다.") {
            if (PC_FEATURES) Pc.post("/api/mine", JSONObject().put("name", name)) else LocalMine.create(act, name)
        }
    }

    fun renameMine(act: AppActivity, c: Mine) = prompt(act, "이름 바꾸기", c.name, "바꾸기") { name ->
        act.run(null) { if (PC_FEATURES) Pc.post("/api/mine/${c.id}", JSONObject().put("name", name)) else LocalMine.rename(act, c.id, name) }
    }

    fun deleteMine(act: AppActivity, c: Mine) =
        confirm(act, "모음집을 지울까요?", "'${c.name}'과(와) 담아 둔 곡 ${c.songs.size}개를 지웁니다. 되돌릴 수 없습니다. 원래 앨범에 남아 있는 곡은 그대로입니다.", "모음집 삭제", true) {
            act.run("모음집을 지웠습니다.") {
                if (PC_FEATURES) Pc.delete("/api/mine/${c.id}") else LocalMine.delete(act, c.id)
                Player.drop(act) { it.ownerMine == c.id }
                if (act.current() is MineScreen) act.pop()
            }
        }

    fun removeSong(act: AppActivity, c: Mine, s: MineSong) =
        confirm(act, "모음집에서 지울까요?", "'${s.title}'을(를) 이 모음집에서 지웁니다(복사해 둔 곡 파일도 지움). 원래 앨범에 남아 있으면 거기서는 그대로입니다.", "삭제", true) {
            act.run("지웠습니다.") {
                if (PC_FEATURES) Pc.delete("/api/mine/${c.id}/songs/${s.sid}") else LocalMine.removeSong(act, c.id, s.sid)
                Player.drop(act) { it.ownerSid == s.sid }
            }
        }

    /** 폰에 받기: 산책 중처럼 PC에 연결되지 않아도 들을 수 있게 */
    fun download(act: AppActivity, a: Album) {
        if (a.doneTracks.isEmpty()) { act.toast("다 만들어진 곡이 없습니다."); return }
        act.toast("'${a.title}' 받는 중…")
        act.scope.launch {
            try {
                Offline.download(act, a) { n, total -> if (n == total) act.toast("폰에 받았습니다: ${a.title} (${total}개 파일)") }
                act.redraw()
            } catch (e: Exception) { act.toast("받지 못했습니다: ${e.message}") }
        }
    }

    fun removeOffline(act: AppActivity, a: Album) =
        confirm(act, "폰에서 지울까요?", "폰에 받아 둔 '${a.title}' 곡을 지웁니다. PC의 앨범은 그대로입니다.", "지우기") {
            Offline.remove(act, a.id); act.toast("폰에서 지웠습니다."); act.redraw()
        }
}
