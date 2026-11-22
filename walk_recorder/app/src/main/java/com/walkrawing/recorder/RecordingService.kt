package com.walkrawing.recorder

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.walkrawing.recorder.core.CsvSink
import com.walkrawing.recorder.core.Orientation
import com.walkrawing.recorder.core.SensorClock
import com.walkrawing.recorder.core.SensorLoggerFormat
import com.walkrawing.recorder.core.SessionMetadata
import com.walkrawing.recorder.core.SessionStore
import com.walkrawing.recorder.core.StepBaseline
import com.walkrawing.recorder.core.StreamStats
import com.walkrawing.recorder.core.TimeBase
import java.io.File
import java.util.Locale
import java.util.TimeZone

/**
 * 걸음 기록 포그라운드 서비스. 화면이 꺼져도, 앱을 최근 앱 목록에서 지워도 계속 기록한다.
 *
 * 백그라운드에서 끊기지 않게 하는 장치:
 *  1. 포그라운드 서비스(type = location|health). 알림이 떠 있는 동안 시스템이 앱을 함부로 죽이지 않는다.
 *  2. 부분 깨우기 잠금(PARTIAL_WAKE_LOCK). 화면이 꺼져도 CPU가 잠들지 않아 센서 값이 버려지지 않는다.
 *  3. 센서·GPS 콜백은 따로 만든 작업 스레드에서 받는다. 화면(메인 스레드)이 멈춰도 상관없다.
 *  4. 2초마다 파일로 내려 쓴다. 앱이 강제로 죽어도 그 전까지는 남는다.
 *  5. 화면 켜짐/꺼짐, Doze, 절전 모드, 배터리, 끊김을 Events.csv에 남겨 나중에 원인을 찾는다.
 *
 * 스레드 규칙: Session의 모든 필드와 파일은 작업 스레드(worker)에서만 만진다.
 */
class RecordingService : Service() {

