package com.walkrawing.recorder;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.walkrawing.recorder.core.SessionInfo;
import com.walkrawing.recorder.core.SessionMetadata;
import com.walkrawing.recorder.core.SessionStore;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 화면 하나: 기록 시작·표시·정지, 배터리 최적화 해제, 기록 목록(누르면 zip으로 보내기).
 * 기록 자체는 RecordingService가 한다. 이 화면을 닫아도 기록은 계속된다.
 */
public class MainActivity extends AppCompatActivity {

    private TextView statusText;
    private Button startButton;
    private Button markButton;
    private Button stopButton;
    private Button batteryButton;
    private ArrayAdapter<String> adapter;

    private List<SessionInfo> sessions = Collections.emptyList();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean wasRecording = false;
    private long lastListRefreshMs = 0L;

    private final Runnable refresher = new Runnable() {
        @Override public void run() {
            render();
            ui.postDelayed(this, 1_000L);
        }
    };

    private final ActivityResultLauncher<String[]> permissionLauncher =
        registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), result -> {
            Set<String> denied = new LinkedHashSet<>();
            for (Map.Entry<String, Boolean> e : result.entrySet()) if (!e.getValue()) denied.add(permissionLabel(e.getKey()));
            if (!denied.isEmpty()) toast(getString(R.string.toast_denied, String.join(", ", denied)));
            RecordingService.start(this);   // 허용 안 된 센서는 빼고 기록한다
        });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        View root = findViewById(R.id.root);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(bars.left + pad, bars.top + pad, bars.right + pad, bars.bottom + pad);
            return insets;
        });

        statusText = findViewById(R.id.status);
        startButton = findViewById(R.id.start);
        markButton = findViewById(R.id.mark);
        stopButton = findViewById(R.id.stop);
        batteryButton = findViewById(R.id.battery);
        ListView sessionList = findViewById(R.id.sessions);
        adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, new ArrayList<>());
        sessionList.setAdapter(adapter);

        startButton.setOnClickListener(v -> onStartClicked());
        markButton.setOnClickListener(v -> RecordingService.mark(this));
        stopButton.setOnClickListener(v -> RecordingService.stop(this));
        batteryButton.setOnClickListener(v -> openBatterySettings());
        sessionList.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < sessions.size()) share(sessions.get(position));
        });

        // 앱이 죽어서 끝난 기록은 status가 recording으로 남아 있다. 지금 기록 중이 아니면 interrupted로 고친다.
        if (!RecorderStatus.current.getRecording()) {
            File root2 = RecorderPaths.sessionsRoot(this);
            new Thread(() -> {
                try { new SessionStore(root2).markInterrupted(null); } catch (Exception ignored) { }
            }).start();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshList();
        ui.post(refresher);
    }

    @Override
    protected void onPause() {
        ui.removeCallbacks(refresher);
        super.onPause();
    }

    // ---- 시작 ----

    private void onStartClicked() {
        List<String> all = new ArrayList<>();
        all.add(Manifest.permission.ACCESS_FINE_LOCATION);
        all.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) all.add(Manifest.permission.ACTIVITY_RECOGNITION);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) all.add(Manifest.permission.POST_NOTIFICATIONS);
        List<String> wanted = new ArrayList<>();
        for (String p : all) if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) wanted.add(p);
        if (wanted.isEmpty()) RecordingService.start(this);
        else permissionLauncher.launch(wanted.toArray(new String[0]));
    }

    private String permissionLabel(String permission) {
        switch (permission) {
            case Manifest.permission.ACCESS_FINE_LOCATION:
            case Manifest.permission.ACCESS_COARSE_LOCATION:
                return getString(R.string.perm_location);
            case Manifest.permission.ACTIVITY_RECOGNITION:
                return getString(R.string.perm_activity);
            case Manifest.permission.POST_NOTIFICATIONS:
                return getString(R.string.perm_notifications);
            default:
                return permission.substring(permission.lastIndexOf('.') + 1);
        }
    }

    // ---- 배터리 ----

    private boolean ignoringBatteryOptimizations() {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        return pm.isIgnoringBatteryOptimizations(getPackageName());
    }

    @SuppressLint("BatteryLife")   // 개인 기록용 앱이다. 스토어에 올리면 정책 검토가 필요하다.
    private void openBatterySettings() {
        Uri pkg = Uri.parse("package:" + getPackageName());
        Intent intent = !ignoringBatteryOptimizations()
            ? new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg)
            // 이미 해제됨. 삼성은 앱 정보 > 배터리 > "제한 없음"도 확인해야 해서 앱 정보 화면을 연다.
            : new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg);
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        }
    }

    // ---- 화면 갱신 ----

    private void render() {
        RecorderStatus.Snapshot s = RecorderStatus.current;
        statusText.setText(s.getRecording() ? recordingText(s) : idleText());
        startButton.setEnabled(!s.getRecording());
        markButton.setEnabled(s.getRecording());
        stopButton.setEnabled(s.getRecording());
        batteryButton.setText(getString(ignoringBatteryOptimizations() ? R.string.battery_ok : R.string.battery_request));
        long now = System.currentTimeMillis();
        if (s.getRecording() != wasRecording || now - lastListRefreshMs > 10_000L) refreshList();
        wasRecording = s.getRecording();
    }

    private String recordingText(RecorderStatus.Snapshot s) {
        StringBuilder sb = new StringBuilder();
        long sec = (long) s.getElapsedSec();
        sb.append(getString(R.string.status_recording, s.getSessionName())).append('\n');
        sb.append(String.format(Locale.ROOT, "  %d:%02d  (fgs %s)", sec / 60, sec % 60, s.getFgsTypes())).append('\n');
        sb.append(String.format(Locale.ROOT, "가속도  %,d행  %.0fHz", s.getAccRows(), s.getAccRateHz())).append('\n');
        sb.append(String.format(Locale.ROOT, "  최대 끊김 %.2f초, 1초 넘는 끊김 %d번", s.getAccMaxGapSec(), s.getAccGaps())).append('\n');
        if (!s.getOtherSensors().isEmpty()) sb.append(s.getOtherSensors()).append('\n');
        String acc = s.getLocAccuracyM() != null ? String.format(Locale.ROOT, "±%.0fm", s.getLocAccuracyM()) : "-";
        sb.append("GPS  ").append(s.getLocRows()).append("점  ").append(acc).append("  (").append(s.getLocationProvider()).append(")\n");
        sb.append("폰 만보기  ").append(s.getPhoneSteps() != null ? s.getPhoneSteps() : "-").append("걸음\n");
        sb.append("표시 ").append(s.getMarks()).append("번   화면 ").append(s.getScreenOn() ? "켜짐" : "꺼짐").append('\n');
        for (String w : s.getWarnings()) sb.append("! ").append(w).append('\n');
        return sb.toString();
    }

    private String idleText() {
        StringBuilder sb = new StringBuilder();
        sb.append(getString(R.string.status_idle)).append('\n');
        if (RecorderStatus.lastResult != null) sb.append(RecorderStatus.lastResult).append('\n');
        sb.append('\n');
        sb.append(getString(R.string.status_hint)).append('\n');
        return sb.toString();
    }

    private void refreshList() {
        lastListRefreshMs = System.currentTimeMillis();
        sessions = new SessionStore(RecorderPaths.sessionsRoot(this)).list();
        long now = System.currentTimeMillis();
        List<String> rows = new ArrayList<>();
        for (SessionInfo info : sessions) {
            SessionMetadata meta = info.getMeta();
            String status;
            if (meta == null) status = "정보 없음";
            else switch (meta.getStatus()) {
                case SessionMetadata.COMPLETED: status = "완료"; break;
                case SessionMetadata.INTERRUPTED: status = "중간에 끊김"; break;
                case SessionMetadata.RECORDING: status = "기록 중"; break;
                default: status = "정보 없음";
            }
            double min = (meta != null ? meta.durationMs(now) : 0L) / 60_000.0;
            rows.add(String.format(Locale.ROOT, "%s\n%s · %.1f분 · %.1fMB", info.getName(), status, min,
                info.getSizeBytes() / 1_048_576.0));
        }
        adapter.clear();
        adapter.addAll(rows);
        adapter.notifyDataSetChanged();
    }

    // ---- 보내기 ----

    private void share(SessionInfo info) {
        RecorderStatus.Snapshot current = RecorderStatus.current;
        if (current.getRecording() && info.getName().equals(current.getSessionName())) {
            toast(getString(R.string.toast_stop_first));
            return;
        }
        toast(getString(R.string.toast_zipping));
        Context appContext = getApplicationContext();
        new Thread(() -> {
            File zip = null;
            String error = null;
            try {
                File out = RecorderPaths.exportsDir(appContext);
                File[] old = out.listFiles();
                if (old != null) for (File f : old) {      // 하루 넘은 공유용 zip은 지운다
                    if (System.currentTimeMillis() - f.lastModified() > 86_400_000L) f.delete();
                }
                zip = new SessionStore(RecorderPaths.sessionsRoot(appContext)).exportZip(info.getDir(), out);
            } catch (Exception e) {
                error = e.getMessage() != null ? e.getMessage() : "";
            }
            File result = zip;
            String err = error;
            runOnUiThread(() -> {
                if (result != null) sendZip(result);
                else toast(getString(R.string.toast_zip_failed, err));
            });
        }).start();
    }

    private void sendZip(File zip) {
        Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".files", zip);
        Intent send = new Intent(Intent.ACTION_SEND)
            .setType("application/zip")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, zip.getName())
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(send, getString(R.string.share_title)));
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
}
