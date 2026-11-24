package com.walkrawing.recorder.app

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Walkrawing 앱의 첫 화면: 아래 탭(홈 · 만들기 · 보관함 · 작업창 · 설정) + 재생 막대.
 *
 * 화면(Screen) 하나 = 코드로 만든 View. 탭마다 화면 쌓기(stack)가 있어서, 앨범을 열면 그 탭 위에 쌓이고
 * 뒤로 가기를 누르면 빠진다. 2초(만드는 중)~10초마다 PC에서 앨범 목록을 새로 받는다.
 */
class AppActivity : AppCompatActivity() {
    val scope = MainScope()
    private lateinit var content: FrameLayout
    private lateinit var nav: LinearLayout
    private lateinit var bar: LinearLayout
    private lateinit var barTitle: TextView
    private lateinit var barSub: TextView
    private lateinit var barPlay: IconView
    private lateinit var barSeek: SeekBar
    private val stacks = linkedMapOf<String, MutableList<Screen>>()
    var tab = "home"; private set
    private var pollJob: Job? = null
    private val onPlayer = { renderBar() }
    private val onLibrary = { current()?.let { if (it.signature() != it.shownSig) redraw() }; updateBadge() }
    private var scroll: ScrollView? = null

    // 권한 묻기(자동 걸음 기록 등): 결과를 받으면 넘겨준 함수를 부른다
    private var onPerms: ((Map<String, Boolean>) -> Unit)? = null
    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        onPerms?.invoke(r); onPerms = null
    }
    fun requestPerms(perms: Array<String>, then: (Map<String, Boolean>) -> Unit) { onPerms = then; permLauncher.launch(perms) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Pc.init(this)
        content = FrameLayout(this)
        bar = buildBar()
        nav = buildNav()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(C.BG)
            addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(bar, LinearLayout.LayoutParams(-1, -2))
            addView(nav, LinearLayout.LayoutParams(-1, -2))
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
        setContentView(root)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val st = stacks[tab]
                when {
                    st != null && st.size > 1 -> pop()
                    tab != "home" -> select("home")
                    else -> { isEnabled = false; onBackPressedDispatcher.onBackPressed() }
                }
            }
        })
        Player.listen(onPlayer)
        Library.listen(onLibrary)
        select(intent?.getStringExtra("tab") ?: (if (!PC_FEATURES || Pc.configured) "home" else "settings"))
        renderBar()
    }

    override fun onResume() {
        super.onResume()
        // 자동 걸음 기록이 켜져 있는데 서비스가 없으면(앱이 정리됐거나 폰을 다시 켬) 다시 띄운다.
        // 위치를 쓰는 포그라운드 서비스는 앱 화면이 보일 때만 시작할 수 있어서 여기서 한다.
        if (com.walkrawing.recorder.AutoRecord.isOn(this) && !com.walkrawing.recorder.RecorderStatus.autoRunning)
            runCatching { com.walkrawing.recorder.RecordingService.autoOn(this) }
        pollJob?.cancel()
        pollJob = scope.launch {
            while (true) {
                Library.refresh(this@AppActivity)
                Uploads.autoUpload(this@AppActivity, scope)
                delay(if (Library.makingCount > 0) 2_000 else 10_000)
            }
        }
    }

    override fun onPause() { super.onPause(); pollJob?.cancel() }

    override fun onDestroy() {
        Player.unlisten(onPlayer); Library.unlisten(onLibrary); scope.cancel(); super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra("tab")?.let { select(it) }
    }

    // ---------------------------------------------------------------- 화면 쌓기
    fun current(): Screen? = stacks[tab]?.lastOrNull()

    fun select(t: String, sub: String? = null) {
        tab = t
        val st = stacks.getOrPut(t) { mutableListOf(rootScreen(t)) }
        while (st.size > 1 && sub != null) st.removeAt(st.size - 1)
        if (sub != null) st.last().sub = sub
        showTop(fresh = true)
        renderNav()
    }

    fun push(s: Screen) { stacks.getOrPut(tab) { mutableListOf() }.add(s); showTop(fresh = true) }
    fun pop() { stacks[tab]?.let { if (it.size > 1) it.removeAt(it.size - 1) }; showTop(fresh = true) }

    private fun rootScreen(t: String): Screen = when (t) {
        "make" -> MakeScreen(this)
        "library" -> LibraryScreen(this)
        "video" -> VideoScreen(this)
        "stats" -> StatsScreen(this)
        "work" -> WorkScreen(this)
        "settings" -> SettingsScreen(this)
        else -> HomeScreen(this)
    }

    /** fresh: 화면을 새로 연 것(onShown으로 자기 데이터를 받게 함). 아니면 같은 화면을 다시 그리며 스크롤 위치를 지킨다. */
    private fun showTop(fresh: Boolean) {
        val s = current() ?: return
        val y = if (fresh) 0 else scroll?.scrollY ?: 0
        content.removeAllViews()
        val sv = ScrollView(this).apply { isFillViewport = true; addView(s.build()) }
        scroll = sv
        content.addView(sv)
        s.shownSig = s.signature()
        if (y > 0) sv.post { sv.scrollTo(0, y) }
        if (fresh) s.onShown()
    }

    /** 지금 화면을 다시 그린다(데이터가 바뀌었을 때) */
    fun redraw() = showTop(fresh = false)
    fun redrawIf(s: Screen) { if (current() === s) redraw() }

    fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    // ---------------------------------------------------------------- 밀어서 탭 넘기기(2026-11-24 사용자 지시)
    // 화면을 왼쪽으로 밀면 다음 탭, 오른쪽으로 밀면 앞 탭. 탭을 눌러도 된다.
    // 가로로 움직이는 것(진행 막대, 옆으로 넘기는 줄) 위에서 시작한 밀기는 그쪽에 맡긴다.
    private var downX = 0f; private var downY = 0f; private var downT = 0L; private var swipeOk = false

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                downX = ev.rawX; downY = ev.rawY; downT = ev.eventTime
                swipeOk = !touchesHorizontal(content, ev.rawX.toInt(), ev.rawY.toInt()) && inside(content, ev.rawX.toInt(), ev.rawY.toInt())
            }
            android.view.MotionEvent.ACTION_UP -> if (swipeOk) {
                val dx = ev.rawX - downX; val dy = ev.rawY - downY
                val fast = ev.eventTime - downT < 600
                if (fast && kotlin.math.abs(dx) > content.width * 0.28f && kotlin.math.abs(dx) > 2.2f * kotlin.math.abs(dy)) {
                    val keys = tabs.map { it.first }
                    val i = keys.indexOf(tab)
                    val j = if (dx < 0) i + 1 else i - 1
                    if (i >= 0 && j in keys.indices) {
                        val cancel = android.view.MotionEvent.obtain(ev).apply { action = android.view.MotionEvent.ACTION_CANCEL }
                        super.dispatchTouchEvent(cancel); cancel.recycle()
                        select(keys[j])
                        content.translationX = (if (dx < 0) 1 else -1) * content.width * 0.35f
                        content.alpha = 0.4f
                        content.animate().translationX(0f).alpha(1f).setDuration(180).start()
                        return true
                    }
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun inside(v: View, x: Int, y: Int): Boolean {
        val r = android.graphics.Rect(); if (!v.getGlobalVisibleRect(r)) return false
        return r.contains(x, y)
    }

    /** (x, y)에 가로로 움직이는 뷰(진행 막대·옆으로 넘기는 줄)가 있는지 */
    private fun touchesHorizontal(v: View, x: Int, y: Int): Boolean {
        if (!v.isShown || !inside(v, x, y)) return false
        if (v is android.widget.AbsSeekBar || v is android.widget.HorizontalScrollView || v.canScrollHorizontally(1) || v.canScrollHorizontally(-1)) return true
        if (v is android.view.ViewGroup) for (k in 0 until v.childCount) if (touchesHorizontal(v.getChildAt(k), x, y)) return true
        return false
    }

    // ---------------------------------------------------------------- 아래 탭
    // 2026-11-24 사용자 지시: 작업창을 빼고 그 자리에 걸음 통계
    private val tabs = listOf("home" to "⌂\n홈", "make" to "＋\n만들기", "library" to "≡\n보관함", "video" to "▶\n영상", "stats" to "▥\n통계", "settings" to "⚙\n설정")

    private fun buildNav() = hbox(this) {
        setBackgroundColor(android.graphics.Color.parseColor("#090909"))
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun renderNav() {
        nav.removeAllViews()
        for ((key, label) in tabs) {
            nav.add(text(this, label, 12f, if (key == tab) C.TEXT else C.MUTED, key == tab).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(4), 0, dp(4))
                setOnClickListener { if (key == tab) { stacks[key]?.let { while (it.size > 1) it.removeAt(it.size - 1) }; showTop(fresh = true) } else select(key) }
            }, 0, -2, 1f)
        }
    }
    private fun updateBadge() = renderNav()

    // ---------------------------------------------------------------- 재생 막대
    private fun buildBar(): LinearLayout {
        barTitle = text(this, "", 14f, bold = true, lines = 1)
        barSub = text(this, "", 12f, C.MUTED, lines = 1)
        barPlay = IconView(this, "play")
        barSeek = SeekBar(this)
        barSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {}
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) { if (Player.duration > 0) Player.seek(this@AppActivity, sb.progress * Player.duration / 1000) }
        })
        barSeek.max = 1000
        return vbox(this) {
            background = round(C.PANEL2, 0f, this@AppActivity)
            setPadding(dp(12), dp(6), dp(6), dp(2))
            add(hbox(this@AppActivity) {
                // 곡 제목 부분을 누르면 지금 재생 화면(앨범처럼 크게)
                add(vbox(this@AppActivity) { add(barTitle); add(barSub); setOnClickListener { openNowPlaying() } }, 0, -2, 1f)
                add(IconView(this@AppActivity, "prev").apply { setOnClickListener { Player.prev(this@AppActivity) } }, dp(40), dp(40))
                add(barPlay, dp(44), dp(44))
                add(IconView(this@AppActivity, "next").apply { setOnClickListener { Player.next(this@AppActivity) } }, dp(40), dp(40))
            })
            add(barSeek)
            barPlay.setOnClickListener { Player.toggle(this@AppActivity) }
            visibility = View.GONE
        }
    }

    private fun renderBar() {
        val s = Player.current
        bar.visibility = if (s == null) View.GONE else View.VISIBLE
        if (s == null) return
        barTitle.text = s.title
        barSub.text = "${s.sub} · ${mmss(Player.position / 1000.0)} / ${mmss(Player.duration / 1000.0)}"
        barPlay.kind = if (Player.playing) "pause" else "play"
        if (!barSeek.isPressed && Player.duration > 0) barSeek.progress = Player.position * 1000 / Player.duration
        current()?.onPlayer()
    }
}

/**
 * 화면 하나. build()로 View를 만든다.
 *  - onShown(): 화면을 열 때 한 번(자기 데이터를 PC에서 받고 다 받으면 act.redrawIf(this))
 *  - signature(): 보관함 데이터 중 이 화면이 그리는 부분. 새로 받은 데이터에서 이것이 바뀌었을 때만 다시 그린다
 *  - onPlayer(): 재생 중인 곡·상태가 바뀔 때(0.5초마다 불릴 수 있으므로 가볍게)
 */
abstract class Screen(val act: AppActivity) {
    var sub: String? = null                      // 탭 안 탭(만들기: songs/records, 보관함: albums/mine)
    var shownSig: String = ""
    abstract fun build(): View
    open fun onShown() {}
    open fun signature(): String = ""
    open fun onPlayer() {}

    fun page(title: String, build: LinearLayout.() -> Unit): LinearLayout = vbox(act, padDp = 18, gapDp = 14) {
        add(text(act, title, 26f, bold = true))
        build()
    }
}
