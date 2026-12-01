package com.walkrawing.engine

import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 2-3 작곡 공통이 파이썬과 같은지: 진행 고르기·스타일·곡 구성·시작 방식·마디 계획(단계·템포·섹션)·마디별 코드.
 * 기준값: golden/skeleton_synthetic_total.json(저장소), app/build/golden_local/skeleton_*.json(실제 기록, 이 PC에만),
 * golden/voicing.json(화음 구성음·보이싱).
 * 입력(구간 표·하루 요약)은 파이썬 값을 그대로 넣어 뼈대만 따로 비교한다.
 */
class EngineSkeletonTest {
    private fun res(name: String) = File(javaClass.classLoader!!.getResource("golden/$name")!!.toURI())
    private fun ints(a: JSONArray?) = if (a == null) null else List(a.length()) { a.getInt(it) }
    private fun strs(a: JSONArray?) = if (a == null) null else List(a.length()) { a.getString(it) }

    fun segRowsOf(a: JSONArray) = List(a.length()) { i ->
        val o = a.getJSONObject(i)
        SegRow(o.getInt("seg"), o.getString("kind"), o.getDouble("start"), o.getDouble("end"), o.getDouble("duration"), o.getInt("steps"),
            if (o.isNull("cadence")) null else o.getDouble("cadence"), o.getDouble("amp"), o.getDouble("energy"), o.getDouble("dist_m"),
            o.getDouble("stop_ratio"), o.getDouble("stride"))
    }

    fun dayOf(o: JSONObject): Day {
        val m = o.getJSONObject("mood")
        return Day(o.getDouble("duration_sec"), o.getInt("steps"), o.getDouble("mean_cadence"), o.getDouble("energy"), o.getDouble("variability"),
            o.getDouble("variability_raw"), o.getDouble("curviness"), o.getDouble("curviness_deg_per_m"), o.getDouble("stop_ratio"),
            o.getDouble("total_dist_m"), if (o.isNull("start_hour")) null else o.getInt("start_hour"),
            Theory.MOODS.associateWith { m.getDouble(it) })
    }

