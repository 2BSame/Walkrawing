package com.walkrawing.engine

import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * 기록 읽기: walkmusic/data_io.py(load_recording · parse_time · load_xyz · load_location · align_times).
 * Sensor Logger · 걸음 기록 앱 zip(또는 폴더)에서 센서 CSV를 이름으로 찾아 읽고, 센서들의 시각을 같은 기준(초)으로 맞춘다.
 */

/** CSV 하나: 열 이름(앞뒤 공백 제거) → 숫자 열(못 읽는 칸은 NaN) */
class Table(val columns: List<String>, val data: List<DoubleArray>) {
    val rows: Int get() = data.firstOrNull()?.size ?: 0
    /** 후보 이름 중 있는 열(대소문자 무시) */
    fun find(vararg cands: String): DoubleArray? {
        val lower = columns.mapIndexed { i, c -> c.trim().lowercase() to i }.toMap()
        for (c in cands) lower[c.lowercase()]?.let { return data[it] }
        return null
    }

    companion object {
        fun parse(text: String): Table {
            val lines = text.split('\n').map { it.trimEnd('\r') }.filter { it.isNotEmpty() }
            val header = splitCsv(lines.first())
            val cols = List(header.size) { DoubleArray(lines.size - 1) }
            for (r in 1 until lines.size) {
                val cells = splitCsv(lines[r])
                for (c in header.indices) cols[c][r - 1] = num(cells.getOrNull(c))
            }
            return Table(header.map { it.trim() }, cols)
        }

        private fun num(s: String?): Double {
            val t = s?.trim() ?: return Double.NaN
            if (t.isEmpty()) return Double.NaN
            // 정수(나노초 시각 등)는 Long으로 읽은 뒤 바꾼다(pandas int64 → float64와 같은 반올림)
            t.toLongOrNull()?.let { return it.toDouble() }
            return t.toDoubleOrNull() ?: Double.NaN
        }

        private fun splitCsv(line: String): List<String> {
            if ('"' !in line) return line.split(',')
            val out = ArrayList<String>(); val sb = StringBuilder(); var q = false
            for (ch in line) when {
                ch == '"' -> q = !q
                ch == ',' && !q -> { out += sb.toString(); sb.clear() }
                else -> sb.append(ch)
            }
            out += sb.toString()
            return out
        }
    }
}

/** 시간 열을 붙인 센서 표 하나(시각 t는 align 뒤에 채워진다) */
class Frame(val tAbs: DoubleArray?, val tRel: DoubleArray?, val cols: Map<String, DoubleArray>) {
    var t: DoubleArray = DoubleArray(0)
    val n get() = (tAbs ?: tRel)!!.size
    operator fun get(k: String): DoubleArray = cols.getValue(k)
    fun has(k: String) = k in cols
}

object RecordingReader {
    private val SENSOR_FILES = mapOf(
        "acc" to listOf("TotalAcceleration", "Accelerometer", "AccelerometerUncalibrated"),
        "grav" to listOf("Gravity"),
        "loc" to listOf("Location", "LocationGps"),
        "ped" to listOf("Pedometer"),
    )

    class Loaded(val label: String, val acc: Frame, val grav: Frame?, val loc: Frame?, val ped: Frame?, val files: Map<String, String>)

    /** zip 파일·폴더·zip 내용(바이트) 모두 받는다 */
    fun load(file: File): Loaded =
        if (file.isDirectory) loadFrom(file.nameWithoutExtension, file.walkTopDown().filter { it.isFile && it.name.endsWith(".csv", true) }
            .associate { it.path to { it.readText() } })
        else load(file.nameWithoutExtension, file.inputStream())

