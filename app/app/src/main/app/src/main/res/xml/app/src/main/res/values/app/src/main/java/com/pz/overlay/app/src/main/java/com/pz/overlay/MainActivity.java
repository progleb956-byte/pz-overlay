package com.pz.overlay;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private static final int REQ_OVERLAY = 10;
    private static final int REQ_CAPTURE = 20;
    private SharedPreferences cfg;
    private TextView tvStatus;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        cfg = getSharedPreferences("pz_cfg", MODE_PRIVATE);
        buildUi();
        requestNotificationPermission();
    }

    private void buildUi() {
        ScrollView sc = new ScrollView(this);
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(40, 60, 40, 60);
        sc.addView(ll);

        TextView title = new TextView(this);
        title.setText("PZ Overlay — внешний визуал поверх PinZone");
        title.setTextSize(20f);
        title.setTextColor(Color.BLACK);
        ll.addView(title);

        tvStatus = new TextView(this);
        tvStatus.setTextSize(14f);
        tvStatus.setPadding(0, 20, 0, 20);
        ll.addView(tvStatus);

        Button bOverlay = new Button(this);
        bOverlay.setText("1. Разрешить поверх окон");
        bOverlay.setOnClickListener(v -> {
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivityForResult(i, REQ_OVERLAY);
        });
        ll.addView(bOverlay);

        Button bAcc = new Button(this);
        bAcc.setText("2. Включить Accessibility (для аима)");
        bAcc.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        ll.addView(bAcc);

        ll.addView(makeRow("R (0..255)", "r", 200));
        ll.addView(makeRow("G (0..255)", "g", 35));
        ll.addView(makeRow("B (0..255)", "b", 35));
        ll.addView(makeRow("Допуск цвета", "tol", 55));
        ll.addView(makeRow("FOV радиус (px)", "fov", 240));
        ll.addView(makeRow("Мин. кластер (px)", "cluster", 18));
        ll.addView(makeRow("Задержка аима (мс)", "aim_delay", 90));

        Button bPresetRed = new Button(this);
        bPresetRed.setText("Пресет: красный шарф/ник");
        bPresetRed.setOnClickListener(v -> setColor(210, 35, 35, 60));
        ll.addView(bPresetRed);

        Button bPresetGreen = new Button(this);
        bPresetGreen.setText("Пресет: зелёный HP/ник");
        bPresetGreen.setOnClickListener(v -> setColor(40, 220, 60, 65));
        ll.addView(bPresetGreen);

        Button bStart = new Button(this);
        bStart.setText("3. ЗАПУСТИТЬ ОВЕРЛЕЙ");
        bStart.setOnClickListener(v -> startCaptureRequest());
        ll.addView(bStart);

        Button bStop = new Button(this);
        bStop.setText("ОСТАНОВИТЬ");
        bStop.setOnClickListener(v -> {
            stopService(new Intent(this, OverlayService.class));
            toast("Остановлено");
        });
        ll.addView(bStop);

        Button bEsp = new Button(this);
        bEsp.setText("Вкл/выкл ESP");
        bEsp.setOnClickListener(v -> {
            boolean cur = cfg.getBoolean("esp", true);
            cfg.edit().putBoolean("esp", !cur).apply();
            toast("ESP: " + (!cur ? "ON" : "OFF"));
        });
        ll.addView(bEsp);

        Button bAim = new Button(this);
        bAim.setText("Вкл/выкл AIM");
        bAim.setOnClickListener(v -> {
            boolean cur = cfg.getBoolean("aim", false);
            cfg.edit().putBoolean("aim", !cur).apply();
            toast("AIM: " + (!cur ? "ON" : "OFF"));
        });
        ll.addView(bAim);

        setContentView(sc);
        refreshStatus();
    }

    private LinearLayout makeRow(String label, String key, int def) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, 20, 0, 0);

        TextView tv = new TextView(this);
        tv.setText(label + ": " + cfg.getInt(key, def));
        tv.setTextSize(15f);
        row.addView(tv);

        SeekBar sb = new SeekBar(this);
        sb.setMax(key.equals("fov") ? 700 : (key.equals("aim_delay") ? 400 : 255));
        sb.setProgress(cfg.getInt(key, def));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                tv.setText(label + ": " + progress);
                cfg.edit().putInt(key, progress).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        row.addView(sb);
        return row;
    }

    private void setColor(int r, int g, int b, int tol) {
        cfg.edit()
                .putInt("r", r).putInt("g", g).putInt("b", b)
                .putInt("tol", tol).apply();
        toast("Цвет выставлен");
    }

    private void startCaptureRequest() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            toast("Сначала дай разрешение поверх окон");
            return;
        }
        MediaProjectionManager mpm =
                (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        if (mpm == null) {
            toast("MediaProjectionManager null");
            return;
        }
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_CAPTURE && res == RESULT_OK && data != null) {
            Intent svc = new Intent(this, OverlayService.class);
            svc.putExtra("code", res);
            svc.putExtra("data", data);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(svc);
            } else {
                startService(svc);
            }
            toast("Оверлей запущен");
        }
        refreshStatus();
    }

    private void refreshStatus() {
        boolean ov = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && Settings.canDrawOverlays(this);
        tvStatus.setText("Поверх окон: " + (ov ? "ДА" : "НЕТ")
                + "\nESP: " + (cfg.getBoolean("esp", true) ? "ON" : "OFF")
                + " | AIM: " + (cfg.getBoolean("aim", false) ? "ON" : "OFF")
                + "\nAccessibility: " + (AimAccessibilityService.INSTANCE != null ? "ДА" : "НЕТ"));
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
        refreshStatus();
    }
}
