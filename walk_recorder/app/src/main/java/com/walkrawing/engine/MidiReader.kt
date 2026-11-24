package com.walkrawing.engine

/**
 * MIDI 파일 다시 읽기(pretty_midi.PrettyMIDI(path)와 같은 해석). pop 신스 단계(render.py)가 쓴 MIDI를 다시 읽어
 * 틱으로 반올림된 음 시각을 쓰기 때문에 같은 식으로 읽는다.
 *  - 템포: set_tempo의 tempo(마이크로초) → tick scale = 60 / ((6e7 / tempo) · 해상도)
 *  - 음: 노트 온(세기 > 0)을 열어 두고 같은 채널·음의 노트 오프(또는 세기 0 노트 온)에서 닫는다(시작 틱 = 끝 틱이면 안 닫음)
 */
class MidiFile(val resolution: Int, val insts: List<Inst>, val tickScales: List<Pair<Int, Double>>, private val t2t: DoubleArray) {
    val maxTick get() = t2t.size - 1
    /** get_tempo_changes()의 템포 목록(BPM) */
    val tempi get() = tickScales.map { 60.0 / (it.second * resolution) }
    /** get_end_time(): 음 끝·컨트롤·벤드 시각 중 가장 늦은 것 */
    val endTime: Double get() {
        var e = 0.0
        for (i in insts) {
            for (n in i.notes) e = maxOf(e, n.end)
            for (c in i.controls) e = maxOf(e, c.time)
            for (b in i.bends) e = maxOf(e, b.time)
        }
        for ((tk, _) in tickScales) e = maxOf(e, t2t[tk])
        return e
    }

    companion object {
        fun parse(d: ByteArray): MidiFile {
            fun u16(o: Int) = ((d[o].toInt() and 0xFF) shl 8) or (d[o + 1].toInt() and 0xFF)
            fun u32(o: Int) = (u16(o) shl 16) or u16(o + 2)
            require(String(d, 0, 4, Charsets.ISO_8859_1) == "MThd")
            val ntr = u16(10); val res = u16(12)
            class Ev(val tick: Int, val status: Int, val a: Int, val b: Int, val meta: Int = -1, val data: ByteArray? = null)
            val tracks = ArrayList<List<Ev>>()
            var off = 8 + u32(4)
            repeat(ntr) {
                require(String(d, off, 4, Charsets.ISO_8859_1) == "MTrk")
                val end = off + 8 + u32(off + 4)
                var p = off + 8; var tick = 0; var run = 0
                val evs = ArrayList<Ev>()
                fun vlq(): Int { var v = 0; while (true) { val c = d[p++].toInt() and 0xFF; v = (v shl 7) or (c and 0x7F); if (c and 0x80 == 0) return v } }
                while (p < end) {
                    tick += vlq()
                    var st = d[p].toInt() and 0xFF
                    if (st < 0x80) st = run else p++
                    when {
                        st == 0xFF -> { val t = d[p++].toInt() and 0xFF; val len = vlq(); evs += Ev(tick, st, 0, 0, t, d.copyOfRange(p, p + len)); p += len }
                        st == 0xF0 || st == 0xF7 -> { val len = vlq(); p += len }
                        else -> {
                            run = st
                            val hi = st and 0xF0
                            val a = d[p++].toInt() and 0xFF
                            val b = if (hi == 0xC0 || hi == 0xD0) 0 else d[p++].toInt() and 0xFF
                            evs += Ev(tick, st, a, b)
                        }
                    }
                }
                tracks += evs
                off = end
            }
            // 템포(첫 트랙의 set_tempo)
            val scales = ArrayList<Pair<Int, Double>>(); scales += 0 to 60.0 / (120.0 * res)
            for (e in tracks[0]) if (e.meta == 0x51) {
                val dd = e.data!!
                val tempo = ((dd[0].toInt() and 0xFF) shl 16) or ((dd[1].toInt() and 0xFF) shl 8) or (dd[2].toInt() and 0xFF)
                val sc = 60.0 / ((6e7 / tempo) * res)
                if (e.tick == 0) scales[0] = 0 to sc
                else if (sc != scales.last().second) scales += e.tick to sc
            }
            val maxTick = tracks.maxOf { t -> t.maxOfOrNull { it.tick } ?: 0 } + 1
            val mt = maxOf(maxTick, scales.maxOf { it.first })
            val t2t = DoubleArray(mt + 1)
            var lastEnd = 0.0
            for (i in 0 until scales.size - 1) {
                val (s, sc) = scales[i]; val e = scales[i + 1].first
                for (j in 0..(e - s)) t2t[s + j] = lastEnd + sc * j
                lastEnd = t2t[e]
            }
            val (sl, scl) = scales.last()
            for (j in 0..(mt - sl)) t2t[sl + j] = lastEnd + scl * j
            // 악기: 트랙마다(이 앱이 쓰는 MIDI는 트랙 하나 = 악기 하나)
            val insts = ArrayList<Inst>()
            for (t in tracks) {
                var name = ""; var program = 0; var ch = -1
                val open = HashMap<Int, ArrayList<Pair<Int, Int>>>()
                val notes = ArrayList<Note>(); val ccs = ArrayList<Control>(); val bends = ArrayList<Bend>()
                for (e in t) {
                    if (e.meta == 0x03) name = String(e.data!!, Charsets.ISO_8859_1)
                    if (e.meta >= 0) continue
                    val hi = e.status and 0xF0
                    ch = e.status and 0x0F
                    when {
                        hi == 0xC0 -> program = e.a
                        hi == 0x90 && e.b > 0 -> open.getOrPut(e.a) { ArrayList() } += e.tick to e.b
                        hi == 0x80 || (hi == 0x90 && e.b == 0) -> {
                            val lst = open[e.a] ?: continue
                            val keep = ArrayList<Pair<Int, Int>>()
                            for ((stk, vel) in lst) { if (stk != e.tick) notes += Note(e.a, vel, t2t[stk], t2t[e.tick]) else keep += stk to vel }
                            open[e.a] = keep
                        }
                        hi == 0xB0 -> ccs += Control(e.a, e.b, t2t[e.tick])
                        hi == 0xE0 -> bends += Bend(((e.b shl 7) or e.a) - 8192, t2t[e.tick])
                    }
                }
                if (ch < 0) continue
                insts += Inst(name, program, ch == 9).also { it.notes += notes; it.controls += ccs; it.bends += bends }
            }
            return MidiFile(res, insts, scales, t2t)
        }
    }
}
