package com.walkrawing.engine

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * NpRandom이 numpy(np.random.default_rng)와 비트 단위까지 같은지.
 * 기준값 golden/np_random.json은 numpy 2.5.5로 만들었다(시드 6개 × random·normal·integers·permutation·poisson·uniform·choice).
 */
class NpRandomTest {
    private val golden: JSONArray = JSONArray(javaClass.classLoader!!.getResource("golden/np_random.json")!!.readText())

    private fun each(block: (Long, JSONObject) -> Unit) {
        for (i in 0 until golden.length()) golden.getJSONObject(i).let { block(it.getLong("seed"), it) }
    }

    private fun doubles(a: JSONArray) = DoubleArray(a.length()) { a.getDouble(it) }

    @Test fun random() = each { seed, g ->
        val r = NpRandom(seed)
        doubles(g.getJSONArray("random")).forEach { assertEquals("seed $seed", it, r.random(), 0.0) }
    }

    @Test fun normal() = each { seed, g ->
        val r = NpRandom(seed)
        doubles(g.getJSONArray("normal")).forEachIndexed { k, v -> assertEquals("seed $seed #$k", v, r.standardNormal(), 0.0) }
    }

    @Test fun integers() = each { seed, g ->
        val r = NpRandom(seed)
        val m = g.getJSONObject("integers")
        for (hi in listOf(2, 3, 7, 12, 100, 1000003)) {
            val a = m.getJSONArray(hi.toString())
            for (k in 0 until a.length()) assertEquals("seed $seed hi $hi #$k", a.getLong(k), r.integers(0, hi.toLong()))
        }
    }

    @Test fun permutation() = each { seed, g ->
        val r = NpRandom(seed)
        val m = g.getJSONObject("permutation")
        for (n in listOf(2, 5, 9, 40)) {
            val a = m.getJSONArray(n.toString())
            assertEquals("seed $seed n $n", (0 until a.length()).map { a.getInt(it) }, r.permutation(n).toList())
        }
    }

    @Test fun poisson() = each { seed, g ->
        val r = NpRandom(seed)
        val a = g.getJSONArray("poisson")
        for (k in 0 until a.length()) assertEquals("seed $seed #$k", a.getInt(k), r.poisson(0.6 + 0.018 * k))
    }

    @Test fun uniform() = each { seed, g ->
        val r = NpRandom(seed)
        doubles(g.getJSONArray("uniform")).forEach { assertEquals("seed $seed", it, r.uniform(-2.5, 4.0), 0.0) }
    }

    @Test fun choiceWithP() = each { seed, g ->
        val r = NpRandom(seed)
        val a = g.getJSONArray("choice_p")
        val p = doubleArrayOf(0.2, 0.3, 0.3, 0.2)
        for (k in 0 until a.length()) assertEquals("seed $seed #$k", a.getInt(k), r.choice(listOf(-2, -1, 1, 2), p))
    }
}
