package com.walkrawing.recorder.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Bundle
import android.os.SystemClock
import android.view.Choreographer
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.walkrawing.engine.ArtCamera
import com.walkrawing.engine.ArtMotion
import com.walkrawing.engine.ArtRenderer
import com.walkrawing.engine.ArtScene
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

/**
 * 보관함 > 3D 작품 보기(2026-11-25 사용자 지시): 3D 작품만 전체 화면으로, 손가락으로 돌려 본다.
 *  한 손가락으로 끌기 = 돌리기(옆·위아래, 바로 위까지), 두 손가락 = 벌려 가까이·멀리 + 같이 끌어 옮기기, 두 번 누르기 = 처음 모습,
 *  '위에서 보기' = 곧게 내려다보기(바닥 캔버스 그림). 가만히 두면 천천히 돈다(자동 회전). 2026-11-25 "돌리는 게 너무 한정적" → 고침.
 *  그림은 영상과 같은 ArtRenderer로 그린다(만지는 동안은 반 해상도로 빠르게, 손을 떼면 또렷하게).
 */
class Sculpture3DActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra("id") ?: return finish()
        val (work, input) = Works3D.load(this, id) ?: run { toastShort("작품을 열 수 없습니다."); return finish() }
        val scene = ArtScene.compose(input)
        val pal = scene.palette
        val bg = 0xFF000000.toInt() or pal.bg
        val ink = 0xFF000000.toInt() or pal.text
        val muted = 0xFF000000.toInt() or pal.muted
        val view = SculptureView(this, scene, input.seed)
        val root = FrameLayout(this).apply { setBackgroundColor(bg) }
        root.addView(view, FrameLayout.LayoutParams(-1, -1))

        // 위: 나가기
        val back = TextView(this).apply {
            text = "‹ 보관함"; textSize = 18f; setTextColor(ink); typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(16), dp(14), dp(28), dp(14))
            setOnClickListener { finish() }
        }
        root.addView(back, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START))

        // 아래: 미술관 이름표 + 버튼 줄(넘치면 옆으로 밀어 보기)
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.BOTTOM
            setPadding(dp(18), dp(10), dp(12), dp(18))
            addView(TextView(context).apply { text = work.title; textSize = 15f; setTextColor(ink); typeface = Typeface.DEFAULT_BOLD })
            addView(TextView(context).apply {
                text = "걸음, 3D · ${Math.round(work.distanceM)} m · ${mmss(work.seconds)} · ${pal.name}"
                textSize = 12f; setTextColor(muted)
            })
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
            val auto = chip("자동 회전", ink) { v -> view.auto = !view.auto; (v as TextView).alpha = if (view.auto) 1f else .45f; view.kick() }
            row.addView(auto)
            row.addView(chip("위에서 보기", ink) { view.top() }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
            row.addView(chip("처음 모습", ink) { view.home() }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
            // 2026-11-26 사용자 지시: 지금 보이는 3D 장면을 골라 앨범 표지로
            row.addView(chip("앨범 표지로", ink) { coverToAlbum(view) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
            addView(android.widget.HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(row) })
        }
        root.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        // 화면 끝까지 그리고(작품), 글자·버튼만 상태 표시줄·내비게이션 막대를 피한다
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val b = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            back.setPadding(dp(16) + b.left, dp(14) + b.top, dp(28), dp(14))
            bottom.setPadding(dp(18) + b.left, dp(10), dp(12) + b.right, dp(18) + b.bottom)
            insets
        }
        setContentView(root)
    }

    private fun chip(label: String, color: Int, onClick: (View) -> Unit) = TextView(this).apply {
        text = label; textSize = 13f; setTextColor(color)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setStroke(dp(1), Color.argb(90, Color.red(color), Color.green(color), Color.blue(color))) }
        setOnClickListener(onClick)
    }

    private fun toastShort(s: String) = android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show()

    /**
     * 바로 위에서 내려다본 좌대(바닥)를 정사각 1600px 표지에 딱 맞게 그려(snapshotFloor), 고른 앨범의 표지로 넣는다(2026-11-30).
     * 표지 = 폰 앨범 폴더(Offline.dir)의 그림 파일 + album.json "cover"(CoverActivity와 같은 방식). 파일 이름은 매번 새로(보관함 그림 캐시가 옛 그림을 안 보이게)
     */
    private fun coverToAlbum(view: SculptureView) {
        val albums = Offline.albums(this).filter { it.id.startsWith("phone_") }
        if (albums.isEmpty()) { toastShort("폰에서 만든 앨범이 없습니다. 먼저 곡(앨범)을 만드세요."); return }
        android.app.AlertDialog.Builder(this)
            .setTitle("이 장면을 어느 앨범의 표지로 할까요?")
            .setItems(albums.map { it.title }.toTypedArray()) { _, i ->
                val a = albums[i]
                toastShort("표지를 그리는 중…")
                // 바로 위에서 내려다본 좌대(바닥)가 표지에 딱 맞게(2026-11-30 사용자 지시)
                view.snapshotFloor(1600) { bmp ->
                    val ok = runCatching {
                        val d = Offline.dir(this, a.id)
                        val name = "cover3d_${System.currentTimeMillis()}.jpg"
                        java.io.File(d, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                        val jf = java.io.File(d, "album.json")
                        val j = org.json.JSONObject(jf.readText())
                        val old = j.optString("cover")
                        j.put("cover", name)
                        jf.writeText(j.toString())
                        if (old.startsWith("cover3d_") && old != name) java.io.File(d, old).delete()
                    }.isSuccess
                    bmp.recycle()
                    toastShort(if (ok) "'${a.title}' 앨범 표지로 넣었습니다." else "표지를 넣지 못했습니다.")
                }
            }
            .setNegativeButton("취소", null)
            .show()
    }
}