    fun load(label: String, zip: InputStream): Loaded {
        val texts = LinkedHashMap<String, String>()
        ZipInputStream(zip).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (!e.isDirectory && e.name.endsWith(".csv", true)) texts[e.name] = z.readBytes().toString(Charsets.UTF_8)
            }
        }
        return loadFrom(label, texts.mapValues { (_, v) -> { v } })
    }

    private fun loadFrom(label: String, files: Map<String, () -> String>): Loaded {
        // 같은 이름이 여럿이면 경로가 짧은 것(맨 위)
        val byStem = LinkedHashMap<String, String>()
        for (n in files.keys.sortedBy { it.length }) {
            val stem = n.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.').lowercase()
            byStem.putIfAbsent(stem, n)
        }
        fun find(kind: String) = SENSOR_FILES.getValue(kind).firstNotNullOfOrNull { byStem[it.lowercase()] }
        fun read(name: String) = Table.parse(files.getValue(name)())
        val accName = find("acc") ?: error("가속도 CSV를 찾지 못했습니다: ${files.keys}")
        val acc = xyz(read(accName), "가속도")
        val grav = find("grav")?.let { xyz(read(it), "중력") }
        val loc = find("loc")?.let { location(read(it)) }
        val ped = find("ped")?.let { n ->
            runCatching {
                val raw = read(n)
                val s = raw.find("steps", "stepcount") ?: return@runCatching null
                if (raw.rows == 0) null else { val (a, r) = parseTime(raw); Frame(a, r, mapOf("steps" to s)) }
            }.getOrNull()
        }
        val used = listOf("acc" to accName, "grav" to find("grav"), "loc" to find("loc"), "ped" to find("ped"))
            .filter { it.second != null }.associate { it.first to it.second!!.substringAfterLast('/') }
        return Loaded(label, acc, grav, loc, ped, used)
    }

    /** parse_time: (epoch 초 또는 null, 기록 시작 기준 초 또는 null) */
    fun parseTime(df: Table): Pair<DoubleArray?, DoubleArray?> {
        var tAbs: DoubleArray? = null
        var tRel: DoubleArray? = df.find("seconds_elapsed", "elapsed", "time_s")?.copyOf()
        val tc = df.find("time", "timestamp")
        if (tc != null) {
            val finite = tc.filter { it.isFinite() }
            val m = if (finite.isNotEmpty()) finite.maxOf { kotlin.math.abs(it) } else 0.0
            val scale = when { m > 1e17 -> 1e9; m > 1e14 -> 1e6; m > 1e11 -> 1e3; else -> 1.0 }
            val t = if (scale == 1.0) tc.copyOf() else DoubleArray(tc.size) { tc[it] / scale }
            val med = Signal.median(t.filter { !it.isNaN() }.toDoubleArray())
            if (med > 1e9 && med < 4e9) tAbs = t
            else if (tRel == null) { val mn = t.filter { !it.isNaN() }.min(); tRel = DoubleArray(t.size) { t[it] - mn } }
        }
        require(tAbs != null || tRel != null) { "시간 열을 찾지 못했습니다: ${df.columns}" }
        return tAbs to tRel
    }

    private fun xyz(df: Table, what: String): Frame {
        val x = df.find("x", "accelerometerx", "ax", "gravityx")
        val y = df.find("y", "accelerometery", "ay", "gravityy")
        val z = df.find("z", "accelerometerz", "az", "gravityz")
        require(x != null && y != null && z != null) { "$what x,y,z 열을 못 찾음: ${df.columns}" }
        val (a, r) = parseTime(df)
        val keep = (0 until df.rows).filter { !x[it].isNaN() && !y[it].isNaN() && !z[it].isNaN() }   // dropna(x,y,z)
        fun pick(v: DoubleArray?) = v?.let { s -> DoubleArray(keep.size) { s[keep[it]] } }
        return Frame(pick(a), pick(r), mapOf("x" to pick(x)!!, "y" to pick(y)!!, "z" to pick(z)!!))
    }

    private fun location(df: Table): Frame {
        val lat = df.find("latitude", "lat"); val lon = df.find("longitude", "lon", "lng")
        require(lat != null && lon != null) { "위도/경도 열을 못 찾음: ${df.columns}" }
        val (a, r) = parseTime(df)
        val n = df.rows
        return Frame(a, r, mapOf("lat" to lat, "lon" to lon,
            "acc" to (df.find("horizontalAccuracy", "accuracy", "horizontal_accuracy") ?: DoubleArray(n) { Double.NaN }),
            "gps_speed" to (df.find("speed") ?: DoubleArray(n) { Double.NaN })))
    }

    /**
     * align_times: 1순위 epoch 시각(첫 번째 = 가속도 시작이 0초), 2순위 seconds_elapsed.
     * 각 표는 t가 NaN인 행을 빼고 t 순서로 정렬, 같은 t는 첫 행만 남긴다. 반환: (정리된 표들, 기준 epoch 초 또는 null)
     */
    fun align(frames: List<Frame>): Pair<List<Frame>, Double?> {
        val origin: Double?
        val ts: List<DoubleArray>
        if (frames.all { f -> f.tAbs?.any { !it.isNaN() } == true }) {
            origin = frames[0].tAbs!!.filter { !it.isNaN() }.min()
            ts = frames.map { f -> DoubleArray(f.n) { f.tAbs!![it] - origin } }
        } else if (frames.all { f -> f.tRel?.any { !it.isNaN() } == true }) {
            origin = null
            ts = frames.map { it.tRel!! }
        } else {
            origin = null
            ts = frames.map { f ->
                val src = if (f.tAbs?.any { !it.isNaN() } == true) f.tAbs else f.tRel!!
                val mn = src.filter { !it.isNaN() }.min()
                DoubleArray(src.size) { src[it] - mn }
            }
        }
        val out = frames.mapIndexed { i, f ->
            val t = ts[i]
            val idx = (0 until f.n).filter { !t[it].isNaN() }.sortedBy { t[it] }      // 정렬(같은 값은 원래 순서)
            val uniq = ArrayList<Int>()
            for (k in idx) if (uniq.isEmpty() || t[k] != t[uniq.last()]) uniq += k
            fun pick(v: DoubleArray?) = v?.let { s -> DoubleArray(uniq.size) { s[uniq[it]] } }
            Frame(pick(f.tAbs), pick(f.tRel), f.cols.mapValues { pick(it.value)!! }).also { g -> g.t = DoubleArray(uniq.size) { t[uniq[it]] } }
        }
        return out to origin
    }
}
