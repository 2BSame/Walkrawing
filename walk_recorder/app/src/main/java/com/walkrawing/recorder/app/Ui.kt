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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 화면 만들기 도구(XML 대신 코드로 만든다). 색은 C에 모아 둔다.
 * 예: vbox(ctx) { add(text(ctx, "제목", 20f, bold = true)) }
 */
/**
 * 앱 색(2026-12-06 사용자 지시: 앱 아이콘 "걸음이 모여 하나의 작품이 되는 모습"에 맞춤).
 * 숯색 바탕 위에 금색 점(주인공), 연한 금색, 크림색 글자. 고른 것·주요 버튼은 금색 바탕에 숯색 글자.
 */
object C {
    val BG = Color.parseColor("#151515")
    val PANEL = Color.parseColor("#1E1D1B")
    val PANEL2 = Color.parseColor("#282623")
    val LINE = Color.parseColor("#37332C")
    val TEXT = Color.parseColor("#F4ECDC")
    val MUTED = Color.parseColor("#A39A8A")
    val ACCENT = Color.parseColor("#E09A3A")
    val ACCENT2 = Color.parseColor("#EBC277")
    val OK = Color.parseColor("#A9C77E")
    /** 금색 위의 글자(숯색) */
    val INK = Color.parseColor("#1A1916")
    /** 고른 카드 바탕(금색이 살짝 비치는 숯색) */
    val PICKED = Color.parseColor("#2C2518")
    val DANGER = Color.parseColor("#E8735A")
    /** 점 나선의 세 색(아이콘과 같음): 금색 · 연한 금색 · 흰 점 */
    val DOTS = intArrayOf(Color.parseColor("#E09A3A"), Color.parseColor("#EBC277"), Color.parseColor("#E9E6DF"))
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
    setTextColor(if (primary) C.INK else if (danger) C.DANGER else C.TEXT)
    if (primary) typeface = Typeface.DEFAULT_BOLD
    background = round(if (primary) C.ACCENT else C.PANEL2, 20f, ctx, if (primary) null else C.LINE)
    stateListAnimator = null
    setOnClickListener(onClick)
}

/** 가로로 같은 너비로 나눈 버튼(탭) 묶음. 고른 것이 금색 바탕. */
fun segment(ctx: Context, items: List<Pair<String, String>>, selected: String, onPick: (String) -> Unit): LinearLayout =
    hbox(ctx, 4) {
        background = round(C.PANEL2, 22f, ctx)
        setPadding(ctx.dp(4), ctx.dp(4), ctx.dp(4), ctx.dp(4))
        for ((key, label) in items) addView(text(ctx, label, 14f, if (key == selected) C.INK else C.TEXT, key == selected).apply {
            gravity = Gravity.CENTER
            setPadding(ctx.dp(14), ctx.dp(8), ctx.dp(14), ctx.dp(8))
            if (key == selected) background = round(C.ACCENT, 18f, ctx)
            setOnClickListener { onPick(key) }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }

fun progress(ctx: Context, done: Int, total: Int, finished: Boolean) = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
    max = 100
    this.progress = if (finished) 100 else if (total > 0) done * 100 / total else 3
    progressTintList = android.content.res.ColorStateList.valueOf(if (finished) C.OK else C.ACCENT)
    progressBackgroundTintList = android.content.res.ColorStateList.valueOf(C.LINE)
}

fun LinearLayout.add(v: View, w: Int = ViewGroup.LayoutParams.MATCH_PARENT, h: Int = ViewGroup.LayoutParams.WRAP_CONTENT, weight: Float = 0f): View {
    addView(v, LinearLayout.LayoutParams(w, h, weight)); return v
}

fun hscroll(ctx: Context, row: LinearLayout) = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(row) }

/** 정사각형 표지: 그림이 없으면 숯색 바탕에 점 나선(이름마다 돌린 각이 다름) + 제목 */
class CoverView(ctx: Context) : FrameLayout(ctx) {
    private val mark = SpiralMark(ctx, dots = 30, bg = C.PANEL2, spread = 1.45f)
    val image = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    val label = text(ctx, "", 15f, Color.WHITE, true, 3).apply { setPadding(ctx.dp(10), 0, ctx.dp(10), ctx.dp(10)); setShadowLayer(6f, 0f, 1f, Color.argb(120, 0, 0, 0)) }
    init {
        addView(mark, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(image, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(label, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        clipToOutline = true
        background = round(C.PANEL2, 8f, ctx)
    }
    override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, w)   // 정사각형

    fun show(scope: CoroutineScope, key: String, title: String, serverPath: String, local: File? = null) {
        val seed = key.fold(0) { a, c -> (a * 31 + c.code) and 0x7fffffff }
        image.setImageBitmap(null)
        image.background = null
        mark.rotation0 = (seed % 360) * Math.PI / 180
        mark.invalidate()
        label.text = title
        label.visibility = View.VISIBLE
        if (serverPath.isBlank() && local == null) return
        Images.load(context, scope, serverPath, local) { bmp -> if (bmp != null) { image.setImageBitmap(bmp); label.visibility = View.GONE } }
    }
}

/** 표지 그림 불러오기: 메모리에 있으면 그것, 없으면 폰의 그림 파일을 읽는다 */
object Images {
    private val mem = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    fun load(ctx: Context, scope: CoroutineScope, serverPath: String, local: File?, done: (Bitmap?) -> Unit) {
        val key = local?.path ?: serverPath
        mem.get(key)?.let { done(it); return }
        scope.launch {
            val bmp = withContext(Dispatchers.IO) {
                runCatching {
                    val f = local ?: return@runCatching null          // 표지 그림은 모두 폰 안의 파일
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

/**
 * 점 나선(앱 아이콘과 같은 모양): 해바라기 배열(황금각)로 점을 놓고 바깥으로 갈수록 크게, 금색 · 연한 금색 · 흰 점.
 * 걸음(점)이 모여 하나의 작품이 되는 모습. 표지 바탕·홈 로고·빈 화면에 쓴다. tools/make_icon.py와 같은 식.
 */
/** spread = 퍼진 정도(1 = 아이콘과 같음: 가운데 2/3 안) */
class SpiralMark(ctx: Context, private val dots: Int = 24, private val bg: Int? = null, private val spread: Float = 1f) : View(ctx) {
    var rotation0 = 0.4
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: android.graphics.Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (bg != null) { paint.color = bg; c.drawRect(0f, 0f, w, h, paint) }
        val s = minOf(w, h); val cx = w / 2; val cy = h / 2
        val R = s * (30f * 0.86f / 108f) * spread
        val golden = Math.PI * (3 - Math.sqrt(5.0))
        for (i in 0 until dots) {
            val t = (i + 0.6) / dots
            val r = R * Math.sqrt(t)
            val a = i * golden + rotation0
            paint.color = C.DOTS[PATTERN[i % PATTERN.size]]
            c.drawCircle((cx + r * Math.cos(a)).toFloat(), (cy + r * Math.sin(a)).toFloat(), (s / 108f * spread * (1.0 + 3.2 * t)).toFloat(), paint)
        }
    }

    companion object { private val PATTERN = intArrayOf(0, 2, 1, 0, 1, 2, 0, 1) }
}
