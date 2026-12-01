package com.walkrawing.recorder.core;

import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;

/**
 * CSV 파일 하나에 행을 덧붙인다.
 *  - 첫 행을 쓸 때 파일을 연다. 그래서 GPS를 한 번도 못 잡으면 Location.csv가 아예 생기지 않는다
 *    (머리줄만 있는 빈 파일은 음악 쪽 시간 맞추기를 헷갈리게 한다).
 *  - 이미 내용이 있는 파일이면 머리줄을 다시 쓰지 않고 이어 쓴다.
 *  - 메모리에 모았다가 flush()할 때 파일로 내려 쓴다. 앱이 강제로 죽으면 마지막 flush 뒤의 행만 잃는다.
 * 한 스레드에서만 쓴다고 가정한다(RecordingService의 작업 스레드).
 */
public class CsvSink implements Closeable {
    private final File file;
    private final String header;
    private BufferedWriter writer;
    private boolean closed = false;
    private long rows = 0L;

    public CsvSink(File file, String header) {
        this.file = file;
        this.header = header;
    }

    public File getFile() { return file; }

    /** 지금까지 쓴 행 수(머리줄 제외) */
    public long getRows() { return rows; }

    public void write(String row) throws IOException {
        if (closed) throw new IllegalStateException("닫힌 파일에 쓰려고 했습니다: " + file.getName());
        BufferedWriter w = writer != null ? writer : open();
        w.write(row);
        w.write("\n");
        rows++;
    }

    public void flush() throws IOException {
        if (writer != null) writer.flush();
    }

    @Override
    public void close() throws IOException {
        if (closed) return;
        closed = true;
        if (writer != null) {
            writer.flush();
            writer.close();
        }
        writer = null;
    }

    private BufferedWriter open() throws IOException {
        boolean fresh = !file.exists() || file.length() == 0L;
        BufferedWriter w = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(file, true), StandardCharsets.UTF_8), 64 * 1024);
        if (fresh) {
            w.write(header);
            w.write("\n");
        }
        writer = w;
        return w;
    }
}
