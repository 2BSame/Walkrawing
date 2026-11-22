package com.walkrawing.recorder

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.walkrawing.recorder.core.SessionInfo
import com.walkrawing.recorder.core.SessionMetadata
import com.walkrawing.recorder.core.SessionStore
import java.io.File
import java.util.Locale

/**
 * 화면 하나: 기록 시작·표시·정지, 배터리 최적화 해제, 기록 목록(누르면 zip으로 보내기).
 * 기록 자체는 RecordingService가 한다. 이 화면을 닫아도 기록은 계속된다.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var startButton: Button
    private lateinit var markButton: Button
    private lateinit var stopButton: Button
    private lateinit var batteryButton: Button
    private lateinit var sessionList: ListView
    private lateinit var adapter: ArrayAdapter<String>

    private var sessions: List<SessionInfo> = emptyList()
    private val ui = Handler(Looper.getMainLooper())
    private var wasRecording = false
    private var lastListRefreshMs = 0L

    private val refresher = object : Runnable {
        override fun run() {
            render()
            ui.postDelayed(this, 1_000L)
        }
    }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            val denied = result.filterValues { granted -> !granted }.keys.map { permissionLabel(it) }.distinct()
            if (denied.isNotEmpty()) toast(getString(R.string.toast_denied, denied.joinToString()))
            RecordingService.start(this)   // 허용 안 된 센서는 빼고 기록한다
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val root = findViewById<android.view.View>(R.id.root)
        val pad = (16 * resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left + pad, bars.top + pad, bars.right + pad, bars.bottom + pad)
            insets
        }

        statusText = findViewById(R.id.status)
        startButton = findViewById(R.id.start)
        markButton = findViewById(R.id.mark)
        stopButton = findViewById(R.id.stop)
        batteryButton = findViewById(R.id.battery)
        sessionList = findViewById(R.id.sessions)
        adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, mutableListOf())
        sessionList.adapter = adapter

        startButton.setOnClickListener { onStartClicked() }
        markButton.setOnClickListener { RecordingService.mark(this) }
        stopButton.setOnClickListener { RecordingService.stop(this) }
        batteryButton.setOnClickListener { openBatterySettings() }
        sessionList.setOnItemClickListener { _, _, position, _ -> sessions.getOrNull(position)?.let { share(it) } }

        // 앱이 죽어서 끝난 기록은 status가 recording으로 남아 있다. 지금 기록 중이 아니면 interrupted로 고친다.
        if (!RecorderStatus.current.recording) {
            Thread { SessionStore(sessionsRoot(this)).markInterrupted(null) }.start()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshList()
        ui.post(refresher)
    }

    override fun onPause() {
        ui.removeCallbacks(refresher)
        super.onPause()
    }

    // ---- 시작 ----

    private fun onStartClicked() {
        val wanted = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(Manifest.permission.ACTIVITY_RECOGNITION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (wanted.isEmpty()) RecordingService.start(this) else permissionLauncher.launch(wanted.toTypedArray())
    }

    private fun permissionLabel(permission: String): String = when (permission) {
        Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION ->
            getString(R.string.perm_location)
        Manifest.permission.ACTIVITY_RECOGNITION -> getString(R.string.perm_activity)
        Manifest.permission.POST_NOTIFICATIONS -> getString(R.string.perm_notifications)
        else -> permission.substringAfterLast('.')
    }

    // ---- 배터리 ----

    private fun ignoringBatteryOptimizations(): Boolean =
        (getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)

    @SuppressLint("BatteryLife")   // 개인 기록용 앱이다. 스토어에 올리면 정책 검토가 필요하다.
    private fun openBatterySettings() {
        val pkg = "package:$packageName".toUri()
        val intent = if (!ignoringBatteryOptimizations()) {
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg)
        } else {
            // 이미 해제됨. 삼성은 앱 정보 > 배터리 > "제한 없음"도 확인해야 해서 앱 정보 화면을 연다.
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)
        }
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    // ---- 화면 갱신 ----

    private fun render() {
        val s = RecorderStatus.current
        statusText.text = if (s.recording) recordingText(s) else idleText()
        startButton.isEnabled = !s.recording
        markButton.isEnabled = s.recording
        stopButton.isEnabled = s.recording
        batteryButton.text = getString(
            if (ignoringBatteryOptimizations()) R.string.battery_ok else R.string.battery_request)
        val now = System.currentTimeMillis()
        if (s.recording != wasRecording || now - lastListRefreshMs > 10_000L) refreshList()
        wasRecording = s.recording
    }

    private fun recordingText(s: RecorderStatus.Snapshot): String = buildString {
        val sec = s.elapsedSec.toLong()
        appendLine(getString(R.string.status_recording, s.sessionName))
        appendLine(String.format(Locale.ROOT, "  %d:%02d  (fgs %s)", sec / 60, sec % 60, s.fgsTypes))
        appendLine(String.format(Locale.ROOT, "가속도  %,d행  %.0fHz", s.accRows, s.accRateHz))
        appendLine(String.format(Locale.ROOT, "  최대 끊김 %.2f초, 1초 넘는 끊김 %d번", s.accMaxGapSec, s.accGaps))
        if (s.otherSensors.isNotEmpty()) appendLine(s.otherSensors)
        val acc = s.locAccuracyM?.let { String.format(Locale.ROOT, "±%.0fm", it) } ?: "-"
        appendLine("GPS  ${s.locRows}점  $acc  (${s.locationProvider})")
        appendLine("폰 만보기  ${s.phoneSteps ?: "-"}걸음")
        appendLine("표시 ${s.marks}번   화면 ${if (s.screenOn) "켜짐" else "꺼짐"}")
        s.warnings.forEach { appendLine("! $it") }
    }

    private fun idleText(): String = buildString {
        appendLine(getString(R.string.status_idle))
        RecorderStatus.lastResult?.let { appendLine(it) }
        appendLine()
        appendLine(getString(R.string.status_hint))
    }

    private fun refreshList() {
        lastListRefreshMs = System.currentTimeMillis()
        sessions = SessionStore(sessionsRoot(this)).list()
        val now = System.currentTimeMillis()
        val rows = sessions.map { info ->
            val meta = info.meta
            val status = when (meta?.status) {
                SessionMetadata.COMPLETED -> "완료"
                SessionMetadata.INTERRUPTED -> "중간에 끊김"
                SessionMetadata.RECORDING -> "기록 중"
                else -> "정보 없음"
            }
            val min = (meta?.durationMs(now) ?: 0L) / 60_000.0
            String.format(Locale.ROOT, "%s\n%s · %.1f분 · %.1fMB", info.name, status, min,
                info.sizeBytes / 1_048_576.0)
        }
        adapter.clear()
        adapter.addAll(rows)
        adapter.notifyDataSetChanged()
    }

    // ---- 보내기 ----

    private fun share(info: SessionInfo) {
        val current = RecorderStatus.current
        if (current.recording && current.sessionName == info.name) {
            toast(getString(R.string.toast_stop_first))
            return
        }
        toast(getString(R.string.toast_zipping))
        val appContext = applicationContext
        Thread {
            val result = runCatching {
                val out = exportsDir(appContext)
                out.listFiles()?.forEach { old ->      // 하루 넘은 공유용 zip은 지운다
                    if (System.currentTimeMillis() - old.lastModified() > 86_400_000L) old.delete()
                }
                SessionStore(sessionsRoot(appContext)).exportZip(info.dir, out)
            }
            runOnUiThread {
                result.onSuccess { sendZip(it) }
                    .onFailure { toast(getString(R.string.toast_zip_failed, it.message ?: "")) }
            }
        }.start()
    }

    private fun sendZip(zip: File) {
        val uri = FileProvider.getUriForFile(this, "$packageName.files", zip)
        val send = Intent(Intent.ACTION_SEND)
            .setType("application/zip")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, zip.name)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, getString(R.string.share_title)))
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}
