package com.walkrawing.recorder.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.view.View
import android.widget.LinearLayout
import com.walkrawing.engine.ArtCamera
import com.walkrawing.engine.ArtRenderer
import com.walkrawing.engine.ArtScene
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import org.json.JSONObject

/**
 * 보관함의 '3D 작품'(2026-11-25 사용자 지시): 영상과 따로, 3D 작품만 돌려 보며 볼 수 있게 저장한다.
 * 작품 하나 = <id>.json(장면을 다시 만들 입력 ArtScene.Input + 제목·날짜) + <id>.png(보관함 카드 그림).
 * 영상을 만들면 같은 장면이 여기에도 담기고, '만들기 > 영상'에서 영상 없이 3D 작품만 만들 수도 있다.
 */
object Works3D {
    fun dir(ctx: Context) = File(ctx.filesDir, "works3d").apply { mkdirs() }

    class Work(val id: String, val title: String, val date: String, val palette: String, val seconds: Double, val distanceM: Double,
               val video: String?, val json: File, val thumb: File)

    fun list(ctx: Context): List<Work> = dir(ctx).listFiles { f -> f.name.endsWith(".json") }?.mapNotNull { j ->
        runCatching { meta(j, JSONObject(j.readText())) }.getOrNull()
    }?.sortedByDescending { it.id } ?: emptyList()

    private fun meta(j: File, o: JSONObject): Work {
        val id = j.nameWithoutExtension
        val inp = o.getJSONObject("input")
        return Work(id, o.optString("title"), o.optString("date"), inp.optString("palette"), inp.optDouble("duration_sec"), inp.optDouble("distance_m"),
            o.optString("video").ifBlank { null }, j, File(j.parentFile, "$id.png"))
    }

    fun load(ctx: Context, id: String): Pair<Work, ArtScene.Input>? = runCatching {
        val j = File(dir(ctx), "$id.json")
        val o = JSONObject(j.readText())
        meta(j, o) to ArtScene.fromJson(o.getJSONObject("input"))
    }.getOrNull()

    /** 작품 저장 + 카드 그림. 오래 걸리지 않지만(1초 안쪽) 백그라운드에서 부를 것 */
    fun save(ctx: Context, title: String, date: String, input: ArtScene.Input, video: String? = null, scene: ArtScene.Scene? = null): Work {
        val id = "w" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS"))
        val j = File(dir(ctx), "$id.json")
        j.writeText(JSONObject().put("title", title).put("date", date).put("video", video ?: "")
            .put("created", LocalDateTime.now().toString()).put("input", ArtScene.toJson(input)).toString())
        val sc = scene ?: ArtScene.compose(input)
        runCatching { thumbnail(sc, input.seed, File(dir(ctx), "$id.png")) }
        return meta(j, JSONObject(j.readText()))
    }

    fun delete(ctx: Context, w: Work) { w.json.delete(); w.thumb.delete() }

    /** 카드 그림: 영상의 첫 장면과 같은 방향에서 본 전체 모습(정사각) */
    fun thumbnail(sc: ArtScene.Scene, seed: Long, out: File, size: Int = 512) {
        val ang = ArtCamera.angles(sc, seed, 1.0)
        val (tgt, d) = ArtCamera.frame(sc, ang.az0, ang.el0, ArtCamera.FOV_OVER, 1.0)
        val dir = ArtCamera.dirOf(ang.az0, ang.el0)
        val cam = ArtRenderer.Cam(DoubleArray(3) { tgt[it] + dir[it] * d }, tgt, ArtCamera.FOV_OVER)
        val px = IntArray(size * size)
        ArtRenderer(size, size, threads = 2).use { it.render(sc, cam, 0.0, 0.0, ArtRenderer.Fx(), px) }
        val bmp = Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
    }

    fun open(ctx: Context, id: String) = ctx.startActivity(Intent(ctx, Sculpture3DActivity::class.java).putExtra("id", id))

    // ------------------------------------------------------------------ 보관함 탭
    fun into(act: AppActivity, box: LinearLayout) = with(box) {
        val works = list(act)
        add(hint(act, if (works.isEmpty()) "아직 없습니다. 만들기 > 영상에서 만듭니다." else "눌러서 손가락으로 돌려 봅니다."))
        add(grid(act, works.map { card(act, it) }))
    }

    private fun card(act: AppActivity, w: Work): View = vbox(act, gapDp = 4) {
        val cover = CoverView(act)
        cover.show(act.scope, w.id, w.title, "", w.thumb.takeIf { it.isFile })
        add(cover)
        add(hbox(act) {
            add(text(act, w.title, 14f, bold = true, lines = 2), 0, -2, 1f)
            add(moreButton(act) {
                listOf("삭제" to {
                    confirm(act, "3D 작품을 지울까요?", "'${w.title}' 작품을 지웁니다. 영상은 남습니다.", "삭제", true) { delete(act, w); act.redraw() }
                })
            }, -2)
        })
        add(text(act, "3D · ${ArtScene.palette(w.palette).name} · ${Math.round(w.distanceM)} m", 12f, C.MUTED, lines = 1))
        setOnClickListener { open(act, w.id) }
    }
}