/** 3D 작품을 그리는 화면(그리기는 작업 스레드, 화면에는 마지막 그림을 늘려 보여 준다) */
@SuppressLint("ViewConstructor")
class SculptureView(ctx: Context, private val scene: ArtScene.Scene, seed: Long) : View(ctx) {
    private val ang = ArtCamera.angles(scene, seed, 0.6)
    private var az = ang.az0; private var el = ang.el0; private var zoom = 1.0
    /** 두 손가락으로 옮긴 만큼(바라보는 곳을 좌대 위에서 옮김) */
    private val pan = DoubleArray(3)
    var auto = true
    private var touching = false
    private var lastTouch = 0L
    private val t0 = SystemClock.uptimeMillis()
    private var frozenT = 0.0
    private val motion = ArtMotion(scene, ArtMotion.style(null), null, 0.0, allNear = true)
    private var motionT = 0.0

    private val exec = Executors.newSingleThreadExecutor { r -> Thread(r, "sculpture").apply { isDaemon = true } }
    private val cores = min(4, max(1, Runtime.getRuntime().availableProcessors() - 1))
    private class Res(val rd: ArtRenderer, val px: IntArray, val bmp: Bitmap)
    private var low: Res? = null
    private var full: Res? = null
    private var shown: Bitmap? = null
    private var busy = false
    private var dirty = false
    private var wantFull = false
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val dst = Rect()

