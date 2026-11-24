package com.walkrawing.engine

import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.abs

/**
 * MIDI 파일 쓰기: composer.py 끝부분(마디마다 템포가 바뀌는 템포 맵) + pretty_midi `PrettyMIDI.write` + mido 저장을
 * 그대로 따라 한다. 같은 음표면 파이썬과 바이트까지 같은 파일이 나온다.
 *  - 해상도 220틱/4분음표, 템포는 마디 시작마다(바뀔 때만) set_tempo, 박자 4/4
 *  - 음 시각 → 틱: 틱별 시각표에서 가장 가까운 틱(pretty_midi time_to_tick)
 *  - 트랙 0 = 템포·박자, 악기마다 트랙 하나(채널은 순서대로, 드럼은 9번), 노트 오프는 세기 0 노트 온
 *  - 같은 틱의 이벤트 순서와 running status(같은 상태 바이트 생략)도 같다
 */
object MidiWriter {
    const val RES = 220

    private class Ev(val tick: Int, val kind: Int, val key: Int, val bytes: ByteArray)
    // pretty_midi event_compare의 같은 틱 순서(트랙 이름은 사전에 없어 맨 앞에 남는다)
    private const val K_TEMPO = 1 shl 16
    private const val K_TS = 2 shl 16
    private const val K_PROGRAM = 6 shl 16
    private const val K_BEND = 7 shl 16
    private const val K_CC = 8 shl 16
    private const val K_NOTE = 10 shl 16

    fun write(song: Song, out: File) = out.writeBytes(bytes(song))

    /** lofi·jazz·pop: 마디마다 4/4, 템포가 바뀌는 마디에서만 새 tick scale(composer.py 끝부분) */
    fun bytes(song: Song): ByteArray {
        val scaleTicks = ArrayList<Int>(); val scales = ArrayList<Double>()
        var tick = 0; var last: Double? = null
        for ((_, bpm) in song.barStarts) {
            if (bpm != last) { scaleTicks += tick; scales += 60.0 / (bpm * RES); last = bpm }
            tick += 4 * RES
        }
        return bytes(song.insts, scaleTicks, scales, maxOf(tick + 16 * RES, scaleTicks.max()))
    }

    /** 다시 읽은 MIDI의 템포 맵(pretty_midi로 읽어 다시 쓰는 경우: render.py의 pop 묶음 나누기) */
    class TempoMap(val ticks: List<Int>, val scales: List<Double>, val maxTick: Int) {
        companion object {
            fun of(m: MidiFile) = TempoMap(m.tickScales.map { it.first }, m.tickScales.map { it.second }, m.maxTick)
        }
    }
    fun bytesWithMap(insts: List<Inst>, t: TempoMap): ByteArray = bytes(insts, t.ticks, t.scales, t.maxTick)

    /** 템포 하나(PrettyMIDI(initial_tempo=bpm) 그대로, 새 장르): 틱 시각표는 0틱 하나뿐이고 나머지는 늘려 계산 */
    fun bytesConstant(insts: List<Inst>, bpm: Double): ByteArray = bytes(insts, listOf(0), listOf(60.0 / (bpm * RES)), 0)

