package com.walkrawing.engine;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import kotlin.Pair;

/**
 * 걸음 3D 작품: 걸음 튜브(Walk3D) 둘레에 기하학·추상미술의 문법으로 구조물을 더한 장면.
 * 영상(VideoMaker)과 보관함의 3D 작품 보기(Sculpture3DActivity)가 같은 장면을 쓴다.
 *
 * 참고한 작품과 옮겨 온 생각(무엇을 어디에 썼는지):
 *  - 말레비치(절대주의): 흰 바탕 = 끝없는 공간, 무게 없이 떠 있는 납작한 색면, 대각선 배치 → 팔레트 '흰 벽', 방향을 튼 곳의 떠 있는 판(기울임)
 *  - 리시츠키(프라운): 축측도로 그린 떠 있는 입체 → 처음·끝 전체 장면을 망원(좁은 화각)으로 축측도처럼, 바닥 평면도
 *  - 솔 르윗(열린 정육면체·불완전한 열린 정육면체): 모서리 12개의 뼈대, 몇 개를 뺀 변주 → 출발점 옆 열린 정육면체
 *  - 프레드 샌드백: 실 몇 가닥으로 공간에 평면의 윤곽을 '제도' → 뒤쪽의 실선 평면(세 변만)
 *  - 나움 가보(공간 속 선 구성): 실을 걸어 만든 면 → 가속도 궤적에 현을 건 '실 조각'
 *  - 게고(종이 없는 드로잉): 선만으로 공간에 그린 그림 → 모든 보조 구조를 면이 아닌 선으로
 *  - 칸딘스키(점·선·면, 원): 점과 원 → 멈춘 곳의 원(공중의 고리 + 바닥의 원판), 시작·끝 점
 *  - 이우환(점으로부터·선으로부터): 점점 옅어지는 반복 → 시간 기둥선
 *  - 케네스 마틴(우연과 질서): 격자 교점을 우연으로 골라 차례로 잇기 → 바닥의 우연 드로잉(걸음 시드로 고름)
 *  - 모호이너지(빛-공간 변조기): 움직이는 구조 → 걸음 조각이 천천히 돈다
 *  - 브랑쿠시(끝없는 기둥) 계열의 쌓은 기둥 → 가속도를 층마다 판으로 쌓은 '걸음 기둥'
 *
 * 좌표는 Walk3D와 같다: X = 동, Y = 시간(높이 0~60), Z = -북, 바닥 = Y 0, 가로 크기 약 100.
 */
public final class ArtScene {
    private ArtScene() {}

    /** 걸음 튜브 반지름. 원래 뷰어(1.2)보다 가늘게: 덩어리보다 '그은 선'으로 보이게 */
    public static final double TUBE_R = 0.9;

    // ------------------------------------------------------------------ 팔레트
    /**
     * 색은 0xRRGGBB. bg → bg2 는 위 → 아래 벽 조명. dark = 어두운 바탕(글자를 밝게).
     * 색의 위계: 구조물 대부분은 solid(석고·종이 같은 중성색), 강조색은 accents[0] 하나가 주인공,
     * accents[1]·[2]는 한두 군데만. plinth = 작품을 올린 좌대, shadow = 좌대 위 그림자 진하기.
     */
    public static final class Palette {
        private final String id, name;
        private final int bg, bg2, pathA, pathB, line, text, muted, solid, plinth;
        private final int[] accents;
        private final boolean dark;
        private final double shadow;

        public Palette(String id, String name, int bg, int bg2, int pathA, int pathB, int line, int[] accents, boolean dark,
                       int text, int muted, int solid, int plinth, double shadow) {
            this.id = id; this.name = name; this.bg = bg; this.bg2 = bg2; this.pathA = pathA; this.pathB = pathB; this.line = line;
            this.accents = accents; this.dark = dark; this.text = text; this.muted = muted; this.solid = solid; this.plinth = plinth; this.shadow = shadow;
        }

        public String getId() { return id; }
        public String getName() { return name; }
        public int getBg() { return bg; }
        public int getBg2() { return bg2; }
        public int getPathA() { return pathA; }
        public int getPathB() { return pathB; }
        public int getLine() { return line; }
        public int[] getAccents() { return accents; }
        public boolean getDark() { return dark; }
        public int getText() { return text; }
        public int getMuted() { return muted; }
        public int getSolid() { return solid; }
        public int getPlinth() { return plinth; }
        public double getShadow() { return shadow; }
    }

    public static final List<Palette> PALETTES = Collections.unmodifiableList(Arrays.asList(
        // 말레비치의 흰 바탕과 빨강·파랑·노랑·검정, 흰 석고 조각
        new Palette("wall", "흰 벽", 0xEDE9E2, 0xDCD7CD, 0x1D1D1F, 0xC4362A, 0x1D1D1F,
            new int[]{0xC4362A, 0x1F3E8F, 0xE0AE1A, 0x1D1D1F}, false, 0x1D1D1F, 0x6B665E, 0xF6F3EE, 0xF8F6F2, 0.2),
        // 바우하우스·칸딘스키의 크림 종이
        new Palette("paper", "종이", 0xE6DCC6, 0xD3C6A9, 0x22418F, 0xD5482E, 0x2A2522,
            new int[]{0xD5482E, 0x22418F, 0xEFB22F, 0x2A2522}, false, 0x2A2522, 0x6E6455, 0xF2EBDC, 0xF3ECDE, 0.19),
        // 구성주의의 밤(어두운 방, 밝은 조각에 조명)
        new Palette("night", "밤", 0x12151C, 0x08090D, 0x9CC3E6, 0xE25B45, 0xE8E3D7,
            new int[]{0xE25B45, 0x5E92D6, 0xE6B640, 0xE8E3D7}, true, 0xE8E3D7, 0x9A978F, 0xD8D3C6, 0x232833, 0.5),
        // 이우환·알베르스 쪽의 낮은 채도(돌·흙)
        new Palette("stone", "돌", 0xD9D5CC, 0xC5C0B4, 0x34332F, 0x9E4B2E, 0x34332F,
            new int[]{0x9E4B2E, 0x56697A, 0xC6A465, 0x34332F}, false, 0x2C2B28, 0x6C6A63, 0xECE8E0, 0xE8E4DC, 0.2)));

    /** 좌대 위 그림자를 만드는 빛(위쪽으로 향하는 단위 벡터). 높이의 약 0.4배만큼 옆으로 그림자가 진다 */
    public static final double[] SHADOW_L;

    static {
        double[] v = {0.32, 1.0, 0.22};
        double n = Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
        SHADOW_L = new double[]{v[0] / n, v[1] / n, v[2] / n};
    }

    /** 점 p가 좌대 윗면(y = 0)에 드리우는 그림자 자리 */
    public static void floorShadow(double x, double y, double z, double[] out, int o) {
        double k = Math.max(0.0, y) / SHADOW_L[1];
        out[o] = x - SHADOW_L[0] * k;
        out[o + 1] = z - SHADOW_L[2] * k;
    }

    public static Palette palette(String id) {
        for (Palette p : PALETTES) if (p.id.equals(id)) return p;
        return PALETTES.get(0);
    }

    // ------------------------------------------------------------------ 입력(보관함에 저장하는 값)
    /**
     * 걸음 1~2초(한두 걸음)의 가속도 궤적. u = 걸음 경로의 진행도(0~1), pts = 중심 0·가장 먼 점 1로 맞춘 3D 점들(주축이 위),
     * energy = 가속도 크기 RMS(m/s²), seconds = 구간 길이
     */
    public static final class Clip {
        private final double u, seconds, energy;
        private final double[][] pts;

        public Clip(double u, double seconds, double energy, double[][] pts) { this.u = u; this.seconds = seconds; this.energy = energy; this.pts = pts; }

        public double getU() { return u; }
        public double getSeconds() { return seconds; }
        public double getEnergy() { return energy; }
        public double[][] getPts() { return pts; }
    }

    /**
     * vecs = Walk3D.pathTo3D의 3D 점(300개). 이 값만 있으면 같은 장면이 다시 만들어진다(compose는 순수 함수).
     * tempo·clock: vecs와 같은 진행도 점마다 걸음 템포(분당 걸음, 멈춤 = 0)와 하루 중 시각(초). 없으면 null(예전 작품)
     */
    public static final class Input {
        private final double[][] vecs;
        private final List<Clip> clips;
        private final long seed;
        private final String palette, shape;
        private final double durationSec, distanceM;
        private final double[] tempo, clock;

        public Input(double[][] vecs, List<Clip> clips, long seed, String palette, String shape, double durationSec, double distanceM,
                     double[] tempo, double[] clock) {
            this.vecs = vecs; this.clips = clips; this.seed = seed; this.palette = palette; this.shape = shape;
            this.durationSec = durationSec; this.distanceM = distanceM; this.tempo = tempo; this.clock = clock;
        }

        public Input(double[][] vecs, List<Clip> clips, long seed, String palette, String shape, double durationSec, double distanceM) {
            this(vecs, clips, seed, palette, shape, durationSec, distanceM, null, null);
        }

        public double[][] getVecs() { return vecs; }
        public List<Clip> getClips() { return clips; }
        public long getSeed() { return seed; }
        public String getPalette() { return palette; }
        public String getShape() { return shape; }
        public double getDurationSec() { return durationSec; }
        public double getDistanceM() { return distanceM; }
        public double[] getTempo() { return tempo; }
        public double[] getClock() { return clock; }
    }

