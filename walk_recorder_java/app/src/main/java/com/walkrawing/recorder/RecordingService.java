package com.walkrawing.recorder;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import com.walkrawing.recorder.core.CsvSink;
import com.walkrawing.recorder.core.Orientation;
import com.walkrawing.recorder.core.SensorClock;
import com.walkrawing.recorder.core.SensorLoggerFormat;
import com.walkrawing.recorder.core.SessionMetadata;
import com.walkrawing.recorder.core.SessionStore;
import com.walkrawing.recorder.core.StepBaseline;
import com.walkrawing.recorder.core.StreamStats;
import com.walkrawing.recorder.core.TimeBase;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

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
 *
 * 자동 걸음 기록(ACTION_AUTO_ON, 2026-11-24 사용자 지시): 켜 두면 서비스가 포그라운드로 남아 만보기만 보며 기다린다(Watcher).
 * 2분에 40걸음쯤 걸으면 GPS로 밖인지 확인하고(실내는 GPS가 거의 안 잡힘), 밖이면 기록을 시작한다(Session.auto).
 * 1시간 기록하고, 그때도 걷고 있으면 1시간씩 늘린다. 정해 둔 시간(5·7·10분) 움직이지 않으면 멈추고 다시 기다린다.
 * 위치 포그라운드 서비스는 백그라운드에서 새로 시작할 수 없어서, 앱 화면에서 켤 때 한 번 시작해 계속 유지한다.
 */
public class RecordingService extends Service {

    public static final String ACTION_START = "com.walkrawing.recorder.action.START";
    public static final String ACTION_STOP = "com.walkrawing.recorder.action.STOP";
    public static final String ACTION_MARK = "com.walkrawing.recorder.action.MARK";
    public static final String ACTION_AUTO_ON = "com.walkrawing.recorder.action.AUTO_ON";
    public static final String ACTION_AUTO_OFF = "com.walkrawing.recorder.action.AUTO_OFF";
    private static final String EXTRA_SOURCE = "source";
    private static final String CHANNEL_ID = "recording";
    private static final int NOTIFICATION_ID = 1;
    private static final String TAG = "WalkRecorder";
    private static final String AUTO_TITLE = "자동 걸음 기록 켜짐";
    private static final String AUTO_WAITING = "기다리는 중: 밖에서 걷기 시작하면 기록합니다";

    public static void start(Context context) {
        ContextCompat.startForegroundService(context, new Intent(context, RecordingService.class).setAction(ACTION_START));
    }

    public static void stop(Context context) {
        context.startService(new Intent(context, RecordingService.class).setAction(ACTION_STOP).putExtra(EXTRA_SOURCE, "user"));
    }

    public static void mark(Context context) {
        context.startService(new Intent(context, RecordingService.class).setAction(ACTION_MARK).putExtra(EXTRA_SOURCE, "button"));
    }

    /** 자동 걸음 기록 켜기(앱 화면에서 부른다: 위치 포그라운드 서비스는 앱이 보일 때만 시작할 수 있다) */
    public static void autoOn(Context context) {
        ContextCompat.startForegroundService(context, new Intent(context, RecordingService.class).setAction(ACTION_AUTO_ON));
    }

    public static void autoOff(Context context) {
        context.startService(new Intent(context, RecordingService.class).setAction(ACTION_AUTO_OFF));
    }