    private fun bytes(insts: List<Inst>, scaleTicks: List<Int>, scales: List<Double>, maxTick: Int): ByteArray {
        val t2t = DoubleArray(maxTick + 1)
        var lastEnd = 0.0
        for (i in 0 until scaleTicks.size - 1) {
            val s = scaleTicks[i]; val e = scaleTicks[i + 1]
            for (j in 0..(e - s)) t2t[s + j] = lastEnd + scales[i] * j
            lastEnd = t2t[e]
        }
        val sLast = scaleTicks.last()
        for (j in 0..(maxTick - sLast)) t2t[sLast + j] = lastEnd + scales.last() * j

        fun timeToTick(time: Double): Int {
            var lo = 0; var hi = t2t.size
            while (lo < hi) { val m = (lo + hi) ushr 1; if (t2t[m] < time) lo = m + 1 else hi = m }
            var tk = lo
            if (tk == t2t.size) {
                tk -= 1
                val x = tk + (time - t2t[tk]) / scales.last()
                return Math.rint(x).toInt()
            }
            return if (tk > 0 && abs(time - t2t[tk - 1]) < abs(time - t2t[tk])) tk - 1 else tk
        }

        val tracks = ArrayList<ByteArray>()
        // ---- 트랙 0: 박자 + 템포 ----
        val t0 = ArrayList<Ev>()
        t0 += Ev(0, K_TS, 0, byteArrayOf(0xFF.toByte(), 0x58, 4, 4, 2, 24, 8))
        for (i in scaleTicks.indices) {
            val tempo = (6e7 / (60.0 / (scales[i] * RES))).toInt()
            t0 += Ev(scaleTicks[i], K_TEMPO, 0, byteArrayOf(0xFF.toByte(), 0x51, 3, (tempo shr 16).toByte(), (tempo shr 8).toByte(), tempo.toByte()))
        }
        tracks += encode(sortEvents(t0))

        // ---- 악기 트랙 ----
        val channels = (0 until 16).filter { it != 9 }
        for ((n, inst) in insts.withIndex()) {
            val ch = if (inst.drum) 9 else channels[n % channels.size]
            val evs = ArrayList<Ev>()
            val name = inst.name.toByteArray(Charsets.ISO_8859_1)
            val head = byteArrayOf(0xFF.toByte(), 0x03) + vlq(name.size) + name
            evs +=Ev(0, K_PROGRAM, 0, byteArrayOf((0xC0 or ch).toByte(), inst.program.toByte()))
            for (nt in inst.notes) {
                evs += Ev(timeToTick(nt.start), K_NOTE, nt.pitch * 256 + nt.velocity, byteArrayOf((0x90 or ch).toByte(), nt.pitch.toByte(), nt.velocity.toByte()))
                evs += Ev(timeToTick(nt.end), K_NOTE, nt.pitch * 256, byteArrayOf((0x90 or ch).toByte(), nt.pitch.toByte(), 0))
            }
            for (b in inst.bends) {
                val v = b.pitch + 8192
                evs += Ev(timeToTick(b.time), K_BEND, b.pitch, byteArrayOf((0xE0 or ch).toByte(), (v and 0x7F).toByte(), (v shr 7).toByte()))
            }
            for (c in inst.controls)
                evs += Ev(timeToTick(c.time), K_CC, c.number * 256 + c.value, byteArrayOf((0xB0 or ch).toByte(), c.number.toByte(), c.value.toByte()))
            val sorted = sortEvents(evs).toMutableList()
            // 같은 틱·같은 음에서 노트 온 다음 노트 오프가 오면 바꿈(pretty_midi; 정렬 키상 실제로는 생기지 않음)
            val orig = sorted.toList()
            for (i in 0 until orig.size - 1) {
                val a = orig[i]; val b = orig[i + 1]
                if (a.tick == b.tick && a.kind == K_NOTE && b.kind == K_NOTE && a.bytes[1] == b.bytes[1] && a.bytes[2].toInt() != 0 && b.bytes[2].toInt() == 0) {
                    sorted[i] = b; sorted[i + 1] = a
                }
            }
            tracks += encode(listOf(Ev(0, 0, 0, head)) + sorted)
        }

        val out = ByteArrayOutputStream()
        out.write("MThd".toByteArray()); out.write(be32(6))
        out.write(byteArrayOf(0, 1, (tracks.size shr 8).toByte(), tracks.size.toByte(), (RES shr 8).toByte(), RES.toByte()))
        for (t in tracks) { out.write("MTrk".toByteArray()); out.write(be32(t.size)); out.write(t) }
        return out.toByteArray()
    }

    /** 틱 → 같은 틱이면 종류·값 순(안정 정렬) */
    private fun sortEvents(evs: List<Ev>) = evs.sortedWith(compareBy<Ev>({ it.tick }, { it.kind + it.key }))

    /** 절대 틱 → 델타 + running status, 끝에 end_of_track(마지막 이벤트 + 1틱) */
    private fun encode(evs: List<Ev>): ByteArray {
        val out = ByteArrayOutputStream()
        var prev = 0; var running = -1
        for (e in evs) {
            out.write(vlq(e.tick - prev)); prev = e.tick
            val st = e.bytes[0].toInt() and 0xFF
            if (st == 0xFF) { out.write(e.bytes); running = -1 }
            else {
                if (st == running) out.write(e.bytes, 1, e.bytes.size - 1) else out.write(e.bytes)
                running = if (st < 0xF0) st else -1
            }
        }
        out.write(vlq(1)); out.write(byteArrayOf(0xFF.toByte(), 0x2F, 0))
        return out.toByteArray()
    }

    private fun vlq(v0: Int): ByteArray {
        var v = v0
        val bytes = ArrayList<Byte>()
        bytes += (v and 0x7F).toByte()
        v = v ushr 7
        while (v > 0) { bytes += ((v and 0x7F) or 0x80).toByte(); v = v ushr 7 }
        return bytes.reversed().toByteArray()
    }

    private fun be32(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
}
