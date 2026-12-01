package com.walkrawing.engine;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import kotlin.Pair;

/**
 * MIDI 파일 다시 읽기(pretty_midi.PrettyMIDI(path)와 같은 해석). pop 신스 단계(render.py)가 쓴 MIDI를 다시 읽어
 * 틱으로 반올림된 음 시각을 쓰기 때문에 같은 식으로 읽는다.
 *  - 템포: set_tempo의 tempo(마이크로초) → tick scale = 60 / ((6e7 / tempo) · 해상도)
 *  - 음: 노트 온(세기 > 0)을 열어 두고 같은 채널·음의 노트 오프(또는 세기 0 노트 온)에서 닫는다(시작 틱 = 끝 틱이면 안 닫음)
 */
public final class MidiFile {
    private final int resolution;
    private final List<Inst> insts;
    private final List<Pair<Integer, Double>> tickScales;   // (틱, 틱당 초) — 작곡 엔진(Kotlin)의 MidiWriter.TempoMap이 읽는다
    private final double[] t2t;

    public MidiFile(int resolution, List<Inst> insts, List<Pair<Integer, Double>> tickScales, double[] t2t) {
        this.resolution = resolution; this.insts = insts; this.tickScales = tickScales; this.t2t = t2t;
    }

    public int getResolution() { return resolution; }
    public List<Inst> getInsts() { return insts; }
    public List<Pair<Integer, Double>> getTickScales() { return tickScales; }
    public int getMaxTick() { return t2t.length - 1; }

    /** get_tempo_changes()의 템포 목록(BPM) */
    public List<Double> getTempi() {
        List<Double> out = new ArrayList<>();
        for (Pair<Integer, Double> p : tickScales) out.add(60.0 / (p.getSecond() * resolution));
        return out;
    }

    /** get_end_time(): 음 끝·컨트롤·벤드 시각 중 가장 늦은 것 */
    public double getEndTime() {
        double e = 0.0;
        for (Inst i : insts) {
            for (Note n : i.getNotes()) e = Math.max(e, n.getEnd());
            for (Control c : i.getControls()) e = Math.max(e, c.getTime());
            for (Bend b : i.getBends()) e = Math.max(e, b.getTime());
        }
        for (Pair<Integer, Double> p : tickScales) e = Math.max(e, t2t[p.getFirst()]);
        return e;
    }

    // ------------------------------------------------------------ 읽기
    private static final class Ev {
        final int tick, status, a, b, meta;
        final byte[] data;
        Ev(int tick, int status, int a, int b, int meta, byte[] data) {
            this.tick = tick; this.status = status; this.a = a; this.b = b; this.meta = meta; this.data = data;
        }
    }

    /** 바이트를 앞에서부터 읽는 자리 */
    private static final class Reader {
        final byte[] d;
        int p;
        Reader(byte[] d, int p) { this.d = d; this.p = p; }
        int u8() { return d[p++] & 0xFF; }
        int vlq() { int v = 0; while (true) { int c = d[p++] & 0xFF; v = (v << 7) | (c & 0x7F); if ((c & 0x80) == 0) return v; } }
    }

    private static int u16(byte[] d, int o) { return ((d[o] & 0xFF) << 8) | (d[o + 1] & 0xFF); }

    private static int u32(byte[] d, int o) { return (u16(d, o) << 16) | u16(d, o + 2); }

