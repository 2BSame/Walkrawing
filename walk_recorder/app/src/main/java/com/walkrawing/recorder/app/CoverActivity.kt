package com.walkrawing.recorder.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.Toast
import android.view.Gravity
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.util.Base64
import com.walkrawing.recorder.core.SessionStore
import com.walkrawing.recorder.exportsDir
import com.walkrawing.recorder.sessionsRoot
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * 앨범표지 고르기. PC 앨범은 PC 서버의 표지 편집기 화면을 앱 안에서 열고, 폰에서 만든 앨범(phone_*)은 앱에 든 표지 편집기를 오프라인으로 연다(openLocal).
 * 주소: <PC>/?code=<연결 코드>&embed=1#cover/<앨범 id> → PC 앱의 작업창 표지 편집만 보인다.
 * '이 표지로 확정'을 누르면 웹 화면이 WalkrawingAndroid.coverDone(id)를 불러 이 화면을 닫는다.
 */
class CoverActivity : AppCompatActivity() {
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Pc.init(this)
        val id = intent.getStringExtra("album") ?: return finish()
        if (id.startsWith("phone_")) return openLocal(id)
        val web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true         // 표지 편집기가 고른 것·기록을 저장한다(localStorage, IndexedDB)
        web.webViewClient = WebViewClient()
        web.addJavascriptInterface(object {
            @JavascriptInterface
            fun coverDone(albumId: String) = runOnUiThread {
                Toast.makeText(this@CoverActivity, "표지를 저장했습니다.", Toast.LENGTH_SHORT).show()
                finish()
            }
        }, "WalkrawingAndroid")
        ViewCompat.setOnApplyWindowInsetsListener(web) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(b.left, b.top, b.right, b.bottom); insets
        }
        setContentView(web)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = finish()
        })
        web.loadUrl("${Pc.base}/?code=${Pc.code}&embed=1#cover/$id")
    }

    private val ORIGIN = "https://appassets.local"

    /**
     * 폰에서 만든 앨범(phone_*)의 표지 고르기: 앱에 든 표지 편집기(assets/cover_studio)를 열고, 이 앨범 기간의 걸음 기록(폰에 있는 zip)을 넣는다.
     * 주소는 https://appassets.local/ 로 가짜지만 요청은 모두 앱 안에서 답한다(assets · /rec/<기록>.zip). 인터넷이 없어도 열린다(글꼴만 시스템 글꼴로).
     */
    @SuppressLint("SetJavaScriptEnabled")
    private fun openLocal(id: String) {
        val album = Offline.album(this, id) ?: return finish()
        val raw = album.raw
        val recs = raw.optJSONArray("recordings") ?: JSONArray()
        val dates = raw.optJSONArray("dates") ?: JSONArray()
        val scope = album.scope
        val cfg = JSONObject().put("id", id).put("scope", scope).put("recs", JSONArray().also { a ->
            for (i in 0 until recs.length()) a.put(JSONObject().put("session", recs.getJSONObject(i).getString("session")))
        }).put("dates", dates).put("anchor", if (scope == "week") dates.optString(0) else raw.optString("target"))
        val web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.allowFileAccess = false
        // 확정 버튼(2026-11-24 사용자 지시): 편집기를 맨 아래까지 내려도 눈에 띄게 진한 색 + 둥근 직사각형 + 그림자
        val ok = Button(this).apply {
            isAllCaps = false; textSize = 16f; setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(28), dp(12), dp(28), dp(12)); elevation = dp(8).toFloat(); stateListAnimator = null
        }
        fun okStyle(ready: Boolean) {
            ok.isEnabled = ready
            ok.text = if (ready) "이 표지로 확정" else "표지 준비 중…"
            ok.setTextColor(if (ready) android.graphics.Color.WHITE else C.MUTED)
            ok.background = round(if (ready) C.ACCENT else C.PANEL2, 22f, this@CoverActivity, if (ready) android.graphics.Color.WHITE else C.LINE)
        }
        okStyle(false)
        web.addJavascriptInterface(object {
            @JavascriptInterface fun coverReady() = runOnUiThread { okStyle(true) }
            @JavascriptInterface fun coverFailed(msg: String) = runOnUiThread { Toast.makeText(this@CoverActivity, "표지 편집기를 열지 못했습니다: $msg", Toast.LENGTH_LONG).show() }
            @JavascriptInterface fun saveCover(albumId: String, dataUrl: String, title: String) {
                val bytes = Base64.decode(dataUrl.substringAfter("base64,"), Base64.DEFAULT)
                val d = Offline.dir(this@CoverActivity, albumId)
                File(d, "cover.jpg").writeBytes(bytes)
                val j = JSONObject(File(d, "album.json").readText()).put("cover", "cover.jpg")
                if (title.isNotBlank()) j.put("title", title)
                File(d, "album.json").writeText(j.toString())
                runOnUiThread {
                    Toast.makeText(this@CoverActivity, "표지를 저장했습니다.", Toast.LENGTH_SHORT).show()
                    finish()
                }
            }
        }, "WalkrawingAndroid")
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, req: WebResourceRequest): WebResourceResponse? {
                val u = req.url
                if (u.host != "appassets.local") return null
                val path = u.path ?: return null
                return runCatching {
                    if (path.startsWith("/rec/")) {
                        val name = path.removePrefix("/rec/").removeSuffix(".zip")
                        Examples.fileForKey(this@CoverActivity, name)?.let { return WebResourceResponse("application/zip", null, FileInputStream(it)) }
                        val dir = SessionStore(sessionsRoot(this@CoverActivity)).list().firstOrNull { it.name == name }?.dir ?: return null
                        val zip = SessionStore(sessionsRoot(this@CoverActivity)).exportZip(dir, exportsDir(this@CoverActivity))
                        WebResourceResponse("application/zip", null, object : FileInputStream(zip) { override fun close() { super.close(); zip.delete() } })
                    } else {
                        val rel = "cover_studio" + (if (path == "/" || path.isEmpty()) "/index.html" else path)
                        val mime = when (rel.substringAfterLast('.')) {
                            "html" -> "text/html"; "js" -> "text/javascript"; "css" -> "text/css"; "json" -> "application/json"
                            "png" -> "image/png"; "jpg" -> "image/jpeg"; else -> "application/octet-stream"
                        }
                        WebResourceResponse(mime, "utf-8", assets.open(rel))
                    }
                }.getOrNull()
            }
            override fun onPageFinished(view: WebView, url: String) {
                if (!url.startsWith(ORIGIN)) return
                val js = assets.open("cover_local.js").bufferedReader().use { it.readText() }.replace("__CFG__", cfg.toString())
                view.evaluateJavascript(js, null)
            }
        }
        val root = FrameLayout(this)
        root.addView(web, FrameLayout.LayoutParams(-1, -1))
        root.addView(ok, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, dp(18), dp(22)) })
        ok.setOnClickListener { okStyle(false); ok.text = "저장 중…"; web.evaluateJavascript("window.__wlConfirm && window.__wlConfirm()", null) }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(b.left, b.top, b.right, b.bottom); insets
        }
        setContentView(root)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = finish()
        })
        web.loadUrl("$ORIGIN/index.html")
    }

    companion object {
        fun open(context: Context, albumId: String) =
            context.startActivity(Intent(context, CoverActivity::class.java).putExtra("album", albumId))
    }
}
