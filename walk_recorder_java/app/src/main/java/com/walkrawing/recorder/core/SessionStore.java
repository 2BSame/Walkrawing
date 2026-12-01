package com.walkrawing.recorder.core;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 기록 폴더 관리: 새 폴더 만들기, 목록, Metadata.csv 읽고 쓰기, zip 내보내기.
 *
 * 폴더 이름은 폰의 현지 시각(한국 시간)이다. 예: walk_2026-11-21_15-30-00
 * Sensor Logger는 파일 이름이 UTC라서 헷갈렸다. 이 이름이 음악 쪽 결과 폴더 이름(output/&lt;이름&gt;/)이 된다.
 */
public class SessionStore {
    private static final DateTimeFormatter NAME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");

    private final File root;

    public SessionStore(File root) { this.root = root; }

    public File getRoot() { return root; }

    public File create(long startEpochMs, ZoneId zone) {
        root.mkdirs();
        String base = sessionName(startEpochMs, zone);
        File dir = new File(root, base);
        int i = 2;
        while (dir.exists()) {
            dir = new File(root, base + "_" + i);
            i++;
        }
        if (!dir.mkdirs()) throw new IllegalStateException("기록 폴더를 만들 수 없습니다: " + dir);
        return dir;
    }

    /** 새 기록부터 오래된 기록 순서. */
    public List<SessionInfo> list() {
        File[] files = root.listFiles();
        List<SessionInfo> out = new ArrayList<>();
        if (files != null) for (File f : files) if (f.isDirectory()) out.add(new SessionInfo(f, readMetadata(f), sizeOf(f)));
        out.sort(Comparator.comparingLong((SessionInfo s) -> s.getMeta() != null ? s.getMeta().getStartEpochMs() : s.getDir().lastModified()).reversed());
        return out;
    }

    public SessionMetadata readMetadata(File dir) {
        File f = new File(dir, SensorLoggerFormat.METADATA);
        if (!f.isFile()) return null;
        try {
            return SessionMetadata.parse(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        } catch (IOException e) {
            return null;
        }
    }

    /** 임시 파일에 쓰고 이름을 바꾼다. 쓰는 도중에 앱이 죽어도 예전 내용이 남는다. */
    public void writeMetadata(File dir, SessionMetadata meta) throws IOException {
        File target = new File(dir, SensorLoggerFormat.METADATA);
        File tmp = new File(dir, SensorLoggerFormat.METADATA + ".tmp");
        Files.write(tmp.toPath(), meta.toCsv().getBytes(StandardCharsets.UTF_8));
        if (!tmp.renameTo(target)) {      // 윈도(단위 테스트)에서는 덮어쓰기 이름 바꾸기가 안 된다
            target.delete();
            if (!tmp.renameTo(target)) throw new IllegalStateException("Metadata.csv를 저장할 수 없습니다: " + dir);
        }
    }

    /**
     * status가 recording인데 지금 기록 중이 아닌 세션을 interrupted로 바꾼다(앱이 강제로 죽은 경우).
     * 끝난 시각은 폴더 안에서 가장 늦게 바뀐 파일의 시각으로 둔다. 바꾼 개수를 돌려준다.
     */
    public int markInterrupted(String activeName) throws IOException {
        int n = 0;
        for (SessionInfo s : list()) {
            SessionMetadata meta = s.getMeta();
            if (meta == null) continue;
            if (!SessionMetadata.RECORDING.equals(meta.getStatus()) || s.getName().equals(activeName)) continue;
            long lastWrite = meta.getStartEpochMs();
            File[] files = s.getDir().listFiles();
            if (files != null && files.length > 0) {
                lastWrite = Long.MIN_VALUE;
                for (File f : files) lastWrite = Math.max(lastWrite, f.lastModified());
            }
            writeMetadata(s.getDir(), meta.withStop(SessionMetadata.INTERRUPTED, Math.max(lastWrite, meta.getStartEpochMs()), "app_killed"));
            n++;
        }
        return n;
    }

    /** 세션 폴더를 outDir/&lt;이름&gt;.zip 으로 묶는다. Sensor Logger처럼 파일은 zip 맨 위에 둔다. */
    public File exportZip(File dir, File outDir) throws IOException {
        outDir.mkdirs();
        File zip = new File(outDir, dir.getName() + ".zip");
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(zip))) {
            File[] all = dir.listFiles();
            List<File> files = new ArrayList<>();
            if (all != null) for (File f : all) if (f.isFile() && !f.getName().endsWith(".tmp")) files.add(f);
            files.sort(Comparator.comparing(File::getName));
            byte[] buf = new byte[64 * 1024];
            for (File f : files) {
                ZipEntry e = new ZipEntry(f.getName());
                e.setTime(f.lastModified());
                zos.putNextEntry(e);
                try (InputStream in = new FileInputStream(f)) {
                    int r;
                    while ((r = in.read(buf)) > 0) zos.write(buf, 0, r);
                }
                zos.closeEntry();
            }
        }
        return zip;
    }

    public static String sessionName(long epochMs, ZoneId zone) {
        return "walk_" + NAME_FORMAT.withZone(zone).format(Instant.ofEpochMilli(epochMs));
    }

    public static long sizeOf(File dir) {
        File[] files = dir.listFiles();
        if (files == null) return 0L;
        long sum = 0L;
        for (File f : files) if (f.isFile()) sum += f.length();
        return sum;
    }
}
