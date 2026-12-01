package com.walkrawing.engine;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/**
 * 기록 읽기: walkmusic/data_io.py(load_recording · parse_time · load_xyz · load_location · align_times).
 * Sensor Logger · 걸음 기록 앱 zip(또는 폴더)에서 센서 CSV를 이름으로 찾아 읽고, 센서들의 시각을 같은 기준(초)으로 맞춘다.
 */
public final class RecordingReader {
    private RecordingReader() {}

    private static final Map<String, List<String>> SENSOR_FILES = new LinkedHashMap<>();
    static {
        SENSOR_FILES.put("acc", Arrays.asList("TotalAcceleration", "Accelerometer", "AccelerometerUncalibrated"));
        SENSOR_FILES.put("grav", Arrays.asList("Gravity"));
        SENSOR_FILES.put("loc", Arrays.asList("Location", "LocationGps"));
        SENSOR_FILES.put("ped", Arrays.asList("Pedometer"));
    }

    /** 쓰는 센서 CSV인지(가속도·중력·위치·만보기). 자이로·방향 등은 읽지 않는다 */
    private static final Set<String> WANTED = new HashSet<>();
    static { for (List<String> l : SENSOR_FILES.values()) for (String s : l) WANTED.add(s.toLowerCase()); }

    /** 읽은 기록: 가속도(꼭 있음), 중력·위치·만보기(없으면 null), 쓴 파일 이름 */
    public static final class Loaded {
        private final String label;
        private final Frame acc, grav, loc, ped;
        private final Map<String, String> files;

        public Loaded(String label, Frame acc, Frame grav, Frame loc, Frame ped, Map<String, String> files) {
            this.label = label; this.acc = acc; this.grav = grav; this.loc = loc; this.ped = ped; this.files = files;
        }

        public String getLabel() { return label; }
        public Frame getAcc() { return acc; }
        public Frame getGrav() { return grav; }
        public Frame getLoc() { return loc; }
        public Frame getPed() { return ped; }
        public Map<String, String> getFiles() { return files; }
    }

    /** align의 결과: 정리된 표들, 기준 epoch 초(없으면 null) */
    public static final class Aligned {
        private final List<Frame> frames;
        private final Double origin;

        Aligned(List<Frame> frames, Double origin) { this.frames = frames; this.origin = origin; }

        public List<Frame> getFrames() { return frames; }
        public Double getOrigin() { return origin; }
        /** Kotlin 코드에서 val (frames, origin) = align(...)으로 풀어 쓸 수 있게 */
        public List<Frame> component1() { return frames; }
        public Double component2() { return origin; }
    }

    /** parseTime의 결과: epoch 초(또는 null), 기록 시작 기준 초(또는 null) */
    public static final class Times {
        final double[] abs, rel;

        Times(double[] abs, double[] rel) { this.abs = abs; this.rel = rel; }

        public double[] getAbs() { return abs; }
        public double[] getRel() { return rel; }
    }

    private static String stem(String name) {
        String s = name.substring(name.lastIndexOf('/') + 1);
        s = s.substring(s.lastIndexOf('\\') + 1);
        int dot = s.lastIndexOf('.');
        return (dot >= 0 ? s.substring(0, dot) : s).toLowerCase();
    }

    private static boolean wanted(String name) {
        return name.toLowerCase().endsWith(".csv") && WANTED.contains(stem(name));
    }

    private static String nameWithoutExtension(File f) {
        String n = f.getName();
        int dot = n.lastIndexOf('.');
        return dot >= 0 ? n.substring(0, dot) : n;
    }

