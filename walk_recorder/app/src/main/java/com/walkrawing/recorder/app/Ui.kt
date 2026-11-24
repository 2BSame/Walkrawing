package com.walkrawing.recorder.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 화면 만들기 도구(XML 대신 코드로 만든다). 색은 PC 앱(web/app.css)과 같다.
 * 예: vbox(ctx) { add(text(ctx, "제목", 20f, bold = true)) }
 */
object C {
    val BG = Color.parseColor("#0F0F0F")
    val PANEL = Color.parseColor("#181818")
    val PANEL2 = Color.parseColor("#212121")
    val LINE = Color.parseColor("#2C2C2C")
    val TEXT = Color.parseColor("#F1F1F1")
    val MUTED = Color.parseColor("#A8A8A8")
    val ACCENT = Color.parseColor("#FF3D6E")
    val ACCENT2 = Color.parseColor("#FFB347")
    val OK = Color.parseColor("#3FBF7F")
}

fun Context.dp(v: Number): Int = (v.toFloat() * resources.displayMetrics.density).toInt()

fun round(color: Int, radiusDp: Float, ctx: Context, stroke: Int? = null) = GradientDrawable().apply {
    setColor(color); cornerRadius = ctx.dp(radiusDp).toFloat()
    if (stroke != null) setStroke(ctx.dp(1), stroke)
}

fun vbox(ctx: Context, padDp: Int = 0, gapDp: Int = 0, build: LinearLayout.() -> Unit = {}) = LinearLayout(ctx).apply {
    orientation = LinearLayout.VERTICAL
    setPadding(ctx.dp(padDp), ctx.dp(padDp), ctx.dp(padDp), ctx.dp(padDp))
    if (gapDp > 0) { dividerDrawable = GradientDrawable().apply { setSize(1, ctx.dp(gapDp)) }; showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE }
    build()
}

fun hbox(ctx: Context, gapDp: Int = 0, build: LinearLayout.() -> Unit = {}) = LinearLayout(ctx).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    if (gapDp > 0) { dividerDrawable = GradientDrawable().apply { setSize(ctx.dp(gapDp), 1) }; showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE }
    build()
}

fun text(ctx: Context, s: CharSequence, size: Float = 15f, color: Int = C.TEXT, bold: Boolean = false, lines: Int = 0) = TextView(ctx).apply {
    text = s; textSize = size; setTextColor(color)
    if (bold) typeface = Typeface.DEFAULT_BOLD
    if (lines > 0) { maxLines = lines; ellipsize = TextUtils.TruncateAt.END }
}

fun button(ctx: Context, label: String, primary: Boolean = false, danger: Boolean = false, onClick: (View) -> Unit) = Button(ctx).apply {
    text = label; isAllCaps = false; textSize = 14f; minHeight = 0; minimumHeight = 0
    setPadding(ctx.dp(16), ctx.dp(9), ctx.dp(16), ctx.dp(9))
    setTextColor(if (primary) Color.parseColor("#111111") else if (danger) Color.parseColor("#FF6B8B") else C.TEXT)
    if (primary) typeface = Typeface.DEFAULT_BOLD
    background = round(if (primary) C.TEXT else C.PANEL2, 20f, ctx, if (primary) null else C.LINE)
    stateListAnimator = null
    setOnClickListener(onClick)
}

