package com.walkrawing.recorder.core

import java.io.BufferedWriter
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter

/**
 * CSV 파일 하나에 행을 덧붙인다.
 *  - 첫 행을 쓸 때 파일을 연다. 그래서 GPS를 한 번도 못 잡으면 Location.csv가 아예 생기지 않는다
 *    (머리줄만 있는 빈 파일은 음악 쪽 시간 맞추기를 헷갈리게 한다).
 *  - 이미 내용이 있는 파일이면 머리줄을 다시 쓰지 않고 이어 쓴다.
 *  - 메모리에 모았다가 flush()할 때 파일로 내려 쓴다. 앱이 강제로 죽으면 마지막 flush 뒤의 행만 잃는다.
 * 한 스레드에서만 쓴다고 가정한다(RecordingService의 작업 스레드).
 */
class CsvSink(val file: File, private val header: String) : Closeable {
    private var writer: BufferedWriter? = null
    private var closed = false

    var rows: Long = 0L
        private set

    fun write(row: String) {
        check(!closed) { "닫힌 파일에 쓰려고 했습니다: ${file.name}" }
        val w = writer ?: open()
        w.write(row)
        w.write("\n")
        rows++
    }

    fun flush() {
        writer?.flush()
    }

    override fun close() {
        if (closed) return
        closed = true
        writer?.let {
            it.flush()
            it.close()
        }
        writer = null
    }

    private fun open(): BufferedWriter {
        val fresh = !file.exists() || file.length() == 0L
        val w = BufferedWriter(OutputStreamWriter(FileOutputStream(file, true), Charsets.UTF_8), 64 * 1024)
        if (fresh) {
            w.write(header)
            w.write("\n")
        }
        writer = w
        return w
    }
}
