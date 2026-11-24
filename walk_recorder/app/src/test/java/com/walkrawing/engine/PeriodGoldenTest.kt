package com.walkrawing.engine

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** Period(주·월 묶기)가 period_music/periods.py와 같은 구간·요약·시드를 내는지. 기준값은 tools/make_period_golden.py */
class PeriodGoldenTest {
    private val g = JSONObject(javaClass.classLoader!!.getResource("golden/period.json")!!.readText())

    private fun dbl(o: JSONObject, k: String) = o.getDouble(k)
    private fun day(o: JSONObject): Day {
        val m = o.getJSONObject("mood")
        return Day(dbl(o, "duration_sec"), o.getInt("steps"), dbl(o, "mean_cadence"), dbl(o, "energy"), dbl(o, "variability"),
            dbl(o, "variability_raw"), dbl(o, "curviness"), 0.0, dbl(o, "stop_ratio"), dbl(o, "total_dist_m"),
            if (o.isNull("start_hour")) null else o.getInt("start_hour"),
            m.keys().asSequence().associateWith { m.getDouble(it) })
    }
    private fun seg(o: JSONObject) = SegRow(o.getInt("seg"), o.getString("kind"), dbl(o, "start"), dbl(o, "end"), dbl(o, "duration"),
        o.getInt("steps"), if (o.isNull("cadence")) null else dbl(o, "cadence"), dbl(o, "amp"), dbl(o, "energy"),
        dbl(o, "dist_m"), dbl(o, "stop_ratio"), dbl(o, "stride"))

    private val records: List<Period.Record> = g.getJSONArray("records").let { a ->
        List(a.length()) { i ->
            val r = a.getJSONObject(i)
            val segs = r.getJSONArray("segments"); val amps = r.getJSONArray("amps")
            Period.Record(r.getString("label"), r.getString("start"), if (r.isNull("start_hour")) null else r.getInt("start_hour"),
                if (r.isNull("day")) null else day(r.getJSONObject("day")),
                List(segs.length()) { seg(segs.getJSONObject(it)) },
                List(amps.length()) { k -> amps.getJSONArray(k).let { x -> List(x.length()) { x.getDouble(it) } } })
        }
    }

    private fun check(exp: JSONObject, u: Period.PeriodUnit, path: String) {
        assertEquals("$path id", exp.getString("id"), u.id)
        assertEquals("$path title", exp.getString("title"), u.title)
        assertEquals("$path walked", exp.getBoolean("walked"), u.walked)
        assertEquals("$path seed", exp.getLong("seed"), Period.unitSeed(u))
        val d = exp.getJSONObject("day")
        assertEquals("$path steps", d.getInt("steps"), u.day.steps)
        for ((k, v) in listOf("duration_sec" to u.day.durationSec, "mean_cadence" to u.day.meanCadence, "energy" to u.day.energy,
            "variability" to u.day.variability, "curviness" to u.day.curviness, "stop_ratio" to u.day.stopRatio,
            "total_dist_m" to u.day.totalDistM)) assertEquals("$path $k", d.getDouble(k), v, 1e-9)
        val m = d.getJSONObject("mood")
        for (k in m.keys()) assertEquals("$path mood $k", m.getDouble(k), u.day.mood.getValue(k), 1e-9)
        val rows = exp.getJSONArray("rows")
        assertEquals("$path rows", rows.length(), u.rows.size)
        for (i in 0 until rows.length()) {
            val e = seg(rows.getJSONObject(i)); val a = u.rows[i]
            assertEquals("$path row $i", e, a)
        }
        val amps = exp.getJSONArray("amps")
        assertEquals("$path amps", amps.length(), u.amps.size)
        for (i in 0 until amps.length()) {
            val e = amps.getJSONArray(i)
            assertEquals("$path amps $i size", e.length(), u.amps[i].size)
            for (k in 0 until e.length()) assertEquals(e.getDouble(k), u.amps[i][k], 1e-9)
        }
        val ch = exp.getJSONArray("children")
        assertEquals("$path children", ch.length(), u.children.size)
        for (i in 0 until ch.length()) check(ch.getJSONObject(i), u.children[i], "$path/${u.children[i].id}")
    }

    @Test fun available() {
        val (days, weeks, months) = Period.available(records)
        val a = g.getJSONObject("available")
        assertEquals(List(a.getJSONArray("days").length()) { a.getJSONArray("days").getString(it) }, days.map { it.toString() })
        assertEquals(List(a.getJSONArray("weeks").length()) { a.getJSONArray("weeks").getString(it) }, weeks)
        assertEquals(List(a.getJSONArray("months").length()) { a.getJSONArray("months").getString(it) }, months)
    }

    @Test fun week() = check(g.getJSONObject("week"), Period.weekUnit("2026-W47", records), "week")

    @Test fun month() = check(g.getJSONObject("month"), Period.monthUnit("2026-11", records), "month")

    @Test fun jobs() {
        val u = Period.weekUnit("2026-W47", records)
        val jobs = Period.planJobs("week", u, listOf("pop"))
        assertEquals("00_주간테마_2026-W47_pop", jobs[0].name)
        assertEquals(210.0, jobs[0].sec, 0.0)
        assert(jobs.drop(1).all { it.seed == jobs[0].seed })
    }
}
