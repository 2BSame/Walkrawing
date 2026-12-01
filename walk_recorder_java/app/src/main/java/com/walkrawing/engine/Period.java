package com.walkrawing.engine;

import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.IsoFields;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.zip.CRC32;

import kotlin.Triple;

/**
 * 기간 묶기: period_music/periodmusic/periods.py · works.py(작곡 계획)를 Java로.
 * 하루 = 그날 기록의 구간을 이어 붙인 것, 주 = 하루 하나가 구간 하나, 월 = 7일씩 묶은 주차 하나가 구간 하나.
 * 걸음 기록 분석(collect.analyze)은 Analysis가 하므로 여기서는 분석 결과(Record)를 받는다.
 * 곡 만들기(compose)는 작곡 엔진(Kotlin)의 PeriodCompose가 한다.
 */
public final class Period {
    private Period() {}

    public static final String WEEKDAYS = "월화수목금토일";
    private static final int AMP_PER_ROW = 160;

    /** 분석한 기록 하나(collect.analyze 결과). start = "yyyy-MM-dd HH:mm:ss" */
    public static final class Record {
        private final String label, start, source;
        private final Integer startHour;
        private final Day day;
        private final List<SegRow> segments;
        private final List<List<Double>> amps;
        private final List<Walk3D.PathPoint> path;

        public Record(String label, String start, Integer startHour, Day day, List<SegRow> segments, List<List<Double>> amps,
                      String source, List<Walk3D.PathPoint> path) {
            this.label = label; this.start = start; this.startHour = startHour; this.day = day; this.segments = segments;
            this.amps = amps; this.source = source; this.path = path;
        }

        public Record(String label, String start, Integer startHour, Day day, List<SegRow> segments, List<List<Double>> amps) {
            this(label, start, startHour, day, segments, amps, "", Collections.emptyList());
        }

        public String getLabel() { return label; }
        public String getStart() { return start; }
        public Integer getStartHour() { return startHour; }
        public Day getDay() { return day; }
        public List<SegRow> getSegments() { return segments; }
        public List<List<Double>> getAmps() { return amps; }
        public String getSource() { return source; }
        public List<Walk3D.PathPoint> getPath() { return path; }
        public String getDate() { return start.substring(0, 10); }
    }

    /** 묶음(하루·주·주차·월). rows·amps가 작곡 엔진 입력의 구간 표·걸음 세기 */
    public static final class PeriodUnit {
        private final String id, kind, title, date;
        private final List<String> dates, recordings, starts;
        private final List<SegRow> rows;
        private final List<List<Double>> amps;
        private final Day day;
        private final List<PeriodUnit> children;
        private final boolean walked;

        public PeriodUnit(String id, String kind, String title, List<String> dates, List<SegRow> rows, List<List<Double>> amps, Day day,
                          List<PeriodUnit> children, String date, List<String> recordings, List<String> starts, boolean walked) {
            this.id = id; this.kind = kind; this.title = title; this.dates = dates; this.rows = rows; this.amps = amps; this.day = day;
            this.children = children; this.date = date; this.recordings = recordings; this.starts = starts; this.walked = walked;
        }

        public String getId() { return id; }
        public String getKind() { return kind; }
        public String getTitle() { return title; }
        public List<String> getDates() { return dates; }
        public List<SegRow> getRows() { return rows; }
        public List<List<Double>> getAmps() { return amps; }
        public Day getDay() { return day; }
        public List<PeriodUnit> getChildren() { return children; }
        /** 하루 묶음의 날짜(그 밖에는 null) */
        public String getDate() { return date; }
        public List<String> getRecordings() { return recordings; }
        public List<String> getStarts() { return starts; }
        public boolean getWalked() { return walked; }
    }

    /**
     * 곡 하나의 작업. form·intro는 pop 곡 구성(basic·sabi·jpop·rock)과 시작 방식(normal·sabi·drums·guitar·piano).
     * "auto"/null이면 걸음 데이터로 고른다(앨범 안 pop 곡이 모두 같은 버전이 되므로, 폰 앨범은 곡마다 다르게 정한다).
     */
    public static final class Job {
        private final int no;
        private final String name, genre, what, form, intro, comp;
        private final PeriodUnit unit;
        private final long seed;
        private final double sec;
        private final Long introSeed;
        private final Integer chorus, pre;

