package com.walkrawing.recorder.app

import android.net.Uri
import android.os.Bundle
import android.widget.MediaController
import android.widget.VideoView
import androidx.appcompat.app.AppCompatActivity

/** 만든 영상 재생(전체 화면) */
class VideoPlayerActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val file = intent.getStringExtra("file") ?: return finish()
        val v = VideoView(this)
        v.setMediaController(MediaController(this).also { it.setAnchorView(v) })
        v.setVideoURI(Uri.fromFile(java.io.File(file)))
        v.setOnCompletionListener { it.seekTo(0) }
        setContentView(v)
        v.start()
    }
}
