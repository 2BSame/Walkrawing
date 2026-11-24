package com.walkrawing.engine

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** Dsp가 scipy(butter·sosfilt·fftconvolve)와 같은 결과를 내는지. 기준값은 tools/make_dsp_golden.py */
class DspGoldenTest {
    private val g = JSONObject(javaClass.classLoader!!.getResource("golden/dsp.json")!!.readText())
    private fun arr(a: JSONArray) = DoubleArray(a.length()) { a.getDouble(it) }

    @Test fun butterAndSosfilt() {
        val x = arr(g.getJSONArray("x"))
        val fs = g.getJSONArray("filters")
        for (i in 0 until fs.length()) {
            val c = fs.getJSONObject(i)
            val f = c.getJSONArray("f")
            val s = Dsp.butter(c.getInt("order"), c.getString("kind"), f.getDouble(0), if (f.length() > 1) f.getDouble(1) else 0.0)
            // 구간 수만 같으면 된다. 극점을 묶는 순서·이득을 어느 구간에 두는지는 scipy와 달라도 같은 필터다
            // (그래서 계수를 구간마다 비교하지 않고, 아래에서 필터를 거친 결과를 비교한다)
            assertEquals("case $i 구간 수", c.getJSONArray("sos").length(), s.sec.size)
            val y = Dsp.sosfilt(s, x)
            val ref = arr(c.getJSONArray("y"))
            for (n in ref.indices) assertEquals("case $i n=$n", ref[n], y[n], 1e-8)
        }
    }

    @Test fun convolve() {
        val x = FloatArray(2000).also { a -> arr(g.getJSONArray("x")).forEachIndexed { i, v -> a[i] = v.toFloat() } }
        val ref = arr(g.getJSONArray("conv"))
        val y = Dsp.convolve(x, arr(g.getJSONArray("h")))
        assertEquals(ref.size, y.size)
        for (n in ref.indices) assertEquals("n=$n", ref[n], y[n].toDouble(), 1e-3)
    }
}
