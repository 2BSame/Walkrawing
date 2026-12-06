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
 * Walkrawing 앱의 첫 화면: 아래 탭(홈 · 만들기 · 보관함 · 통계) + 재생 막대.
 * 설정은 탭이 아니라 홈 오른쪽 위 톱니바퀴 → 오른쪽에서 나오는 서랍(화면의 8/10)이다(2026-11-25 사용자 지시).
 *
 * 화면(Screen) 하나 = 코드로 만든 View. 탭마다 화면 쌓기(stack)가 있어서, 앨범을 열면 그 탭 위에 쌓이고
 * 뒤로 가기를 누르면 빠진다. 몇 초마다 폰의 앨범 목록과 걸음 기록을 다시 읽는다.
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
    private var lastRecordsKey: String? = null
    private val onPlayer = { renderBar() }
    private val onLibrary = { current()?.let { if (it.signature() != it.shownSig) redraw() }; updateBadge() }
    private var scroll: ScrollView? = null
    private lateinit var overlay: FrameLayout                 // 설정 서랍이 올라가는 층
    private var drawer: SettingsScreen? = null
    private var drawerScroll: ScrollView? = null

    // 권한 묻기(자동 걸음 기록 등): 결과를 받으면 넘겨준 함수를 부른다
    private var onPerms: ((Map<String, Boolean>) -> Unit)? = null
    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        onPerms?.invoke(r); onPerms = null
    }
    fun requestPerms(perms: Array<String>, then: (Map<String, Boolean>) -> Unit) { onPerms = then; permLauncher.launch(perms) }

    // 기록 내보내기·가져오기(설정): 저장할 곳·열 파일을 사용자가 고른다(권한 없이 다운로드·드라이브 등 어디든)
    private var onSaveTo: ((android.net.Uri?) -> Unit)? = null
    private val saveLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { u -> onSaveTo?.invoke(u); onSaveTo = null }
    fun pickSaveFile(name: String, then: (android.net.Uri?) -> Unit) { onSaveTo = then; saveLauncher.launch(name) }
    private var onOpen: ((android.net.Uri?) -> Unit)? = null
    private val openLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { u -> onOpen?.invoke(u); onOpen = null }
    fun pickOpenFile(then: (android.net.Uri?) -> Unit) { onOpen = then; openLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        content = FrameLayout(this)
        bar = buildBar()
        nav = buildNav()
        val main = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(bar, LinearLayout.LayoutParams(-1, -2))
            addView(nav, LinearLayout.LayoutParams(-1, -2))
        }
        overlay = FrameLayout(this).apply { visibility = View.GONE }
        val root = FrameLayout(this).apply {
            setBackgroundColor(C.BG)
            addView(main, FrameLayout.LayoutParams(-1, -1))
            addView(this@AppActivity.overlay, FrameLayout.LayoutParams(-1, -1))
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
                    drawer != null -> closeSettings()
                    st != null && st.size > 1 -> pop()
                    tab != "home" -> select("home")
                    else -> { isEnabled = false; onBackPressedDispatcher.onBackPressed() }
                }
            }
        })
        Starter.seedIfNeeded(this) { if (!isDestroyed) reloadAll() }      // 처음 열 때 앱에 든 기본 기록·노래·영상
        Player.listen(onPlayer)
        Library.listen(onLibrary)
        val start = intent?.getStringExtra("tab")
        select(start?.takeIf { it in tabs.map { t -> t.first } } ?: "home")
        if (start == "settings") content.post { openSettings() }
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
                // 새 걸음 기록이 끝났으면(걸음 재기·자동 기록) 지금 화면을 다시 그린다 → 화면이 알아서 기록을 다시 읽는다
                val k = PhoneMaker.recordsKey(this@AppActivity)
                if (lastRecordsKey != null && k != lastRecordsKey) redraw()
                lastRecordsKey = k
                Library.refresh(this@AppActivity)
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
        intent.getStringExtra("tab")?.let { if (it == "settings") openSettings() else if (it in tabs.map { t -> t.first }) select(it) }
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

    /** 새로고침 버튼(↻): 그 화면이 걸음 기록·앨범을 다시 읽는다 */
    fun refreshButton(s: Screen): View = IconView(this, "refresh").apply {
        contentDescription = "새로고침"
        setOnClickListener {
            animate().rotationBy(360f).setDuration(450).start()
            scope.launch { Library.refresh(this@AppActivity); s.reload() }
        }
    }

    /** 기록을 가져온 뒤: 탭마다 기억해 둔 화면(읽어 둔 걸음 기록 목록 등)을 버리고 새로 연다 */
    fun reloadAll() { stacks.clear(); select(tab) }

    fun push(s: Screen) { stacks.getOrPut(tab) { mutableListOf() }.add(s); showTop(fresh = true) }
    fun pop() { stacks[tab]?.let { if (it.size > 1) it.removeAt(it.size - 1) }; showTop(fresh = true) }

    private fun rootScreen(t: String): Screen = when (t) {
        "make" -> MakeScreen(this)
        "library" -> LibraryScreen(this)
        "stats" -> StatsScreen(this)
        else -> HomeScreen(this)
    }

    /**
     * fresh: 화면을 새로 연 것(onShown으로 자기 데이터를 받게 함). 아니면 같은 화면을 다시 그리며 스크롤 위치를 지킨다.
     * 다시 그릴 때는 스크롤 뷰를 그대로 두고 안의 내용만 바꾼다. 예전에는 스크롤 뷰를 새로 만들고 위치를 post로 되돌렸는데,
     * 진행 상황처럼 자주 다시 그리면 되돌리기 전에 또 그려서 위치가 0으로 읽혀, 화면이 위아래로 튀었다(2026-11-25 영상의 버그).
     */
    private fun showTop(fresh: Boolean) {
        val s = current() ?: return
        val old = scroll
        if (!fresh && old != null && old.parent === content) {
            old.removeAllViews()
            old.addView(s.build())
        } else {
            content.removeAllViews()
            val sv = ScrollView(this).apply { isFillViewport = true; addView(s.build()) }
            scroll = sv
            content.addView(sv)
        }
        s.shownSig = s.signature()
        if (::bar.isInitialized) renderBar()                  // 지금 재생 화면이면 아래 재생 막대를 숨긴다
        if (fresh) s.onShown()
    }

    /** 지금 화면을 다시 그린다(데이터가 바뀌었을 때). 설정 서랍이 열려 있으면 서랍도 */
    fun redraw() { showTop(fresh = false); drawer?.let { redrawDrawer() } }
    fun redrawIf(s: Screen) { if (s === drawer) redrawDrawer() else if (current() === s) showTop(fresh = false) }

    // ---------------------------------------------------------------- 설정 서랍(2026-11-25 사용자 지시)
    // 홈 오른쪽 위 톱니바퀴를 누르면 오른쪽에서 나와 화면의 8/10을 덮는다. 남은 왼쪽(2/10)을 누르면 오른쪽으로 들어가며 사라진다.
    fun openSettings() {
        if (drawer != null) return
        val s = SettingsScreen(this); drawer = s
        val w = (overlay.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels)
        val panelW = (w * 0.8f).toInt()
        val dim = View(this).apply {
            setBackgroundColor(android.graphics.Color.argb(150, 0, 0, 0)); alpha = 0f
            setOnClickListener { closeSettings() }
        }
        val sv = ScrollView(this).apply {
            setBackgroundColor(C.BG); isFillViewport = true; isClickable = true
            elevation = dp(12).toFloat()
            addView(s.build())
            translationX = panelW.toFloat()
        }
        drawerScroll = sv
        overlay.removeAllViews()
        overlay.addView(dim, FrameLayout.LayoutParams(-1, -1))
        overlay.addView(sv, FrameLayout.LayoutParams(panelW, -1, Gravity.END))
        overlay.visibility = View.VISIBLE
        dim.animate().alpha(1f).setDuration(220).start()
        sv.animate().translationX(0f).setDuration(220).start()
        s.onShown()
    }

    fun closeSettings() {
        val sv = drawerScroll ?: return
        drawer = null; drawerScroll = null
        overlay.getChildAt(0)?.animate()?.alpha(0f)?.setDuration(200)?.start()
        sv.animate().translationX(sv.width.toFloat()).setDuration(200).withEndAction {
            if (drawer == null) { overlay.removeAllViews(); overlay.visibility = View.GONE }
        }.start()
    }

    private fun redrawDrawer() {
        val s = drawer ?: return; val sv = drawerScroll ?: return
        sv.removeAllViews(); sv.addView(s.build())
    }

    fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    // ---------------------------------------------------------------- 밀어서 탭 넘기기(2026-11-24 사용자 지시)
    // 화면을 왼쪽으로 밀면 다음 탭, 오른쪽으로 밀면 앞 탭. 탭을 눌러도 된다.
    // 가로로 움직이는 것(진행 막대, 옆으로 넘기는 줄) 위에서 시작한 밀기는 그쪽에 맡긴다.
    private var downX = 0f; private var downY = 0f; private var downT = 0L; private var swipeOk = false
    private var hScrolls: List<View> = emptyList()          // 손가락 아래의 옆으로 넘기는 줄(끝에 닿았으면 탭을 넘긴다)

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                if (drawer != null) { swipeOk = false; return super.dispatchTouchEvent(ev) }   // 설정 서랍이 열려 있으면 탭 넘기기 없음
                downX = ev.rawX; downY = ev.rawY; downT = ev.eventTime
                val x = ev.rawX.toInt(); val y = ev.rawY.toInt()
                swipeOk = inside(content, x, y) && !onSeekBar(content, x, y)
                hScrolls = if (swipeOk) horizontalScrollsAt(content, x, y) else emptyList()
            }
            android.view.MotionEvent.ACTION_UP -> if (swipeOk) {
                val dx = ev.rawX - downX; val dy = ev.rawY - downY
                val fast = ev.eventTime - downT < 900
                // 옆으로 넘기는 줄 위에서 시작했으면, 그 줄이 그 방향으로 더 넘어갈 수 있을 때는 줄에 맡긴다
                val listMoves = hScrolls.any { it.canScrollHorizontally(if (dx < 0) 1 else -1) }
                if (fast && !listMoves && kotlin.math.abs(dx) > content.width * 0.22f && kotlin.math.abs(dx) > 1.7f * kotlin.math.abs(dy)) {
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

    /** (x, y)에 진행 막대(SeekBar)가 있는지: 그 위의 밀기는 늘 막대에 맡긴다 */
    private fun onSeekBar(v: View, x: Int, y: Int): Boolean {
        if (!v.isShown || !inside(v, x, y)) return false
        if (v is android.widget.AbsSeekBar) return true
        if (v is android.view.ViewGroup) for (k in 0 until v.childCount) if (onSeekBar(v.getChildAt(k), x, y)) return true
        return false
    }

    /** (x, y) 아래의 옆으로 넘기는 줄(HorizontalScrollView). 글자 줄(TextView)은 넣지 않는다 */
    private fun horizontalScrollsAt(v: View, x: Int, y: Int): List<View> {
        if (!v.isShown || !inside(v, x, y)) return emptyList()
        val out = ArrayList<View>()
        if (v is android.widget.HorizontalScrollView) out += v
        if (v is android.view.ViewGroup) for (k in 0 until v.childCount) out += horizontalScrollsAt(v.getChildAt(k), x, y)
        return out
    }

    // ---------------------------------------------------------------- 아래 탭
    // 2026-11-24: 작업창 자리에 걸음 통계. 2026-11-25: 영상은 만들기 안으로, 설정은 홈의 톱니바퀴(서랍)로 옮겼다
    private val tabs = listOf("home" to "⌂\n홈", "make" to "＋\n만들기", "library" to "≡\n보관함", "stats" to "▥\n통계")

    private fun buildNav() = hbox(this) {
        setBackgroundColor(android.graphics.Color.parseColor("#0F0F0E"))
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun renderNav() {
        nav.removeAllViews()
        for ((key, label) in tabs) {
            // 고른 탭은 금색 글자 + 아래 금색 점(걸음 하나)
            val on = key == tab
            nav.add(vbox(this) {
                gravity = Gravity.CENTER_HORIZONTAL
                add(text(this@AppActivity, label, 12f, if (on) C.ACCENT else C.MUTED, on).apply { gravity = Gravity.CENTER; setPadding(0, dp(4), 0, dp(2)) }, -2)
                add(View(this@AppActivity).apply {
                    background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(if (on) C.ACCENT else 0) }
                }, dp(5), dp(5))
                setPadding(0, 0, 0, dp(3))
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
        // 지금 재생 화면에서는 같은 내용이 크게 있으므로 아래 재생 막대를 숨긴다(2026-11-24 사용자 지시)
        bar.visibility = if (s == null || current() is NowPlayingScreen) View.GONE else View.VISIBLE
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
 *  - onShown(): 화면을 열 때 한 번(자기 데이터를 읽고 다 읽으면 act.redrawIf(this))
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
    /** 새로고침 버튼: 읽어 둔 데이터를 버리고 다시 읽는다. 기본은 다시 그리기 */
    open fun reload() { act.redraw() }

    /** 제목 + 내용. right가 있으면 제목 줄 오른쪽 끝에 둔다(홈의 설정 톱니바퀴) */
    fun page(title: String, right: View? = null, build: LinearLayout.() -> Unit): LinearLayout = vbox(act, padDp = 18, gapDp = 14) {
        if (right == null) add(text(act, title, 26f, bold = true))
        else add(hbox(act) { add(text(act, title, 26f, bold = true), 0, -2, 1f); add(right, if (right is IconView) act.dp(44) else -2, act.dp(44)) })
        build()
    }
}
