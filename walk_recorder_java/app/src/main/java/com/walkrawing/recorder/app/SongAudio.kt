package com.walkrawing.recorder.app

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.nio.ByteOrder

/**
 * 보관함의 곡(MP3 등)을 영상 소리로 쓰려고 풀기(2026-11-26 "곡 선택" 방식).
 * 결과 = 44.1kHz 스테레오 16비트(채널당 maxSec초까지). 더 길면 maxSec에서 자르고 끝 2초를 서서히 줄인다.
 */
object SongAudio {
    const val RATE = 44100

    /** 파일 길이(초). 풀지 않고 머리 정보만 본다. 모르면 0 */
    fun seconds(file: File): Double = runCatching {
        val ex = MediaExtractor(); ex.setDataSource(file.absolutePath)
        try {
            (0 until ex.trackCount).map { ex.getTrackFormat(it) }.firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?.let { if (it.containsKey(MediaFormat.KEY_DURATION)) it.getLong(MediaFormat.KEY_DURATION) / 1e6 else 0.0 } ?: 0.0
        } finally { ex.release() }
    }.getOrDefault(0.0)

    fun decode(file: File, maxSec: Double): ShortArray {
        val ex = MediaExtractor(); ex.setDataSource(file.absolutePath)
        val ti = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
            ?: run { ex.release(); error("곡 파일에 소리가 없습니다") }
        ex.selectTrack(ti)
        val fmt = ex.getTrackFormat(ti)
        val dec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
        dec.configure(fmt, null, null, 0); dec.start()
        var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE); var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val maxFrames = (maxSec * RATE).toInt()
        var out = ShortArray(maxFrames.coerceAtMost(RATE * 30) * 2)
        var n = 0                                                    // 채널당 표본 수(44.1k 스테레오로 바꾼 뒤)
        var srcPos = 0.0                                             // 다시 뽑기(표본 빈도가 다를 때)
        var prevL = 0; var prevR = 0
        val info = MediaCodec.BufferInfo()
        var inDone = false; var outDone = false
        try {
            while (!outDone && n < maxFrames) {
                if (!inDone) {
                    val ii = dec.dequeueInputBuffer(10_000)
                    if (ii >= 0) {
                        val buf = dec.getInputBuffer(ii)!!
                        val sz = ex.readSampleData(buf, 0)
                        if (sz < 0) { dec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else { dec.queueInputBuffer(ii, 0, sz, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val oi = dec.dequeueOutputBuffer(info, 10_000)
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    rate = dec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = dec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                } else if (oi >= 0) {
                    val buf = dec.getOutputBuffer(oi)!!
                    buf.position(info.offset); buf.limit(info.offset + info.size)
                    val sb = buf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                    val frames = sb.remaining() / ch
                    val step = rate.toDouble() / RATE
                    for (f in 0 until frames) {
                        val l = sb.get(f * ch).toInt(); val r = if (ch > 1) sb.get(f * ch + 1).toInt() else l
                        // 이 원본 표본까지 다다른 출력 표본을 앞 표본과 사이로 채운다(선형)
                        while (srcPos <= f + 0.0 && n < maxFrames) {
                            val k = 1 - (f - srcPos).coerceIn(0.0, 1.0)
                            if (n * 2 + 1 >= out.size) out = out.copyOf(minOf(maxFrames * 2, out.size * 2))
                            out[n * 2] = (prevL + (l - prevL) * k).toInt().toShort(); out[n * 2 + 1] = (prevR + (r - prevR) * k).toInt().toShort()
                            n++; srcPos += step
                        }
                        prevL = l; prevR = r
                    }
                    srcPos -= frames
                    dec.releaseOutputBuffer(oi, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                }
            }
        } finally {
            runCatching { dec.stop() }; runCatching { dec.release() }; ex.release()
        }
        val pcm = out.copyOf(n * 2)
        // 잘랐으면 끝 2초를 서서히 줄인다
        if (n >= maxFrames) {
            val fade = minOf(n, RATE * 2)
            for (i in 0 until fade) {
                val g = (fade - i).toDouble() / fade
                val p = (n - fade + i) * 2
                pcm[p] = (pcm[p] * g).toInt().toShort(); pcm[p + 1] = (pcm[p + 1] * g).toInt().toShort()
            }
        }
        return pcm
    }
}