/** 가로로 같은 너비로 나눈 버튼(탭) 묶음. 고른 것이 흰 바탕. */
fun segment(ctx: Context, items: List<Pair<String, String>>, selected: String, onPick: (String) -> Unit): LinearLayout =
    hbox(ctx, 4) {
        background = round(C.PANEL2, 22f, ctx)
        setPadding(ctx.dp(4), ctx.dp(4), ctx.dp(4), ctx.dp(4))
        for ((key, label) in items) addView(text(ctx, label, 14f, if (key == selected) Color.parseColor("#111111") else C.TEXT, key == selected).apply {
            gravity = Gravity.CENTER
            setPadding(ctx.dp(14), ctx.dp(8), ctx.dp(14), ctx.dp(8))
            if (key == selected) background = round(C.TEXT, 18f, ctx)
            setOnClickListener { onPick(key) }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }

fun progress(ctx: Context, done: Int, total: Int, finished: Boolean) = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
    max = 100
    this.progress = if (finished) 100 else if (total > 0) done * 100 / total else 3
    progressTintList = android.content.res.ColorStateList.valueOf(if (finished) C.OK else C.ACCENT)
}

fun LinearLayout.add(v: View, w: Int = ViewGroup.LayoutParams.MATCH_PARENT, h: Int = ViewGroup.LayoutParams.WRAP_CONTENT, weight: Float = 0f): View {
    addView(v, LinearLayout.LayoutParams(w, h, weight)); return v
}

fun hscroll(ctx: Context, row: LinearLayout) = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(row) }

/** 정사각형 표지: 그림이 없으면 제목으로 만든 색 그림 */
class CoverView(ctx: Context) : FrameLayout(ctx) {
    val image = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    val label = text(ctx, "", 15f, Color.WHITE, true, 3).apply { setPadding(ctx.dp(10), 0, ctx.dp(10), ctx.dp(10)); setShadowLayer(6f, 0f, 1f, Color.argb(120, 0, 0, 0)) }
    init {
        addView(image, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(label, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        clipToOutline = true
        background = round(C.PANEL2, 8f, ctx)
    }
    override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, w)   // 정사각형

    fun show(scope: CoroutineScope, key: String, title: String, serverPath: String, local: File? = null) {
        val hue = (key.fold(0) { a, c -> (a * 31 + c.code) and 0x7fffffff } % 360).toFloat()
        image.setImageBitmap(null)
        image.background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.HSVToColor(floatArrayOf(hue, .6f, .55f)), Color.HSVToColor(floatArrayOf((hue + 60) % 360, .55f, .25f))))
        label.text = title
        label.visibility = View.VISIBLE
        if (serverPath.isBlank() && local == null) return
        Images.load(context, scope, serverPath, local) { bmp -> if (bmp != null) { image.setImageBitmap(bmp); label.visibility = View.GONE } }
    }
}

/** 표지 그림 불러오기: 메모리 → 폰 캐시 → (폰에 받은 파일) → PC 서버 순서 */
object Images {
    private val mem = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private fun cacheFile(ctx: Context, path: String): File {
        val h = MessageDigest.getInstance("MD5").digest(path.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(ctx.cacheDir, "covers/$h.img")
    }
    fun load(ctx: Context, scope: CoroutineScope, serverPath: String, local: File?, done: (Bitmap?) -> Unit) {
        val key = local?.path ?: serverPath
        mem.get(key)?.let { done(it); return }
        scope.launch {
            val bmp = withContext(Dispatchers.IO) {
                runCatching {
                    val f = local ?: cacheFile(ctx, serverPath).also { if (!it.isFile) Pc.download(serverPath, it) }
                    BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = 2 })
                }.getOrNull()
            }
            if (bmp != null) mem.put(key, bmp)
            done(bmp)
        }
    }
}

// ---------------------------------------------------------------- 확인 창
fun confirm(ctx: Context, title: String, message: String, ok: String, danger: Boolean = false, onOk: () -> Unit) {
    AlertDialog.Builder(ctx).setTitle(title).setMessage(message)
        .setNegativeButton("취소", null).setPositiveButton(ok) { _, _ -> onOk() }.show()
}

fun prompt(ctx: Context, title: String, value: String, ok: String, onOk: (String) -> Unit) {
    val input = EditText(ctx).apply { setText(value); setSingleLine(); setSelection(value.length) }
    val box = FrameLayout(ctx).apply { setPadding(ctx.dp(20), ctx.dp(8), ctx.dp(20), 0); addView(input) }
    AlertDialog.Builder(ctx).setTitle(title).setView(box)
        .setNegativeButton("취소", null)
        .setPositiveButton(ok) { _, _ -> input.text.toString().trim().takeIf { it.isNotBlank() }?.let(onOk) }.show()
}