    public static MidiFile parse(byte[] d) {
        if (!new String(d, 0, 4, StandardCharsets.ISO_8859_1).equals("MThd")) throw new IllegalArgumentException("MThd 없음");
        int ntr = u16(d, 10), res = u16(d, 12);
        List<List<Ev>> tracks = new ArrayList<>();
        int off = 8 + u32(d, 4);
        for (int tr = 0; tr < ntr; tr++) {
            if (!new String(d, off, 4, StandardCharsets.ISO_8859_1).equals("MTrk")) throw new IllegalArgumentException("MTrk 없음");
            int end = off + 8 + u32(d, off + 4);
            Reader r = new Reader(d, off + 8);
            int tick = 0, run = 0;
            List<Ev> evs = new ArrayList<>();
            while (r.p < end) {
                tick += r.vlq();
                int st = d[r.p] & 0xFF;
                if (st < 0x80) st = run; else r.p++;
                if (st == 0xFF) {
                    int t = r.u8(), len = r.vlq();
                    evs.add(new Ev(tick, st, 0, 0, t, Arrays.copyOfRange(d, r.p, r.p + len)));
                    r.p += len;
                } else if (st == 0xF0 || st == 0xF7) {
                    int len = r.vlq();
                    r.p += len;
                } else {
                    run = st;
                    int hi = st & 0xF0;
                    int a = r.u8();
                    int b = (hi == 0xC0 || hi == 0xD0) ? 0 : r.u8();
                    evs.add(new Ev(tick, st, a, b, -1, null));
                }
            }
            tracks.add(evs);
            off = end;
        }
        // 템포(첫 트랙의 set_tempo)
        List<Pair<Integer, Double>> scales = new ArrayList<>();
        scales.add(new Pair<>(0, 60.0 / (120.0 * res)));
        for (Ev e : tracks.get(0)) if (e.meta == 0x51) {
            byte[] dd = e.data;
            int tempo = ((dd[0] & 0xFF) << 16) | ((dd[1] & 0xFF) << 8) | (dd[2] & 0xFF);
            double sc = 60.0 / ((6e7 / tempo) * res);
            if (e.tick == 0) scales.set(0, new Pair<>(0, sc));
            else if (sc != scales.get(scales.size() - 1).getSecond()) scales.add(new Pair<>(e.tick, sc));
        }
        int maxTick = Integer.MIN_VALUE;
        for (List<Ev> t : tracks) {
            int m = 0;
            if (!t.isEmpty()) { m = Integer.MIN_VALUE; for (Ev e : t) m = Math.max(m, e.tick); }
            maxTick = Math.max(maxTick, m);
        }
        maxTick += 1;
        int mt = maxTick;
        for (Pair<Integer, Double> p : scales) mt = Math.max(mt, p.getFirst());
        double[] t2t = new double[mt + 1];
        double lastEnd = 0.0;
        for (int i = 0; i < scales.size() - 1; i++) {
            int s = scales.get(i).getFirst(), e = scales.get(i + 1).getFirst();
            double sc = scales.get(i).getSecond();
            for (int j = 0; j <= e - s; j++) t2t[s + j] = lastEnd + sc * j;
            lastEnd = t2t[e];
        }
        int sl = scales.get(scales.size() - 1).getFirst();
        double scl = scales.get(scales.size() - 1).getSecond();
        for (int j = 0; j <= mt - sl; j++) t2t[sl + j] = lastEnd + scl * j;
        // 악기: 트랙마다(이 앱이 쓰는 MIDI는 트랙 하나 = 악기 하나)
        List<Inst> insts = new ArrayList<>();
        for (List<Ev> t : tracks) {
            String name = "";
            int program = 0, ch = -1;
            Map<Integer, List<int[]>> open = new HashMap<>();          // 음 → {시작 틱, 세기}
            List<Note> notes = new ArrayList<>();
            List<Control> ccs = new ArrayList<>();
            List<Bend> bends = new ArrayList<>();
            for (Ev e : t) {
                if (e.meta == 0x03) name = new String(e.data, StandardCharsets.ISO_8859_1);
                if (e.meta >= 0) continue;
                int hi = e.status & 0xF0;
                ch = e.status & 0x0F;
                if (hi == 0xC0) program = e.a;
                else if (hi == 0x90 && e.b > 0) open.computeIfAbsent(e.a, k -> new ArrayList<>()).add(new int[]{e.tick, e.b});
                else if (hi == 0x80 || (hi == 0x90 && e.b == 0)) {
                    List<int[]> lst = open.get(e.a);
                    if (lst == null) continue;
                    List<int[]> keep = new ArrayList<>();
                    for (int[] sv : lst) {
                        if (sv[0] != e.tick) notes.add(new Note(e.a, sv[1], t2t[sv[0]], t2t[e.tick]));
                        else keep.add(sv);
                    }
                    open.put(e.a, keep);
                } else if (hi == 0xB0) ccs.add(new Control(e.a, e.b, t2t[e.tick]));
                else if (hi == 0xE0) bends.add(new Bend(((e.b << 7) | e.a) - 8192, t2t[e.tick]));
            }
            if (ch < 0) continue;
            Inst inst = new Inst(name, program, ch == 9);
            inst.getNotes().addAll(notes);
            inst.getControls().addAll(ccs);
            inst.getBends().addAll(bends);
            insts.add(inst);
        }
        return new MidiFile(res, insts, scales, t2t);
    }
}
