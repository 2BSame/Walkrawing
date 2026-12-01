package com.walkrawing.recorder.app

import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Spinner
import androidx.appcompat.app.AlertDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 보관함 일: 곡 삭제 · 앨범 삭제 · 나만의 보관함에 담기 · 보관함 이름 바꾸기·삭제. 모두 폰 안의 파일을 다룬다. */
object Actions {
    private fun AppActivity.run(okMsg: String?, block: suspend () -> Unit) = scope.launch {
        try { block(); okMsg?.let { toast(it) }; Library.refresh(this@run) } catch (e: Exception) { toast(e.message ?: "실패했습니다") }
    }

    fun albumMenu(act: AppActivity, a: Album): List<Pair<String, () -> Unit>> = listOf(
        (if (a.doneTracks.isEmpty()) "!" else "") + "▶ 전체 재생" to { act.let { Player.play(it, a.doneTracks.map { t -> Player.songOf(it, a, t) }) } },
        "앨범 열기" to { act.push(AlbumScreen(act, a.id)) },
        (if (a.making) "!" else "") + "앨범 삭제" to { deleteAlbum(act, a) },
    )

    fun trackMenu(act: AppActivity, a: Album, t: Track): List<Pair<String, () -> Unit>> = listOf(
        (if (!t.done) "!" else "") + "▶ 재생" to { Player.play(act, listOf(Player.songOf(act, a, t))) },
        (if (!t.done) "!" else "") + "나만의 보관함에 담기…" to { toLocalMine(act, a, t) },
        (if (a.making) "!" else "") + "곡 삭제" to { deleteTrack(act, a, t) },
    )

    fun mineMenu(act: AppActivity, c: Mine): List<Pair<String, () -> Unit>> = listOf(
        (if (c.songs.isEmpty()) "!" else "") + "▶ 전체 재생" to { Player.play(act, c.songs.map { Player.songOf(act, c, it) }) },
        "이름 바꾸기" to { renameMine(act, c) },
        "보관함 삭제" to { deleteMine(act, c) },
    )

    fun deleteTrack(act: AppActivity, a: Album, t: Track) =
        confirm(act, "곡을 지울까요?", "'${t.title}' 곡 파일을 폰에서 지웁니다. 되돌릴 수 없습니다. 나만의 보관함에 담아 둔 같은 곡은 남습니다.", "곡 삭제", true) {
            act.run("곡을 지웠습니다.") {
                Offline.removeTrack(act, a, t)
                Player.drop(act) { it.ownerAlbum == a.id && it.ownerOrder == t.order }
            }
        }

    fun deleteAlbum(act: AppActivity, a: Album) =
        confirm(act, "앨범을 지울까요?", "'${a.title}' 앨범의 곡 ${a.tracks.size}개와 표지를 폰에서 모두 지웁니다. 되돌릴 수 없습니다. 나만의 보관함에 담아 둔 곡은 남습니다.", "앨범 삭제", true) {
            act.run("앨범을 지웠습니다.") {
                Offline.remove(act, a.id)
                Player.drop(act) { it.ownerAlbum == a.id }
                Library.drop(a.id)
                if (act.current() is AlbumScreen) act.pop()
            }
        }

    /** 나만의 보관함에 담기: 보관함을 고르거나 새 이름을 지어 곡 하나를 복사해 둔다(원래 앨범에도 남음) */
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

    fun newMine(act: AppActivity) = prompt(act, "새 보관함 이름", "", "만들기") { name ->
        act.run("보관함을 만들었습니다.") { LocalMine.create(act, name) }
    }

    fun renameMine(act: AppActivity, c: Mine) = prompt(act, "이름 바꾸기", c.name, "바꾸기") { name ->
        act.run(null) { LocalMine.rename(act, c.id, name) }
    }

    fun deleteMine(act: AppActivity, c: Mine) =
        confirm(act, "보관함을 지울까요?", "'${c.name}'과(와) 담아 둔 곡 ${c.songs.size}개를 지웁니다. 되돌릴 수 없습니다. 원래 앨범에 남아 있는 곡은 그대로입니다.", "보관함 삭제", true) {
            act.run("보관함을 지웠습니다.") {
                LocalMine.delete(act, c.id)
                Player.drop(act) { it.ownerMine == c.id }
                if (act.current() is MineScreen) act.pop()
            }
        }

    fun removeSong(act: AppActivity, c: Mine, s: MineSong) =
        confirm(act, "보관함에서 지울까요?", "'${s.title}'을(를) 이 보관함에서 지웁니다(복사해 둔 곡 파일도 지움). 원래 앨범에 남아 있으면 거기서는 그대로입니다.", "삭제", true) {
            act.run("지웠습니다.") {
                LocalMine.removeSong(act, c.id, s.sid)
                Player.drop(act) { it.ownerSid == s.sid }
            }
        }
}