    /**
     * zip 파일·폴더 모두 받는다. 쓰는 CSV만, 필요할 때 한 줄씩 읽는다(2026-11-26: 메모리 부족 고침).
     * 폴더 = 폰의 걸음 기록 폴더(zip으로 묶지 않고 바로 읽는다).
     */
    public static Loaded load(File file) {
        try {
            if (file.isDirectory()) {
                Map<String, Supplier<Reader>> files = new LinkedHashMap<>();
                try (Stream<java.nio.file.Path> walk = Files.walk(file.toPath())) {
                    for (java.nio.file.Path p : walk.collect(Collectors.toList())) {
                        File f = p.toFile();
                        if (f.isFile() && wanted(f.getName())) files.put(f.getPath(), () -> open(f));
                    }
                }
                return loadFrom(nameWithoutExtension(file), files);
            }
            try (ZipFile zf = new ZipFile(file)) {
                Map<String, Supplier<Reader>> files = new LinkedHashMap<>();
                Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    ZipEntry e = en.nextElement();
                    if (!e.isDirectory() && wanted(e.getName())) files.put(e.getName(), () -> {
                        try { return new InputStreamReader(zf.getInputStream(e), StandardCharsets.UTF_8); }
                        catch (IOException ex) { throw new UncheckedIOException(ex); }
                    });
                }
                return loadFrom(nameWithoutExtension(file), files);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Reader open(File f) {
        try { return new InputStreamReader(Files.newInputStream(f.toPath()), StandardCharsets.UTF_8); }
        catch (IOException e) { throw new UncheckedIOException(e); }
    }

    public static Loaded load(String label, InputStream zip) {
        Map<String, byte[]> bytes = new LinkedHashMap<>();
        try (ZipInputStream z = new ZipInputStream(zip)) {
            ZipEntry e;
            byte[] buf = new byte[1 << 16];
            while ((e = z.getNextEntry()) != null) {
                if (e.isDirectory() || !wanted(e.getName())) continue;
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                int r;
                while ((r = z.read(buf)) > 0) out.write(buf, 0, r);
                bytes.put(e.getName(), out.toByteArray());
            }
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        Map<String, Supplier<Reader>> files = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> en : bytes.entrySet()) {
            byte[] v = en.getValue();
            files.put(en.getKey(), () -> new InputStreamReader(new ByteArrayInputStream(v), StandardCharsets.UTF_8));
        }
        return loadFrom(label, files);
    }

    private static Loaded loadFrom(String label, Map<String, Supplier<Reader>> files) {
        // 같은 이름이 여럿이면 경로가 짧은 것(맨 위)
        Map<String, String> byStem = new LinkedHashMap<>();
        List<String> names = new ArrayList<>(files.keySet());
        names.sort(Comparator.comparingInt(String::length));
        for (String n : names) byStem.putIfAbsent(stem(n), n);
        String accName = find(byStem, "acc");
        if (accName == null) throw new IllegalStateException("가속도 CSV를 찾지 못했습니다: " + files.keySet());
        Frame acc = xyz(Table.parse(files.get(accName).get()), "가속도");
        String gravName = find(byStem, "grav"), locName = find(byStem, "loc"), pedName = find(byStem, "ped");
        Frame grav = gravName != null ? xyz(Table.parse(files.get(gravName).get()), "중력") : null;
        Frame loc = locName != null ? location(Table.parse(files.get(locName).get())) : null;
        Frame ped = null;
        if (pedName != null) {
            try {
                Table raw = Table.parse(files.get(pedName).get());
                double[] s = raw.find("steps", "stepcount");
                if (s != null && raw.getRows() != 0) {
                    Times tt = parseTime(raw);
                    Map<String, double[]> cols = new LinkedHashMap<>();
                    cols.put("steps", s);
                    ped = new Frame(tt.abs, tt.rel, cols);
                }
            } catch (RuntimeException ignored) {
                ped = null;
            }
        }
        Map<String, String> used = new LinkedHashMap<>();
        String[][] pairs = {{"acc", accName}, {"grav", gravName}, {"loc", locName}, {"ped", pedName}};
        for (String[] p : pairs) if (p[1] != null) used.put(p[0], p[1].substring(p[1].lastIndexOf('/') + 1));
        return new Loaded(label, acc, grav, loc, ped, used);
    }

    private static String find(Map<String, String> byStem, String kind) {
        for (String s : SENSOR_FILES.get(kind)) {
            String n = byStem.get(s.toLowerCase());
            if (n != null) return n;
        }
        return null;
    }

    /** parse_time: (epoch 초 또는 null, 기록 시작 기준 초 또는 null) */
    public static Times parseTime(Table df) {
        double[] tAbs = null;
        double[] relCol = df.find("seconds_elapsed", "elapsed", "time_s");
        double[] tRel = relCol != null ? relCol.clone() : null;
        double[] tc = df.find("time", "timestamp");
        if (tc != null) {
            double m = 0.0;
            boolean any = false;
            for (double v : tc) if (Double.isFinite(v)) { m = any ? Math.max(m, Math.abs(v)) : Math.abs(v); any = true; }
            double scale = m > 1e17 ? 1e9 : m > 1e14 ? 1e6 : m > 1e11 ? 1e3 : 1.0;
            double[] t = new double[tc.length];
            for (int i = 0; i < tc.length; i++) t[i] = scale == 1.0 ? tc[i] : tc[i] / scale;
            double med = Signal.median(Arrays.stream(t).filter(v -> !Double.isNaN(v)).toArray());
            if (med > 1e9 && med < 4e9) tAbs = t;
            else if (tRel == null) {
                double mn = Arrays.stream(t).filter(v -> !Double.isNaN(v)).min().getAsDouble();
                tRel = new double[t.length];
                for (int i = 0; i < t.length; i++) tRel[i] = t[i] - mn;
            }
        }
        if (tAbs == null && tRel == null) throw new IllegalArgumentException("시간 열을 찾지 못했습니다: " + df.getColumns());
        return new Times(tAbs, tRel);
    }

    private static double[] pick(double[] v, int[] keep) {
        if (v == null) return null;
        double[] out = new double[keep.length];
        for (int i = 0; i < keep.length; i++) out[i] = v[keep[i]];
        return out;
    }

    private static Frame xyz(Table df, String what) {
        double[] x = df.find("x", "accelerometerx", "ax", "gravityx");
        double[] y = df.find("y", "accelerometery", "ay", "gravityy");
        double[] z = df.find("z", "accelerometerz", "az", "gravityz");
        if (x == null || y == null || z == null) throw new IllegalArgumentException(what + " x,y,z 열을 못 찾음: " + df.getColumns());
        Times tt = parseTime(df);
        List<Integer> keepL = new ArrayList<>();
        for (int i = 0; i < df.getRows(); i++) if (!Double.isNaN(x[i]) && !Double.isNaN(y[i]) && !Double.isNaN(z[i])) keepL.add(i);   // dropna(x,y,z)
        int[] keep = keepL.stream().mapToInt(Integer::intValue).toArray();
        Map<String, double[]> cols = new LinkedHashMap<>();
        cols.put("x", pick(x, keep));
        cols.put("y", pick(y, keep));
        cols.put("z", pick(z, keep));
        return new Frame(pick(tt.abs, keep), pick(tt.rel, keep), cols);
    }

    private static Frame location(Table df) {
        double[] lat = df.find("latitude", "lat");
        double[] lon = df.find("longitude", "lon", "lng");
        if (lat == null || lon == null) throw new IllegalArgumentException("위도/경도 열을 못 찾음: " + df.getColumns());
        Times tt = parseTime(df);
        int n = df.getRows();
        double[] acc = df.find("horizontalAccuracy", "accuracy", "horizontal_accuracy");
        double[] speed = df.find("speed");
        Map<String, double[]> cols = new LinkedHashMap<>();
        cols.put("lat", lat);
        cols.put("lon", lon);
        cols.put("acc", acc != null ? acc : nans(n));
        cols.put("gps_speed", speed != null ? speed : nans(n));
        return new Frame(tt.abs, tt.rel, cols);
    }

    private static double[] nans(int n) {
        double[] v = new double[n];
        Arrays.fill(v, Double.NaN);
        return v;
    }

    private static boolean anyFinite(double[] v) {
        if (v == null) return false;
        for (double d : v) if (!Double.isNaN(d)) return true;
        return false;
    }

    private static double minNotNaN(double[] v) {
        return Arrays.stream(v).filter(d -> !Double.isNaN(d)).min().getAsDouble();
    }

    /**
     * align_times: 1순위 epoch 시각(첫 번째 = 가속도 시작이 0초), 2순위 seconds_elapsed.
     * 각 표는 t가 NaN인 행을 빼고 t 순서로 정렬, 같은 t는 첫 행만 남긴다.
     */
    public static Aligned align(List<Frame> frames) {
        Double origin;
        List<double[]> ts = new ArrayList<>();
        if (frames.stream().allMatch(f -> anyFinite(f.getTAbs()))) {
            double o = minNotNaN(frames.get(0).getTAbs());
            origin = o;
            for (Frame f : frames) {
                double[] t = new double[f.getN()];
                for (int i = 0; i < t.length; i++) t[i] = f.getTAbs()[i] - o;
                ts.add(t);
            }
        } else if (frames.stream().allMatch(f -> anyFinite(f.getTRel()))) {
            origin = null;
            for (Frame f : frames) ts.add(f.getTRel());
        } else {
            origin = null;
            for (Frame f : frames) {
                double[] src = anyFinite(f.getTAbs()) ? f.getTAbs() : f.getTRel();
                double mn = minNotNaN(src);
                double[] t = new double[src.length];
                for (int i = 0; i < t.length; i++) t[i] = src[i] - mn;
                ts.add(t);
            }
        }
        List<Frame> out = new ArrayList<>();
        for (int fi = 0; fi < frames.size(); fi++) {
            Frame f = frames.get(fi);
            double[] t = ts.get(fi);
            List<Integer> idx = new ArrayList<>();
            for (int i = 0; i < f.getN(); i++) if (!Double.isNaN(t[i])) idx.add(i);
            idx.sort(Comparator.comparingDouble(i -> t[i]));      // 정렬(같은 값은 원래 순서: 안정 정렬)
            List<Integer> uniqL = new ArrayList<>();
            for (int k : idx) if (uniqL.isEmpty() || t[k] != t[uniqL.get(uniqL.size() - 1)]) uniqL.add(k);
            int[] uniq = uniqL.stream().mapToInt(Integer::intValue).toArray();
            Map<String, double[]> cols = new LinkedHashMap<>();
            for (Map.Entry<String, double[]> e : f.getCols().entrySet()) cols.put(e.getKey(), pick(e.getValue(), uniq));
            Frame g = new Frame(pick(f.getTAbs(), uniq), pick(f.getTRel(), uniq), cols);
            g.setT(pick(t, uniq));
            out.add(g);
        }
        return new Aligned(out, origin);
    }
}
