package com.walkrawing.recorder.app

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * PC 서버(walkrawing_app/server.py)와 통신.
 *
 * 곡은 PC의 파이썬 작곡 엔진이 만든다(1단계). 폰은 같은 와이파이에서 PC 주소(예: http://192.168.0.10:5190)와
 * 6자리 연결 코드로 붙는다. 코드는 PC 앱의 설정 > 폰 연결 코드에 있고, 요청마다 X-Walkrawing-Code 헤더로 보낸다.
 * PC는 `launch.py --lan`(또는 server.py --lan)으로 켜져 있어야 폰에서 보인다.
 */
/**
 * PC 연결 기능 스위치(2026-11-24 사용자 지시: 폰 혼자 쓰는 앱으로 PC 경고·상태·연결 화면을 모두 숨긴다).
 * false면 PC에 접속하지 않고 PC 관련 화면·버튼·안내를 그리지 않는다. 코드는 남겨 두어 true로 다시 켤 수 있다.
 */
const val PC_FEATURES = false

object Pc {
    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        if (!::prefs.isInitialized) prefs = context.applicationContext.getSharedPreferences("walkrawing", Context.MODE_PRIVATE)
    }

    val p: SharedPreferences get() = prefs

    /** 예: http://192.168.0.10:5190 (끝의 / 없음). 비어 있으면 아직 연결 안 함. */
    var base: String
        get() = prefs.getString("pc_base", "") ?: ""
        set(v) = prefs.edit().putString("pc_base", v.trim().trimEnd('/')).apply()

    var code: String
        get() = prefs.getString("pc_code", "") ?: ""
        set(v) = prefs.edit().putString("pc_code", v.trim()).apply()

    val configured: Boolean get() = base.isNotBlank()

    fun url(path: String): String = base + path
    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    val headers: Map<String, String> get() = mapOf("X-Walkrawing-Code" to code)

    class HttpError(val status: Int, message: String, val needCode: Boolean = false) : IOException(message)

    /** 서버가 돌려준 오류 문장(한국어)을 그대로 예외 메시지로. 연결이 안 되면 IOException. */
    fun request(method: String, path: String, body: ByteArray? = null, contentType: String? = null,
                readTimeoutMs: Int = 30_000, baseUrl: String = base, codeValue: String = code): String {
        if (baseUrl.isBlank()) throw IOException("PC에 연결하지 않았습니다(설정 > PC 연결)")
        val c = URL(baseUrl + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 4_000
            c.readTimeout = readTimeoutMs
            c.setRequestProperty("X-Walkrawing-Code", codeValue)
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", contentType ?: "application/json")
                c.setFixedLengthStreamingMode(body.size)
                c.outputStream.use { it.write(body) }
            }
            val status = c.responseCode
            val text = (if (status < 400) c.inputStream else c.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
            if (status >= 400) {
                val j = runCatching { JSONObject(text) }.getOrNull()
                throw HttpError(status, j?.optString("error")?.takeIf { it.isNotBlank() } ?: "PC 서버 오류($status)",
                    j?.optBoolean("need_code") == true)
            }
            return text
        } finally {
            c.disconnect()
        }
    }

    suspend fun getJson(path: String): JSONObject = withContext(Dispatchers.IO) { JSONObject(request("GET", path)) }
    suspend fun getArray(path: String): JSONArray = withContext(Dispatchers.IO) { JSONArray(request("GET", path)) }
    suspend fun post(path: String, body: JSONObject = JSONObject()): JSONObject =
        withContext(Dispatchers.IO) { JSONObject(request("POST", path, body.toString().toByteArray())) }
    suspend fun delete(path: String): JSONObject = withContext(Dispatchers.IO) { JSONObject(request("DELETE", path)) }

    /** 파일을 그대로 올린다(걸음 기록 zip). 점검까지 하므로 오래 기다린다. */
    suspend fun upload(path: String, file: File, contentType: String): JSONObject = withContext(Dispatchers.IO) {
        JSONObject(request("POST", path, file.readBytes(), contentType, readTimeoutMs = 300_000))
    }

    /** 서버 파일(/library/...)을 dest로 받는다. 임시 파일에 받은 뒤 이름을 바꾼다. */
    suspend fun download(path: String, dest: File) = withContext(Dispatchers.IO) {
        val c = URL(url(path)).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 4_000
            c.readTimeout = 60_000
            c.setRequestProperty("X-Walkrawing-Code", code)
            if (c.responseCode >= 400) throw HttpError(c.responseCode, "받지 못했습니다(${c.responseCode})")
            dest.parentFile?.mkdirs()
            val tmp = File(dest.path + ".part")
            c.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it, 64 * 1024) } }
            if (!tmp.renameTo(dest)) { dest.delete(); tmp.renameTo(dest) }
        } finally {
            c.disconnect()
        }
    }

    // ---------------------------------------------------------------- PC 찾기
    data class Found(val base: String, val name: String, val codeOk: Boolean)

    /** 그 주소에 Walkrawing 서버가 있나(코드가 맞나까지). */
    suspend fun ping(baseUrl: String, codeValue: String = code, timeoutMs: Int = 1_500): Found? = withContext(Dispatchers.IO) {
        runCatching {
            val c = URL("$baseUrl/api/ping").openConnection() as HttpURLConnection
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            c.setRequestProperty("X-Walkrawing-Code", codeValue)
            val j = c.inputStream.use { JSONObject(it.readBytes().toString(Charsets.UTF_8)) }
            c.disconnect()
            if (j.optString("app") == "walkrawing") Found(baseUrl, j.optString("name"), j.optBoolean("code_ok")) else null
        }.getOrNull()
    }

    /** 같은 와이파이(/24)에서 5190 포트로 답하는 PC를 찾는다. 약 2~4초. */
    suspend fun scan(context: Context, port: Int = 5190): List<Found> = coroutineScope {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val lp = cm?.getLinkProperties(cm.activeNetwork)
        val me = lp?.linkAddresses?.map { it.address }?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
            ?: return@coroutineScope emptyList()
        val parts = me.hostAddress!!.split(".")
        val prefix = parts.take(3).joinToString(".")
        val gate = Semaphore(48)
        (1..254).filter { it.toString() != parts[3] }.map { host ->
            async(Dispatchers.IO) { gate.withPermit { ping("http://$prefix.$host:$port", timeoutMs = 700) } }
        }.awaitAll().filterNotNull()
    }
}
