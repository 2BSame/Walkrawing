package com.walkrawing.engine;

import java.util.ArrayList;
import java.util.List;

/**
 * lofi · jazz · pop 소리 마무리(walkmusic/render.py render_audio): FluidSynth 연주 → (pop) 베이스 덕킹 + 신스 합성
 * → (lofi) 테이프 질감 → -1dBFS. 새 장르는 NgMix.render. 결과는 MP3로 쓸 16비트 PCM(채널 섞어 담음).
 */
public final class Mixdown {
    private Mixdown() {}

    private static final int SR = Dsp.SR;
    private static final double POP_DUCK = 0.35, POP_DUCK_RELEASE = 0.09;

    /** 장르별 리버브 {room-size, level} */
    private static double[] reverbOf(String genre) {
        switch (genre) {
            case "lofi": return new double[]{0.55, 0.55};
            case "jazz": return new double[]{0.4, 0.4};
            case "pop": return new double[]{0.5, 0.5};
            default: throw new IllegalArgumentException("리버브가 없는 장르: " + genre);
        }
    }

    public static Stereo lofiPost(Stereo a0) { return lofiPost(a0, 0); }

    /** 로파이 테이프 질감: 고음 깎기(4.2kHz), 저음 정리, 살짝 찌그러뜨리기, 바이닐 잡음(rng 시드 0) */
    public static Stereo lofiPost(Stereo a0, long seed) {
        NpRandom rng = new NpRandom(seed);
        Stereo a = a0.copy().scale(0.75 / Math.max(a0.peak(), 1e-9));
        Dsp.sosfiltInPlace(Dsp.butter(2, "low", 4200.0), a.l);
        Dsp.sosfiltInPlace(Dsp.butter(2, "low", 4200.0), a.r);
        Dsp.sosfiltInPlace(Dsp.butter(1, "high", 60.0), a.l);
        Dsp.sosfiltInPlace(Dsp.butter(1, "high", 60.0), a.r);
        Dsp.tanhNorm(a, 1.8);
        int n = a.getSize();
        double[] hiss = Dsp.band(Dsp.normalArray(rng, n, 0.0, 0.012), 400.0, 3500.0);
        int k = (int) ((double) n / SR * 7);
        int[] pos = new int[k];
        for (int i = 0; i < k; i++) pos[i] = (int) rng.integers(0L, (long) n);
        int[] sgn = new int[k];
        for (int i = 0; i < k; i++) sgn[i] = rng.integers(2) == 0 ? -1 : 1;
        double[] amp = new double[k];
        for (int i = 0; i < k; i++) amp[i] = rng.uniform(0.02, 0.09);
        double[] crackle = new double[n];
        for (int i = 0; i < k; i++) crackle[pos[i]] = sgn[i] * amp[i];
        double[] cr = Dsp.band(crackle, 1200.0, 6000.0);
        for (int i = 0; i < n; i++) {
            double add = hiss[i] + cr[i];
            a.l[i] = (float) (a.l[i] + add);
            a.r[i] = (float) (a.r[i] + add);
        }
        return a;
    }

    /** lofi · jazz · pop: MIDI(MidiWriter.bytes) → 마무리한 소리(-1dBFS 정규화 전) */
    public static Stereo renderClassic(String genre, byte[] midiBytes, NgMix.Fluid fluid) {
        double[] rv = reverbOf(genre);
        double[] reverb = {rv[0], rv[1], 0.8, 0.4};
        if (!genre.equals("pop")) {
            Stereo a = fluid.render(midiBytes, reverb);
            return genre.equals("lofi") ? lofiPost(a) : a;
        }
        // pop: 신스 트랙(pad·lead·air·gapfill)과 베이스를 빼고 FluidSynth, 베이스는 따로 연주해 킥에 맞춰 누름
        MidiFile full = MidiFile.parse(midiBytes);
        List<Inst> fsInsts = new ArrayList<>(), bassInsts = new ArrayList<>();
        for (Inst i : full.getInsts()) {
            if (!PopSynth.NAMES.contains(i.getName()) && !i.getName().equals("bass")) fsInsts.add(i);
            if (i.getName().equals("bass")) bassInsts.add(i);
        }
        MidiWriter.TempoMap tempo = tempoMap(midiBytes);
        // 처음부터 신스 단계가 쓸 길이(MIDI 끝 + 4초)로 늘려 두어, PopSynth.mix가 사본 없이 이 배열에 바로 섞게 한다(폰 메모리)
        int want = (int) ((full.getEndTime() + 4.0) * SR);
        Stereo a = fluid.render(MidiWriter.INSTANCE.bytesWithMap(fsInsts, tempo), reverb);
        if (a.getSize() < want) a = a.resized(want);
        if (!bassInsts.isEmpty()) {
            Stereo bs = fluid.render(MidiWriter.INSTANCE.bytesWithMap(bassInsts, tempo), reverb);
            List<Double> kicks = new ArrayList<>();
            for (Inst i : full.getInsts()) if (i.getDrum())
                for (Note nt : i.getNotes()) if (nt.getPitch() == 35 || nt.getPitch() == 36) kicks.add(nt.getStart());
            float[] env = PopSynth.duckEnv(kicks, bs.getSize(), POP_DUCK, POP_DUCK_RELEASE);
            for (int i = 0; i < bs.getSize(); i++) { bs.l[i] *= env[i]; bs.r[i] *= env[i]; }
            if (bs.getSize() > a.getSize()) a = a.resized(bs.getSize());
            a.add(bs);
        }
        Stereo mixed = PopSynth.mix(full, a);
        mixed.scale(1 / Math.max(mixed.peak(), 1e-9));
        Dsp.tanhNorm(mixed, 1.3);
        return mixed;
    }

    private static MidiWriter.TempoMap tempoMap(byte[] midi) { return MidiWriter.TempoMap.Companion.of(MidiFile.parse(midi)); }

    public static short[] toPcm16(Stereo x) { return toPcm16(x, false); }

    /** -1dBFS(0.89)로 맞춘 16비트 PCM, 채널 섞어 담음(render.py 끝부분, 버림 변환) */
    public static short[] toPcm16(Stereo x, boolean alreadyNormalized) {
        double peak = x.peak();
        double g = alreadyNormalized ? 32767.0 : (peak > 0 ? 0.89 * 32767 / peak : 0.0);
        int n = x.getSize();
        short[] out = new short[n * 2];
        for (int i = 0; i < n; i++) {
            out[2 * i] = (short) (int) clamp(x.l[i] * g, -32768.0, 32767.0);
            out[2 * i + 1] = (short) (int) clamp(x.r[i] * g, -32768.0, 32767.0);
        }
        return out;
    }

    private static double clamp(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }
}