    /** 예외를 던질 수 있는 작업(파일 쓰기 등) */
    private interface Work { void run() throws Exception; }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private HandlerThread worker;
    private Handler handler;
    private Session session;                        // 작업 스레드에서만 읽고 쓴다
    private Notification lastNotification;
    private volatile boolean autoMode = false;      // 자동 걸음 기록 켜짐
    private volatile boolean recording = false;     // 기록 중(메인 스레드에서도 읽는다)
    private volatile String fgsTypes;
    private Watcher watcher;                        // 작업 스레드에서만 읽고 쓴다

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_START.equals(action)) startRecording();
        else if (ACTION_STOP.equals(action)) stopRecording(orDefault(intent.getStringExtra(EXTRA_SOURCE), "user"));
        else if (ACTION_AUTO_ON.equals(action)) startAuto();
        else if (ACTION_AUTO_OFF.equals(action)) stopAuto();
        else if (ACTION_MARK.equals(action)) {
            String source = orDefault(intent.getStringExtra(EXTRA_SOURCE), "button");
            if (handler != null) handler.post(() -> { if (session != null) session.mark(source); });
        } else if (handler == null) stopSelf();   // START_NOT_STICKY라 보통 오지 않는다
        // 시스템이 서비스를 죽였을 때 자동으로 다시 켜지 않는다. 다시 켜면 새 기록이 되고,
        // 안드로이드 12+는 백그라운드에서 위치 포그라운드 서비스를 시작할 수 없다. 끊긴 기록은
        // 다음에 앱을 열 때 interrupted로 표시된다.
        return START_NOT_STICKY;
    }

    private static String orDefault(String s, String d) { return s != null ? s : d; }

    /** 작업 스레드가 없으면 만든다(메인 스레드에서). */
    private Handler ensureWorker() {
        if (handler != null) return handler;
        HandlerThread thread = new HandlerThread("walk-recorder");
        thread.start();
        Handler h = new Handler(thread.getLooper());
        worker = thread;
        handler = h;
        return h;
    }

    /** 손으로 시작한 기록(기록 화면의 시작 버튼). 자동 기록이 기다리는 중이면 기다림을 멈추고 기록한다. */
    private void startRecording() {
        if (recording) {
            // 이미 기록 중. startForegroundService 약속을 지키려고 같은 알림으로 다시 부른다.
            if (lastNotification != null) enterForeground(lastNotification);
            return;
        }
        Notification notification = buildNotification(getString(R.string.notif_preparing), null, false);
        String types = enterForeground(notification);
        if (types == null) {
            RecorderStatus.lastResult = getString(R.string.error_foreground);
            if (!autoMode) stopSelf();
            return;
        }
        fgsTypes = types;
        recording = true;
        Handler h = ensureWorker();
        h.post(() -> {
            if (watcher != null) { watcher.stop(); watcher = null; }
            beginSession(h, types, false);
        });
    }

    /** 작업 스레드에서: 기록 한 번 시작 */
    private void beginSession(Handler h, String types, boolean auto) {
        try {
            Session s = new Session(h, types, auto);
            session = s;
            s.begin();
        } catch (Exception e) {
            Log.e(TAG, "기록 시작 실패", e);
            RecorderStatus.lastResult = getString(R.string.error_start, e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
            session = null;
            recording = false;
            mainHandler.post(this::afterSession);
        }
    }

    private void stopRecording(String reason) {
        Handler h = handler;
        if (h == null) {
            if (!autoMode) stopSelf();
            return;
        }
        h.post(() -> {
            if (session != null) session.finish(reason);
            session = null;
            recording = false;
            mainHandler.post(this::afterSession);
        });
    }

    /** 메인 스레드: 기록이 끝난 뒤. 자동 기록이 켜져 있으면 다시 기다리고, 아니면 서비스를 끝낸다. */
    private void afterSession() {
        if (!autoMode) { shutdown(); return; }
        if (recording) return;
        RecorderStatus.autoState = AUTO_WAITING;
        enterForeground(buildNotification(AUTO_TITLE, AUTO_WAITING, true));
        Handler h = ensureWorker();
        h.post(() -> startWatcherIfIdle(h));
    }

    /** 작업 스레드에서: 기록 중이 아니면 기다림(Watcher)을 시작한다 */
    private void startWatcherIfIdle(Handler h) {
        if (session == null && watcher == null && autoMode) {
            watcher = new Watcher(h);
            watcher.start();
        }
    }

    // ------------------------------------------------------------------------
    // 자동 걸음 기록
    // ------------------------------------------------------------------------

    private void startAuto() {
        autoMode = true;
        RecorderStatus.autoRunning = true;
        if (recording) {
            if (lastNotification != null) enterForeground(lastNotification);   // 기록 중이면 그대로. 끝나면 기다림으로 넘어간다
            return;
        }
        String types = enterForeground(buildNotification(AUTO_TITLE, AUTO_WAITING, true));
        if (types == null) {
            RecorderStatus.lastResult = getString(R.string.error_foreground);
            autoMode = false;
            RecorderStatus.autoRunning = false;
            stopSelf();
            return;
        }
        fgsTypes = types;
        Handler h = ensureWorker();
        h.post(() -> startWatcherIfIdle(h));
    }

    private void stopAuto() {
        autoMode = false;
        RecorderStatus.autoRunning = false;
        RecorderStatus.autoState = "";
        Handler h = handler;
        if (h == null) { if (!recording) stopSelf(); return; }
        h.post(() -> {
            if (watcher != null) { watcher.stop(); watcher = null; }
            Session s = session;
            if (s != null && s.auto) { s.finish("auto_off"); session = null; recording = false; }
            if (session == null) mainHandler.post(this::shutdown);
        });
    }

    /** 작업 스레드에서(Watcher가 밖에서 걷는 것을 알아챘을 때): 자동 기록 시작 */
    private void startAutoSession(Handler h) {
        if (watcher != null) { watcher.stop(); watcher = null; }
        if (session != null || !autoMode) return;
        recording = true;
        RecorderStatus.autoState = "자동 기록 시작";
        beginSession(h, fgsTypes != null ? fgsTypes : "auto", true);
    }

    /** 기다리는 동안 상태 글을 화면·알림에 */
    private void setAutoState(String text) {
        RecorderStatus.autoState = text;
        mainHandler.post(() -> {
            if (!recording && autoMode) {
                Notification n = buildNotification(AUTO_TITLE, text, true);
                lastNotification = n;
                ((NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE)).notify(NOTIFICATION_ID, n);
            }
        });
    }

    /**
     * 자동 걸음 기록의 기다림(작업 스레드에서만): 만보기만 본다(배터리를 덜 쓰게 몇십 초씩 모아 받음).
     * AUTO_START_WINDOW_MS 안에 AUTO_START_STEPS 걸음 → GPS로 밖인지 확인 → 밖이면 기록 시작.
     */
    private class Watcher implements SensorEventListener, LocationListener {
        private final Handler h;
        private final SensorManager sm = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        private final LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        private final PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        // 깨우는 만보기(wake-up)가 있으면 그것: 화면이 꺼져 있어도 모아 둔 걸음을 받아 볼 수 있다
        private final Sensor stepSensor;
        private final ArrayDeque<long[]> history = new ArrayDeque<>();      // {시각 ms, 누적 걸음}
        private boolean checking = false;
        private long cooldownUntil = 0L;
        private boolean stopped = false;
        private final PowerManager.WakeLock wake;
        private final Runnable timeout = () -> { if (checking) endCheck(false); };

        Watcher(Handler h) {
            this.h = h;
            Sensor s = null;
            if (hasStepPermission()) {
                s = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER, true);
                if (s == null) s = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER);
            }
            stepSensor = s;
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Walkrawing:auto-check");
            wake.setReferenceCounted(false);
        }

        void start() {
            if (stepSensor == null) {
                setAutoState(!hasStepPermission() ? "신체 활동 권한이 없어 걸음을 알 수 없습니다(설정에서 허용해 주세요)"
                                                  : "이 폰에는 만보기 센서가 없어 자동으로 시작할 수 없습니다");
                return;
            }
            sm.registerListener(this, stepSensor, SensorManager.SENSOR_DELAY_NORMAL, RecorderConfig.AUTO_STEP_LATENCY_US, h);
            setAutoState(AUTO_WAITING);
        }

        void stop() {
            stopped = true;
            try { sm.unregisterListener(this); } catch (Exception ignored) { }
            h.removeCallbacks(timeout);
            if (checking) { checking = false; try { lm.removeUpdates(this); } catch (Exception ignored) { } }
            if (wake.isHeld()) wake.release();
        }

        @Override
        public void onSensorChanged(SensorEvent e) {
            if (stopped) return;
            long now = SystemClock.elapsedRealtime();
            long ts = e.timestamp / 1_000_000L;
            long t = (ts >= 1 && ts <= now) ? ts : now;   // 모아 받은 값은 걸은 시각으로
            history.addLast(new long[]{t, (long) e.values[0]});
            while (history.size() > 1 && t - history.peekFirst()[0] > RecorderConfig.AUTO_START_WINDOW_MS) history.removeFirst();
            long walked = history.peekLast()[1] - history.peekFirst()[1];
            if (!checking && now >= cooldownUntil && walked >= RecorderConfig.AUTO_START_STEPS) beginCheck();
        }

        @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }

        @SuppressLint("MissingPermission")   // 바로 아래에서 권한을 확인한다
        private void beginCheck() {
            boolean fine = hasPermission(Manifest.permission.ACCESS_FINE_LOCATION);
            // 위치 권한이 없거나 위치(GPS)가 꺼져 있으면 밖인지 확인할 수 없다 → 걷기만으로 시작한다
            if (!fine || !lm.getAllProviders().contains(LocationManager.GPS_PROVIDER) || !lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                endCheck(true);
                return;
            }
            checking = true;
            setAutoState("걷기 시작함: 밖인지 확인하는 중(GPS)");
            wake.acquire(RecorderConfig.AUTO_GPS_WAIT_MS + 10_000L);
            try {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1_000L, 0f, this, h.getLooper());
            } catch (Exception e) {
                Log.w(TAG, "자동 기록 GPS 확인 실패", e);
                endCheck(true);
                return;
            }
            h.postDelayed(timeout, RecorderConfig.AUTO_GPS_WAIT_MS);
        }

        private void endCheck(boolean outdoor) {
            if (checking) { checking = false; try { lm.removeUpdates(this); } catch (Exception ignored) { } }
            h.removeCallbacks(timeout);
            if (wake.isHeld()) wake.release();
            if (stopped) return;
            if (outdoor) startAutoSession(h);
            else {
                cooldownUntil = SystemClock.elapsedRealtime() + RecorderConfig.AUTO_RETRY_COOLDOWN_MS;
                history.clear();
                setAutoState("실내로 보여 기다리는 중(" + (RecorderConfig.AUTO_RETRY_COOLDOWN_MS / 60_000) + "분 뒤 다시 확인)");
            }
        }

        @Override
        public void onLocationChanged(Location l) {
            if (!checking || stopped) return;
            if (l.hasAccuracy() && l.getAccuracy() <= RecorderConfig.AUTO_OUTDOOR_ACCURACY_M) endCheck(true);
        }

        @Override public void onProviderEnabled(String provider) { }
        @Override public void onProviderDisabled(String provider) { }
        @Override @Deprecated public void onStatusChanged(String provider, int status, Bundle extras) { }
    }

    /** 메인 스레드에서 부른다. */
    private void shutdown() {
        if (worker != null) worker.quitSafely();
        worker = null;
        handler = null;
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        // 정지 버튼 없이 시스템이 서비스를 끝낸 경우에도 파일을 닫고 상태를 남긴다.
        RecorderStatus.autoRunning = false;
        Handler h = handler;
        if (h != null) {
            h.post(() -> {
                if (watcher != null) { watcher.stop(); watcher = null; }
                if (session != null) session.finish("service_destroyed");
                session = null;
            });
            if (worker != null) worker.quitSafely();
        }
        worker = null;
        handler = null;
        super.onDestroy();
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // 최근 앱 목록에서 지워도 포그라운드 서비스는 계속 돈다. 기록만 남긴다.
        if (handler != null) handler.post(() -> { if (session != null) session.event("task_removed", ""); });
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onTrimMemory(int level) {
        if (handler != null) handler.post(() -> { if (session != null) session.event("trim_memory", "level=" + level); });
        super.onTrimMemory(level);
    }

    // ------------------------------------------------------------------------
    // 포그라운드 서비스와 알림
    // ------------------------------------------------------------------------

    /** 포그라운드로 올린다. 성공하면 쓴 타입 이름을, 실패하면 null을 돌려준다. */
    private String enterForeground(Notification notification) {
        lastNotification = notification;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification);
            return "legacy";
        }
        int location = hasLocationPermission() ? ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION : 0;
        // health 타입(안드로이드 14+)은 HIGH_SAMPLING_RATE_SENSORS(설치 때 자동 허용)만으로도 쓸 수 있다.
        int health = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ? ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH : 0;
        LinkedHashSet<Integer> tries = new LinkedHashSet<>();
        for (int t : new int[]{location | health, health, location}) if (t != 0) tries.add(t);
        for (int type : tries) {
            try {
                startForeground(NOTIFICATION_ID, notification, type);
                return describeTypes(type);
            } catch (Exception e) {
                Log.w(TAG, "startForeground(type=" + type + ") 실패", e);
            }
        }
        try {
            startForeground(NOTIFICATION_ID, notification);   // 안드로이드 10~13, 권한 없음
            return "manifest";
        } catch (Exception e) {
            Log.e(TAG, "startForeground 실패", e);
            return null;
        }
    }

    private String describeTypes(int type) {
        List<String> names = new ArrayList<>();
        if ((type & ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION) != 0) names.add("location");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && (type & ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH) != 0) names.add("health");
        return String.join("|", names);
    }

    private Notification buildNotification(String title, String text, boolean waiting) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(new NotificationChannel(CHANNEL_ID, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW));
        }
        int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent open = PendingIntent.getActivity(this, 0,
            new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), flags);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, RecordingService.class)
            .setAction(ACTION_STOP).putExtra(EXTRA_SOURCE, "notification"), flags);
        PendingIntent mark = PendingIntent.getService(this, 2, new Intent(this, RecordingService.class)
            .setAction(ACTION_MARK).putExtra(EXTRA_SOURCE, "notification"), flags);
        NotificationCompat.Builder b = new NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_walk)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(open)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE);
        if (waiting) {
            PendingIntent off = PendingIntent.getService(this, 3, new Intent(this, RecordingService.class).setAction(ACTION_AUTO_OFF), flags);
            b.addAction(0, "자동 끄기", off);
        } else {
            b.addAction(0, getString(R.string.mark), mark).addAction(0, getString(R.string.stop), stop);
        }
        return b.build();
    }

    private boolean hasPermission(String permission) {
        return ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasLocationPermission() {
        return hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) || hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION);
    }

    private boolean hasStepPermission() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || hasPermission(Manifest.permission.ACTIVITY_RECOGNITION);
    }

    // ------------------------------------------------------------------------
    // 기록 한 번
    // ------------------------------------------------------------------------

    private class Session implements SensorEventListener, LocationListener {
        private final Handler h;
        private final String fgsTypes;
        final boolean auto;

        private final SensorManager sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        private final LocationManager locationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        private final PowerManager powerManager = (PowerManager) getSystemService(Context.POWER_SERVICE);
        private final BatteryManager batteryManager = (BatteryManager) getSystemService(Context.BATTERY_SERVICE);
        private final SessionStore store = new SessionStore(RecorderPaths.sessionsRoot(RecordingService.this));

        private final long startEpochMs = System.currentTimeMillis();
        private final long startElapsedMs = SystemClock.elapsedRealtime();
        private final TimeBase timeBase = new TimeBase(SystemClock.elapsedRealtimeNanos(), startEpochMs);
        private final File dir = store.create(startEpochMs, TimeZone.getDefault().toZoneId());

        private final Sensor accSensor = motionSensor(true, Sensor.TYPE_ACCELEROMETER);
        private final Sensor linSensor = motionSensor(RecorderConfig.RECORD_LINEAR_ACC, Sensor.TYPE_LINEAR_ACCELERATION);
        private final Sensor gyroSensor = motionSensor(RecorderConfig.RECORD_GYROSCOPE, Sensor.TYPE_GYROSCOPE);
        // 회전 벡터(지자기 포함, yaw가 자북 기준)가 없으면 지자기 없는 게임용 회전 벡터를 쓴다.
        private final Sensor rotSensor = motionSensor(RecorderConfig.RECORD_ORIENTATION, Sensor.TYPE_ROTATION_VECTOR, Sensor.TYPE_GAME_ROTATION_VECTOR);
        private final Sensor gravSensor = motionSensor(RecorderConfig.RECORD_GRAVITY, Sensor.TYPE_GRAVITY);
        private final Sensor stepSensor = motionSensor(hasStepPermission(), Sensor.TYPE_STEP_COUNTER);

        /** 센서 파일 하나와 그 끊김 통계. */
        private class Stream {
            final String label;
            final String display;
            final CsvSink sink;
            final StreamStats stats;

            Stream(String label, String display, String fileName, String header, long gapWarnNs) {
                this.label = label;
                this.display = display;
                this.sink = new CsvSink(new File(dir, fileName), header);
                this.stats = new StreamStats(gapWarnNs);
            }
        }

        private final Stream acc = new Stream("acc", "가속도", SensorLoggerFormat.TOTAL_ACC, SensorLoggerFormat.XYZ_HEADER, RecorderConfig.ACC_GAP_WARN_NS);
        private final Stream linAcc = new Stream("linear_acc", "중력제외", SensorLoggerFormat.ACCELEROMETER, SensorLoggerFormat.XYZ_HEADER, RecorderConfig.ACC_GAP_WARN_NS);
        private final Stream gyro = new Stream("gyroscope", "자이로", SensorLoggerFormat.GYROSCOPE, SensorLoggerFormat.XYZ_HEADER, RecorderConfig.ACC_GAP_WARN_NS);
        private final Stream orient = new Stream("orientation", "방향", SensorLoggerFormat.ORIENTATION, SensorLoggerFormat.ORIENTATION_HEADER, RecorderConfig.ACC_GAP_WARN_NS);
        private final Stream grav = new Stream("gravity", "중력", SensorLoggerFormat.GRAVITY, SensorLoggerFormat.XYZ_HEADER, RecorderConfig.ACC_GAP_WARN_NS);
        private final Stream loc = new Stream("location", "GPS", SensorLoggerFormat.LOCATION, SensorLoggerFormat.LOCATION_HEADER, RecorderConfig.LOCATION_GAP_WARN_NS);
        // 만보기는 걸을 때만 값이 오므로 끊김을 세지 않는다.
        private final Stream ped = new Stream("pedometer", "만보기", SensorLoggerFormat.PEDOMETER, SensorLoggerFormat.PEDOMETER_HEADER, Long.MAX_VALUE);
        /** 가속도 말고 더 기록하는 움직임 센서(상태 표시·정지 요약용). */
        private final List<Stream> extraMotion = new ArrayList<>();

        private final CsvSink eventSink = new CsvSink(new File(dir, SensorLoggerFormat.EVENTS), SensorLoggerFormat.EVENTS_HEADER);
        private final List<CsvSink> sinks = Arrays.asList(acc.sink, linAcc.sink, gyro.sink, orient.sink, grav.sink, loc.sink, ped.sink, eventSink);

        /** 센서 시계 보정. 한 폰의 센서는 같은 시계를 쓰므로 하나를 같이 쓴다. */
        private final SensorClock clock = new SensorClock();
        private boolean stepFirst = true;
        private final StepBaseline steps = new StepBaseline();

        private final PowerManager.WakeLock wakeLock;

        private SessionMetadata metadata;
        private final List<String> warnings = new ArrayList<>();
        private Long phoneSteps = null;
        private Float locAccuracy = null;
        private String locationProvider = "none";
        private boolean screenOn;
        private boolean deviceIdle;
        private boolean powerSave;
        private int marks = 0;
        private long lastFlushMs = 0L;
        private long lastBatteryMs = 0L;
        private long lastNotifyMs = 0L;
        private boolean finished = false;

        // 자동 기록: 마지막으로 움직인 시각(만보기·가속도), 끝낼 시각(1시간씩 늘어남), 멈추는 기준
        private long lastMoveMs = SystemClock.elapsedRealtime();
        private long deadlineMs = startElapsedMs + RecorderConfig.AUTO_SESSION_MS;
        private final long idleMs = AutoRecord.idleMin(RecordingService.this) * 60_000L;
        private double accEma = 0.0;
        private Long lastStepCount = null;
        private boolean stopping = false;

        private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) { screenOn = false; event("screen_off", ""); }
                else if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) { screenOn = true; event("screen_on", ""); }
            }
        };

        private final Runnable tick = new Runnable() {
            @Override public void run() {
                onTick();
                if (!finished) h.postDelayed(this, 1_000L);
            }
        };

        Session(Handler h, String fgsTypes, boolean auto) {
            this.h = h;
            this.fgsTypes = fgsTypes;
            this.auto = auto;
            if (linSensor != null) extraMotion.add(linAcc);
            if (gyroSensor != null) extraMotion.add(gyro);
            if (rotSensor != null) extraMotion.add(orient);
            if (gravSensor != null) extraMotion.add(grav);
            wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Walkrawing:recording");
            wakeLock.setReferenceCounted(false);
            screenOn = powerManager.isInteractive();
            deviceIdle = powerManager.isDeviceIdleMode();
            powerSave = powerManager.isPowerSaveMode();
        }

        private Sensor motionSensor(boolean enabled, int... types) {
            if (!enabled) return null;
            for (int t : types) {
                Sensor s = sensorManager.getDefaultSensor(t);
                if (s != null) return s;
            }
            return null;
        }

        void begin() throws Exception {
            wakeLock.acquire(RecorderConfig.MAX_RECORDING_MS + 60_000L);
            List<String> sensors = new ArrayList<>();
            if (accSensor != null) sensors.add("TotalAcceleration");
            if (linSensor != null) sensors.add("Accelerometer");
            if (gyroSensor != null) sensors.add("Gyroscope");
            if (rotSensor != null) sensors.add("Orientation");
            if (gravSensor != null) sensors.add("Gravity");
            if (hasLocationPermission()) sensors.add("Location");
            if (stepSensor != null) sensors.add("Pedometer");
            metadata = new SessionMetadata(dir.getName(), Build.MODEL, startEpochMs, TimeZone.getDefault().getID(),
                BuildConfig.VERSION_NAME, Build.VERSION.SDK_INT, sensors, RecorderConfig.ACC_SAMPLING_US / 1000);
            store.writeMetadata(dir, metadata);
            if (auto) event("auto_start", "idle_min=" + (idleMs / 60_000) + " session_min=" + (RecorderConfig.AUTO_SESSION_MS / 60_000));
            event("start", String.join(" ", Arrays.asList(
                "sdk=" + Build.VERSION.SDK_INT,
                "device=" + Build.MANUFACTURER + " " + Build.MODEL,
                "app=" + BuildConfig.VERSION_NAME,
                "fgs=" + fgsTypes,
                "acc_request_us=" + RecorderConfig.ACC_SAMPLING_US,
                "batch_us=" + RecorderConfig.SENSOR_BATCH_US,
                "fine_location=" + hasPermission(Manifest.permission.ACCESS_FINE_LOCATION),
                "step_permission=" + hasStepPermission(),
                "ignoring_battery_opt=" + powerManager.isIgnoringBatteryOptimizations(getPackageName()),
                "power_save=" + powerSave,
                "screen=" + (screenOn ? "on" : "off"))));

            registerSensor(accSensor, RecorderConfig.ACC_SAMPLING_US, "accelerometer", getString(R.string.warn_no_accelerometer));
            if (RecorderConfig.RECORD_LINEAR_ACC) {
                registerSensor(linSensor, RecorderConfig.ACC_SAMPLING_US, "linear_acceleration",
                    getString(R.string.warn_no_sensor, getString(R.string.sensor_linear_acc)));
            }
            if (RecorderConfig.RECORD_GYROSCOPE) {
                registerSensor(gyroSensor, RecorderConfig.ACC_SAMPLING_US, "gyroscope",
                    getString(R.string.warn_no_sensor, getString(R.string.sensor_gyroscope)));
            }
            if (RecorderConfig.RECORD_ORIENTATION) {
                registerSensor(rotSensor, RecorderConfig.ACC_SAMPLING_US, "rotation_vector",
                    getString(R.string.warn_no_sensor, getString(R.string.sensor_orientation)));
            }
            if (RecorderConfig.RECORD_GRAVITY) registerSensor(gravSensor, RecorderConfig.ACC_SAMPLING_US, "gravity", null);
            if (!hasStepPermission()) warn(getString(R.string.warn_no_step_permission));
            else registerSensor(stepSensor, SensorManager.SENSOR_DELAY_NORMAL, "step_counter", getString(R.string.warn_no_step_sensor));
            startLocation();

            IntentFilter filter = new IntentFilter();
            filter.addAction(Intent.ACTION_SCREEN_OFF);
            filter.addAction(Intent.ACTION_SCREEN_ON);
            // 화면 켜짐/꺼짐은 시스템만 보낼 수 있는 방송이라 EXPORTED여도 다른 앱이 흉내 낼 수 없다.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(screenReceiver, filter, null, h, Context.RECEIVER_EXPORTED);
            } else {
                registerReceiver(screenReceiver, filter, null, h);
            }
            h.post(tick);
        }

        private void registerSensor(Sensor sensor, int periodUs, String label, String missingWarning) {
            if (sensor == null) {
                event("sensor_missing", label);
                if (missingWarning != null) warn(missingWarning);
                return;
            }
            boolean ok = sensorManager.registerListener(this, sensor, periodUs, RecorderConfig.SENSOR_BATCH_US, h);
            event("sensor", label + " ok=" + ok + " type=" + sensor.getStringType() + " name=" + sensor.getName() + " fifo=" + sensor.getFifoMaxEventCount());
            if (!ok && missingWarning != null) warn(missingWarning);
        }

        @SuppressLint("MissingPermission")   // 바로 위에서 권한을 확인한다
        private void startLocation() {
            boolean fine = hasPermission(Manifest.permission.ACCESS_FINE_LOCATION);
            boolean coarse = hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION);
            List<String> providers = locationManager.getAllProviders();
            String provider = null;
            if (fine && providers.contains(LocationManager.GPS_PROVIDER)) provider = LocationManager.GPS_PROVIDER;
            else if (coarse && providers.contains(LocationManager.NETWORK_PROVIDER)) provider = LocationManager.NETWORK_PROVIDER;
            if (provider == null) {
                warn(getString(R.string.warn_no_location));
                event("location", "none fine=" + fine + " coarse=" + coarse);
                return;
            }
            if (!fine) warn(getString(R.string.warn_coarse_location));
            if (!locationManager.isProviderEnabled(provider)) {
                warn(getString(R.string.warn_location_off));
                event("provider_disabled", provider);
            }
            locationProvider = provider;
            locationManager.requestLocationUpdates(provider, RecorderConfig.LOCATION_INTERVAL_MS, 0f, this, h.getLooper());
            event("location", "provider=" + provider + " fine=" + fine);
        }

        // ---- 센서 ----

        @Override
        public void onSensorChanged(SensorEvent e) {
            if (finished) return;
            guard(() -> {
                long now = SystemClock.elapsedRealtimeNanos();
                switch (e.sensor.getType()) {
                    case Sensor.TYPE_ACCELEROMETER:
                        writeXyz(acc, e, now);
                        if (auto) {                                    // 만보기가 없거나 늦을 때 움직임 보조 판단
                            double m = Math.sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]);
                            accEma = 0.98 * accEma + 0.02 * Math.abs(m - SensorManager.GRAVITY_EARTH);
                            if (accEma > RecorderConfig.AUTO_MOVE_ACC_THRESHOLD) lastMoveMs = SystemClock.elapsedRealtime();
                        }
                        break;
                    case Sensor.TYPE_LINEAR_ACCELERATION: writeXyz(linAcc, e, now); break;
                    case Sensor.TYPE_GYROSCOPE: writeXyz(gyro, e, now); break;
                    case Sensor.TYPE_GRAVITY: writeXyz(grav, e, now); break;
                    case Sensor.TYPE_ROTATION_VECTOR:
                    case Sensor.TYPE_GAME_ROTATION_VECTOR: {
                        long t = motionTime(orient, e.timestamp, now);
                        orient.sink.write(SensorLoggerFormat.orientationRow(timeBase.epochNs(t), timeBase.sinceStartNs(t), Orientation.fromRotationVector(e.values)));
                        break;
                    }
                    case Sensor.TYPE_STEP_COUNTER: {
                        // 첫 값의 시각은 "마지막 걸음을 걸은 시각"이라 몇 시간 전일 수도 있다.
                        // 그래서 기준점(0걸음)은 받은 시각으로 쓰고, 시계 보정값은 만보기로 정하지 않는다.
                        long t = stepFirst ? now : clock.apply(e.timestamp);
                        stepFirst = false;
                        long n = steps.toSession((long) e.values[0]);
                        if (lastStepCount != null && n != lastStepCount) lastMoveMs = SystemClock.elapsedRealtime();
                        lastStepCount = n;
                        phoneSteps = n;
                        ped.stats.onEvent(t);
                        ped.sink.write(SensorLoggerFormat.pedometerRow(timeBase.epochNs(t), timeBase.sinceStartNs(t), n));
                        break;
                    }
                    default:
                        break;
                }
            });
        }

        /** 움직임 센서 시각: 시계 보정(처음 들어온 값으로 한 번 정함)과 끊김 기록. */
        private long motionTime(Stream s, long eventNs, long now) {
            boolean first = !clock.getDecided();
            long t = clock.correct(eventNs, now);
            if (first && clock.getOffsetNs() != 0L) event("clock_offset", s.label + " " + SensorLoggerFormat.seconds(clock.getOffsetNs()));
            long gap = s.stats.onEvent(t);
            if (gap > 0) event("gap", s.label + " " + SensorLoggerFormat.seconds(gap), t);
            return t;
        }

        private void writeXyz(Stream s, SensorEvent e, long now) throws Exception {
            long t = motionTime(s, e.timestamp, now);
            s.sink.write(SensorLoggerFormat.xyzRow(timeBase.epochNs(t), timeBase.sinceStartNs(t), e.values[0], e.values[1], e.values[2]));
        }

        @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }

        // ---- GPS ----

        @Override
        public void onLocationChanged(Location l) {
            if (finished) return;
            guard(() -> {
                long t = l.getElapsedRealtimeNanos();
                long gap = loc.stats.onEvent(t);
                if (gap > 0) event("gap", "location " + SensorLoggerFormat.seconds(gap), t);
                locAccuracy = l.hasAccuracy() ? l.getAccuracy() : null;
                loc.sink.write(SensorLoggerFormat.locationRow(
                    timeBase.epochNs(t), timeBase.sinceStartNs(t),
                    l.hasBearingAccuracy() ? l.getBearingAccuracyDegrees() : null,
                    l.hasSpeedAccuracy() ? l.getSpeedAccuracyMetersPerSecond() : null,
                    l.hasVerticalAccuracy() ? l.getVerticalAccuracyMeters() : null,
                    locAccuracy,
                    l.hasSpeed() ? l.getSpeed() : null,
                    l.hasBearing() ? l.getBearing() : null,
                    l.hasAltitude() ? l.getAltitude() : null,
                    l.getLongitude(), l.getLatitude()));
            });
        }

        @Override public void onProviderEnabled(String provider) { event("provider_enabled", provider); }

        @Override public void onProviderDisabled(String provider) { event("provider_disabled", provider); }

        // 안드로이드 10 이하는 이 메서드를 직접 부르므로 비워서라도 있어야 한다(없으면 앱이 죽는다).
        @Override @Deprecated public void onStatusChanged(String provider, int status, Bundle extras) { }

        // ---- 1초마다 ----

        private void onTick() {
            if (finished) return;
            guard(() -> {
                long nowMs = SystemClock.elapsedRealtime();
                if (nowMs - lastFlushMs >= RecorderConfig.FLUSH_INTERVAL_MS) {
                    for (CsvSink s : sinks) s.flush();
                    lastFlushMs = nowMs;
                }
                boolean idle = powerManager.isDeviceIdleMode();
                if (idle != deviceIdle) { deviceIdle = idle; event("device_idle", idle ? "on" : "off"); }
                boolean ps = powerManager.isPowerSaveMode();
                if (ps != powerSave) { powerSave = ps; event("power_save", ps ? "on" : "off"); }
                if (nowMs - lastBatteryMs >= RecorderConfig.BATTERY_LOG_INTERVAL_MS) {
                    event("battery", batteryDetail());
                    lastBatteryMs = nowMs;
                }
                publishStatus();
                if (nowMs - lastNotifyMs >= RecorderConfig.NOTIFICATION_UPDATE_MS) {
                    updateNotification();
                    lastNotifyMs = nowMs;
                }
                if (nowMs - startElapsedMs >= RecorderConfig.MAX_RECORDING_MS) stopOnce("max_duration");
                if (auto) autoCheck(nowMs);
            });
        }

        /** 자동 기록: 움직이지 않으면 멈춤, 1시간이 되면 그때도 걷고 있을 때만 1시간 더 */
        private void autoCheck(long nowMs) {
            if (stopping) return;
            if (nowMs - lastMoveMs >= idleMs) {
                event("auto_stop", "idle " + ((nowMs - lastMoveMs) / 1000) + "s");
                stopOnce("auto_idle");
                return;
            }
            if (nowMs >= deadlineMs) {
                boolean moving = nowMs - lastMoveMs <= RecorderConfig.AUTO_MOVING_RECENT_MS;
                boolean room = deadlineMs + RecorderConfig.AUTO_EXTEND_MS - startElapsedMs <= RecorderConfig.MAX_RECORDING_MS;
                if (moving && room) {
                    deadlineMs += RecorderConfig.AUTO_EXTEND_MS;
                    event("auto_extend", "until_min=" + ((deadlineMs - startElapsedMs) / 60_000));
                } else {
                    event("auto_stop", moving ? "max" : "time");
                    stopOnce("auto_time");
                    return;
                }
            }
            long left = (deadlineMs - nowMs) / 60_000;
            RecorderStatus.autoState = "자동 기록 중 · " + left + "분 남음(움직이지 않고 " + (idleMs / 60_000) + "분이면 멈춤)";
        }

        private void stopOnce(String reason) {
            if (stopping) return;
            stopping = true;
            stopRecording(reason);
        }

        private String batteryDetail() {
            int level = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
            return "level=" + level + " charging=" + batteryManager.isCharging() + " power_save=" + powerSave + " " +
                "idle=" + deviceIdle + " screen=" + (screenOn ? "on" : "off") + " " +
                "ignoring_battery_opt=" + powerManager.isIgnoringBatteryOptimizations(getPackageName());
        }

        private double elapsedSec() { return (SystemClock.elapsedRealtime() - startElapsedMs) / 1000.0; }

        private void publishStatus() {
            List<String> other = new ArrayList<>();
            for (Stream s : extraMotion) other.add(String.format(Locale.ROOT, "%s %.0fHz", s.display, s.stats.getRecentRateHz()));
            RecorderStatus.current = new RecorderStatus.Snapshot(
                true, dir.getName(), elapsedSec(),
                acc.stats.getRows(), acc.stats.getRecentRateHz(), acc.stats.getMaxGapNs() / 1e9, acc.stats.getGapsOverWarn(),
                String.join("  ", other),
                loc.stats.getRows(), locAccuracy, locationProvider, phoneSteps, marks, screenOn, fgsTypes,
                new ArrayList<>(warnings));
        }

        private void updateNotification() {
            long sec = (long) elapsedSec();
            List<String> parts = new ArrayList<>();
            parts.add(String.format(Locale.ROOT, "%d:%02d", sec / 60, sec % 60));
            parts.add(String.format(Locale.ROOT, "%.0fHz", acc.stats.getRecentRateHz()));
            if (phoneSteps != null) parts.add(getString(R.string.notif_steps, phoneSteps));
            parts.add(locAccuracy != null ? String.format(Locale.ROOT, "GPS ±%.0fm", locAccuracy) : "GPS -");
            if (acc.stats.getGapsOverWarn() > 0) parts.add(getString(R.string.notif_gaps, acc.stats.getGapsOverWarn()));
            Notification n = buildNotification(auto ? "자동 걸음 기록 중" : getString(R.string.notif_recording), String.join(" · ", parts), false);
            lastNotification = n;
            ((NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE)).notify(NOTIFICATION_ID, n);
        }

        // ---- 기록 표시·이벤트 ----

        void mark(String source) {
            if (finished) return;
            marks++;
            event("mark", marks + " " + source);
            publishStatus();
        }

        void event(String name, String detail) { event(name, detail, SystemClock.elapsedRealtimeNanos()); }

        void event(String name, String detail, long tNs) {
            if (finished && !"stop".equals(name)) return;
            try {
                eventSink.write(SensorLoggerFormat.eventRow(timeBase.epochNs(tNs), timeBase.sinceStartNs(tNs), name, detail));
            } catch (Exception e) {
                Log.e(TAG, "Events.csv 쓰기 실패", e);
            }
        }

        private void warn(String message) {
            if (!warnings.contains(message)) warnings.add(message);
        }

        /** 파일 쓰기가 실패하면(저장 공간 부족 등) 지금까지를 저장하고 멈춘다. */
        private void guard(Work block) {
            try {
                block.run();
            } catch (Exception e) {
                Log.e(TAG, "기록 중 오류", e);
                if (!finished) {
                    warn(getString(R.string.error_write, e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName()));
                    stopOnce("write_error");
                }
            }
        }

        // ---- 끝 ----

        void finish(String reason) {
            if (finished) return;
            finished = true;
            h.removeCallbacks(tick);
            try { sensorManager.unregisterListener(this); } catch (Exception ignored) { }
            if (!"none".equals(locationProvider)) { try { locationManager.removeUpdates(this); } catch (Exception ignored) { } }
            try { unregisterReceiver(screenReceiver); } catch (Exception ignored) { }

            List<String> summary = new ArrayList<>(Arrays.asList(
                "reason=" + reason,
                String.format(Locale.ROOT, "duration_s=%.1f", elapsedSec()),
                "acc_rows=" + acc.stats.getRows(),
                String.format(Locale.ROOT, "acc_mean_hz=%.1f", acc.stats.meanRateHz()),
                String.format(Locale.ROOT, "acc_max_gap_s=%.3f", acc.stats.getMaxGapNs() / 1e9),
                "acc_gaps_over_1s=" + acc.stats.getGapsOverWarn()));
            for (Stream s : extraMotion) {
                summary.add(s.label + "_rows=" + s.stats.getRows());
                summary.add(String.format(Locale.ROOT, "%s_mean_hz=%.1f", s.label, s.stats.meanRateHz()));
                summary.add(s.label + "_gaps_over_1s=" + s.stats.getGapsOverWarn());
            }
            summary.add("loc_rows=" + loc.stats.getRows());
            summary.add("loc_gaps_over_10s=" + loc.stats.getGapsOverWarn());
            summary.add("phone_steps=" + (phoneSteps != null ? phoneSteps : "none"));
            summary.add("marks=" + marks);
            event("stop", String.join(" ", summary));
            for (CsvSink s : sinks) { try { s.close(); } catch (Exception ignored) { } }
            try {
                store.writeMetadata(dir, metadata.withStop(SessionMetadata.COMPLETED, System.currentTimeMillis(), reason));
            } catch (Exception ignored) { }
            if (wakeLock.isHeld()) wakeLock.release();
            RecorderStatus.current = new RecorderStatus.Snapshot();
            RecorderStatus.lastResult = getString(R.string.last_result, dir.getName(), reason, acc.stats.getRows(), acc.stats.getGapsOverWarn());
        }
    }
}