        public Job(int no, String name, PeriodUnit unit, long seed, String genre, double sec, String what,
                   String form, String intro, Long introSeed, String comp, Integer chorus, Integer pre) {
            this.no = no; this.name = name; this.unit = unit; this.seed = seed; this.genre = genre; this.sec = sec; this.what = what;
            this.form = form; this.intro = intro; this.introSeed = introSeed; this.comp = comp; this.chorus = chorus; this.pre = pre;
        }

        public Job(int no, String name, PeriodUnit unit, long seed, String genre, double sec, String what, String form, String intro, Long introSeed) {
            this(no, name, unit, seed, genre, sec, what, form, intro, introSeed, null, null, null);
        }

        public Job(int no, String name, PeriodUnit unit, long seed, String genre, double sec, String what) {
            this(no, name, unit, seed, genre, sec, what, "auto", null, null, null, null, null);
        }

        public int getNo() { return no; }
        public String getName() { return name; }
        public PeriodUnit getUnit() { return unit; }
        public long getSeed() { return seed; }
        public String getGenre() { return genre; }
        public double getSec() { return sec; }
        public String getWhat() { return what; }
        public String getForm() { return form; }
        public String getIntro() { return intro; }
        public Long getIntroSeed() { return introSeed; }
        public String getComp() { return comp; }
        public Integer getChorus() { return chorus; }
        public Integer getPre() { return pre; }
    }

    private static double clip01(double x) { return Math.max(0.0, Math.min(1.0, x)); }

    private static double r3(double x) { return Signal.pyRound(x, 3); }

    public static Map<String, Double> moodOf(double e, double v, double c, double sr, Integer startHour) {
        double daytime, night;
        if (startHour == null) { daytime = 0.5; night = 0.5; }
        else {
            daytime = startHour >= 9 && startHour <= 16 ? 1.0 : 0.3;
            night = startHour >= 19 || startHour < 5 ? 1.0 : 0.2;
        }
        Map<String, Double> m = new LinkedHashMap<>();
        m.put("bright", r3(clip01(0.6 * e + 0.4 * daytime)));
        m.put("calm", r3(clip01(0.5 * (1 - e) + 0.5 * sr * 3)));
        m.put("sad", r3(clip01(0.5 * night + 0.5 * (1 - e))));
        m.put("dreamy", r3(clip01(0.6 * c + 0.4 * (1 - v))));
        m.put("tense", r3(clip01(0.5 * v + 0.5 * e)));
        return m;
    }

    /** collections.Counter.most_common(1): 동점이면 먼저 나온 값 */
    private static Integer mostCommon(List<Integer> a) {
        Map<Integer, Integer> cnt = new LinkedHashMap<>();
        for (int h : a) cnt.merge(h, 1, Integer::sum);
        Integer best = null;
        int bc = 0;
        for (Map.Entry<Integer, Integer> e : cnt.entrySet()) if (e.getValue() > bc) { best = e.getKey(); bc = e.getValue(); }
        return best;
    }