    public static JSONObject toJson(Input i) {
        try {
            JSONObject o = new JSONObject()
                .put("v", 2).put("seed", i.seed).put("palette", i.palette).put("shape", i.shape)
                .put("duration_sec", i.durationSec).put("distance_m", i.distanceM);
            JSONArray vecs = new JSONArray();
            for (double[] p : i.vecs) for (double x : p) vecs.put(r4(x));
            o.put("vecs", vecs);
            JSONArray clips = new JSONArray();
            for (Clip c : i.clips) {
                JSONArray pts = new JSONArray();
                for (double[] p : c.pts) for (double x : p) pts.put(r4(x));
                clips.put(new JSONObject().put("u", r4(c.u)).put("seconds", r4(c.seconds)).put("energy", r4(c.energy)).put("pts", pts));
            }
            o.put("clips", clips);
            if (i.tempo != null) { JSONArray t = new JSONArray(); for (double x : i.tempo) t.put(Math.rint(x * 10) / 10); o.put("tempo", t); }
            if (i.clock != null) { JSONArray t = new JSONArray(); for (double x : i.clock) t.put(Math.rint(x)); o.put("clock", t); }
            return o;
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private static double[][] pts(JSONArray a) throws JSONException {
        double[][] out = new double[a.length() / 3][];
        for (int k = 0; k < out.length; k++) out[k] = new double[]{a.getDouble(3 * k), a.getDouble(3 * k + 1), a.getDouble(3 * k + 2)};
        return out;
    }

    private static double[] arr(JSONObject o, String k) throws JSONException {
        JSONArray a = o.optJSONArray(k);
        if (a == null) return null;
        double[] out = new double[a.length()];
        for (int i = 0; i < out.length; i++) out[i] = a.getDouble(i);
        return out;
    }

    public static Input fromJson(JSONObject o) {
        try {
            JSONArray cl = o.optJSONArray("clips");
            if (cl == null) cl = new JSONArray();
            List<Clip> clips = new ArrayList<>();
            for (int k = 0; k < cl.length(); k++) {
                JSONObject c = cl.getJSONObject(k);
                clips.add(new Clip(c.getDouble("u"), c.getDouble("seconds"), c.getDouble("energy"), pts(c.getJSONArray("pts"))));
            }
            return new Input(pts(o.getJSONArray("vecs")), clips, o.getLong("seed"), o.optString("palette", "wall"), o.optString("shape", "square"),
                o.optDouble("duration_sec", 0.0), o.optDouble("distance_m", 0.0), arr(o, "tempo"), arr(o, "clock"));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private static double clamp(double x, double lo, double hi) { return Math.max(lo, Math.min(hi, x)); }

    private static int clampI(int x, int lo, int hi) { return Math.max(lo, Math.min(hi, x)); }

    /** Kotlin roundToInt */
    private static int roundToInt(double x) {
        if (Double.isNaN(x)) throw new IllegalArgumentException("NaN을 반올림할 수 없어요");
        return (int) Math.round(x);
    }

    /** 진행도 u(0~1)에서 점 300개짜리 배열 값(선형 보간) */
    public static double sample(double[] a, double u) {
        double q = clamp(u, 0.0, 1.0) * (a.length - 1);
        int i = clampI((int) q, 0, a.length - 2);
        return a[i] + (a[i + 1] - a[i]) * (q - i);
    }

    /** 템포(분당 걸음) → 0~1(느림·멈춤 0, 보통 걸음 0.5 근처, 빠른 걸음 1) */
    public static double tempoNorm(double spm) { return clamp((spm - 80) / 50, 0.0, 1.0); }

    /** 템포 색: 느림 = 보조색(파랑 쪽) → 보통 = 셋째 색(노랑 쪽) → 빠름 = 주인공 색(빨강) */
    public static int tempoColor(Palette p, double norm) {
        double n = clamp(norm, 0.0, 1.0);
        return n < 0.5 ? mixOk(p.accents[1], p.accents[2], n * 2) : mixOk(p.accents[2], p.accents[0], (n - 0.5) * 2);
    }

    /** 하루 중 시각(초) → "10:14" */
    public static String hhmm(double sec) {
        double s = ((sec % 86400) + 86400) % 86400;
        return String.format("%d:%02d", (int) (s / 3600), (int) ((s % 3600) / 60));
    }

    /** 글자 붙임표(지시선 + 작은 글자): 구조물 옆에서 무엇을 나타내는지 알려 준다. 카메라가 가까이 올 때만 보인다 */
    public static final class Label {
        private final double[] anchor;
        private final int group;
        private final String title, value;

        public Label(double[] anchor, int group, String title, String value) { this.anchor = anchor; this.group = group; this.title = title; this.value = value; }

        public double[] getAnchor() { return anchor; }
        public int getGroup() { return group; }
        public String getTitle() { return title; }
        public String getValue() { return value; }
    }

    private static double r4(double x) { return Math.rint(x * 1e4) / 1e4; }

    // ------------------------------------------------------------------ 장면(그리기용)
    /**
     * 구조물 하나(묶음). 가림 처리에 쓴다:
     *  occluder = 카메라와 흰 공(숨긴 위치) 사이를 막을 수 있는 덩어리(판·원판·조각). 얇은 선(바닥 그림·큰 고리)은 아님.
     *  box가 있으면 상자(OBB)로, 없으면 구(cx, cy, cz, r)로 잰다. weight = 막았을 때 얼마나 나쁜지.
     *  spin = 세로축(pivotX, pivotZ) 둘레로 도는 빠르기(rad/s, 선·점만 돈다)
     *  움직임(ArtMotion): pivotY = 키우고 줄이는 기준 높이, index·value = 묶음마다의 순번·값(기둥의 층 번호, 막대의 템포 등),
     *  tint = 카메라가 가까이 올 때 템포 색으로 물들어도 되는 중성색 구조물인가
     *  기본값(상자 없음, 돌지 않음, 기준점 = 중심, 번호·값 0, 물들지 않음)에서 with… 로 바꾼 새 값을 만든다.
     */
    public static final class Group {
        private final String kind;
        private final double cx, cy, cz, r, weight, spin, pivotX, pivotZ, pivotY, value;
        private final boolean occluder, tint;
        private final Obb box;
        private final int index;

        public Group(String kind, double cx, double cy, double cz, double r, boolean occluder, double weight, Obb box,
                     double spin, double pivotX, double pivotZ, double pivotY, int index, double value, boolean tint) {
            this.kind = kind; this.cx = cx; this.cy = cy; this.cz = cz; this.r = r; this.occluder = occluder; this.weight = weight;
            this.box = box; this.spin = spin; this.pivotX = pivotX; this.pivotZ = pivotZ; this.pivotY = pivotY; this.index = index;
            this.value = value; this.tint = tint;
        }

        public Group(String kind, double cx, double cy, double cz, double r, boolean occluder, double weight) {
            this(kind, cx, cy, cz, r, occluder, weight, null, 0.0, cx, cz, cy, 0, 0.0, false);
        }

        Group withBox(Obb b) { return new Group(kind, cx, cy, cz, r, occluder, weight, b, spin, pivotX, pivotZ, pivotY, index, value, tint); }
        Group withSpin(double s, double px, double pz) { return new Group(kind, cx, cy, cz, r, occluder, weight, box, s, px, pz, pivotY, index, value, tint); }
        Group withPivot(double px, double pz, double py) { return new Group(kind, cx, cy, cz, r, occluder, weight, box, spin, px, pz, py, index, value, tint); }
        Group withPivotY(double py) { return new Group(kind, cx, cy, cz, r, occluder, weight, box, spin, pivotX, pivotZ, py, index, value, tint); }
        Group withIndex(int i) { return new Group(kind, cx, cy, cz, r, occluder, weight, box, spin, pivotX, pivotZ, pivotY, i, value, tint); }
        Group withValue(double v) { return new Group(kind, cx, cy, cz, r, occluder, weight, box, spin, pivotX, pivotZ, pivotY, index, v, tint); }
        Group withTint(boolean t) { return new Group(kind, cx, cy, cz, r, occluder, weight, box, spin, pivotX, pivotZ, pivotY, index, value, t); }

        public String getKind() { return kind; }
        public double getCx() { return cx; }
        public double getCy() { return cy; }
        public double getCz() { return cz; }
        public double getR() { return r; }
        public boolean getOccluder() { return occluder; }
        public double getWeight() { return weight; }
        public Obb getBox() { return box; }
        public double getSpin() { return spin; }
        public double getPivotX() { return pivotX; }
        public double getPivotZ() { return pivotZ; }
        public double getPivotY() { return pivotY; }
        public int getIndex() { return index; }
        public double getValue() { return value; }
        public boolean getTint() { return tint; }
    }

    /** 돌린 상자: 중심 c, 단위 축 3개(ax[0..2]), 반 길이 half */
    public static final class Obb {
        private final double[] c, half;
        private final double[][] ax;

        public Obb(double[] c, double[][] ax, double[] half) { this.c = c; this.ax = ax; this.half = half; }

        public double[] getC() { return c; }
        public double[][] getAx() { return ax; }
        public double[] getHalf() { return half; }

        /** 점이 margin만큼 넓힌 상자 안에 있나 */
        public boolean contains(double[] p, double margin) {
            for (int k = 0; k < 3; k++) {
                double d = (p[0] - c[0]) * ax[k][0] + (p[1] - c[1]) * ax[k][1] + (p[2] - c[2]) * ax[k][2];
                if (Math.abs(d) > half[k] + margin) return false;
            }
            return true;
        }

        public boolean hits(double[] a, double[] b, double margin) { return hits(a, b, margin, 0.0, 1.0); }

        /** 선분 a→b 가 margin만큼 넓힌 상자를 지나나(슬랩 방법). t 범위 [t0, t1] 안에서만 */
        public boolean hits(double[] a, double[] b, double margin, double t0, double t1) {
            double lo = t0, hi = t1;
            for (int k = 0; k < 3; k++) {
                double o = (a[0] - c[0]) * ax[k][0] + (a[1] - c[1]) * ax[k][1] + (a[2] - c[2]) * ax[k][2];
                double d = (b[0] - a[0]) * ax[k][0] + (b[1] - a[1]) * ax[k][1] + (b[2] - a[2]) * ax[k][2];
                double e = half[k] + margin;
                if (Math.abs(d) < 1e-12) { if (Math.abs(o) > e) return false; continue; }
                double ta = (-e - o) / d, tb = (e - o) / d;
                if (ta > tb) { double s = ta; ta = tb; tb = s; }
                lo = Math.max(lo, ta);
                hi = Math.min(hi, tb);
                if (lo > hi) return false;
            }
            return true;
        }
    }

    /**
     * 그리기용 장면. 삼각형·선·점을 평평한 배열로 둔다(한 장마다 다시 만들지 않게).
     *  삼각형: pos 9개, nrm 3개(빛), cul 3개(바깥 법선, 뒷면 버리기), lin 3개(선형 RGB 색), mat(0 = 걸음 튜브, 1 = 색면, 2 = 좌대),
     *          prog(튜브 진행도, 아니면 -1), grp, floor = 좌대 윗면에 드리우는 그림자 (x, z) 3개(그림자를 안 만들면 NaN)
     *  선: pos 6개, rgb, w(세계 단위 굵기), a(불투명도), grp, cast(그림자를 만드나: 바닥에 붙은 선은 아님)
     *  점(구): pos 3개, r, rgb, grp
     *  cloud = 전체가 화면에 들어오게 맞출 때 쓰는 점들(축약, 좌대 모서리 포함)
     *  decal = 바닥 캔버스 그림: 삼각형마다 (x, z) 3개 + 색(그리는 순서 = 겹치는 순서)
     */
    public static final class Scene {
        private final Palette palette;
        private final Walk3D.Curve curve;
        private final double[][] vecs, cloud;
        private final List<Group> groups;
        private final double[] triPos, triNrm, triCul, triFloor, segPos, dotPos, center, decal;
        private final float[] triLin, triProg, segW, segA, dotR;
        private final byte[] triMat;
        private final int[] triGrp, segRgb, segGrp, dotRgb, dotGrp, decalRgb;
        private final boolean[] segCast;
        private final double mainAxis, durationSec, distanceM;
        private final double[] tempo, clock;
        private final List<Label> labels;

        public Scene(Palette palette, Walk3D.Curve curve, double[][] vecs, List<Group> groups,
                     double[] triPos, double[] triNrm, double[] triCul, float[] triLin, byte[] triMat, float[] triProg, int[] triGrp, double[] triFloor,
                     double[] segPos, int[] segRgb, float[] segW, float[] segA, int[] segGrp, boolean[] segCast,
                     double[] dotPos, float[] dotR, int[] dotRgb, int[] dotGrp,
                     double[][] cloud, double[] center, double mainAxis, double[] tempo, double[] clock, List<Label> labels,
                     double durationSec, double distanceM, double[] decal, int[] decalRgb) {
            this.palette = palette; this.curve = curve; this.vecs = vecs; this.groups = groups;
            this.triPos = triPos; this.triNrm = triNrm; this.triCul = triCul; this.triLin = triLin; this.triMat = triMat; this.triProg = triProg;
            this.triGrp = triGrp; this.triFloor = triFloor;
            this.segPos = segPos; this.segRgb = segRgb; this.segW = segW; this.segA = segA; this.segGrp = segGrp; this.segCast = segCast;
            this.dotPos = dotPos; this.dotR = dotR; this.dotRgb = dotRgb; this.dotGrp = dotGrp;
            this.cloud = cloud; this.center = center; this.mainAxis = mainAxis; this.tempo = tempo; this.clock = clock; this.labels = labels;
            this.durationSec = durationSec; this.distanceM = distanceM; this.decal = decal; this.decalRgb = decalRgb;
        }

        public Palette getPalette() { return palette; }
        public Walk3D.Curve getCurve() { return curve; }
        public double[][] getVecs() { return vecs; }
        public List<Group> getGroups() { return groups; }
        public double[] getTriPos() { return triPos; }
        public double[] getTriNrm() { return triNrm; }
        public double[] getTriCul() { return triCul; }
        public float[] getTriLin() { return triLin; }
        public byte[] getTriMat() { return triMat; }
        public float[] getTriProg() { return triProg; }
        public int[] getTriGrp() { return triGrp; }
        public double[] getTriFloor() { return triFloor; }
        public double[] getSegPos() { return segPos; }
        public int[] getSegRgb() { return segRgb; }
        public float[] getSegW() { return segW; }
        public float[] getSegA() { return segA; }
        public int[] getSegGrp() { return segGrp; }
        public boolean[] getSegCast() { return segCast; }
        public double[] getDotPos() { return dotPos; }
        public float[] getDotR() { return dotR; }
        public int[] getDotRgb() { return dotRgb; }
        public int[] getDotGrp() { return dotGrp; }
        public double[][] getCloud() { return cloud; }
        public double[] getCenter() { return center; }
        public double getMainAxis() { return mainAxis; }
        public double[] getTempo() { return tempo; }
        public double[] getClock() { return clock; }
        public List<Label> getLabels() { return labels; }
        public double getDurationSec() { return durationSec; }
        public double getDistanceM() { return distanceM; }
        public double[] getDecal() { return decal; }
        public int[] getDecalRgb() { return decalRgb; }
        public int getNDecal() { return decalRgb.length; }
        public int getNTri() { return triGrp.length; }
        public int getNSeg() { return segGrp.length; }
        public int getNDot() { return dotGrp.length; }
    }

    // ------------------------------------------------------------------ 만들기
    private static final class DBuf {
        double[] a;
        int n = 0;
        DBuf(int cap) { a = new double[cap]; }
        DBuf() { this(1024); }
        void add(double v) { if (n == a.length) a = Arrays.copyOf(a, a.length * 2); a[n++] = v; }
        void add3(double x, double y, double z) { add(x); add(y); add(z); }
        double[] done() { return Arrays.copyOf(a, n); }
    }

    private static final class IBuf {
        int[] a;
        int n = 0;
        IBuf(int cap) { a = new int[cap]; }
        IBuf() { this(256); }
        void add(int v) { if (n == a.length) a = Arrays.copyOf(a, a.length * 2); a[n++] = v; }
        int[] done() { return Arrays.copyOf(a, n); }
    }

    private static final class FBuf {
        float[] a;
        int n = 0;
        FBuf(int cap) { a = new float[cap]; }
        FBuf() { this(256); }
        void add(float v) { if (n == a.length) a = Arrays.copyOf(a, a.length * 2); a[n++] = v; }
        float[] done() { return Arrays.copyOf(a, n); }
    }

    private static final class Builder {
        final Palette pal;
        final List<Group> groups = new ArrayList<>();
        final DBuf tp = new DBuf(1 << 16), tn = new DBuf(1 << 14), tc = new DBuf(1 << 14);
        final FBuf tl = new FBuf(1 << 14);
        final IBuf tm = new IBuf(1 << 12);
        final FBuf tpr = new FBuf(1 << 12);
        final IBuf tg = new IBuf(1 << 12);
        final DBuf sp = new DBuf(1 << 12);
        final IBuf sr = new IBuf();
        final FBuf sw = new FBuf(), sa = new FBuf();
        final IBuf sg = new IBuf();
        final DBuf dp = new DBuf();
        final FBuf dr = new FBuf();
        final IBuf dc = new IBuf(), dg = new IBuf();
        // 바닥 캔버스 그림(좌대 윗면에 칠하는 납작한 색면). 위치는 (x, z) 3개씩
        final DBuf dcp = new DBuf(1 << 12);
        final IBuf dcc = new IBuf(1 << 10);
        int g = -1;

        Builder(Palette pal) { this.pal = pal; }

        int group(Group gr) { groups.add(gr); g = groups.size() - 1; return g; }

        void tri(double[] a, double[] b, double[] c, double[] n, double[] cul, int rgb, int mat, double prog) {
            tp.add3(a[0], a[1], a[2]); tp.add3(b[0], b[1], b[2]); tp.add3(c[0], c[1], c[2]);
            tn.add3(n[0], n[1], n[2]);
            tc.add3(cul[0], cul[1], cul[2]);
            tl.add(lin(rgb >> 16)); tl.add(lin(rgb >> 8)); tl.add(lin(rgb));
            tm.add(mat);
            tpr.add((float) prog);
            tg.add(g);
        }

        void tri(double[] a, double[] b, double[] c, double[] n, double[] cul, int rgb, int mat) { tri(a, b, c, n, cul, rgb, mat, -1.0); }

        void seg(double[] a, double[] b, int rgb, double w, double alpha) {
            sp.add3(a[0], a[1], a[2]); sp.add3(b[0], b[1], b[2]);
            sr.add(rgb); sw.add((float) w); sa.add((float) alpha); sg.add(g);
        }

        void polyline(List<double[]> p, int rgb, double w, double alpha, boolean closed) {
            for (int i = 0; i < p.size() - 1; i++) seg(p.get(i), p.get(i + 1), rgb, w, alpha);
            if (closed && p.size() > 2) seg(p.get(p.size() - 1), p.get(0), rgb, w, alpha);
        }

        void dot(double[] p, double r, int rgb) { dp.add3(p[0], p[1], p[2]); dr.add((float) r); dc.add(rgb); dg.add(g); }

        private static double[] corner(Obb o, int sx, int sy, int sz) {
            double[] c = o.c, h = o.half, ax = o.ax[0], ay = o.ax[1], az = o.ax[2];
            double[] out = new double[3];
            for (int i = 0; i < 3; i++) out[i] = c[i] + ax[i] * h[0] * sx + ay[i] * h[1] * sy + az[i] * h[2] * sz;
            return out;
        }

        void box(Obb o, int rgb) { box(o, rgb, null, 0.12, 1, 0.9); }

        /** 상자(중심, 축 3개, 반 길이). edges면 모서리 선도 */
        void box(Obb o, int rgb, Integer edges, double edgeW, int mat, double edgeA) {
            for (int f = 0; f < 6; f++) {
                int k = f / 2;
                int s = f % 2 == 0 ? 1 : -1;
                double[] nrm = o.ax[k];
                double[] n = {nrm[0] * s, nrm[1] * s, nrm[2] * s};
                // 면의 네 모서리: 축 k는 s로 고정, 나머지 두 축을 돈다
                double[][] q;
                if (k == 0) q = new double[][]{corner(o, s, -1, -1), corner(o, s, 1, -1), corner(o, s, 1, 1), corner(o, s, -1, 1)};
                else if (k == 1) q = new double[][]{corner(o, -1, s, -1), corner(o, 1, s, -1), corner(o, 1, s, 1), corner(o, -1, s, 1)};
                else q = new double[][]{corner(o, -1, -1, s), corner(o, 1, -1, s), corner(o, 1, 1, s), corner(o, -1, 1, s)};
                tri(q[0], q[1], q[2], n, n, rgb, mat);
                tri(q[0], q[2], q[3], n, n, rgb, mat);
            }
            if (edges != null) for (int[] e : CUBE_EDGES) seg(corner(o, e[0], e[1], e[2]), corner(o, e[3], e[4], e[5]), edges, edgeW, edgeA);
        }

        /** 바닥에 놓인 얇은 원판(위면 + 옆면) */
        void disc(double cx, double cz, double r, double thick, int rgb) {
            int n = 48;
            double[] up = {0.0, 1.0, 0.0};
            double[] top = {cx, thick, cz};
            for (int i = 0; i < n; i++) {
                double a0 = 2 * Math.PI * i / n, a1 = 2 * Math.PI * (i + 1) / n;
                double[] p0 = {cx + Math.cos(a0) * r, thick, cz + Math.sin(a0) * r};
                double[] p1 = {cx + Math.cos(a1) * r, thick, cz + Math.sin(a1) * r};
                tri(top, p1, p0, up, up, rgb, 1);
                double am = (a0 + a1) / 2;
                double[] sn = {Math.cos(am), 0.0, Math.sin(am)};
                double[] b0 = {p0[0], 0.0, p0[2]}, b1 = {p1[0], 0.0, p1[2]};
                tri(b0, p0, p1, sn, sn, rgb, 1);
                tri(b0, p1, b1, sn, sn, rgb, 1);
            }
        }

        /** 세운 기둥(n각 기둥): 옆면 + 윗면. 밑면은 좌대에 닿아 안 보이므로 없음 */
        void prism(double cx, double cz, double r, double y0, double y1, int n, int rgb) {
            double[] up = {0.0, 1.0, 0.0};
            double[] topC = {cx, y1, cz};
            for (int i = 0; i < n; i++) {
                double a0 = 2 * Math.PI * i / n, a1 = 2 * Math.PI * (i + 1) / n;
                double[] p0 = {cx + Math.cos(a0) * r, y0, cz + Math.sin(a0) * r}, p1 = {cx + Math.cos(a1) * r, y0, cz + Math.sin(a1) * r};
                double[] q0 = {p0[0], y1, p0[2]}, q1 = {p1[0], y1, p1[2]};
                double am = (a0 + a1) / 2;
                double[] sn = {Math.cos(am), 0.0, Math.sin(am)};
                tri(p0, q0, q1, sn, sn, rgb, 1);
                tri(p0, q1, p1, sn, sn, rgb, 1);
                tri(topC, q1, q0, up, up, rgb, 1);
            }
        }

        /** 정사각 밑면 피라미드(옆면 넷) */
        void pyramid(double cx, double cz, double half, double h, double yaw, int rgb) {
            double[] apex = {cx, h, cz};
            double[][] cs = new double[4][];
            for (int k = 0; k < 4; k++) {
                double a = yaw + Math.PI / 4 + k * Math.PI / 2;
                cs[k] = new double[]{cx + Math.cos(a) * half * 1.4142, 0.0, cz + Math.sin(a) * half * 1.4142};
            }
            for (int k = 0; k < 4; k++) {
                double[] a = cs[k], b = cs[(k + 1) % 4];
                double[] e1 = {b[0] - a[0], b[1] - a[1], b[2] - a[2]}, e2 = {apex[0] - a[0], apex[1] - a[1], apex[2] - a[2]};
                double[] nn = {e1[1] * e2[2] - e1[2] * e2[1], e1[2] * e2[0] - e1[0] * e2[2], e1[0] * e2[1] - e1[1] * e2[0]};
                double[] mid = {(a[0] + b[0]) / 2 - cx, 0.0, (a[2] + b[2]) / 2 - cz};
                if (nn[0] * mid[0] + nn[2] * mid[2] < 0) nn = new double[]{-nn[0], -nn[1], -nn[2]};
                double l = Math.sqrt(nn[0] * nn[0] + nn[1] * nn[1] + nn[2] * nn[2]);
                nn = new double[]{nn[0] / l, nn[1] / l, nn[2] / l};
                tri(a, b, apex, nn, nn, rgb, 1);
            }
        }

        /** 바닥 그림 삼각형. 카메라 앞에서 잘려도 구멍이 작게 잘게 나눈다 */
        void decalTri(double[] a, double[] b, double[] c, int rgb, int depth) {
            double ab = Math.hypot(a[0] - b[0], a[1] - b[1]), bc = Math.hypot(b[0] - c[0], b[1] - c[1]), ca = Math.hypot(c[0] - a[0], c[1] - a[1]);
            double m = Math.max(ab, Math.max(bc, ca));
            if (m > 6.0 && depth < 8) {
                if (m == ab) {
                    double[] mm = {(a[0] + b[0]) / 2, (a[1] + b[1]) / 2};
                    decalTri(a, mm, c, rgb, depth + 1); decalTri(mm, b, c, rgb, depth + 1);
                } else if (m == bc) {
                    double[] mm = {(b[0] + c[0]) / 2, (b[1] + c[1]) / 2};
                    decalTri(a, b, mm, rgb, depth + 1); decalTri(a, mm, c, rgb, depth + 1);
                } else {
                    double[] mm = {(c[0] + a[0]) / 2, (c[1] + a[1]) / 2};
                    decalTri(a, b, mm, rgb, depth + 1); decalTri(mm, b, c, rgb, depth + 1);
                }
                return;
            }
            dcp.add(a[0]); dcp.add(a[1]); dcp.add(b[0]); dcp.add(b[1]); dcp.add(c[0]); dcp.add(c[1]);
            dcc.add(rgb);
        }

        /** 볼록 다각형(꼭짓점 (x, z)) */
        void decalPoly(List<double[]> pts, int rgb) { for (int i = 1; i < pts.size() - 1; i++) decalTri(pts.get(0), pts.get(i), pts.get(i + 1), rgb, 0); }

        void ring(double[] c, double[] u, double[] v, double r, int rgb, double w, double alpha, int n) {
            List<double[]> p = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                double a = 2 * Math.PI * i / n;
                p.add(new double[]{c[0] + (u[0] * Math.cos(a) + v[0] * Math.sin(a)) * r, c[1] + (u[1] * Math.cos(a) + v[1] * Math.sin(a)) * r,
                    c[2] + (u[2] * Math.cos(a) + v[2] * Math.sin(a)) * r});
            }
            polyline(p, rgb, w, alpha, true);
        }

        void ring(double[] c, double[] u, double[] v, double r, int rgb, double w, double alpha) { ring(c, u, v, r, rgb, w, alpha, 96); }
    }

    /** 정육면체 모서리 12개(양 끝 꼭짓점의 부호). 0~3 = x 방향, 4~7 = y 방향, 8~11 = z 방향 */
    private static final int[][] CUBE_EDGES = {
        {-1, -1, -1, 1, -1, -1}, {-1, 1, -1, 1, 1, -1}, {-1, -1, 1, 1, -1, 1}, {-1, 1, 1, 1, 1, 1},
        {-1, -1, -1, -1, 1, -1}, {1, -1, -1, 1, 1, -1}, {-1, -1, 1, -1, 1, 1}, {1, -1, 1, 1, 1, 1},
        {-1, -1, -1, -1, -1, 1}, {1, -1, -1, 1, -1, 1}, {-1, 1, -1, -1, 1, 1}, {1, 1, -1, 1, 1, 1}};

    /** sRGB 0~255 → 선형(0~1) 표 */
    public static final float[] SRGB_TO_LIN = new float[256];

    static {
        for (int i = 0; i < 256; i++) {
            double c = i / 255.0;
            SRGB_TO_LIN[i] = (float) (c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4));
        }
    }

    private static float lin(int c8) { return SRGB_TO_LIN[c8 & 0xFF]; }

    private static int mixCh(int a, int b, int s, double t) { return clampI(roundToInt(((a >> s) & 0xFF) * (1 - t) + ((b >> s) & 0xFF) * t), 0, 255); }

    public static int mix(int a, int b, double t) { return (mixCh(a, b, 16, t) << 16) | (mixCh(a, b, 8, t) << 8) | mixCh(a, b, 0, t); }

    /** 걸음 튜브 색: 진행도 0 → pathA, 1 → pathB. OKLab에서 섞어 가운데가 탁해지지 않게 */
    public static int pathColor(Palette p, double t) { return mixOk(p.pathA, p.pathB, t); }

    /** 두 색을 OKLab에서 섞기 */
    public static int mixOk(int c0, int c1, double t) {
        double[] a = oklab(c0), b = oklab(c1);
        double k = clamp(t, 0.0, 1.0);
        return fromOklab(new double[]{a[0] + (b[0] - a[0]) * k, a[1] + (b[1] - a[1]) * k, a[2] + (b[2] - a[2]) * k});
    }

    private static double[] oklab(int c) {
        double r = SRGB_TO_LIN[(c >> 16) & 255], g = SRGB_TO_LIN[(c >> 8) & 255], b = SRGB_TO_LIN[c & 255];
        double l = Math.cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b);
        double m = Math.cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b);
        double s = Math.cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b);
        return new double[]{0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s, 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
            0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s};
    }

    private static int okCh(double v) {
        double c = clamp(v, 0.0, 1.0);
        return clampI((int) Math.rint(255 * (c <= 0.0031308 ? c * 12.92 : 1.055 * Math.pow(c, 1 / 2.4) - 0.055)), 0, 255);
    }

    private static int fromOklab(double[] o) {
        double l = o[0] + 0.3963377774 * o[1] + 0.2158037573 * o[2];
        double m = o[0] - 0.1055613458 * o[1] - 0.0638541728 * o[2];
        double s = o[0] - 0.0894841775 * o[1] - 1.2914855480 * o[2];
        l = l * l * l;
        m = m * m * m;
        s = s * s * s;
        double r = 4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s;
        double g = -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s;
        double b = -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s;
        return (okCh(r) << 16) | (okCh(g) << 8) | okCh(b);
    }

    private static double hyp(double[] a, double[] b) {
        return Math.sqrt((a[0] - b[0]) * (a[0] - b[0]) + (a[1] - b[1]) * (a[1] - b[1]) + (a[2] - b[2]) * (a[2] - b[2]));
    }

    private static double[] v3(double x, double y, double z) { return new double[]{x, y, z}; }

    /** 걸음 경로에서 멈춘 곳(수평으로 거의 안 움직인 구간) [i0, i1] */
    public static List<int[]> stops(double[][] v) {
        int n = v.length;
        double[] hs = new double[n - 1];
        for (int i = 0; i < n - 1; i++) hs[i] = Math.hypot(v[i + 1][0] - v[i][0], v[i + 1][2] - v[i][2]);
        List<Double> moving = new ArrayList<>();
        for (double h : hs) if (h > 1e-9) moving.add(h);
        Collections.sort(moving);
        List<int[]> out = new ArrayList<>();
        if (moving.isEmpty()) return out;
        double thr = moving.get(moving.size() / 2) * 0.15;
        int i = 0;
        while (i < hs.length) {
            if (hs[i] < thr) {
                int j = i;
                while (j + 1 < hs.length && (hs[j + 1] < thr || (j + 2 < hs.length && hs[j + 2] < thr))) j++;
                if (j - i + 1 >= 5) out.add(new int[]{i, j + 1});
                i = j + 1;
            } else i++;
        }
        return out;
    }

    private static double[] dir2(double[][] v, int a, int b) {
        double dx = v[b][0] - v[a][0], dz = v[b][2] - v[a][2], l = Math.hypot(dx, dz);
        return l < 1.5 ? null : new double[]{dx / l, dz / l};
    }

    /** 크게 방향을 튼 곳: (번호, 튼 각도 rad) */
    public static List<Pair<Integer, Double>> turns(double[][] v, List<int[]> stops) {
        int n = v.length, k = 6;
        double[] ang = new double[n];
        for (int i = k; i < n - k; i++) {
            boolean nearStop = false;
            for (int[] s : stops) if (i >= s[0] - 2 && i <= s[1] + 2) { nearStop = true; break; }
            if (nearStop) continue;
            double[] a = dir2(v, i - k, i);
            if (a == null) continue;
            double[] b = dir2(v, i, i + k);
            if (b == null) continue;
            ang[i] = Math.acos(clamp(a[0] * b[0] + a[1] * b[1], -1.0, 1.0));
        }
        List<Integer> cand = new ArrayList<>();
        for (int i = k; i < n - k; i++) if (ang[i] > 0.8 && ang[i] >= ang[i - 1] && ang[i] >= ang[i + 1]) cand.add(i);
        cand.sort((p, q) -> Double.compare(ang[q], ang[p]));
        List<Integer> pick = new ArrayList<>();
        for (int c : cand) {
            boolean near = false;
            for (int p : pick) if (Math.abs(p - c) < 14) { near = true; break; }
            if (!near) pick.add(c);
        }
        List<Pair<Integer, Double>> out = new ArrayList<>();
        for (int p : pick) out.add(new Pair<>(p, ang[p]));
        return out;
    }

    // ------------------------------------------------------------------ 장면 만들기
    /** compose 한 번의 작업 공간(걸음 경로·놓은 덩어리·난수) */
    private static final class Work {
        final double[][] v;
        final List<double[]> placed = new ArrayList<>();          // [x, y, z, r]
        Work(double[][] v) { this.v = v; }

        double pathClear(double[] p, double r) {
            double best = 1e9;
            for (double[] q : v) best = Math.min(best, hyp(p, q));
            return best - r - TUBE_R;
        }

        boolean free(double[] p, double r) {
            if (!(pathClear(p, r) > 2.5)) return false;
            for (double[] q : placed) if (!(hyp(p, q) > r + q[3] + 1.5)) return false;
            return true;
        }

        /** 바닥부터 top까지 선 기둥(반지름 r)이 걸음 튜브·다른 덩어리와 안 겹치나 */
        boolean columnFree(double[] p, double r, double top) {
            for (double[] q : v) if (q[1] < top + 2 && Math.hypot(q[0] - p[0], q[2] - p[2]) < r + 3.0) return false;
            for (double[] q : placed) if (!(Math.hypot(p[0] - q[0], p[2] - q[2]) > r + q[3] + 1.5 || q[1] - q[3] > top + 1.5)) return false;
            return true;
        }

        interface Ok { boolean test(double[] p); }

        /** 걸음 경로 점 base에서 수평 방향 dir로 dist만큼 떨어진 곳 중 비어 있는 곳(못 찾으면 null) */
        double[] findSpot(double[] base, double dirAng, double dist, double y, double r, Ok ok) {
            for (int k = 0; k < 14; k++) {
                double turn = (k % 2 == 0 ? 1 : -1) * (k + 1) / 2 * 0.45;
                double dd = dist + (k / 4) * 3.0;
                double[] p = v3(base[0] + Math.cos(dirAng + turn) * dd, y, base[2] + Math.sin(dirAng + turn) * dd);
                if (ok != null ? ok.test(p) : free(p, r)) return p;
            }
            return null;
        }

        double[] findSpot(double[] base, double dirAng, double dist, double y, double r) { return findSpot(base, dirAng, dist, y, r, null); }
    }

    private static Obb tilted(double[] c, double yaw, double roll, double[] half) {
        double[] ax = v3(Math.cos(yaw), 0.0, Math.sin(yaw)), up0 = v3(0.0, 1.0, 0.0), az0 = v3(-Math.sin(yaw), 0.0, Math.cos(yaw));
        double[] ay = new double[3], az = new double[3];
        for (int i = 0; i < 3; i++) { ay[i] = up0[i] * Math.cos(roll) + az0[i] * Math.sin(roll); az[i] = az0[i] * Math.cos(roll) - up0[i] * Math.sin(roll); }
        return new Obb(c, new double[][]{ax, ay, az}, half);
    }

    private static String secsText(double sec) { return sec >= 60 ? (int) (sec / 60) + "분 " + (int) (sec % 60) + "초" : (int) sec + "초"; }

    private static String atText(Input inp, double u) { return inp.clock != null ? " · " + hhmm(sample(inp.clock, u)) : ""; }

    private static double avgWin(double[] a, int j, int r, int layers) {
        double sum = 0.0;
        int c = 0;
        for (int q = Math.max(0, j - r); q <= Math.min(layers - 1, j + r); q++) { sum += a[q]; c++; }
        return sum / c;
    }

    /**
     * 입력 → 장면. 같은 입력이면 늘 같은 장면(seed로만 고른다).
     * 구조물은 걸음 튜브와 겹치지 않게 밀어내고, 서로도 겹치지 않게 놓는다.
     */
    public static Scene compose(Input inp) {
        Palette pal = palette(inp.palette);
        Random rng = new Random(inp.seed ^ 0x5DEECE66DL);
        Builder b = new Builder(pal);
        double[][] v = inp.vecs;
        int n = v.length;
        Walk3D.Curve curve = new Walk3D.Curve(v);
        int[] acc = pal.accents;

        // 1) 걸음 튜브(주인공)
        b.group(new Group("path", 0.0, 30.0, 0.0, 80.0, false, 0.0));
        int m = Walk3D.TUBE_SAMPLES;
        Walk3D.Tube tube = Walk3D.buildTube(curve, inp.shape, TUBE_R, m);
        double[] tpos = tube.getPos(), tnrm = tube.getNrm(), tfn = tube.getFn();
        int[] tidx = tube.getIdx();
        int rs = tpos.length / 3 / (m + 1);
        for (int t = 0; t < tidx.length / 3; t++) {
            int ia = tidx[3 * t], ib = tidx[3 * t + 1], ic = tidx[3 * t + 2];
            double[] nrm = new double[3];
            for (int d = 0; d < 3; d++) nrm[d] = (tnrm[ia * 3 + d] + tnrm[ib * 3 + d] + tnrm[ic * 3 + d]) / 3;
            double nl = Math.max(Math.sqrt(nrm[0] * nrm[0] + nrm[1] * nrm[1] + nrm[2] * nrm[2]), 1e-12);
            for (int d = 0; d < 3; d++) nrm[d] /= nl;
            double[] cul = {tfn[t * 3], tfn[t * 3 + 1], tfn[t * 3 + 2]};
            double prog = (double) (ia / rs) / m;
            b.tri(v3(tpos[ia * 3], tpos[ia * 3 + 1], tpos[ia * 3 + 2]), v3(tpos[ib * 3], tpos[ib * 3 + 1], tpos[ib * 3 + 2]),
                v3(tpos[ic * 3], tpos[ic * 3 + 1], tpos[ic * 3 + 2]), nrm, cul, pathColor(pal, prog), 0, prog);
        }

        // 장면 크기
        double minX = 1e9, maxX = -1e9, minZ = 1e9, maxZ = -1e9, maxY = 0.0;
        for (double[] p : v) { minX = Math.min(minX, p[0]); maxX = Math.max(maxX, p[0]); minZ = Math.min(minZ, p[2]); maxZ = Math.max(maxZ, p[2]); maxY = Math.max(maxY, p[1]); }
        double cx = (minX + maxX) / 2, cz = (minZ + maxZ) / 2;
        double ext = Math.max(Math.max(maxX - minX, maxZ - minZ), 20.0);
        // 걸은 길의 주축(PCA, 수평)
        double sxx = 0.0, szz = 0.0, sxz = 0.0;
        for (double[] p : v) { double dx = p[0] - cx, dz = p[2] - cz; sxx += dx * dx; szz += dz * dz; sxz += dx * dz; }
        double mainAxis = 0.5 * Math.atan2(2 * sxz, sxx - szz);

        Work wk = new Work(v);
        List<double[]> placed = wk.placed;

        // 색의 위계: 주인공 강조색 하나(빨강), 보조색은 한두 군데, 나머지는 중성색(석고)과 선 색
        int hero = acc[0 % acc.length], second = acc[1 % acc.length], third = acc[2 % acc.length];
        int startCol = pal.dark ? third : pal.line;

        // 2) 바닥 평면도(리시츠키·지도): 좌대 위에 가는 선으로. 시작점(점)·끝점(빨간 점 + 끝에서 내려오는 실 한 가닥)
        b.group(new Group("plan", cx, 0.0, cz, ext, false, 0.0));
        for (int i = 0; i < n - 1; i++) b.seg(v3(v[i][0], 0.25, v[i][2]), v3(v[i + 1][0], 0.25, v[i + 1][2]), pal.line, 0.16, 0.32);
        b.dot(v3(v[0][0], 0.8, v[0][2]), 1.2, startCol);
        b.dot(v3(v[n - 1][0], 1.0, v[n - 1][2]), 1.6, hero);
        b.seg(v3(v[n - 1][0], v[n - 1][1] - 1.2, v[n - 1][2]), v3(v[n - 1][0], 1.0, v[n - 1][2]), pal.line, 0.08, 0.55);
        List<int[]> stopList = stops(v);

        // 글자 붙임표(인포그래픽): 시각이 있으면 "10:14"를 붙인다
        List<Label> labels = new ArrayList<>();
        double perSample = n > 1 ? inp.durationSec / (n - 1) : 0.0;
        labels.add(new Label(v3(v[0][0], 0.8, v[0][2]), b.g, "출발", inp.clock != null ? hhmm(inp.clock[0]) : ""));
        labels.add(new Label(v3(v[n - 1][0], v[n - 1][1], v[n - 1][2]), b.g, "도착",
            (inp.clock != null ? hhmm(inp.clock[inp.clock.length - 1]) + " · " : "") + String.format("%.2f km", inp.distanceM / 1000)));

        // 3) 멈춘 곳 → 칸딘스키의 원: 기둥을 두른 고리(선) + 좌대 위 원판(첫 원판만 보조색, 나머지는 중성색)
        List<int[]> bigStops = new ArrayList<>(stopList);
        bigStops.sort((p, q) -> Integer.compare(q[1] - q[0], p[1] - p[0]));
        if (bigStops.size() > 3) bigStops = bigStops.subList(0, 3);
        for (int k = 0; k < bigStops.size(); k++) {
            int[] s = bigStops.get(k);
            double sx = 0.0, sz = 0.0;
            for (int i = s[0]; i <= s[1]; i++) { sx += v[i][0]; sz += v[i][2]; }
            int cnt = s[1] - s[0] + 1;
            sx /= cnt;
            sz /= cnt;
            double y0 = v[s[0]][1], y1 = v[s[1]][1];
            double r = Math.min(13.0, 3.0 + 1.1 * Math.sqrt(cnt));
            b.group(new Group("stop", sx, (y0 + y1) / 2, sz, r, false, 0.0).withIndex(k).withTint(true));
            b.ring(v3(sx, (y0 + y1) / 2, sz), v3(1.0, 0.0, 0.0), v3(0.0, 0.0, 1.0), r, pal.line, 0.22, 0.9);
            // 원은 둘: 기둥 꼭대기 쪽에 작은 고리 하나 더(조금 기울여)
            b.ring(v3(sx, y1 + 2.5, sz), v3(1.0, 0.0, 0.0), v3(0.0, Math.sin(0.35), Math.cos(0.35)), r * 0.55, k == 0 ? hero : pal.line, 0.16, 0.85);
            labels.add(new Label(v3(sx + r, (y0 + y1) / 2, sz), b.g, "멈춤", secsText((s[1] - s[0]) * perSample) + atText(inp, (double) s[0] / (n - 1))));
            b.group(new Group("disc", sx, 0.15, sz, r * 0.8, true, 0.6)
                .withBox(new Obb(v3(sx, 0.15, sz), new double[][]{v3(1.0, 0.0, 0.0), v3(0.0, 1.0, 0.0), v3(0.0, 0.0, 1.0)}, v3(r * 0.8, 0.15, r * 0.8)))
                .withPivotY(0.0).withIndex(k).withTint(k != 0));
            b.disc(sx, sz, r * 0.8, 0.3, k == 0 ? third : pal.solid);
            placed.add(new double[]{sx, 0.2, sz, r * 0.8});
        }

        // 4) 방향을 튼 곳 → 말레비치의 떠 있는 판(대각선으로 기울임). 가장 크게 튼 곳 = 빨강(주인공), 둘째 = 선 색(검은 판), 나머지 = 석고(모서리 선)
        List<Pair<Integer, Double>> turnList = turns(v, stopList);
        int takeTurns = 2 + rng.nextInt(4);
        if (turnList.size() > takeTurns) turnList = turnList.subList(0, takeTurns);
        int slabNo = 0;
        for (Pair<Integer, Double> tr : turnList) {
            int i = tr.getFirst();
            double ang = tr.getSecond();
            double[] a = v[Math.max(0, i - 6)], c = v[Math.min(n - 1, i + 6)], p = v[i];
            double inX = (p[0] - a[0]) + (p[0] - c[0]), inZ = (p[2] - a[2]) + (p[2] - c[2]);   // 바깥쪽
            double outAng = Math.hypot(inX, inZ) < 1e-6 ? rng.nextDouble() * 2 * Math.PI : Math.atan2(inZ, inX);
            boolean big = slabNo == 0;
            double wHalf = (big ? 7.0 : 3.5 + 3.5 * rng.nextDouble()) * (0.8 + 0.4 * ang / Math.PI);
            double dHalf = big ? 3.2 : 1.4 + 2.0 * rng.nextDouble();
            double hHalf = 0.3 + 0.2 * rng.nextDouble();
            double r = Math.sqrt(wHalf * wHalf + dHalf * dHalf + hHalf * hHalf);
            double y = Math.max(p[1] + (rng.nextDouble() - 0.4) * 10, r * 0.6 + 2);
            double[] spot = wk.findSpot(p, outAng, 6.0 + r, y, r);
            if (spot == null) continue;
            double yaw = outAng + Math.PI / 2 + (rng.nextDouble() - 0.5) * 0.9;
            double roll = (rng.nextDouble() - 0.5) * 1.1;
            Obb o = tilted(spot, yaw, roll, v3(wHalf, hHalf, dHalf));
            b.group(new Group("slab", spot[0], spot[1], spot[2], r, true, 2.0).withBox(o).withIndex(slabNo).withTint(slabNo >= 2));
            labels.add(new Label(spot.clone(), b.g, "방향 전환", Math.round(Math.toDegrees(ang)) + "°" + atText(inp, (double) i / (n - 1))));
            if (slabNo == 0) b.box(o, hero);
            else if (slabNo == 1) b.box(o, pal.line);
            else b.box(o, pal.solid, pal.line, 0.07, 1, 0.55);
            slabNo++;
            placed.add(new double[]{spot[0], spot[1], spot[2], r});
        }

        // 5) 걸음 1~2초의 가속도 궤적 → 걸음 조각(매듭·실 조각·쌓은 기둥). 가장 세게 흔들린 순간의 조각만 보조색, 나머지는 선 색·석고
        List<String> types0 = new ArrayList<>(Arrays.asList("knot", "strings", "totem"));
        Collections.shuffle(types0, rng);
        List<String> types = new ArrayList<>(types0);
        types.addAll(types0);
        types.addAll(types0);
        List<Clip> clips = inp.clips.size() > 5 ? inp.clips.subList(0, 5) : inp.clips;
        List<Double> energies = new ArrayList<>();
        for (Clip c : clips) energies.add(c.energy);
        Collections.sort(energies);
        Clip loudest = null;
        for (Clip c : clips) if (loudest == null || c.energy > loudest.energy) loudest = c;
        for (int k = 0; k < clips.size(); k++) {
            Clip clip = clips.get(k);
            double rank = energies.size() > 1 ? (double) energies.indexOf(clip.energy) / (energies.size() - 1) : 0.5;
            double s = 6.0 + 4.0 * rank;                                   // 조각 크기(반지름)
            double[] p = curve.getPoint(clamp(clip.u, 0.0, 1.0));
            double[] a = curve.getPoint(Math.min(1.0, clip.u + 0.01)), c = curve.getPoint(Math.max(0.0, clip.u - 0.01));
            double head = Math.hypot(a[0] - c[0], a[2] - c[2]) < 1e-6 ? rng.nextDouble() * 2 * Math.PI : Math.atan2(a[2] - c[2], a[0] - c[0]);
            int side = rng.nextBoolean() ? 1 : -1;
            double y = Math.max(p[1] + s * 0.15, s * 1.1 + 2.0);
            String type = types.get(k % types.size());
            double[] spot = null;
            if (type.equals("totem")) {
                double cw = s * 0.8;
                final double ss = s;
                spot = wk.findSpot(p, head + side * Math.PI / 2, s + 7.0, y, s, q -> wk.columnFree(q, cw, q[1] + ss));
                if (spot == null) type = "knot";                         // 기둥이 설 자리가 없으면 매듭으로
            }
            if (spot == null) spot = wk.findSpot(p, head + side * Math.PI / 2, s + 7.0, y, s);
            if (spot == null) continue;
            int lineCol = clip == loudest ? second : pal.line;
            double spin = type.equals("totem") ? 0.0 : (rng.nextBoolean() ? 1 : -1) * (0.12 + 0.1 * rng.nextDouble());
            if (type.equals("totem")) {
                double top = spot[1] + s;
                // 가림 재기용 묶음(그림은 없음). 층은 아래에서 층마다 따로 묶는다(층마다 물결처럼 움직이게)
                b.group(new Group(type, spot[0], top / 2, spot[2], Math.max(s, top / 2), true, 1.6)
                    .withBox(new Obb(v3(spot[0], top / 2, spot[2]), new double[][]{v3(1.0, 0.0, 0.0), v3(0.0, 1.0, 0.0), v3(0.0, 0.0, 1.0)}, v3(s * 0.8, top / 2, s * 0.8))));
            } else b.group(new Group(type, spot[0], spot[1], spot[2], s * 1.05, true, 0.8)
                .withSpin(spin, spot[0], spot[2]).withIndex(k).withValue(clip.energy).withTint(clip != loudest));
            labels.add(new Label(v3(spot[0], spot[1] + s * 0.6, spot[2]), b.g, "걸음 한 보폭",
                String.format("%.2f초 · %.1f m/s²", clip.seconds, clip.energy) + atText(inp, clip.u)));
            List<double[]> q = new ArrayList<>();
            for (double[] pt : clip.pts) q.add(v3(spot[0] + pt[0] * s, spot[1] + pt[1] * s, spot[2] + pt[2] * s));
            if (type.equals("knot")) b.polyline(q, lineCol, 0.32, 1.0, true);
            else if (type.equals("strings")) {
                b.polyline(q, lineCol, 0.22, 1.0, true);
                int h = q.size() / 2, off = 1 + rng.nextInt(Math.max(1, q.size() / 8));
                for (int i = 0; i < q.size(); i += 2) b.seg(q.get(i), q.get((i + h + off) % q.size()), pal.line, 0.05, 0.5);
            } else {
                // 쌓은 기둥: 층마다 그 순간 가속도의 수평 크기·방향으로 판을 돌려 쌓는다. 좌대에서 선다.
                // 석고 기둥에 가장 세게 흔들린 층 하나만 빨강
                int layers = 18;
                double top = spot[1] + s;
                double step = top / layers;
                double[][] pick = new double[layers][];
                for (int j = 0; j < layers; j++) pick[j] = clip.pts[(j * (clip.pts.length - 1)) / (layers - 1)];
                double[] mags = new double[layers];
                for (int j = 0; j < layers; j++) mags[j] = Math.hypot(pick[j][0], pick[j][2]);
                int peak = 0;
                for (int j = 1; j < layers; j++) if (mags[j] > mags[peak]) peak = j;
                // 방향은 이어 붙여(감기) 부드럽게, 너비도 살짝 다듬어 천천히 비틀린 기둥으로
                double[] yawRaw = new double[layers];
                for (int j = 0; j < layers; j++) yawRaw[j] = Math.atan2(pick[j][2], pick[j][0]);
                for (int j = 1; j < layers; j++) {
                    while (yawRaw[j] - yawRaw[j - 1] > Math.PI) yawRaw[j] -= 2 * Math.PI;
                    while (yawRaw[j] - yawRaw[j - 1] < -Math.PI) yawRaw[j] += 2 * Math.PI;
                }
                for (int j = 0; j < layers; j++) {
                    double mag = clamp(avgWin(mags, j, 1, layers), 0.0, 1.0);
                    double wh = s * (0.3 + 0.5 * mag), dh = wh * 0.34;
                    double yaw = avgWin(yawRaw, j, 2, layers);
                    double ly = step * (j + 0.5);
                    b.group(new Group("slice", spot[0], ly, spot[2], wh, false, 0.0)
                        .withPivot(spot[0], spot[2], ly).withIndex(j).withValue(mag).withTint(j != peak));
                    Obb o = new Obb(v3(spot[0], ly, spot[2]), new double[][]{v3(Math.cos(yaw), 0.0, Math.sin(yaw)), v3(0.0, 1.0, 0.0), v3(-Math.sin(yaw), 0.0, Math.cos(yaw))},
                        v3(wh, step * 0.36, dh));
                    if (j == peak) b.box(o, hero); else b.box(o, pal.solid, pal.line, 0.05, 1, 0.35);
                }
            }
            placed.add(type.equals("totem") ? new double[]{spot[0], (spot[1] + s) / 2, spot[2], Math.max(s, (spot[1] + s) / 2)} : new double[]{spot[0], spot[1], spot[2], s});
        }

        // 6) 솔 르윗의 불완전한 열린 정육면체: 출발점 바깥쪽, 좌대 위에(작품마다 있거나 없거나)
        if (rng.nextDouble() < 0.65) {
            double half = 3.5 + 2.0 * rng.nextDouble();
            double out = Math.atan2(v[0][2] - cz, v[0][0] - cx);
            double[] spot = wk.findSpot(v[0], out, half * 1.8 + 5, half, half * 1.75);
            if (spot != null) {
                double yaw = rng.nextDouble() * Math.PI / 2;
                Obb o = new Obb(spot, new double[][]{v3(Math.cos(yaw), 0.0, Math.sin(yaw)), v3(0.0, 1.0, 0.0), v3(-Math.sin(yaw), 0.0, Math.cos(yaw))}, v3(half, half, half));
                b.group(new Group("cube", spot[0], spot[1], spot[2], half * 1.75, false, 0.0).withTint(true));
                // 모서리 12개 중 7~11개(세 방향이 다 남게)
                List<Integer> all = new ArrayList<>();
                for (int e = 0; e < 12; e++) all.add(e);
                Collections.shuffle(all, rng);
                int take = 7 + rng.nextInt(5);
                Set<Integer> keep = new LinkedHashSet<>(all.subList(0, Math.min(take, all.size())));
                for (int axis = 0; axis < 3; axis++) {
                    boolean any = false;
                    for (int e = axis * 4; e < axis * 4 + 4; e++) if (keep.contains(e)) { any = true; break; }
                    if (!any) keep.add(axis * 4 + rng.nextInt(4));
                }
                for (int e : keep) {
                    int[] ed = CUBE_EDGES[e];
                    b.seg(Builder.corner(new Obb(spot, o.ax, v3(half, half, half)), ed[0], ed[1], ed[2]),
                        Builder.corner(new Obb(spot, o.ax, v3(half, half, half)), ed[3], ed[4], ed[5]), pal.line, 0.3, 1.0);
                }
                placed.add(new double[]{spot[0], spot[1], spot[2], half * 1.75});
            }
        }

        // 7) 원과 직선: 큰 고리 둘(가끔 셋), 직선 다발, 실 부채, 세운 막대, 긴 축 / 실선 평면
        int nRings = 2 + rng.nextInt(3);
        double ta0 = rng.nextDouble() * 2 * Math.PI;
        for (int k = 0; k < nRings; k++) {
            boolean big = k < 2;
            double rad;
            if (k == 0) rad = ext * (0.56 + 0.1 * rng.nextDouble());
            else if (k == 1) rad = ext * (0.4 + 0.08 * rng.nextDouble());
            else rad = ext * (0.14 + 0.16 * rng.nextDouble());
            double tilt = k == 0 ? 0.08 + 0.12 * rng.nextDouble() : k == 1 ? 0.22 + 0.18 * rng.nextDouble() : 0.5 + 0.9 * rng.nextDouble();
            double ta = k == 0 ? ta0 : k == 1 ? ta0 + Math.PI / 2 + (rng.nextDouble() - 0.5) * 0.6 : rng.nextDouble() * 2 * Math.PI;
            double off = big ? (k == 1 ? ext * 0.06 : 0.0) : ext * (0.15 + 0.25 * rng.nextDouble());
            double oa = rng.nextDouble() * 2 * Math.PI;
            double cy0 = k == 0 ? maxY * 0.58 : k == 1 ? maxY * 0.3 : rad * Math.sin(tilt) + 2 + rng.nextDouble() * maxY * 0.5;
            double[] c = v3(cx + Math.cos(oa) * off, cy0, cz + Math.sin(oa) * off);
            double[] u = v3(Math.cos(ta), 0.0, Math.sin(ta));
            double[] w0 = v3(-Math.sin(ta), 0.0, Math.cos(ta));
            double[] w = v3(w0[0] * Math.cos(tilt), Math.sin(tilt), w0[2] * Math.cos(tilt));
            b.group(new Group("ring", c[0], c[1], c[2], rad, false, 0.0).withIndex(k));
            int col = k == 0 ? second : k == 1 ? hero : k == 2 ? third : pal.line;
            b.ring(c, u, w, rad, col, big ? 0.26 : 0.22, 0.88, big ? 180 : 120);
        }
        // 직선 다발
        int nBundles = 1 + rng.nextInt(4);
        for (int k = 0; k < nBundles; k++) {
            double ang = mainAxis + (rng.nextDouble() - 0.5) * 2.2;
            double L = ext * (0.55 + 0.45 * rng.nextDouble());
            int nL = 3 + rng.nextInt(5);
            double gap = 0.7 + 0.9 * rng.nextDouble();
            double h0 = 1.5 + rng.nextDouble() * maxY * 0.5, h1 = 1.5 + rng.nextDouble() * maxY * 0.9;
            double ox = cx + (rng.nextDouble() - 0.5) * ext * 0.5, oz = cz + (rng.nextDouble() - 0.5) * ext * 0.5;
            double dx = Math.cos(ang), dz = Math.sin(ang), px = -dz, pz = dx;
            b.group(new Group("bundle", ox, (h0 + h1) / 2, oz, L / 2, false, 0.0).withIndex(k));
            int col = k == 0 ? pal.line : k == 1 ? (rng.nextBoolean() ? hero : second) : third;
            for (int j = 0; j < nL; j++) {
                double o = (j - (nL - 1) / 2.0) * gap;
                b.seg(v3(ox - dx * L / 2 + px * o, h0, oz - dz * L / 2 + pz * o), v3(ox + dx * L / 2 + px * o, h1, oz + dz * L / 2 + pz * o),
                    col, j == 0 ? 0.2 : 0.11, j == 0 ? 0.95 : 0.75);
            }
        }
        // 실 부채: 걸은 길 바깥 높은 한 점 → 길 위 점들(작품마다 있거나 없거나)
        if (rng.nextDouble() < 0.7) {
            double ang = rng.nextDouble() * 2 * Math.PI;
            double[] apex = v3(cx + Math.cos(ang) * ext * 0.55, maxY * (0.75 + 0.35 * rng.nextDouble()), cz + Math.sin(ang) * ext * 0.55);
            b.group(new Group("fan", apex[0], apex[1] / 2, apex[2], ext * 0.6, false, 0.0));
            int nF = 18 + rng.nextInt(12);
            int i0 = rng.nextInt(n / 3);
            int i1 = Math.min(n - 1, i0 + n / 3 + rng.nextInt(n / 3));
            int col = rng.nextBoolean() ? pal.line : second;
            for (int q = 0; q < nF; q++) {
                int i = i0 + (i1 - i0) * q / Math.max(1, nF - 1);
                b.seg(apex, v[i], col, 0.05, 0.38);
            }
            b.dot(apex, 0.7, hero);
        }
        // 세운 막대
        int nPoles = 2 + rng.nextInt(7);
        for (int k = 0; k < nPoles; k++) {
            double ang = rng.nextDouble() * 2 * Math.PI, rr = ext * (0.2 + 0.4 * rng.nextDouble());
            double[] p0 = v3(cx + Math.cos(ang) * rr, 0.0, cz + Math.sin(ang) * rr);
            double top = 6 + rng.nextDouble() * maxY * 0.9;
            boolean hit = false;
            for (double[] q : v) if (Math.hypot(q[0] - p0[0], q[2] - p0[2]) < 2.2 && q[1] < top + 1) { hit = true; break; }
            if (hit) continue;
            b.group(new Group("pole", p0[0], top / 2, p0[2], top / 2, false, 0.0).withIndex(k));
            b.seg(p0, v3(p0[0], top, p0[2]), k == 0 ? hero : pal.line, 0.16, 0.9);
            b.dot(v3(p0[0], top, p0[2]), 0.45, k == 0 ? hero : pal.line);
        }
        // 긴 축 또는 실선 평면
        List<String> gestures = new ArrayList<>(Arrays.asList("axes", "plane"));
        Collections.shuffle(gestures, rng);
        if (!(rng.nextDouble() < 0.4)) gestures = gestures.subList(0, 1);
        for (String gname : gestures) {
            if (gname.equals("axes")) {
                b.group(new Group("axes", cx, maxY / 2, cz, ext, false, 0.0));
                double a0 = mainAxis + (rng.nextDouble() - 0.5) * 0.6;
                double l = ext * 0.5;
                b.seg(v3(cx - Math.cos(a0) * l, 1.0, cz - Math.sin(a0) * l), v3(cx + Math.cos(a0) * l, maxY * 0.9, cz + Math.sin(a0) * l), pal.line, 0.22, 0.9);
            } else {
                // 걸은 길 주축과 나란한, 장면 뒤쪽의 세로 평면 윤곽(세 변). 샌드백처럼 좌대에서 시작
                double back = mainAxis + Math.PI / 2 * (rng.nextBoolean() ? 1 : -1);
                double dist = ext * 0.42;
                double px = cx + Math.cos(back) * dist, pz = cz + Math.sin(back) * dist;
                double hw = ext * 0.26, hh = maxY * 0.7 + 6;
                double ux = Math.cos(mainAxis), uz = Math.sin(mainAxis);
                b.group(new Group("plane", px, hh / 2, pz, hw + hh / 2, false, 0.0));
                double[] p0 = v3(px - ux * hw, 0.0, pz - uz * hw), p1 = v3(px - ux * hw, hh, pz - uz * hw);
                double[] p2 = v3(px + ux * hw, hh, pz + uz * hw), p3 = v3(px + ux * hw, 0.0, pz + uz * hw);
                b.seg(p0, p1, third, 0.2, 0.95);
                b.seg(p1, p2, third, 0.2, 0.95);
                b.seg(p2, p3, third, 0.2, 0.95);
            }
        }

        // 7-2) 템포 막대(인포그래픽): 걸은 길 옆 좌대 위에 1분쯤마다 그때의 분당 걸음을 막대로 세운다(멈춤 = 낮은 판).
        //      카메라가 가까이 오면 박자에 맞춰 물결치며 템포 색으로 물든다(ArtMotion). 쉴 때의 색은 중성색에 템포 색을 35%만
        if (inp.tempo != null) {
            double[] tp = inp.tempo;
            int nb = clampI(roundToInt(inp.durationSec / 60), 12, 48);
            int sideB = rng.nextBoolean() ? 1 : -1;
            for (int j = 0; j < nb; j++) {
                double u0 = (double) j / nb, u1 = (j + 1.0) / nb, um = (u0 + u1) / 2;
                double sum = 0.0;
                int cnt = 0;
                for (int k = (int) (u0 * (n - 1)); k <= Math.min(n - 1, (int) (u1 * (n - 1))); k++) { sum += tp[k]; cnt++; }
                double cad = sum / Math.max(1, cnt);
                double[] p = curve.getPoint(um);
                double[] a = curve.getPoint(Math.min(1.0, um + 0.006)), c = curve.getPoint(Math.max(0.0, um - 0.006));
                double hl = Math.hypot(a[0] - c[0], a[2] - c[2]);
                double tx = hl > 1e-6 ? (a[0] - c[0]) / hl : 1.0, tz = hl > 1e-6 ? (a[2] - c[2]) / hl : 0.0;
                double bx = p[0] - tz * 3.4 * sideB, bz = p[2] + tx * 3.4 * sideB;
                double norm = tempoNorm(cad);
                double hgt = cad < 1 ? 0.35 : 0.9 + 8.5 * norm;
                double half = 0.55;
                b.group(new Group("bar", bx, hgt / 2, bz, Math.max(hgt / 2, half), false, 0.0).withPivotY(0.0).withIndex(j).withValue(cad).withTint(true));
                b.box(new Obb(v3(bx, hgt / 2, bz), new double[][]{v3(tx, 0.0, tz), v3(0.0, 1.0, 0.0), v3(-tz, 0.0, tx)}, v3(half, hgt / 2, half)),
                    mixOk(pal.solid, tempoColor(pal, norm), 0.35));
                placed.add(new double[]{bx, hgt / 2, bz, Math.max(1.0, hgt / 2)});
            }
        }

        // 7-3) 캔버스를 채우는 조각들: 빈 곳을 고르게 채우되 서로 거리를 두고, 크기는 큰 것 몇·작은 것 여럿, 바닥에 놓인 것과 떠 있는 것을 섞는다.
        //  공, 덩어리·계단 판(말레비치), 기둥(콜로네이드), 피라미드, 열린 사각 틀(샌드백·르윗), 아치(반원), 핀 숲(게고)
        //  작품마다 조각 수(12~33)·종류 비율·크기·떠 있는 비율을 새로 뽑는다
        double[][] axes0 = {v3(1.0, 0.0, 0.0), v3(0.0, 1.0, 0.0), v3(0.0, 0.0, 1.0)};
        int fillTarget = 12 + rng.nextInt(22);
        String[] typeNames = {"sphere", "block", "column", "pyramid", "frame", "arc", "plates", "pins"};
        double[] typeW = new double[typeNames.length];
        for (int i = 0; i < typeW.length; i++) typeW[i] = -Math.log(1 - rng.nextDouble() * 0.999);
        double tws = 0.0;
        for (double x : typeW) tws += x;
        for (int i = 0; i < typeW.length; i++) typeW[i] = typeW[i] / tws;
        double sizeScale = 0.7 + 0.7 * rng.nextDouble();
        double floatP = 0.3 + 0.5 * rng.nextDouble();
        double span = ext * 0.62;
        int made = 0, tries = 0, pinsMade = 0, fi = 0;
        while (made < fillTarget && tries++ < 600) {
            double px = cx + (rng.nextDouble() * 2 - 1) * span, pz = cz + (rng.nextDouble() * 2 - 1) * span;
            double r0 = rng.nextDouble();
            double sz = (1.4 + 4.6 * (r0 * r0)) * sizeScale;
            double tR = rng.nextDouble();
            int ti = 0;
            while (ti < typeW.length - 1 && tR > typeW[ti]) { tR -= typeW[ti]; ti++; }
            String type = typeNames[ti];
            if (type.equals("pins") && pinsMade >= 2) type = "sphere";
            boolean floating = (type.equals("sphere") || type.equals("block") || type.equals("frame") || type.equals("plates")) && rng.nextDouble() < floatP;
            int col = pickCol(rng, pal, hero, second, third);
            boolean neutral = col == pal.solid;
            int lineCol = neutral ? pal.line : col;
            fi++;
            switch (type) {
                case "sphere": {
                    double r = sz * 0.6;
                    double y = floating ? r + 3 + rng.nextDouble() * maxY * 0.8 : r;
                    double[] p = v3(px, y, pz);
                    if (!wk.free(p, r)) continue;
                    b.group(new Group("sphere", px, y, pz, r, true, 0.6).withIndex(fi).withTint(neutral));
                    b.dot(p, r, col);
                    placed.add(new double[]{px, y, pz, r});
                    break;
                }
                case "block": {
                    double hx = sz * (0.5 + 0.5 * rng.nextDouble()), hy = sz * (0.25 + 0.6 * rng.nextDouble()), hz = sz * (0.35 + 0.5 * rng.nextDouble());
                    double r = Math.sqrt(hx * hx + hy * hy + hz * hz);
                    double y = floating ? r + 3 + rng.nextDouble() * maxY * 0.8 : hy;
                    double[] p = v3(px, y, pz);
                    if (floating ? !wk.free(p, r) : !wk.columnFree(p, r, y + hy)) continue;
                    double yaw = rng.nextDouble() * Math.PI;
                    double roll = floating ? (rng.nextDouble() - 0.5) * 1.2 : 0.0;
                    Obb o = tilted(p, yaw, roll, v3(hx, hy, hz));
                    b.group(new Group("block", px, y, pz, r, true, 1.2).withBox(o).withIndex(fi).withTint(neutral));
                    b.box(o, col, neutral ? Integer.valueOf(pal.line) : null, 0.06, 1, 0.5);
                    placed.add(new double[]{px, y, pz, r});
                    break;
                }
                case "column": {
                    double rr = 0.5 + sz * 0.25, hgt = 4 + rng.nextDouble() * Math.min(30.0, maxY * 0.7);
                    double[] p = v3(px, hgt / 2, pz);
                    if (!wk.columnFree(p, rr + 0.5, hgt)) continue;
                    b.group(new Group("column", px, hgt / 2, pz, Math.max(rr, hgt / 2), true, 1.0)
                        .withBox(new Obb(p, axes0, v3(rr, hgt / 2, rr))).withPivotY(0.0).withIndex(fi).withTint(neutral));
                    b.prism(px, pz, rr, 0.0, hgt, 14, col);
                    placed.add(new double[]{px, hgt / 2, pz, Math.max(rr + 0.5, hgt / 2)});
                    break;
                }
                case "pyramid": {
                    double half = sz * 0.75, hgt = sz * 1.6;
                    double[] p = v3(px, hgt / 2, pz);
                    if (!wk.columnFree(p, half * 1.45, hgt)) continue;
                    b.group(new Group("block", px, hgt / 2, pz, Math.max(half * 1.4, hgt / 2), true, 0.8)
                        .withBox(new Obb(p, axes0, v3(half * 1.4, hgt / 2, half * 1.4))).withPivotY(0.0).withIndex(fi).withTint(neutral));
                    b.pyramid(px, pz, half, hgt, rng.nextDouble() * Math.PI / 2, col);
                    placed.add(new double[]{px, hgt / 2, pz, Math.max(half * 1.45, hgt / 2)});
                    break;
                }
                case "frame": {
                    double half = sz * (0.9 + 0.7 * rng.nextDouble());
                    double y = floating ? half + 2 + rng.nextDouble() * maxY * 0.6 : half;
                    double[] p = v3(px, y, pz);
                    if (!wk.free(p, half * 0.8)) continue;
                    double yaw = rng.nextDouble() * Math.PI, ux = Math.cos(yaw), uz = Math.sin(yaw);
                    b.group(new Group("frame", px, y, pz, half * 1.42, false, 0.0).withIndex(fi).withTint(true));
                    List<double[]> q = Arrays.asList(v3(px - ux * half, y - half, pz - uz * half), v3(px + ux * half, y - half, pz + uz * half),
                        v3(px + ux * half, y + half, pz + uz * half), v3(px - ux * half, y + half, pz - uz * half));
                    b.polyline(q, lineCol, 0.2, 0.95, true);
                    placed.add(new double[]{px, y, pz, half});
                    break;
                }
                case "arc": {
                    double r = sz * (1.0 + 0.6 * rng.nextDouble());
                    double[] p = v3(px, r / 2, pz);
                    if (!wk.columnFree(p, r, r)) continue;
                    double yaw = rng.nextDouble() * Math.PI, ux = Math.cos(yaw), uz = Math.sin(yaw);
                    b.group(new Group("frame", px, r / 2, pz, r, false, 0.0).withIndex(fi).withTint(true).withPivotY(0.0));
                    List<double[]> q = new ArrayList<>();
                    for (int k = 0; k < 33; k++) { double a = Math.PI * k / 32; q.add(v3(px + ux * Math.cos(a) * r, Math.sin(a) * r, pz + uz * Math.cos(a) * r)); }
                    b.polyline(q, lineCol, 0.24, 0.95, false);
                    placed.add(new double[]{px, r / 2, pz, r});
                    break;
                }
                case "plates": {
                    int nP = 3 + rng.nextInt(3);
                    double w0 = sz * 0.9, step = 0.9 + rng.nextDouble() * 0.8;
                    double baseY = floating ? 3 + rng.nextDouble() * maxY * 0.6 : 0.25;
                    double yaw = rng.nextDouble() * Math.PI, dx = Math.cos(yaw), dz = Math.sin(yaw);
                    double r = w0 + nP * 0.8;
                    double[] p = v3(px, baseY + nP * step / 2, pz);
                    if (!wk.free(p, r)) continue;
                    b.group(new Group("block", p[0], p[1], p[2], r, true, 1.0)
                        .withBox(new Obb(p, axes0, v3(r, nP * step / 2 + 0.3, r))).withIndex(fi).withTint(neutral));
                    for (int q = 0; q < nP; q++) {
                        Obb o = tilted(v3(px + dx * q * w0 * 0.45, baseY + q * step, pz + dz * q * w0 * 0.45), yaw, 0.0,
                            v3(w0 * (1 - q * 0.12), 0.18, w0 * 0.6 * (1 - q * 0.1)));
                        b.box(o, q % 2 == 0 ? col : pal.solid, q % 2 == 0 && !neutral ? null : Integer.valueOf(pal.line), 0.05, 1, 0.45);
                    }
                    placed.add(new double[]{p[0], p[1], p[2], r});
                    break;
                }
                default: {
                    // 핀 숲: k×k 가는 막대, 높이는 물결 모양(가까이 오면 박에 맞춰 물결친다)
                    int k = 3 + rng.nextInt(3);
                    double gap = 1.3;
                    double half = (k - 1) * gap / 2 + 0.5;
                    double[] p = v3(px, 3.0, pz);
                    if (!wk.columnFree(p, half * 1.42, 6.0)) continue;
                    pinsMade++;
                    double yaw = rng.nextDouble() * Math.PI, ux = Math.cos(yaw), uz = Math.sin(yaw);
                    double ph = rng.nextDouble() * 6;
                    for (int i = 0; i < k; i++) for (int j = 0; j < k; j++) {
                        double oi = (i - (k - 1) / 2.0) * gap, oj = (j - (k - 1) / 2.0) * gap;
                        double x = px + ux * oi - uz * oj, z = pz + uz * oi + ux * oj;
                        double hgt = 1.2 + 2.8 * (0.5 + 0.5 * Math.sin(i * 0.9 + j * 0.6 + ph));
                        b.group(new Group("pin", x, hgt / 2, z, hgt / 2, false, 0.0).withPivotY(0.0).withIndex(i + j).withTint(true));
                        b.seg(v3(x, 0.0, z), v3(x, hgt, z), lineCol, 0.14, 0.95);
                        b.dot(v3(x, hgt, z), 0.28, neutral ? hero : col);
                    }
                    placed.add(new double[]{px, 2.0, pz, half * 1.42});
                    break;
                }
            }
            made++;
        }

        // 7-4) 바닥 캔버스의 그림: 좌대 윗면에 납작한 색면을 칠한다.
        //  말레비치처럼 큰 직사각 + 원 + 부채꼴 띠 + 작은 색면들 + 삼각형 + 가는 줄무늬 묶음 + 검은 막대 + 작은 빨간 사각.
        //  위에서 내려다보면 한 장의 추상화가 되고, 걸은 길의 평면도·그림자·원판이 그 위에 겹친다
        floorPainting(b, rng, pal, cx, cz, ext, mainAxis, hero, second, third);

        // 8) 좌대: 작품과 그 그림자가 다 올라가는 얇은 받침(윗면 y = 0). 작품을 '놓인 물체'로 보이게 한다
        List<double[]> foot = new ArrayList<>(Arrays.asList(v));
        int nsAll = b.sp.n / 6;
        for (int i = 0; i < nsAll; i++) for (int e = 0; e <= 1; e++) foot.add(v3(b.sp.a[i * 6 + e * 3], b.sp.a[i * 6 + e * 3 + 1], b.sp.a[i * 6 + e * 3 + 2]));
        for (Group gr : b.groups) if (gr.occluder) foot.add(v3(gr.cx, gr.cy, gr.cz));
        for (int k = 0; k < b.dcp.n / 2; k++) foot.add(v3(b.dcp.a[k * 2], 0.0, b.dcp.a[k * 2 + 1]));
        for (int k = 0; k < b.dp.n / 3; k++) foot.add(v3(b.dp.a[k * 3], b.dp.a[k * 3 + 1], b.dp.a[k * 3 + 2]));
        double fx0 = 1e9, fx1 = -1e9, fz0 = 1e9, fz1 = -1e9;
        double[] sh = new double[2];
        for (double[] p : foot) {
            fx0 = Math.min(fx0, p[0]); fx1 = Math.max(fx1, p[0]); fz0 = Math.min(fz0, p[2]); fz1 = Math.max(fz1, p[2]);
            floorShadow(p[0], p[1], p[2], sh, 0);
            fx0 = Math.min(fx0, sh[0]); fx1 = Math.max(fx1, sh[0]); fz0 = Math.min(fz0, sh[1]); fz1 = Math.max(fz1, sh[1]);
        }
        double margin = 6.0;
        fx0 -= margin; fx1 += margin; fz0 -= margin; fz1 += margin;
        double plinthH = 3.0;
        b.group(new Group("plinth", (fx0 + fx1) / 2, -plinthH / 2, (fz0 + fz1) / 2, Math.hypot(fx1 - fx0, fz1 - fz0) / 2, false, 0.0));
        {
            // 윗면은 잘게 나눈다(멀고 가까운 곳의 대기 원근이 고르게, 카메라 바로 앞에서 잘려도 구멍이 작게)
            double[] up = v3(0.0, 1.0, 0.0);
            int gx = 12, gz = 12;
            for (int i = 0; i < gx; i++) for (int j = 0; j < gz; j++) {
                double x0 = fx0 + (fx1 - fx0) * i / gx, x1 = fx0 + (fx1 - fx0) * (i + 1) / gx;
                double z0 = fz0 + (fz1 - fz0) * j / gz, z1 = fz0 + (fz1 - fz0) * (j + 1) / gz;
                b.tri(v3(x0, 0.0, z0), v3(x1, 0.0, z0), v3(x1, 0.0, z1), up, up, pal.plinth, 2);
                b.tri(v3(x0, 0.0, z0), v3(x1, 0.0, z1), v3(x0, 0.0, z1), up, up, pal.plinth, 2);
            }
            // 옆면 넷 + 밑면
            double[][] nrms = {v3(1.0, 0.0, 0.0), v3(-1.0, 0.0, 0.0), v3(0.0, 0.0, 1.0), v3(0.0, 0.0, -1.0), v3(0.0, -1.0, 0.0)};
            double[][][] quads = {
                {v3(fx1, 0.0, fz0), v3(fx1, 0.0, fz1), v3(fx1, -plinthH, fz1), v3(fx1, -plinthH, fz0)},
                {v3(fx0, 0.0, fz1), v3(fx0, 0.0, fz0), v3(fx0, -plinthH, fz0), v3(fx0, -plinthH, fz1)},
                {v3(fx1, 0.0, fz1), v3(fx0, 0.0, fz1), v3(fx0, -plinthH, fz1), v3(fx1, -plinthH, fz1)},
                {v3(fx0, 0.0, fz0), v3(fx1, 0.0, fz0), v3(fx1, -plinthH, fz0), v3(fx0, -plinthH, fz0)},
                {v3(fx0, -plinthH, fz0), v3(fx1, -plinthH, fz0), v3(fx1, -plinthH, fz1), v3(fx0, -plinthH, fz1)}};
            for (int s = 0; s < 5; s++) {
                double[][] q = quads[s];
                b.tri(q[0], q[1], q[2], nrms[s], nrms[s], pal.plinth, 2);
                b.tri(q[0], q[2], q[3], nrms[s], nrms[s], pal.plinth, 2);
            }
        }

        // 8-2) 엄청 긴 직선 하나: 좌대의 대각선을 따라 작품 전체를 가로질러, 좌대 모서리 밖 낮은 곳에서
        //      가장 높은 곳보다 더 위까지 비스듬히 솟는 굵은 선(리시츠키의 축). 좌대를 정한 뒤에 넣어 좌대가 커지지 않게 한다
        double[] longA, longE;
        {
            double diag = Math.atan2(fz1 - fz0, fx1 - fx0) * (rng.nextBoolean() ? 1 : -1) + (rng.nextDouble() - 0.5) * 0.35;
            double len = Math.hypot(fx1 - fx0, fz1 - fz0) * 1.12;
            double mx = (fx0 + fx1) / 2 + (rng.nextDouble() - 0.5) * (fx1 - fx0) * 0.15;
            double mz = (fz0 + fz1) / 2 + (rng.nextDouble() - 0.5) * (fz1 - fz0) * 0.15;
            longA = v3(mx - Math.cos(diag) * len / 2, 0.8, mz - Math.sin(diag) * len / 2);
            longE = v3(mx + Math.cos(diag) * len / 2, maxY * 1.12 + 4, mz + Math.sin(diag) * len / 2);
            b.group(new Group("longline", mx, longE[1] / 2, mz, len / 2, false, 0.0));
            b.seg(longA, longE, pal.line, 0.5, 1.0);
        }

        // 화면 맞추기용 점들(전체 모습): 걸음 경로, 선(줄여서), 덩어리, 좌대 모서리, 긴 직선의 두 끝
        List<double[]> cloud = new ArrayList<>(Arrays.asList(v));
        cloud.add(longA);
        cloud.add(longE);
        int ns = b.sp.n / 6;
        int stepS = Math.max(1, ns / 1500);
        for (int i = 0; i < ns; i += stepS) for (int e = 0; e <= 1; e++) cloud.add(v3(b.sp.a[i * 6 + e * 3], b.sp.a[i * 6 + e * 3 + 1], b.sp.a[i * 6 + e * 3 + 2]));
        for (Group gr : b.groups) if (gr.occluder) for (int k = 0; k < 6; k++) {
            double[] d = k < 2 ? v3(k == 0 ? 1.0 : -1.0, 0.0, 0.0) : k < 4 ? v3(0.0, k == 2 ? 1.0 : -1.0, 0.0) : v3(0.0, 0.0, k == 4 ? 1.0 : -1.0);
            cloud.add(v3(gr.cx + d[0] * gr.r, Math.max(0.0, gr.cy + d[1] * gr.r), gr.cz + d[2] * gr.r));
        }
        for (double x : new double[]{fx0, fx1}) for (double z : new double[]{fz0, fz1}) for (double y : new double[]{0.0, -plinthH}) cloud.add(v3(x, y, z));
        double bx0 = 1e9, bx1 = -1e9, by0 = 1e9, by1 = -1e9, bz0 = 1e9, bz1 = -1e9;
        for (double[] p : cloud) {
            bx0 = Math.min(bx0, p[0]); bx1 = Math.max(bx1, p[0]); by0 = Math.min(by0, p[1]); by1 = Math.max(by1, p[1]);
            bz0 = Math.min(bz0, p[2]); bz1 = Math.max(bz1, p[2]);
        }

        // 그림자(좌대 윗면): 좌대 말고 모든 삼각형, 좌대에 붙은 선(평면도)은 빼고
        int nt = b.tg.n;
        double[] tp = b.tp.a;
        double[] triFloor = new double[nt * 6];
        for (int t = 0; t < nt; t++) {
            if (b.tm.a[t] == 2) { for (int k = 0; k < 6; k++) triFloor[t * 6 + k] = Double.NaN; continue; }
            for (int q = 0; q < 3; q++) floorShadow(tp[t * 9 + q * 3], tp[t * 9 + q * 3 + 1], tp[t * 9 + q * 3 + 2], triFloor, t * 6 + q * 2);
        }
        boolean[] segCast = new boolean[ns];
        for (int s = 0; s < ns; s++) segCast[s] = Math.max(b.sp.a[s * 6 + 1], b.sp.a[s * 6 + 4]) > 0.6;
        byte[] triMat = new byte[b.tm.n];
        for (int i = 0; i < triMat.length; i++) triMat[i] = (byte) b.tm.a[i];

        return new Scene(pal, curve, v, b.groups,
            b.tp.done(), b.tn.done(), b.tc.done(), b.tl.done(), triMat, b.tpr.done(), b.tg.done(), triFloor,
            b.sp.done(), b.sr.done(), b.sw.done(), b.sa.done(), b.sg.done(), segCast,
            b.dp.done(), b.dr.done(), b.dc.done(), b.dg.done(),
            cloud.toArray(new double[0][]), v3((bx0 + bx1) / 2, (by0 + by1) / 2, (bz0 + bz1) / 2), mainAxis,
            inp.tempo, inp.clock, labels, inp.durationSec, inp.distanceM, b.dcp.done(), b.dcc.done());
    }

    private static int pickCol(Random rng, Palette pal, int hero, int second, int third) {
        double x = rng.nextDouble();
        if (x < 0.32) return pal.solid;
        if (x < 0.5) return pal.line;
        if (x < 0.62) return hero;
        if (x < 0.81) return second;
        return third;
    }

    /** 바닥 캔버스 그림(7-4) */
    private static void floorPainting(Builder b, Random rng, Palette pal, double cx, double cz, double ext, double mainAxis, int hero, int second, int third) {
        double base0 = mainAxis + (rng.nextBoolean() ? Math.PI / 4 : -Math.PI / 5) + (rng.nextDouble() - 0.5) * 0.4;
        // 큰 직사각(바탕 색면)
        { double x = cx + jit(rng, ext, 0.12), z = cz + jit(rng, ext, 0.12), w = ext * (0.25 + 0.12 * rng.nextDouble()), h = ext * (0.08 + 0.06 * rng.nextDouble());
            rect(b, x, z, w, h, base0, tone(pal, second, 0.5)); }
        // 원
        double ca = rng.nextDouble() * 2 * Math.PI;
        { double x = cx + Math.cos(ca) * ext * 0.24, z = cz + Math.sin(ca) * ext * 0.24, r = ext * (0.1 + 0.07 * rng.nextDouble());
            List<double[]> pts = new ArrayList<>();
            for (int k = 0; k < 48; k++) { double a = 2 * Math.PI * k / 48; pts.add(new double[]{x + Math.cos(a) * r, z + Math.sin(a) * r}); }
            b.decalPoly(pts, tone(pal, third, 0.8)); }
        // 부채꼴 띠(원호)
        {
            double ax = cx + jit(rng, ext, 0.3), az = cz + jit(rng, ext, 0.3);
            double r0 = ext * (0.12 + 0.08 * rng.nextDouble()), r1 = r0 + ext * 0.025;
            double a0 = rng.nextDouble() * 2 * Math.PI, sweep = Math.PI * (0.5 + 0.4 * rng.nextDouble());
            int nA = 24;
            for (int k = 0; k < nA; k++) {
                double t0 = a0 + sweep * k / nA, t1 = a0 + sweep * (k + 1) / nA;
                double[] p0 = {ax + Math.cos(t0) * r0, az + Math.sin(t0) * r0}, p1 = {ax + Math.cos(t0) * r1, az + Math.sin(t0) * r1};
                double[] p2 = {ax + Math.cos(t1) * r1, az + Math.sin(t1) * r1}, p3 = {ax + Math.cos(t1) * r0, az + Math.sin(t1) * r0};
                b.decalPoly(Arrays.asList(p0, p1, p2, p3), tone(pal, pal.line, 0.75));
            }
        }
        // 작은 색면들
        int nSmall = 3 + rng.nextInt(3);
        for (int k = 0; k < nSmall; k++) {
            int c = k % 4 == 0 ? tone(pal, hero, 0.55) : k % 4 == 1 ? tone(pal, pal.line, 0.3) : k % 4 == 2 ? tone(pal, second, 0.85) : tone(pal, third, 0.6);
            double x = cx + jit(rng, ext, 0.42), z = cz + jit(rng, ext, 0.42), w = ext * (0.03 + 0.07 * rng.nextDouble()), h = ext * (0.015 + 0.04 * rng.nextDouble());
            rect(b, x, z, w, h, base0 + (rng.nextDouble() - 0.5) * 1.6, c);
        }
        // 삼각형
        {
            double tx = cx + jit(rng, ext, 0.35), tz = cz + jit(rng, ext, 0.35), r = ext * (0.06 + 0.05 * rng.nextDouble()), ta = rng.nextDouble() * 2 * Math.PI;
            List<double[]> pts = new ArrayList<>();
            for (int k = 0; k < 3; k++) pts.add(new double[]{tx + Math.cos(ta + k * 2 * Math.PI / 3) * r, tz + Math.sin(ta + k * 2 * Math.PI / 3) * r});
            b.decalPoly(pts, tone(pal, hero, 0.75));
        }
        // 가는 줄무늬 묶음
        {
            double sx = cx + jit(rng, ext, 0.3), sz = cz + jit(rng, ext, 0.3), ang = base0 + Math.PI / 2;
            int nS = 5 + rng.nextInt(4);
            double len = ext * (0.1 + 0.08 * rng.nextDouble());
            for (int k = 0; k < nS; k++) {
                double o = (k - (nS - 1) / 2.0) * ext * 0.022;
                rect(b, sx - Math.sin(ang) * o, sz + Math.cos(ang) * o, len, ext * 0.004, ang, tone(pal, pal.line, 0.55));
            }
        }
        // 검은 막대(가장 위에)와 작은 빨간 사각
        { double x = cx + jit(rng, ext, 0.1), z = cz + jit(rng, ext, 0.1), w = ext * (0.22 + 0.08 * rng.nextDouble()), a = base0 + 0.6 + rng.nextDouble() * 0.5;
            rect(b, x, z, w, ext * 0.012, a, tone(pal, pal.line, 0.92)); }
        { double x = cx + jit(rng, ext, 0.3), z = cz + jit(rng, ext, 0.3), a = base0 + rng.nextDouble();
            rect(b, x, z, ext * 0.035, ext * 0.035, a, hero); }
    }

    private static double jit(Random rng, double ext, double k) { return (rng.nextDouble() * 2 - 1) * ext * k; }

    private static int tone(Palette pal, int c, double k) { return mixOk(pal.plinth, c, k); }

    private static void rect(Builder b, double x, double z, double w, double h, double ang, int col) {
        double ca = Math.cos(ang), sa = Math.sin(ang);
        double[][] q = {{-w, -h}, {w, -h}, {w, h}, {-w, h}};
        List<double[]> pts = new ArrayList<>();
        for (double[] p : q) pts.add(new double[]{x + p[0] * ca - p[1] * sa, z + p[0] * sa + p[1] * ca});
        b.decalPoly(pts, col);
    }
}
