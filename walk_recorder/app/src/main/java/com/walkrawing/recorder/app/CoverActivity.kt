package com.walkrawing.recorder.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * 앨범표지 고르기. 표지 편집기(cover_studio)는 아직 웹 코드라서 PC 서버의 화면을 앱 안에서 연다(1단계).
 * 주소: <PC>/?code=<연결 코드>&embed=1#cover/<앨범 id> → PC 앱의 작업창 표지 편집만 보인다.
 * '이 표지로 확정'을 누르면 웹 화면이 WalkrawingAndroid.coverDone(id)를 불러 이 화면을 닫는다.
 */
class CoverActivity : AppCompatActivity() {
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Pc.init(this)
        val id = intent.getStringExtra("album") ?: return finish()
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

    companion object {
        fun open(context: Context, albumId: String) =
            context.startActivity(Intent(context, CoverActivity::class.java).putExtra("album", albumId))
    }
}
