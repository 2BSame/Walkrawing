package com.walkrawing.engine

import org.json.JSONObject
import java.io.File

/** 폰에 든 국악 녹음(assets/sound/gugak 를 풀어 둔 폴더의 gugak.json + Ogg). 쓸 때 한 번 읽어 두고 다시 쓴다. */
class GugakBank(private val dir: File) : NgMix.Gugak {
    private val index = JSONObject(File(dir, "gugak.json").readText())
    private val cache = HashMap<String, Stereo>()
    val credit: String = index.optString("credit")

    private fun load(file: String, gain: Double): Stereo = cache.getOrPut(file) {
        val (pcm, ch, _) = NativeAudio.readOgg(File(dir, file))
        val n = pcm.size / ch
        val g = gain / 32767.0
        val l = FloatArray(n); val r = FloatArray(n)
        for (i in 0 until n) {
            l[i] = (pcm[i * ch] * g).toFloat()
            r[i] = (pcm[i * ch + (if (ch > 1) 1 else 0)] * g).toFloat()
        }
        Stereo(l, r)
    }

    override fun melodic(name: String): Pair<List<List<Pair<Double, Stereo>>>, Boolean> {
        val o = index.getJSONObject("melodic").getJSONObject(name)
        val layers = o.getJSONArray("layers")
        val out = (0 until layers.length()).map { li ->
            val arr = layers.getJSONArray(li)
            (0 until arr.length()).map { k ->
                val e = arr.getJSONObject(k)
                e.getDouble("m") to load(e.getString("file"), e.getDouble("gain"))
            }
        }
        return out to o.getBoolean("pluck")
    }

    /** 녹음은 그 음을 실제로 칠 때 읽는다(악기 녹음 전체가 아니라 곡에 나오는 음 근처 것만) */
    override fun melodicLazy(name: String): Pair<List<List<Pair<Double, () -> Stereo>>>, Boolean> {
        val o = index.getJSONObject("melodic").getJSONObject(name)
        val layers = o.getJSONArray("layers")
        val out = (0 until layers.length()).map { li ->
            val arr = layers.getJSONArray(li)
            (0 until arr.length()).map { k ->
                val e = arr.getJSONObject(k)
                val file = e.getString("file"); val gain = e.getDouble("gain")
                e.getDouble("m") to { load(file, gain) }
            }
        }
        return out to o.getBoolean("pluck")
    }

    /** 펼쳐 둔 녹음을 버린다(트랙 하나를 다 그린 뒤) */
    override fun release() { cache.clear() }

    override fun hasKit(kind: String) = index.getJSONObject("kit").has(kind)

    override fun kitFile(kind: String, layer: Int): Stereo? {
        val row = index.getJSONObject("kit").optJSONArray(kind) ?: return null
        val e = row.getJSONObject(layer.coerceIn(0, row.length() - 1))
        return load(e.getString("file"), e.getDouble("gain"))
    }
}