    private fun check(g: JSONObject) {
        val name = g.getString("label")
        val seg = segRowsOf(g.getJSONArray("segments"))
        val d = dayOf(g.getJSONObject("day"))
        val seed = Theory.seedFromDay(d)
        assertEquals("$name 시드", g.getLong("seed"), seed)
        val (prog, top3) = Theory.chooseProgression(d.mood, seed)
        assertEquals("$name 진행 후보", strs(g.getJSONArray("top3")), top3)
        assertEquals("$name 진행", g.getString("prog"), prog.name)
        val style = Structure.pickStyle(d.variability)
        assertEquals("$name 스타일", g.getString("style"), style)
        val cases = g.getJSONArray("cases")
        for (ci in 0 until cases.length()) {
            val c = cases.getJSONObject(ci)
            val tag = "$name ${c.getString("genre")}/${c.getString("form")}/${c.optString("intro_mode", "auto")}"
            val sk = Structure.build(seg, d, prog, style, seed, c.getString("genre"), c.getString("form"), 1234,
                if (c.isNull("intro_mode")) null else c.getString("intro_mode"))
            assertEquals("$tag 구성", c.optString("form_key", ""), sk.formKey ?: "")
            assertEquals("$tag 시작 방식", c.optString("intro", ""), sk.intro ?: "")
            assertEquals("$tag 조", c.getInt("tonic"), sk.tonic)
            assertEquals("$tag 구간 마디", ints(c.getJSONArray("bars_per_segment")), sk.barsPerSeg)
            assertEquals("$tag 역할", strs(c.getJSONArray("roles")), sk.roles)
            val plan = c.getJSONArray("plan")
            assertEquals("$tag 마디 수", plan.length(), sk.plan.size)
            assertEquals("$tag 단계", c.getString("levels"), sk.plan.joinToString("") { it.level.toString() })
            for (i in 0 until plan.length()) {
                val w = plan.getJSONObject(i); val p = sk.plan[i]; val t = "$tag 마디 ${i + 1}"
                assertEquals("$t k", w.getInt("k"), p.k)
                assertEquals("$t 역할", w.getString("role"), p.role)
                assertEquals("$t 섹션", w.optString("section", ""), p.section ?: "")
                assertEquals("$t 섹션 안 순서", if (w.has("sec_j")) w.getInt("sec_j") else null, p.secJ)
                assertEquals("$t 섹션 길이", if (w.has("sec_n")) w.getInt("sec_n") else null, p.secN)
                assertEquals("$t 템포", w.getDouble("bpm"), p.bpm, 0.0)
                assertEquals("$t 転調", w.optBoolean("mod", false), p.mod)
                assertEquals("$t 대표 구간", if (w.has("pk")) w.getInt("pk") else null, p.pk)
                assertEquals("$t 시작", w.optString("opening", ""), p.opening ?: "")
                assertEquals("$t 울릴 트랙", strs(w.optJSONArray("only")), p.only)
                assertEquals("$t サビ 시작", w.optBoolean("sabi", false), p.sabi)
            }
            assertEquals("$tag 마디별 코드", strs(c.getJSONArray("bar_chords")), sk.barChords)
            val h = sk.harmony
            if (!c.isNull("chorus")) {
                val ch = c.getJSONArray("chorus")
                assertEquals("$tag 후렴 수", ch.length(), h!!.chorus.size)
                for (k in 0 until ch.length()) {
                    val o = ch.getJSONObject(k)
                    assertEquals("$tag 후렴 $k", "${o.getInt("bar")}/${o.getInt("bars")}/${strs(o.getJSONArray("variants"))}",
                        "${h.chorus[k].bar}/${h.chorus[k].bars}/${h.chorus[k].variants}")
                }
            }
            if (!c.isNull("marusa")) {
                val m = c.getJSONObject("marusa")
                assertEquals("$tag 마루사", m.getBoolean("used"), h!!.marusaUsed)
                if (m.getBoolean("used")) assertEquals("$tag 마루사 마디", m.getInt("bar"), h.marusaBar)
            }
            if (!c.isNull("intro_random")) {
                val ir = c.getJSONObject("intro_random")
                assertEquals("$tag 시작 진행", ir.getString("name"), h!!.intro!!.name)
                assertEquals("$tag 시작 진행 코드", strs(ir.getJSONArray("chords")), h.intro!!.chords)
            }
        }
        println("[$name] 진행 ${prog.name}, 스타일 $style, ${cases.length()}가지(장르·구성·시작 방식) 모두 같음")
    }

    @Test fun synthetic() = check(JSONObject(res("skeleton_synthetic_total.json").readText()))

    @Test fun realRecordings() {
        val files = File("build/golden_local").listFiles { f -> f.name.startsWith("skeleton_") }?.sortedBy { it.name } ?: emptyList()
        if (files.isEmpty()) { println("[실제 기록] 없음 → 건너뜀"); return }
        files.forEach { check(JSONObject(it.readText())) }
    }

    @Test fun voicing() {
        val g = JSONObject(res("voicing.json").readText())
        val ct = g.getJSONArray("chord_tones")
        for (i in 0 until ct.length()) {
            val o = ct.getJSONObject(i)
            val (r, iv) = Theory.chordTones(o.getString("rn"), o.getString("mode"), o.getString("ext"))
            val out = o.getJSONArray("out")
            assertEquals("chord_tones ${o.getString("rn")} ${o.getString("mode")} ${o.getString("ext")}", "${out.getInt(0)} ${ints(out.getJSONArray(1))}", "$r $iv")
        }
        val vc = g.getJSONArray("voice_chord")
        for (i in 0 until vc.length()) {
            val o = vc.getJSONObject(i)
            assertEquals("voice_chord #$i", ints(o.getJSONArray("out")),
                Theory.voiceChord(ints(o.getJSONArray("pcs"))!!, ints(o.optJSONArray("prev")), o.getInt("lo"), o.getInt("hi")))
        }
        val gv = g.getJSONArray("gtr_voicing")
        for (i in 0 until gv.length()) {
            val o = gv.getJSONObject(i)
            assertEquals("gtr_voicing #$i", ints(o.getJSONArray("out")),
                Theory.gtrVoicing(ints(o.getJSONArray("pcs"))!!, o.getDouble("top"), ints(o.optJSONArray("prev"))))
        }
        println("[보이싱] 화음 구성음 ${ct.length()}, 반주 ${vc.length()}, 기타 ${gv.length()} 모두 같음")
    }
}