    public static Day summarize(List<SegRow> rows, List<Double> curviness, List<Integer> startHours, boolean weightedStop) {
        int steps = 0;
        double dur = 0.0, dist = 0.0;
        for (SegRow r : rows) { steps += r.getSteps(); dur += r.getDuration(); }
        double cadSum = 0.0;
        int actSteps = 0;
        boolean anyAct = false;
        for (SegRow r : rows) if (r.getSteps() > 0 && (r.getCadence() != null ? r.getCadence() : 0.0) != 0.0) {
            anyAct = true;
            cadSum += r.getCadence() * r.getSteps();
            actSteps += r.getSteps();
        }
        double cad = anyAct ? cadSum / Math.max(actSteps, 1) : 100.0;
        List<Double> en = new ArrayList<>();
        if (rows.isEmpty()) en.add(0.0);
        else for (SegRow r : rows) en.add(r.getEnergy());
        double esum = 0.0;
        for (double v : en) esum += v;
        double mean = esum / en.size();
        double varRaw = 0.0;
        if (en.size() > 1) {
            double s = 0.0;
            for (double v : en) s += (v - mean) * (v - mean);
            varRaw = Math.sqrt(s / en.size());
        }
        double stop;
        if (weightedStop && dur > 0) {
            double s = 0.0;
            for (SegRow r : rows) s += r.getStopRatio() * r.getDuration();
            stop = s / dur;
        } else if (!rows.isEmpty()) {
            double s = 0.0;
            for (SegRow r : rows) s += r.getStopRatio();
            stop = s / rows.size();
        } else stop = 1.0;
        double curv = 0.0;
        if (!curviness.isEmpty()) { double s = 0.0; for (double c : curviness) s += c; curv = s / curviness.size(); }
        List<Integer> hours = new ArrayList<>();
        for (Integer h : startHours) if (h != null) hours.add(h);
        Integer sh = mostCommon(hours);
        double energy = Signal.pyRound(mean, 3);
        double variability = Signal.pyRound(clip01(varRaw / Config.VARIABILITY_NORM), 3);
        double curviness3 = Signal.pyRound(clip01(curv), 3);
        double stop3 = Signal.pyRound(stop, 3);
        for (SegRow r : rows) dist += r.getDistM();
        return new Day(Signal.pyRound(dur, 1), steps, Signal.pyRound(cad, 1), energy, variability, Signal.pyRound(varRaw, 3),
            curviness3, 0.0, stop3, Signal.pyRound(dist, 1), sh, moodOf(energy, variability, curviness3, stop3, sh));
    }