    companion object {
        const val ACTION_START = "com.walkrawing.recorder.action.START"
        const val ACTION_STOP = "com.walkrawing.recorder.action.STOP"
        const val ACTION_MARK = "com.walkrawing.recorder.action.MARK"
        private const val EXTRA_SOURCE = "source"
        private const val CHANNEL_ID = "recording"
        private const val NOTIFICATION_ID = 1
        private const val TAG = "WalkRecorder"

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context, Intent(context, RecordingService::class.java).setAction(ACTION_START))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, RecordingService::class.java)
                .setAction(ACTION_STOP).putExtra(EXTRA_SOURCE, "user"))
        }

        fun mark(context: Context) {
            context.startService(Intent(context, RecordingService::class.java)
                .setAction(ACTION_MARK).putExtra(EXTRA_SOURCE, "button"))
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var worker: HandlerThread? = null
    private var handler: Handler? = null
    private var session: Session? = null          // 작업 스레드에서만 읽고 쓴다
    private var lastNotification: Notification? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startRecording()
            ACTION_STOP -> stopRecording(intent.getStringExtra(EXTRA_SOURCE) ?: "user")
            ACTION_MARK -> {
                val source = intent.getStringExtra(EXTRA_SOURCE) ?: "button"
                handler?.post { session?.mark(source) }
            }
            else -> if (handler == null) stopSelf()   // START_NOT_STICKY라 보통 오지 않는다
        }
        // 시스템이 서비스를 죽였을 때 자동으로 다시 켜지 않는다. 다시 켜면 새 기록이 되고,
        // 안드로이드 12+는 백그라운드에서 위치 포그라운드 서비스를 시작할 수 없다. 끊긴 기록은
        // 다음에 앱을 열 때 interrupted로 표시된다.
        return START_NOT_STICKY
    }

    private fun startRecording() {
        if (handler != null) {
            // 이미 기록 중. startForegroundService 약속을 지키려고 같은 알림으로 다시 부른다.
            lastNotification?.let { enterForeground(it) }
            return
        }
        val notification = buildNotification(getString(R.string.notif_preparing), null)
        val types = enterForeground(notification)
        if (types == null) {
            RecorderStatus.lastResult = getString(R.string.error_foreground)
            stopSelf()
            return
        }
        val thread = HandlerThread("walk-recorder").apply { start() }
        val h = Handler(thread.looper)
        worker = thread
        handler = h
        h.post {
            try {
                session = Session(h, types).also { it.begin() }
            } catch (e: Exception) {
                Log.e(TAG, "기록 시작 실패", e)
                RecorderStatus.lastResult = getString(R.string.error_start, e.message ?: e.javaClass.simpleName)
                session = null
                mainHandler.post { shutdown() }
            }
        }
    }

    private fun stopRecording(reason: String) {
        val h = handler
        if (h == null) {
            stopSelf()
            return
        }
        h.post {
            session?.finish(reason)
            session = null
            mainHandler.post { shutdown() }
        }
    }

    /** 메인 스레드에서 부른다. */
    private fun shutdown() {
        worker?.quitSafely()
        worker = null
        handler = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        // 정지 버튼 없이 시스템이 서비스를 끝낸 경우에도 파일을 닫고 상태를 남긴다.
        handler?.let { h ->
            h.post {
                session?.finish("service_destroyed")
                session = null
            }
            worker?.quitSafely()
        }
        worker = null
        handler = null
        super.onDestroy()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // 최근 앱 목록에서 지워도 포그라운드 서비스는 계속 돈다. 기록만 남긴다.
        handler?.post { session?.event("task_removed", "") }
        super.onTaskRemoved(rootIntent)
    }

    override fun onTrimMemory(level: Int) {
        handler?.post { session?.event("trim_memory", "level=$level") }
        super.onTrimMemory(level)
    }

    // ------------------------------------------------------------------------
    // 포그라운드 서비스와 알림
    // ------------------------------------------------------------------------

    /** 포그라운드로 올린다. 성공하면 쓴 타입 이름을, 실패하면 null을 돌려준다. */
    private fun enterForeground(notification: Notification): String? {
        lastNotification = notification
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification)
            return "legacy"
        }
        val location = if (hasLocationPermission()) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        // health 타입(안드로이드 14+)은 HIGH_SAMPLING_RATE_SENSORS(설치 때 자동 허용)만으로도 쓸 수 있다.
        val health = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
            ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH else 0
        for (type in listOf(location or health, health, location).filter { it != 0 }.distinct()) {
            try {
                startForeground(NOTIFICATION_ID, notification, type)
                return describeTypes(type)
            } catch (e: Exception) {
                Log.w(TAG, "startForeground(type=$type) 실패", e)
            }
        }
        return try {
            startForeground(NOTIFICATION_ID, notification)   // 안드로이드 10~13, 권한 없음
            "manifest"
        } catch (e: Exception) {
            Log.e(TAG, "startForeground 실패", e)
            null
        }
    }

    private fun describeTypes(type: Int): String {
        val names = mutableListOf<String>()
        if (type and ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION != 0) names += "location"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            type and ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH != 0) names += "health"
        return names.joinToString("|")
    }

    private fun buildNotification(title: String, text: String?): Notification {
        val nm = (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(NotificationChannel(
                CHANNEL_ID, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW))
        }
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), flags)
        val stop = PendingIntent.getService(this, 1, Intent(this, RecordingService::class.java)
            .setAction(ACTION_STOP).putExtra(EXTRA_SOURCE, "notification"), flags)
        val mark = PendingIntent.getService(this, 2, Intent(this, RecordingService::class.java)
            .setAction(ACTION_MARK).putExtra(EXTRA_SOURCE, "notification"), flags)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_walk)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(open)
            .addAction(0, getString(R.string.mark), mark)
            .addAction(0, getString(R.string.stop), stop)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun hasLocationPermission(): Boolean =
        hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) ||
            hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)

    private fun hasStepPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || hasPermission(Manifest.permission.ACTIVITY_RECOGNITION)

    // ------------------------------------------------------------------------
    // 기록 한 번
    // ------------------------------------------------------------------------

    private inner class Session(
        private val h: Handler,
        private val fgsTypes: String,
    ) : SensorEventListener, LocationListener {

        private val sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        private val locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        private val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        private val batteryManager = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        private val store = SessionStore(sessionsRoot(this@RecordingService))

        private val startEpochMs = System.currentTimeMillis()
        private val startElapsedMs = SystemClock.elapsedRealtime()
        private val timeBase = TimeBase(SystemClock.elapsedRealtimeNanos(), startEpochMs)
        private val dir: File = store.create(startEpochMs, TimeZone.getDefault().toZoneId())

        private fun motionSensor(enabled: Boolean, vararg types: Int): Sensor? =
            if (!enabled) null else types.asSequence().mapNotNull { sensorManager.getDefaultSensor(it) }.firstOrNull()

        private val accSensor: Sensor? = motionSensor(true, Sensor.TYPE_ACCELEROMETER)
        private val linSensor: Sensor? = motionSensor(RecorderConfig.RECORD_LINEAR_ACC, Sensor.TYPE_LINEAR_ACCELERATION)
        private val gyroSensor: Sensor? = motionSensor(RecorderConfig.RECORD_GYROSCOPE, Sensor.TYPE_GYROSCOPE)
        // 회전 벡터(지자기 포함, yaw가 자북 기준)가 없으면 지자기 없는 게임용 회전 벡터를 쓴다.
        private val rotSensor: Sensor? = motionSensor(RecorderConfig.RECORD_ORIENTATION,
            Sensor.TYPE_ROTATION_VECTOR, Sensor.TYPE_GAME_ROTATION_VECTOR)
        private val gravSensor: Sensor? = motionSensor(RecorderConfig.RECORD_GRAVITY, Sensor.TYPE_GRAVITY)
        private val stepSensor: Sensor? = motionSensor(hasStepPermission(), Sensor.TYPE_STEP_COUNTER)

        /** 센서 파일 하나와 그 끊김 통계. */
        private inner class Stream(val label: String, val display: String, fileName: String, header: String,
                                   gapWarnNs: Long) {
            val sink = CsvSink(File(dir, fileName), header)
            val stats = StreamStats(gapWarnNs)
        }

        private val acc = Stream("acc", "가속도", SensorLoggerFormat.TOTAL_ACC,
            SensorLoggerFormat.XYZ_HEADER, RecorderConfig.ACC_GAP_WARN_NS)
        private val linAcc = Stream("linear_acc", "중력제외", SensorLoggerFormat.ACCELEROMETER,
            SensorLoggerFormat.XYZ_HEADER, RecorderConfig.ACC_GAP_WARN_NS)
        private val gyro = Stream("gyroscope", "자이로", SensorLoggerFormat.GYROSCOPE,
            SensorLoggerFormat.XYZ_HEADER, RecorderConfig.ACC_GAP_WARN_NS)
        private val orient = Stream("orientation", "방향", SensorLoggerFormat.ORIENTATION,
            SensorLoggerFormat.ORIENTATION_HEADER, RecorderConfig.ACC_GAP_WARN_NS)
        private val grav = Stream("gravity", "중력", SensorLoggerFormat.GRAVITY,
            SensorLoggerFormat.XYZ_HEADER, RecorderConfig.ACC_GAP_WARN_NS)
        private val loc = Stream("location", "GPS", SensorLoggerFormat.LOCATION,
            SensorLoggerFormat.LOCATION_HEADER, RecorderConfig.LOCATION_GAP_WARN_NS)
        // 만보기는 걸을 때만 값이 오므로 끊김을 세지 않는다.
        private val ped = Stream("pedometer", "만보기", SensorLoggerFormat.PEDOMETER,
            SensorLoggerFormat.PEDOMETER_HEADER, Long.MAX_VALUE)
        /** 가속도 말고 더 기록하는 움직임 센서(상태 표시·정지 요약용). */
        private val extraMotion = listOf(linAcc to linSensor, gyro to gyroSensor, orient to rotSensor,
            grav to gravSensor).filter { it.second != null }.map { it.first }

        private val eventSink = CsvSink(File(dir, SensorLoggerFormat.EVENTS), SensorLoggerFormat.EVENTS_HEADER)
        private val sinks = listOf(acc, linAcc, gyro, orient, grav, loc, ped).map { it.sink } + eventSink

        /** 센서 시계 보정. 한 폰의 센서는 같은 시계를 쓰므로 하나를 같이 쓴다. */
        private val clock = SensorClock()
        private var stepFirst = true
        private val steps = StepBaseline()

        private val wakeLock: PowerManager.WakeLock =
            powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Walkrawing:recording")
                .apply { setReferenceCounted(false) }

        private lateinit var metadata: SessionMetadata
        private val warnings = mutableListOf<String>()
        private var phoneSteps: Long? = null
        private var locAccuracy: Float? = null
        private var locationProvider = "none"
        private var screenOn = powerManager.isInteractive
        private var deviceIdle = powerManager.isDeviceIdleMode
        private var powerSave = powerManager.isPowerSaveMode
        private var marks = 0
        private var lastFlushMs = 0L
        private var lastBatteryMs = 0L
        private var lastNotifyMs = 0L
        private var finished = false

        private val screenReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_SCREEN_OFF -> { screenOn = false; event("screen_off", "") }
                    Intent.ACTION_SCREEN_ON -> { screenOn = true; event("screen_on", "") }
                }
            }
        }

        private val tick = object : Runnable {
            override fun run() {
                onTick()
                if (!finished) h.postDelayed(this, 1_000L)
            }
        }

        fun begin() {
            wakeLock.acquire(RecorderConfig.MAX_RECORDING_MS + 60_000L)
            val sensors = buildList {
                if (accSensor != null) add("TotalAcceleration")
                if (linSensor != null) add("Accelerometer")
                if (gyroSensor != null) add("Gyroscope")
                if (rotSensor != null) add("Orientation")
                if (gravSensor != null) add("Gravity")
                if (hasLocationPermission()) add("Location")
                if (stepSensor != null) add("Pedometer")
            }
            metadata = SessionMetadata(
                name = dir.name,
                deviceName = Build.MODEL,
                startEpochMs = startEpochMs,
                timezone = TimeZone.getDefault().id,
                appVersion = BuildConfig.VERSION_NAME,
                platformVersion = Build.VERSION.SDK_INT,
                sensors = sensors,
                sampleRateMs = RecorderConfig.ACC_SAMPLING_US / 1000,
            )
            store.writeMetadata(dir, metadata)
            event("start", listOf(
                "sdk=${Build.VERSION.SDK_INT}",
                "device=${Build.MANUFACTURER} ${Build.MODEL}",
                "app=${BuildConfig.VERSION_NAME}",
                "fgs=$fgsTypes",
                "acc_request_us=${RecorderConfig.ACC_SAMPLING_US}",
                "batch_us=${RecorderConfig.SENSOR_BATCH_US}",
                "fine_location=${hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)}",
                "step_permission=${hasStepPermission()}",
                "ignoring_battery_opt=${powerManager.isIgnoringBatteryOptimizations(packageName)}",
                "power_save=$powerSave",
                "screen=${if (screenOn) "on" else "off"}",
            ).joinToString(" "))

            registerSensor(accSensor, RecorderConfig.ACC_SAMPLING_US, "accelerometer",
                getString(R.string.warn_no_accelerometer))
            if (RecorderConfig.RECORD_LINEAR_ACC) {
                registerSensor(linSensor, RecorderConfig.ACC_SAMPLING_US, "linear_acceleration",
                    getString(R.string.warn_no_sensor, getString(R.string.sensor_linear_acc)))
            }
            if (RecorderConfig.RECORD_GYROSCOPE) {
                registerSensor(gyroSensor, RecorderConfig.ACC_SAMPLING_US, "gyroscope",
                    getString(R.string.warn_no_sensor, getString(R.string.sensor_gyroscope)))
            }
            if (RecorderConfig.RECORD_ORIENTATION) {
                registerSensor(rotSensor, RecorderConfig.ACC_SAMPLING_US, "rotation_vector",
                    getString(R.string.warn_no_sensor, getString(R.string.sensor_orientation)))
            }
            if (RecorderConfig.RECORD_GRAVITY) {
                registerSensor(gravSensor, RecorderConfig.ACC_SAMPLING_US, "gravity", null)
            }
            if (!hasStepPermission()) {
                warn(getString(R.string.warn_no_step_permission))
            } else {
                registerSensor(stepSensor, SensorManager.SENSOR_DELAY_NORMAL, "step_counter",
                    getString(R.string.warn_no_step_sensor))
            }
            startLocation()

            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            }
            // 화면 켜짐/꺼짐은 시스템만 보낼 수 있는 방송이라 EXPORTED여도 다른 앱이 흉내 낼 수 없다.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(screenReceiver, filter, null, h, Context.RECEIVER_EXPORTED)
            } else {
                registerReceiver(screenReceiver, filter, null, h)
            }
            h.post(tick)
        }

        private fun registerSensor(sensor: Sensor?, periodUs: Int, label: String, missingWarning: String?) {
            if (sensor == null) {
                event("sensor_missing", label)
                missingWarning?.let { warn(it) }
                return
            }
            val ok = sensorManager.registerListener(this, sensor, periodUs, RecorderConfig.SENSOR_BATCH_US, h)
            event("sensor", "$label ok=$ok type=${sensor.stringType} name=${sensor.name} fifo=${sensor.fifoMaxEventCount}")
            if (!ok) missingWarning?.let { warn(it) }
        }

        @SuppressLint("MissingPermission")   // 바로 위에서 권한을 확인한다
        private fun startLocation() {
            val fine = hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
            val coarse = hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
            val providers = locationManager.allProviders
            val provider = when {
                fine && LocationManager.GPS_PROVIDER in providers -> LocationManager.GPS_PROVIDER
                coarse && LocationManager.NETWORK_PROVIDER in providers -> LocationManager.NETWORK_PROVIDER
                else -> null
            }
            if (provider == null) {
                warn(getString(R.string.warn_no_location))
                event("location", "none fine=$fine coarse=$coarse")
                return
            }
            if (!fine) warn(getString(R.string.warn_coarse_location))
            if (!locationManager.isProviderEnabled(provider)) {
                warn(getString(R.string.warn_location_off))
                event("provider_disabled", provider)
            }
            locationProvider = provider
            locationManager.requestLocationUpdates(provider, RecorderConfig.LOCATION_INTERVAL_MS, 0f, this, h.looper)
            event("location", "provider=$provider fine=$fine")
        }

        // ---- 센서 ----

        override fun onSensorChanged(e: SensorEvent) {
            if (finished) return
            guard {
                val now = SystemClock.elapsedRealtimeNanos()
                when (e.sensor.type) {
                    Sensor.TYPE_ACCELEROMETER -> writeXyz(acc, e, now)
                    Sensor.TYPE_LINEAR_ACCELERATION -> writeXyz(linAcc, e, now)
                    Sensor.TYPE_GYROSCOPE -> writeXyz(gyro, e, now)
                    Sensor.TYPE_GRAVITY -> writeXyz(grav, e, now)
                    Sensor.TYPE_ROTATION_VECTOR, Sensor.TYPE_GAME_ROTATION_VECTOR -> {
                        val t = motionTime(orient, e.timestamp, now)
                        orient.sink.write(SensorLoggerFormat.orientationRow(
                            timeBase.epochNs(t), timeBase.sinceStartNs(t), Orientation.fromRotationVector(e.values)))
                    }
                    Sensor.TYPE_STEP_COUNTER -> {
                        // 첫 값의 시각은 "마지막 걸음을 걸은 시각"이라 몇 시간 전일 수도 있다.
                        // 그래서 기준점(0걸음)은 받은 시각으로 쓰고, 시계 보정값은 만보기로 정하지 않는다.
                        val t = if (stepFirst) now else clock.apply(e.timestamp)
                        stepFirst = false
                        val n = steps.toSession(e.values[0].toLong())
                        phoneSteps = n
                        ped.stats.onEvent(t)
                        ped.sink.write(SensorLoggerFormat.pedometerRow(
                            timeBase.epochNs(t), timeBase.sinceStartNs(t), n))
                    }
                }
            }
        }

        /** 움직임 센서 시각: 시계 보정(처음 들어온 값으로 한 번 정함)과 끊김 기록. */
        private fun motionTime(s: Stream, eventNs: Long, now: Long): Long {
            val first = !clock.decided
            val t = clock.correct(eventNs, now)
            if (first && clock.offsetNs != 0L) {
                event("clock_offset", "${s.label} ${SensorLoggerFormat.seconds(clock.offsetNs)}")
            }
            val gap = s.stats.onEvent(t)
            if (gap > 0) event("gap", "${s.label} ${SensorLoggerFormat.seconds(gap)}", t)
            return t
        }

        private fun writeXyz(s: Stream, e: SensorEvent, now: Long) {
            val t = motionTime(s, e.timestamp, now)
            s.sink.write(SensorLoggerFormat.xyzRow(timeBase.epochNs(t), timeBase.sinceStartNs(t),
                e.values[0], e.values[1], e.values[2]))
        }

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {}

        // ---- GPS ----

        override fun onLocationChanged(l: Location) {
            if (finished) return
            guard {
                val t = l.elapsedRealtimeNanos
                val gap = loc.stats.onEvent(t)
                if (gap > 0) event("gap", "location ${SensorLoggerFormat.seconds(gap)}", t)
                locAccuracy = if (l.hasAccuracy()) l.accuracy else null
                loc.sink.write(SensorLoggerFormat.locationRow(
                    epochNs = timeBase.epochNs(t),
                    sinceStartNs = timeBase.sinceStartNs(t),
                    bearingAccuracy = if (l.hasBearingAccuracy()) l.bearingAccuracyDegrees else null,
                    speedAccuracy = if (l.hasSpeedAccuracy()) l.speedAccuracyMetersPerSecond else null,
                    verticalAccuracy = if (l.hasVerticalAccuracy()) l.verticalAccuracyMeters else null,
                    horizontalAccuracy = locAccuracy,
                    speed = if (l.hasSpeed()) l.speed else null,
                    bearing = if (l.hasBearing()) l.bearing else null,
                    altitude = if (l.hasAltitude()) l.altitude else null,
                    longitude = l.longitude,
                    latitude = l.latitude,
                ))
            }
        }

        override fun onProviderEnabled(provider: String) = event("provider_enabled", provider)

        override fun onProviderDisabled(provider: String) = event("provider_disabled", provider)

        // 안드로이드 10 이하는 이 메서드를 직접 부르므로 비워서라도 있어야 한다(없으면 앱이 죽는다).
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}

        // ---- 1초마다 ----

        private fun onTick() {
            if (finished) return
            guard {
                val nowMs = SystemClock.elapsedRealtime()
                if (nowMs - lastFlushMs >= RecorderConfig.FLUSH_INTERVAL_MS) {
                    sinks.forEach { it.flush() }
                    lastFlushMs = nowMs
                }
                val idle = powerManager.isDeviceIdleMode
                if (idle != deviceIdle) { deviceIdle = idle; event("device_idle", if (idle) "on" else "off") }
                val ps = powerManager.isPowerSaveMode
                if (ps != powerSave) { powerSave = ps; event("power_save", if (ps) "on" else "off") }
                if (nowMs - lastBatteryMs >= RecorderConfig.BATTERY_LOG_INTERVAL_MS) {
                    event("battery", batteryDetail())
                    lastBatteryMs = nowMs
                }
                publishStatus()
                if (nowMs - lastNotifyMs >= RecorderConfig.NOTIFICATION_UPDATE_MS) {
                    updateNotification()
                    lastNotifyMs = nowMs
                }
                if (nowMs - startElapsedMs >= RecorderConfig.MAX_RECORDING_MS) stopRecording("max_duration")
            }
        }

        private fun batteryDetail(): String {
            val level = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            return "level=$level charging=${batteryManager.isCharging} power_save=$powerSave " +
                "idle=$deviceIdle screen=${if (screenOn) "on" else "off"} " +
                "ignoring_battery_opt=${powerManager.isIgnoringBatteryOptimizations(packageName)}"
        }

        private fun elapsedSec(): Double = (SystemClock.elapsedRealtime() - startElapsedMs) / 1000.0

        private fun publishStatus() {
            RecorderStatus.current = RecorderStatus.Snapshot(
                recording = true,
                sessionName = dir.name,
                elapsedSec = elapsedSec(),
                accRows = acc.stats.rows,
                accRateHz = acc.stats.recentRateHz,
                accMaxGapSec = acc.stats.maxGapNs / 1e9,
                accGaps = acc.stats.gapsOverWarn,
                otherSensors = extraMotion.joinToString("  ") {
                    String.format(Locale.ROOT, "%s %.0fHz", it.display, it.stats.recentRateHz)
                },
                locRows = loc.stats.rows,
                locAccuracyM = locAccuracy,
                locationProvider = locationProvider,
                phoneSteps = phoneSteps,
                marks = marks,
                screenOn = screenOn,
                fgsTypes = fgsTypes,
                warnings = warnings.toList(),
            )
        }

        private fun updateNotification() {
            val sec = elapsedSec().toLong()
            val parts = mutableListOf(String.format(Locale.ROOT, "%d:%02d", sec / 60, sec % 60))
            parts += String.format(Locale.ROOT, "%.0fHz", acc.stats.recentRateHz)
            phoneSteps?.let { parts += getString(R.string.notif_steps, it) }
            parts += locAccuracy?.let { String.format(Locale.ROOT, "GPS ±%.0fm", it) } ?: "GPS -"
            if (acc.stats.gapsOverWarn > 0) parts += getString(R.string.notif_gaps, acc.stats.gapsOverWarn)
            val n = buildNotification(getString(R.string.notif_recording), parts.joinToString(" · "))
            lastNotification = n
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIFICATION_ID, n)
        }

        // ---- 기록 표시·이벤트 ----

        fun mark(source: String) {
            if (finished) return
            marks++
            event("mark", "$marks $source")
            publishStatus()
        }

        fun event(name: String, detail: String, tNs: Long = SystemClock.elapsedRealtimeNanos()) {
            if (finished && name != "stop") return
            try {
                eventSink.write(SensorLoggerFormat.eventRow(
                    timeBase.epochNs(tNs), timeBase.sinceStartNs(tNs), name, detail))
            } catch (e: Exception) {
                Log.e(TAG, "Events.csv 쓰기 실패", e)
            }
        }

        private fun warn(message: String) {
            if (message !in warnings) warnings += message
        }

        /** 파일 쓰기가 실패하면(저장 공간 부족 등) 지금까지를 저장하고 멈춘다. */
        private inline fun guard(block: () -> Unit) {
            try {
                block()
            } catch (e: Exception) {
                Log.e(TAG, "기록 중 오류", e)
                if (!finished) {
                    warn(getString(R.string.error_write, e.message ?: e.javaClass.simpleName))
                    stopRecording("write_error")
                }
            }
        }

        // ---- 끝 ----

        fun finish(reason: String) {
            if (finished) return
            finished = true
            h.removeCallbacks(tick)
            runCatching { sensorManager.unregisterListener(this) }
            if (locationProvider != "none") runCatching { locationManager.removeUpdates(this) }
            runCatching { unregisterReceiver(screenReceiver) }

            val summary = mutableListOf(
                "reason=$reason",
                String.format(Locale.ROOT, "duration_s=%.1f", elapsedSec()),
                "acc_rows=${acc.stats.rows}",
                String.format(Locale.ROOT, "acc_mean_hz=%.1f", acc.stats.meanRateHz()),
                String.format(Locale.ROOT, "acc_max_gap_s=%.3f", acc.stats.maxGapNs / 1e9),
                "acc_gaps_over_1s=${acc.stats.gapsOverWarn}",
            )
            for (s in extraMotion) {
                summary += "${s.label}_rows=${s.stats.rows}"
                summary += String.format(Locale.ROOT, "%s_mean_hz=%.1f", s.label, s.stats.meanRateHz())
                summary += "${s.label}_gaps_over_1s=${s.stats.gapsOverWarn}"
            }
            summary += listOf(
                "loc_rows=${loc.stats.rows}",
                "loc_gaps_over_10s=${loc.stats.gapsOverWarn}",
                "phone_steps=${phoneSteps ?: "none"}",
                "marks=$marks",
            )
            event("stop", summary.joinToString(" "))
            sinks.forEach { runCatching { it.close() } }
            runCatching {
                store.writeMetadata(dir, metadata.copy(
                    status = SessionMetadata.COMPLETED,
                    stopEpochMs = System.currentTimeMillis(),
                    stopReason = reason,
                ))
            }
            if (wakeLock.isHeld) wakeLock.release()
            RecorderStatus.current = RecorderStatus.Snapshot()
            RecorderStatus.lastResult = getString(R.string.last_result, dir.name, reason,
                acc.stats.rows, acc.stats.gapsOverWarn)
        }
    }
}
