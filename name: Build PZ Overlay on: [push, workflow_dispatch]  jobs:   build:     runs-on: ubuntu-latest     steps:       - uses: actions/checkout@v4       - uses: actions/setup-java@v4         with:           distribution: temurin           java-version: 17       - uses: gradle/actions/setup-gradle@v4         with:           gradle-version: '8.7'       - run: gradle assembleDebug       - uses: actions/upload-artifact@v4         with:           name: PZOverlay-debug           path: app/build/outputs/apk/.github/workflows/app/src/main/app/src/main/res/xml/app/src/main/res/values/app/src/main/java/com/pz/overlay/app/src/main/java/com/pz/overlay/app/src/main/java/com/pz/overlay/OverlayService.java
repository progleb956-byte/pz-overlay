package com.pz.overlay;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.WindowManager;

import java.nio.ByteBuffer;

public class OverlayService extends Service {
    private static final int SCALE = 3;

    private WindowManager wm;
    private OverlayView view;
    private MediaProjection projection;
    private VirtualDisplay virtualDisplay;
    private ImageReader reader;
    private HandlerThread ht;
    private Handler bg;

    private SharedPreferences cfg;
    private volatile float targetX = -1, targetY = -1;
    private volatile long lastAim = 0;

    private int screenW, screenH, densityDpi;

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        cfg = getSharedPreferences("pz_cfg", MODE_PRIVATE);
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) return START_NOT_STICKY;

        Notification n = makeNotification();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                            | ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(1, n);
        }

        int code = intent.getIntExtra("code", 0);
        Intent data = intent.getParcelableExtra("data");
        if (data == null) return START_NOT_STICKY;

        setupScreenMetrics();
        showOverlay();

        MediaProjectionManager mpm =
                (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        if (mpm == null) return START_NOT_STICKY;
        projection = mpm.getMediaProjection(code, data);
        if (projection == null) return START_NOT_STICKY;

        projection.registerCallback(new MediaProjection.Callback() {
            @Override
            public void onStop() {
                cleanup();
            }
        }, new Handler(getMainLooper()));

        startVirtualDisplay();
        return START_STICKY;
    }

    private Notification makeNotification() {
        String ch = "pz_overlay";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel c = new NotificationChannel(
                    ch, "PZ Overlay", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(c);
        }
        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, ch)
                : new Notification.Builder(this);
        return b.setContentTitle("PZ Overlay работает")
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .build();
    }

    private void setupScreenMetrics() {
        if (Build.VERSION.SDK_INT >= 30) {
            android.graphics.Rect r = wm.getCurrentWindowMetrics().getBounds();
            screenW = r.width();
            screenH = r.height();
        } else {
            DisplayMetrics dm = new DisplayMetrics();
            wm.getDefaultDisplay().getRealMetrics(dm);
            screenW = dm.widthPixels;
            screenH = dm.heightPixels;
        }
        densityDpi = getResources().getDisplayMetrics().densityDpi;
    }

    private void showOverlay() {
        if (view != null) return;
        view = new OverlayView(this);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        wm.addView(view, lp);
    }

    private void startVirtualDisplay() {
        int sw = Math.max(180, screenW / SCALE);
        int sh = Math.max(320, screenH / SCALE);

        reader = ImageReader.newInstance(sw, sh, PixelFormat.RGBA_8888, 2);
        ht = new HandlerThread("pz-scan");
        ht.start();
        bg = new Handler(ht.getLooper());

        reader.setOnImageAvailableListener(ir -> {
            Image img = null;
            try {
                img = ir.acquireLatestImage();
                if (img != null) processImage(img);
            } catch (Exception ignored) {
            } finally {
                if (img != null) img.close();
            }
        }, bg);

        virtualDisplay = projection.createVirtualDisplay(
                "pz-vd", sw, sh, densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.getSurface(), null, bg);
    }

    private void processImage(Image img) {
        int w = img.getWidth();
        int h = img.getHeight();
        Image.Plane plane = img.getPlanes()[0];
        ByteBuffer buf = plane.getBuffer();
        int rowStride = plane.getRowStride();
        int pixelStride = plane.getPixelStride();

        int tr = cfg.getInt("r", 200);
        int tg = cfg.getInt("g", 35);
        int tb = cfg.getInt("b", 35);
        int tol = cfg.getInt("tol", 55);
        int tol2 = tol * tol * 3;

        int cell = 10;
        int gw = (w + cell - 1) / cell;
        int gh = (h + cell - 1) / cell;
        int[] counts = new int[gw * gh];
        long[] sumX = new long[gw * gh];
        long[] sumY = new long[gw * gh];

        int step = 2;
        for (int y = 0; y < h; y += step) {
            int row = y * rowStride;
            for (int x = 0; x < w; x += step) {
                int off = row + x * pixelStride;
                if (off + 2 >= buf.limit()) continue;
                int r = buf.get(off) & 0xFF;
                int g = buf.get(off + 1) & 0xFF;
                int b = buf.get(off + 2) & 0xFF;

                int dr = r - tr, dg = g - tg, db = b - tb;
                if (dr * dr + dg * dg + db * db <= tol2) {
                    int idx = (y / cell) * gw + (x / cell);
                    counts[idx]++;
                    sumX[idx] += x;
                    sumY[idx] += y;
                }
            }
        }

        int minCluster = cfg.getInt("cluster", 18);
        int best = -1, bestCount = 0;
        for (int i = 0; i < counts.length; i++) {
            if (counts[i] > bestCount) {
                bestCount = counts[i];
                best = i;
            }
        }

        float tx = -1, ty = -1;
        if (best >= 0 && bestCount >= minCluster) {
            float cx = sumX[best] / (float) counts[best];
            float cy = sumY[best] / (float) counts[best];
            tx = cx * (screenW / (float) w);
            ty = cy * (screenH / (float) h);
        }

        float scx = screenW / 2f;
        float scy = screenH / 2f;
        int fov = cfg.getInt("fov", 240);

        if (tx >= 0 && ty >= 0) {
            float d = (float) Math.hypot(tx - scx, ty - scy);
            if (d <= fov) {
                targetX = tx;
                targetY = ty;
                maybeAim(scx, scy, tx, ty);
            } else {
                targetX = -1;
                targetY = -1;
            }
        } else {
            targetX = -1;
            targetY = -1;
        }

        if (view != null) view.postInvalidate();
    }

    private void maybeAim(float scx, float scy, float tx, float ty) {
        if (!cfg.getBoolean("aim", false)) return;
        if (AimAccessibilityService.INSTANCE == null) return;
        long delay = cfg.getInt("aim_delay", 90);
        long now = System.currentTimeMillis();
        if (now - lastAim < delay) return;
        lastAim = now;

        float dx = tx - scx;
        float dy = ty - scy;
        float len = (float) Math.hypot(dx, dy);
        if (len < 2f) return;

        float k = 0.22f;
        float ex = scx + dx * k;
        float ey = scy + dy * k;
        AimAccessibilityService.swipe(scx, scy, ex, ey, 25);
    }

    private void cleanup() {
        try { if (virtualDisplay != null) virtualDisplay.release(); } catch (Exception ignored) {}
        try { if (reader != null) reader.close(); } catch (Exception ignored) {}
        try { if (projection != null) projection.stop(); } catch (Exception ignored) {}
        try { if (ht != null) ht.quitSafely(); } catch (Exception ignored) {}
        virtualDisplay = null;
        reader = null;
        projection = null;
    }

    @Override
    public void onDestroy() {
        cleanup();
        if (view != null && wm != null) {
            try { wm.removeView(view); } catch (Exception ignored) {}
        }
        view = null;
        super.onDestroy();
    }

    class OverlayView extends android.view.View {
        private final Paint fovPaint = new Paint();
        private final Paint crossPaint = new Paint();
        private final Paint boxPaint = new Paint();
        private final Paint textPaint = new Paint();

        OverlayView(Context c) {
            super(c);
            fovPaint.setColor(Color.CYAN);
            fovPaint.setStyle(Paint.Style.STROKE);
            fovPaint.setStrokeWidth(3f);
            fovPaint.setAntiAlias(true);

            crossPaint.setColor(Color.WHITE);
            crossPaint.setStyle(Paint.Style.STROKE);
            crossPaint.setStrokeWidth(2f);

            boxPaint.setColor(Color.RED);
            boxPaint.setStyle(Paint.Style.STROKE);
            boxPaint.setStrokeWidth(4f);
            boxPaint.setAntiAlias(true);

            textPaint.setColor(Color.WHITE);
            textPaint.setTextSize(28f);
            textPaint.setAntiAlias(true);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            int fov = cfg.getInt("fov", 240);

            canvas.drawCircle(cx, cy, fov, fovPaint);
            canvas.drawLine(cx - 20, cy, cx + 20, cy, crossPaint);
            canvas.drawLine(cx, cy - 20, cx, cy + 20, crossPaint);

            if (cfg.getBoolean("esp", true) && targetX >= 0 && targetY >= 0) {
                float size = 90f;
                RectF r = new RectF(targetX - size / 2f, targetY - size / 2f,
                        targetX + size / 2f, targetY + size / 2f);
                canvas.drawRect(r, boxPaint);
                canvas.drawLine(cx, cy, targetX, targetY, crossPaint);
                canvas.drawText("TARGET", targetX - 50, targetY - size / 2f - 10, textPaint);
            }

            canvas.drawText(
                    "ESP:" + (cfg.getBoolean("esp", true) ? "ON" : "OFF")
                            + " AIM:" + (cfg.getBoolean("aim", false) ? "ON" : "OFF")
                            + " FOV:" + fov,
                    30, 60, textPaint);
        }
    }
}