    /** np.linspace(0, len-1, n).round() 로 n개 고르기 */
    private static <T> List<T> sample(List<T> a, int n) {
        if (a.size() <= n) return a;
        List<T> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) out.add(a.get((int) Math.rint(i * (double) (a.size() - 1) / (n - 1))));
        return out;
    }

    public static long unitSeed(PeriodUnit u) {
        Day d = u.day;
        String key = u.id + "|" + d.getSteps() + "|" + Theory.INSTANCE.pyStr(d.getMeanCadence()) + "|" + Theory.INSTANCE.pyStr(d.getTotalDistM());
        CRC32 c = new CRC32();
        c.update(key.getBytes(StandardCharsets.UTF_8));
        return c.getValue();
    }

    // ------------------------------------------------------------------ 하루
    public static PeriodUnit dayUnit(LocalDate d, List<Record> recs) {
        List<SegRow> rows = new ArrayList<>();
        List<List<Double>> amps = new ArrayList<>();
        List<Double> curv = new ArrayList<>();
        List<Integer> hours = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (Record r : recs) {
            labels.add(r.label);
            hours.add(r.startHour);
            if (r.day == null) continue;
            curv.add(r.day.getCurviness());
            int m = Math.min(r.segments.size(), r.amps.size());
            for (int i = 0; i < m; i++) { rows.add(r.segments.get(i).withSeg(rows.size())); amps.add(r.amps.get(i)); }
        }
        if (rows.isEmpty()) {                       // 걷지 않은 날: 멈춤 구간 하나
            rows.add(new SegRow(0, "stop", 0.0, 60.0, 0.0, 0, null, 0.0, 0.0, 0.0, 1.0, Config.DEFAULT_STRIDE_M));
            amps.add(Collections.emptyList());
        }
        Day day = summarize(rows, curv, hours, true);
        char wd = WEEKDAYS.charAt(d.getDayOfWeek().getValue() - 1);
        List<String> starts = new ArrayList<>();
        for (Record r : recs) starts.add(r.start.substring(11, 16));
        return new PeriodUnit("day_" + d, "day", d.getMonthValue() + "/" + d.getDayOfMonth() + "(" + wd + ")", Collections.singletonList(d.toString()),
            rows, amps, day, Collections.emptyList(), d.toString(), labels, starts, day.getSteps() >= 10);
    }

    /** 하루·주차 묶음 하나를 상위 묶음의 구간 하나로 → rows·amps에 더한다 */
    private static void addAsRow(PeriodUnit u, int i, List<SegRow> rows, List<List<Double>> amps) {
        Day d = u.day;
        boolean walk = d.getSteps() >= 10;
        List<Double> ampAll = new ArrayList<>();
        for (List<Double> a : u.amps) ampAll.addAll(a);
        double sw = 0.0;
        int ss = 0;
        boolean any = false;
        for (SegRow r : u.rows) if (r.getSteps() > 0 && r.getStride() != 0.0) { any = true; sw += r.getStride() * r.getSteps(); ss += r.getSteps(); }
        double stride = any ? sw / Math.max(ss, 1) : Config.DEFAULT_STRIDE_M;
        double ampMean = 0.0;
        if (!ampAll.isEmpty()) { double s = 0.0; for (double v : ampAll) s += v; ampMean = Signal.pyRound(s / ampAll.size(), 3); }
        rows.add(new SegRow(i, walk ? "walk" : "stop", i, i + 1, d.getDurationSec(), d.getSteps(), walk ? d.getMeanCadence() : null,
            ampMean, walk ? d.getEnergy() : 0.0, d.getTotalDistM(), walk ? d.getStopRatio() : 1.0, Signal.pyRound(stride, 2)));
        amps.add(sample(ampAll, AMP_PER_ROW));
    }

    public static PeriodUnit groupUnit(String id, String kind, String title, List<PeriodUnit> children) {
        List<SegRow> rows = new ArrayList<>();
        List<List<Double>> amps = new ArrayList<>();
        for (int i = 0; i < children.size(); i++) addAsRow(children.get(i), i, rows, amps);
        List<Double> curv = new ArrayList<>();
        List<Integer> hours = new ArrayList<>();
        List<String> dates = new ArrayList<>();
        for (PeriodUnit c : children) {
            dates.addAll(c.dates);
            if (c.day.getSteps() >= 10) { curv.add(c.day.getCurviness()); hours.add(c.day.getStartHour()); }
        }
        Day day = summarize(rows, curv, hours, false);
        return new PeriodUnit(id, kind, title, dates, rows, amps, day, children, null, Collections.emptyList(), Collections.emptyList(), day.getSteps() >= 10);
    }

    /**
     * 곡 하나에 넣는 구간 수 최대치(2026-11-26 W-50 조사). 작곡 엔진은 구간마다 최소 2마디를 주므로, 1시간 기록 9개(구간 수백 개)를
     * 그대로 넣으면 목표 2분 30초가 무시되고 25분짜리 곡(음 5만 개)이 나와 폰 메모리가 모자랐다.
     * 구간이 이보다 많으면 이웃 구간을 고르게 묶어 이 수로 줄인다(걸음·거리·시간은 합치고 템포·세기는 평균). 짧은 기록은 그대로다.
     */
    public static final int MAX_SEGMENTS = 12;

    public static PeriodUnit mergeSegments(PeriodUnit u) { return mergeSegments(u, MAX_SEGMENTS); }

    private interface RowValue { double of(SegRow r); }

    private static double wAvg(List<SegRow> rs, RowValue f, RowValue w) {
        double tw = 0.0;
        for (SegRow r : rs) tw += w.of(r);
        double s = 0.0;
        if (tw > 0) { for (SegRow r : rs) s += f.of(r) * w.of(r); return s / tw; }
        for (SegRow r : rs) s += f.of(r);
        return s / rs.size();
    }

    /** 구간이 많으면 이웃끼리 묶어 max개로 줄인 묶음(걸음 세기 amps도 같이 묶음) */
    public static PeriodUnit mergeSegments(PeriodUnit u, int max) {
        int n = u.rows.size();
        if (n <= max) return u;
        List<SegRow> rows = new ArrayList<>();
        List<List<Double>> amps = new ArrayList<>();
        int gi = 0;
        for (int g = 0; g < max; g++) {
            int a = g * n / max, b = (g + 1) * n / max;
            if (a >= b) continue;
            List<SegRow> rs = u.rows.subList(a, b);
            double dur = 0.0, dist = 0.0;
            int steps = 0;
            for (SegRow r : rs) { dur += r.getDuration(); steps += r.getSteps(); dist += r.getDistM(); }
            double cs = 0.0;
            int cn = 0;
            boolean any = false;
            for (SegRow r : rs) if (r.getCadence() != null && r.getSteps() > 0) { any = true; cs += r.getCadence() * r.getSteps(); cn += r.getSteps(); }
            Double cad = any ? cs / (double) cn : null;
            rows.add(new SegRow(gi, steps > 0 ? "walk" : "stop", rs.get(0).getStart(), rs.get(rs.size() - 1).getEnd(), dur, steps, cad,
                wAvg(rs, SegRow::getAmp, r -> r.getSteps()), wAvg(rs, SegRow::getEnergy, SegRow::getDuration), dist,
                wAvg(rs, SegRow::getStopRatio, SegRow::getDuration), steps > 0 ? dist / steps : 0.0));
            List<Double> am = new ArrayList<>();
            for (int k = a; k < b; k++) if (k < u.amps.size()) am.addAll(u.amps.get(k));
            amps.add(am);
            gi++;
        }
        return new PeriodUnit(u.id, u.kind, u.title, u.dates, rows, amps, u.day, u.children, u.date, u.recordings, u.starts, u.walked);
    }

    /** 작곡 엔진 입력: (구간 표, 걸음 표, 요약). 걸음 표는 seg·amp·stride만 쓴다(t는 0,1,2…) */
    public static Triple<List<SegRow>, Steps, Day> composerInput(PeriodUnit u) {
        int n = 0;
        for (List<Double> a : u.amps) n += a.size();
        int[] seg = new int[n];
        double[] amp = new double[n], t = new double[n], stride = new double[n];
        int j = 0;
        for (int i = 0; i < u.amps.size(); i++) for (double x : u.amps.get(i)) { seg[j] = i; amp[j] = x; j++; }
        for (int k = 0; k < n; k++) { t[k] = k; stride[k] = u.rows.get(seg[k]).getStride(); }
        Steps st = new Steps(t, amp, new double[n], new double[n]);
        st.setSeg(seg);
        st.setStride(stride);
        return new Triple<>(u.rows, st, u.day);
    }

    // ------------------------------------------------------------------ 기간 묶기
    private static TreeMap<LocalDate, List<Record>> byDate(List<Record> recs) {
        TreeMap<LocalDate, List<Record>> m = new TreeMap<>();
        for (Record r : recs) m.computeIfAbsent(LocalDate.parse(r.getDate()), k -> new ArrayList<>()).add(r);
        return m;
    }

    /**
     * 걸음 기록 분석 결과 → 기간 묶기의 기록 하나(앱의 폰 기록·예시 기록이 같이 쓴다).
     * 시작 시각은 분석의 시각(Sensor Logger 시간 열) → 없으면 fallbackStart("yyyy-MM-dd HH:mm:ss"). 둘 다 없으면 null.
     * 구간별 걸음 세기는 80개까지 고르게 추린다. GPS 경로는 걸음 3D 영상용(시간 ms).
     */
    public static Record recordOf(WalkAnalysis a, String source, String fallbackStart) {
        String start = a.getStart() != null ? a.getStart() : fallbackStart;
        if (start == null) return null;
        Day day = a.getDay();
        List<SegRow> segs = a.getSegments();
        Steps steps = a.getSteps();
        List<List<Double>> amps = new ArrayList<>();
        for (int k = 0; k < segs.size(); k++) {
            List<Double> v = new ArrayList<>();
            for (int i = 0; i < steps.getSize(); i++) if (steps.getSeg()[i] == k) v.add(Math.abs(steps.getAmp()[i]));
            List<Double> pick;
            if (v.size() > 80) {
                pick = new ArrayList<>(80);
                for (int i = 0; i < 80; i++) pick.add(v.get((int) Math.rint(i * (v.size() - 1) / 79.0)));
            } else pick = v;
            List<Double> r = new ArrayList<>(pick.size());
            for (double x : pick) r.add(Signal.pyRound(x, 4));
            amps.add(r);
        }
        Gps g = a.getGps();
        List<Walk3D.PathPoint> path = new ArrayList<>();
        if (g != null) for (int i = 0; i < g.getSize(); i++) path.add(new Walk3D.PathPoint(g.getLat()[i], g.getLon()[i], g.getT()[i] * 1000.0));
        return new Record(a.getLabel(), start, a.getStartHour(), day, day == null ? Collections.emptyList() : segs,
            day == null ? Collections.emptyList() : amps, source, path);
    }

    public static String isoWeekId(LocalDate d) {
        return String.format("%d-W%02d", d.get(IsoFields.WEEK_BASED_YEAR), d.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR));
    }

    public static List<LocalDate> weekDates(String weekId) {
        String[] p = weekId.split("-W");
        int y = Integer.parseInt(p[0]), w = Integer.parseInt(p[1]);
        LocalDate monday = LocalDate.of(y, 1, 4).with(IsoFields.WEEK_OF_WEEK_BASED_YEAR, w).with(DayOfWeek.MONDAY);
        List<LocalDate> out = new ArrayList<>();
        for (int i = 0; i < 7; i++) out.add(monday.plusDays(i));
        return out;
    }

    private static String span(List<LocalDate> ds) {
        LocalDate a = ds.get(0), b = ds.get(ds.size() - 1);
        return a.getMonthValue() + "/" + a.getDayOfMonth() + "~" + b.getMonthValue() + "/" + b.getDayOfMonth();
    }

    private static List<PeriodUnit> daysOf(List<LocalDate> ds, List<Record> recs) {
        TreeMap<LocalDate, List<Record>> by = byDate(recs);
        List<PeriodUnit> out = new ArrayList<>();
        for (LocalDate d : ds) out.add(dayUnit(d, by.getOrDefault(d, Collections.emptyList())));
        return out;
    }

    public static PeriodUnit weekUnit(String weekId, List<Record> recs) {
        List<LocalDate> ds = weekDates(weekId);
        return groupUnit("week_" + weekId, "week", weekId + " (" + span(ds) + ")", daysOf(ds, recs));
    }

    /** 그달을 1~7일, 8~14일 … 7일씩 나눈 주차 */
    public static List<List<LocalDate>> monthChunks(String monthId) {
        String[] p = monthId.split("-");
        LocalDate first = LocalDate.of(Integer.parseInt(p[0]), Integer.parseInt(p[1]), 1);
        int len = first.lengthOfMonth();
        List<List<LocalDate>> out = new ArrayList<>();
        for (int i = 0; i < len; i += 7) {
            List<LocalDate> c = new ArrayList<>();
            for (int k = i; k < Math.min(len, i + 7); k++) c.add(first.plusDays(k));
            out.add(c);
        }
        return out;
    }

    public static PeriodUnit chunkUnit(String monthId, int n, List<LocalDate> ds, List<Record> recs) {
        return groupUnit("chunk_" + monthId + "_" + n, "chunk", n + "주차 (" + span(ds) + ")", daysOf(ds, recs));
    }

    public static PeriodUnit monthUnit(String monthId, List<Record> recs) {
        List<List<LocalDate>> chunks = monthChunks(monthId);
        List<PeriodUnit> units = new ArrayList<>();
        for (int n = 0; n < chunks.size(); n++) units.add(chunkUnit(monthId, n + 1, chunks.get(n), recs));
        return groupUnit("month_" + monthId, "month", monthId + " 한 달", units);
    }

    /** 기록이 있는 (날, 주, 달) 목록 */
    public static Triple<List<LocalDate>, List<String>, List<String>> available(List<Record> recs) {
        List<LocalDate> days = new ArrayList<>(byDate(recs).keySet());
        TreeSet<String> weeks = new TreeSet<>(), months = new TreeSet<>();
        for (LocalDate d : days) { weeks.add(isoWeekId(d)); months.add(String.format("%d-%02d", d.getYear(), d.getMonthValue())); }
        return new Triple<>(days, new ArrayList<>(weeks), new ArrayList<>(months));
    }

    public static String resolve(String spec, List<String> options) {
        if (spec == null || spec.isEmpty() || spec.equals("latest")) return options.isEmpty() ? null : options.get(options.size() - 1);
        return spec;
    }

    // ------------------------------------------------------------------ 작품 계획(works.plan_jobs)
    private static double themeSec(String kind) {
        switch (kind) {
            case "week": return 210.0;
            case "month": return 300.0;
            case "chunk": return 180.0;
            default: return 120.0;
        }
    }

    public static List<Job> planJobs(String kind, PeriodUnit unit, List<String> genres) { return planJobs(kind, unit, genres, true); }

    public static List<Job> planJobs(String kind, PeriodUnit unit, List<String> genres, boolean withTracks) {
        List<Job> jobs = new ArrayList<>();
        long seed = unitSeed(unit);
        for (String g : genres) {
            if (kind.equals("week")) {
                jobs.add(new Job(0, "00_주간테마_" + unit.id.substring(5) + "_" + g, unit, seed, g, themeSec("week"), "주간 테마곡(월~일 = 곡의 흐름)"));
                if (withTracks) for (int i = 0; i < unit.children.size(); i++) {
                    PeriodUnit c = unit.children.get(i);
                    if (c.walked) jobs.add(new Job(i + 1, String.format("%02d_%s_%s_%s", i + 1, WEEKDAYS.charAt(i), c.date.substring(5), g), c, seed, g,
                        themeSec("day"), c.title + " 하루(주간 시드: 같은 조·모티프)"));
                }
            } else {
                jobs.add(new Job(0, "00_월간테마_" + unit.id.substring(6) + "_" + g, unit, seed, g, themeSec("month"), "월간 테마곡(1주차~ = 곡의 흐름)"));
                if (withTracks) for (int i = 0; i < unit.children.size(); i++) {
                    PeriodUnit c = unit.children.get(i);
                    if (c.walked) jobs.add(new Job(i + 1, String.format("%02d_%d주차_%s~%s_%s", i + 1, i + 1, c.dates.get(0).substring(5),
                        c.dates.get(c.dates.size() - 1).substring(5), g), c, unitSeed(c), g, themeSec("chunk"), c.title + " 주차 테마곡(그 주차 날짜 = 곡의 흐름)"));
                }
            }
        }
        return jobs;
    }

    /** 작곡 결과: MIDI와 곡 정보(새 장르면 ng도) */
    public static final class Composed {
        private final byte[] midi;
        private final NewGenres.NgSong ng;
        private final int bpm, bpmPeak, notes;
        private final String key, form, progression;
        private final double seconds;

        public Composed(byte[] midi, NewGenres.NgSong ng, int bpm, int bpmPeak, String key, String form, String progression, double seconds, int notes) {
            this.midi = midi; this.ng = ng; this.bpm = bpm; this.bpmPeak = bpmPeak; this.key = key; this.form = form;
            this.progression = progression; this.seconds = seconds; this.notes = notes;
        }

        public byte[] getMidi() { return midi; }
        public NewGenres.NgSong getNg() { return ng; }
        public int getBpm() { return bpm; }
        public int getBpmPeak() { return bpmPeak; }
        public String getKey() { return key; }
        public String getForm() { return form; }
        public String getProgression() { return progression; }
        public double getSeconds() { return seconds; }
        public int getNotes() { return notes; }
    }

    /** 곡 하나 작곡(works.run_job의 작곡 부분). 작곡 엔진(Kotlin)의 PeriodCompose가 한다 */
    public static Composed compose(Job job) { return PeriodCompose.compose(job); }

    public static byte[] composeMidi(Job job) { return compose(job).getMidi(); }
}
