package com.walkrawing.engine;

import java.io.File;

/**
 * 폰에서 소리 내기: FluidSynth 2.6.2(PC와 같은 버전)와 LAME 3.100(MP3)을 부른다. C 쪽은 app/src/main/cpp.
 * 안드로이드에서만 쓸 수 있다(PC의 JVM 단위 테스트에서는 라이브러리가 없다).
 */
public final class NativeAudio {
    private NativeAudio() {}

    private static volatile boolean loaded = false;

    public static void load() {
        if (!loaded) synchronized (NativeAudio.class) {
            if (!loaded) { System.loadLibrary("walkrawing_audio"); loaded = true; }
        }
    }

    /** PC `fluidsynth -ni -q -g gain -r rate -O s16 -T wav [-o synth.reverb.*] -F wav sf mid`와 같다. 0이면 성공 */
    private static native int renderMidi(String sf, String mid, String wav, double gain, double rate, double[] reverb);

    /** 16비트 PCM(채널 섞어 담음) → MP3 파일(고정 비트레이트). 0이면 성공 */
    private static native int mp3Encode(short[] pcm, int rate, int channels, int kbps, int quality, String out);

    private static native short[] decodeOgg(String path, int[] info);

    /** Ogg 파일을 읽은 결과: 16비트 PCM(채널 섞어 담음), 채널 수, 샘플레이트 */
    public static final class Ogg {
        public final short[] pcm;
        public final int channels, rate;
        Ogg(short[] pcm, int channels, int rate) { this.pcm = pcm; this.channels = channels; this.rate = rate; }
    }

    public static Ogg readOgg(File f) {
        load();
        int[] info = new int[2];
        short[] pcm = decodeOgg(f.getAbsolutePath(), info);
        if (pcm == null) throw new IllegalStateException("Ogg를 읽지 못함: " + f.getName());
        return new Ogg(pcm, info[0], info[1]);
    }

    public static void render(File soundfont, File midi, File wav) { render(soundfont, midi, wav, 0.6, 44100, null); }

    public static void render(File soundfont, File midi, File wav, double[] reverb) { render(soundfont, midi, wav, 0.6, 44100, reverb); }

    /** reverb = (room-size, level, width, damp) 또는 null(기본 리버브) */
    public static void render(File soundfont, File midi, File wav, double gain, int rate, double[] reverb) {
        load();
        int rc = renderMidi(soundfont.getAbsolutePath(), midi.getAbsolutePath(), wav.getAbsolutePath(), gain, rate, reverb);
        if (rc != 0 || !wav.isFile()) throw new IllegalStateException("FluidSynth 연주 실패(" + rc + ")");
    }

    public static void writeMp3(short[] pcm, File out) { writeMp3(pcm, out, 44100, 2, 192, 2); }

    /** PC의 lameenc(192kbps, 품질 2)와 같은 설정 */
    public static void writeMp3(short[] pcm, File out, int rate, int channels, int kbps, int quality) {
        load();
        int rc = mp3Encode(pcm, rate, channels, kbps, quality, out.getAbsolutePath());
        if (rc != 0) throw new IllegalStateException("MP3 저장 실패(" + rc + ")");
    }
}