    private fun res(w: Int, h: Int) = Res(ArtRenderer(w, h, cores), IntArray(w * h), Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888))

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        if (w <= 0 || h <= 0) return
        val k = min(1.0, 1280.0 / max(w, h))                          // 또렷한 그림도 긴 쪽 1280 이하
        exec.execute {
            low?.rd?.close(); full?.rd?.close()
            low = res(max(2, (w * k * 0.5).toInt()), max(2, (h * k * 0.5).toInt()))
            full = res(max(2, (w * k).toInt()), max(2, (h * k).toInt()))
            post { request(true) }
        }
    }

    /** 다시 그리기 요청. 그리는 중이면 끝난 뒤 한 번 더 */
    fun request(sharp: Boolean) {
        wantFull = sharp
        if (busy) { dirty = true; return }
        val r = (if (sharp) full else low) ?: return
        busy = true; dirty = false
        val a = az; val e = el; val z = zoom; val pn = pan.copyOf()
        val time = if (auto) (SystemClock.uptimeMillis() - t0) / 1000.0 else frozenT
        if (auto) frozenT = time
        exec.execute {
            val cam = ArtCamera.orbit(scene, a, e, z, r.bmp.width.toDouble() / r.bmp.height, pn)
            // 자동 회전하는 동안 작품 전체가 걸음 템포를 박으로 삼아 천천히 움직인다(작업 스레드에서만 쓴다)
            val dtm = (time - motionT).coerceIn(0.0, 0.2); motionT = time
            val mf = motion.update(-1, time, dtm, 0.5, 1.0)
            r.rd.render(scene, cam, time, 0.0, ArtRenderer.Fx(), r.px, mf)
            post {
                r.bmp.setPixels(r.px, 0, r.bmp.width, 0, 0, r.bmp.width, r.bmp.height)
                shown = r.bmp; invalidate()
                busy = false
                if (dirty) request(wantFull)
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        val b = shown ?: return
        dst.set(0, 0, width, height)
        canvas.drawBitmap(b, null, dst, paint)
    }

    fun home() { az = ang.az0; el = ang.el0; zoom = 1.0; pan.fill(0.0); request(true) }

    /** 지금 보이는 방향 그대로 정사각 size px로 따로 그린다(앨범 표지용). 끝나면 화면 스레드에서 done */
    fun snapshot(size: Int, done: (Bitmap) -> Unit) {
        val a = az; val e = el; val z = zoom; val pn = pan.copyOf()
        exec.execute {
            val px = IntArray(size * size)
            ArtRenderer(size, size, cores).use { rd -> rd.render(scene, ArtCamera.orbit(scene, a, e, z, 1.0, pn), 0.0, 0.0, ArtRenderer.Fx(), px) }
            val bmp = Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
            post { done(bmp) }
        }
    }

    /**
     * 앨범 표지(2026-11-30 사용자 지시): 바로 위에서 내려다보고, 좌대(바닥) 윗면이 정사각 표지에 딱 맞게 그린다.
     * 좌대는 직사각형이라 짧은 변이 표지 가장자리에 닿게 맞추고(바닥 밖 배경이 안 보이게) 긴 변 양 끝은 조금 잘린다.
     * 화각을 좁게(24°) 해서 멀리서 보므로 원근 왜곡이 적어 평면도처럼 보인다.
     */
    fun snapshotFloor(size: Int, done: (Bitmap) -> Unit) {
        exec.execute {
            var x0 = Double.MAX_VALUE; var x1 = -Double.MAX_VALUE; var z0 = Double.MAX_VALUE; var z1 = -Double.MAX_VALUE
            val p = scene.triPos
            for (t in 0 until scene.nTri) {
                if (scene.triMat[t].toInt() != 2) continue                     // 2 = 좌대
                for (v in 0..2) {
                    val o = t * 9 + v * 3
                    if (kotlin.math.abs(p[o + 1]) > 1e-6) continue             // 윗면(y = 0)만
                    x0 = min(x0, p[o]); x1 = max(x1, p[o]); z0 = min(z0, p[o + 2]); z1 = max(z1, p[o + 2])
                }
            }
            val cam = if (x0 > x1) ArtCamera.orbit(scene, az, TOP_EL, 1.0, 1.0) else {
                val cx = (x0 + x1) / 2; val cz = (z0 + z1) / 2
                val half = min(x1 - x0, z1 - z0) / 2                           // 짧은 변이 딱 맞게
                val fov = 24.0
                val h = half / kotlin.math.tan(Math.toRadians(fov) / 2)
                ArtRenderer.Cam(doubleArrayOf(cx, h, cz), doubleArrayOf(cx, 0.0, cz), fov)
            }
            val px = IntArray(size * size)
            ArtRenderer(size, size, cores).use { rd -> rd.render(scene, cam, 0.0, 0.0, ArtRenderer.Fx(), px) }
            val bmp = Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
            post { done(bmp) }
        }
    }

    /** 위에서 곧게 내려다보기(바닥 캔버스의 그림이 한 장으로 보이게) */
    fun top() { el = TOP_EL; zoom = 1.0; pan.fill(0.0); lastTouch = SystemClock.uptimeMillis(); request(true) }

    // ------------------------------------------------------------------ 자동 회전
    private var lastFrame = 0L
    private val tick = object : Choreographer.FrameCallback {
        override fun doFrame(now: Long) {
            if (!isAttachedToWindow) return
            val dt = if (lastFrame == 0L) 0.0 else (now - lastFrame) / 1e9
            lastFrame = now
            val idle = SystemClock.uptimeMillis() - lastTouch > 2500
            if (auto && !touching && idle) {
                az += 0.22 * min(dt, 0.1)
                if (!busy) request(false)
            } else if (!touching && !busy && shown === low?.bmp && SystemClock.uptimeMillis() - lastTouch > 250) request(true)
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun kick() { lastTouch = 0L; if (!auto) request(true) }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); lastFrame = 0L; Choreographer.getInstance().postFrameCallback(tick) }
    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        Choreographer.getInstance().removeFrameCallback(tick)
        exec.execute { low?.rd?.close(); full?.rd?.close() }
        exec.shutdown()
    }

    // ------------------------------------------------------------------ 손가락
    // 두 손가락: 벌리고 오므리면 가까이·멀리, 같이 끌면 옮기기(위에서 볼 때 캔버스를 훑어보기)
    private var lastFx = 0f; private var lastFy = 0f
    private val scaler = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(d: ScaleGestureDetector): Boolean { lastFx = d.focusX; lastFy = d.focusY; return true }
        override fun onScale(d: ScaleGestureDetector): Boolean {
            zoom = (zoom / d.scaleFactor).coerceIn(0.12, 3.0)
            val dxp = d.focusX - lastFx; val dyp = d.focusY - lastFy
            lastFx = d.focusX; lastFy = d.focusY
            val k = 150.0 * zoom / max(1, height)
            // 화면 오른쪽 = (sin az, 0, -cos az), 화면 위(멀어지는 쪽) = -(cos az, 0, sin az)
            val rx = kotlin.math.sin(az); val rz = -kotlin.math.cos(az)
            val fx = -kotlin.math.cos(az); val fz = -kotlin.math.sin(az)
            pan[0] += -rx * dxp * k + fx * dyp * k; pan[2] += -rz * dxp * k + fz * dyp * k
            val l = kotlin.math.hypot(pan[0], pan[2])
            if (l > 90) { pan[0] *= 90 / l; pan[2] *= 90 / l }
            request(false); return true
        }
    })
    private val gestures = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (e2.pointerCount > 1) return true
            val k = 3.2 / max(1, width)
            // 옆으로 = 돌리기, 아래로 끌면 위로 올라가 바로 위(약 88°)까지 내려다본다
            az += dx * k; el = (el - dy * k).coerceIn(0.05, TOP_EL)
            request(false); return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean { home(); return true }
    })

    companion object { const val TOP_EL = 1.54 }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> touching = true
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> touching = false
        }
        lastTouch = SystemClock.uptimeMillis()
        scaler.onTouchEvent(e); gestures.onTouchEvent(e)
        return true
    }
}
