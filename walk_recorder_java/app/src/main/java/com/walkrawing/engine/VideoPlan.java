package com.walkrawing.engine;

import java.nio.ByteBuffer;

/**
 * 영상 만들기의 계산 부분(안드로이드 없이 JVM에서 시험한다): 프레임 수·진행도·소리 나눔, 화면 글자, ARGB → YUV420 변환.
 * 소리(곡)가 영상 길이를 정한다: 영상 길이 = 곡 길이, 따라가기 카메라가 걸음 경로 전체를 그 시간에 지난다.
 */
public final class VideoPlan {
    private VideoPlan() {}

    public static final int AUDIO_RATE = 44100;

    public static final class Plan {
        private final int fps, frames;
        private final double seconds;
        public Plan(int fps, int frames, double seconds) { this.fps = fps; this.frames = frames; this.seconds = seconds; }
        public int getFps() { return fps; }
        public int getFrames() { return frames; }
        public double getSeconds() { return seconds; }
    }

    /** 곡 표본 수(채널당)와 fps로 프레임 수. 마지막 프레임까지 소리가 다 들어가게 올림 */
    public static Plan plan(int samplesPerChannel, int fps) {
        double sec = (double) samplesPerChannel / AUDIO_RATE;
        return new Plan(fps, Math.max(2, (int) Math.ceil(sec * fps)), sec);
    }

    /** i번째 프레임의 경로 진행도(0~1): 첫 프레임 0, 마지막 프레임 1 */
    public static double progress(int i, int frames) { return frames > 1 ? (double) i / (frames - 1) : 0.0; }

    public static long ptsUs(int i, int fps) { return i * 1_000_000L / fps; }

    /** i번째 프레임을 넣을 때까지 인코더에 넣어 둘 소리 표본 수(채널당). 마지막 프레임에서는 전부 */
    public static int audioUpTo(int i, int frames, int fps, int total) {
        return i >= frames - 1 ? total : (int) Math.min((long) total, (i + 1) * (long) AUDIO_RATE / fps);
    }

    /** 화면 왼쪽 위 글자: "419 m · 5분 48초" */
    public static String info(double distanceM, double durationSec) {
        int mm = (int) (durationSec / 60);
        int ss = (int) Math.round(durationSec % 60);
        return Math.round(distanceM) + " m · " + mm + "분 " + String.format("%02d", ss) + "초";
    }

    /** 평면 하나: 안드로이드 Image의 plane처럼 (버퍼, 줄 간격, 화소 간격) */
    public static final class Plane {
        private final ByteBuffer buf;
        private final int rowStride, pixelStride;
        public Plane(ByteBuffer buf, int rowStride, int pixelStride) { this.buf = buf; this.rowStride = rowStride; this.pixelStride = pixelStride; }
        public ByteBuffer getBuf() { return buf; }
        public int getRowStride() { return rowStride; }
        public int getPixelStride() { return pixelStride; }
    }

    /**
     * ARGB(w*h) → YUV420(BT.601, 제한 범위). planar I420이면 화소 간격 1, semi-planar NV12이면 U·V가 같은 버퍼에서 2칸 간격.
     */
    public static void argbToYuv(int[] argb, int w, int h, Plane y, Plane u, Plane v) {
        for (int j = 0; j < h; j++) for (int i = 0; i < w; i++) {
            int c = argb[j * w + i];
            int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
            y.buf.put(j * y.rowStride + i * y.pixelStride, (byte) (((66 * r + 129 * g + 25 * b + 128) >> 8) + 16));
        }
        for (int j = 0; j < h / 2; j++) for (int i = 0; i < w / 2; i++) {
            int r = 0, g = 0, b = 0;
            for (int dy = 0; dy <= 1; dy++) for (int dx = 0; dx <= 1; dx++) {
                int c = argb[(2 * j + dy) * w + 2 * i + dx];
                r += (c >> 16) & 0xFF; g += (c >> 8) & 0xFF; b += c & 0xFF;
            }
            r = (r + 2) >> 2; g = (g + 2) >> 2; b = (b + 2) >> 2;
            u.buf.put(j * u.rowStride + i * u.pixelStride, (byte) (((-38 * r - 74 * g + 112 * b + 128) >> 8) + 128));
            v.buf.put(j * v.rowStride + i * v.pixelStride, (byte) (((112 * r - 94 * g - 18 * b + 128) >> 8) + 128));
        }
    }
}
