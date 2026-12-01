package com.walkrawing.recorder.app

import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.MediaController
import android.widget.VideoView
import androidx.appcompat.app.AppCompatActivity

/**
 * 만든 영상 재생(전체 화면).
 * 2026-11-25 사용자 지시: 정사각·액자(4:5) 영상이 세로 화면 맨 위에 붙어 보기 힘들었다 → 어두운 바탕 한가운데에 놓는다.
 */
class VideoPlayerActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val file = intent.getStringExtra("file") ?: return finish()
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val v = VideoView(this)
        // VideoView는 영상 비율에 맞춰 스스로 크기를 정한다. 바깥(FrameLayout)에서 가운데로
        root.addView(v, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        v.setMediaController(MediaController(this).also { it.setAnchorView(v) })
        v.setVideoURI(Uri.fromFile(java.io.File(file)))
        v.setOnCompletionListener { it.seekTo(0) }
        setContentView(root)
        v.start()
    }
}
