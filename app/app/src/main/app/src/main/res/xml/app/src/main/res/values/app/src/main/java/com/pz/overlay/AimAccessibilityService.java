package com.pz.overlay;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.view.accessibility.AccessibilityEvent;

public class AimAccessibilityService extends AccessibilityService {
    public static volatile AimAccessibilityService INSTANCE;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        INSTANCE = this;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {}

    @Override
    public void onInterrupt() {}

    @Override
    public void onDestroy() {
        if (INSTANCE == this) INSTANCE = null;
        super.onDestroy();
    }

    public static void swipe(float x1, float y1, float x2, float y2, long durationMs) {
        AimAccessibilityService s = INSTANCE;
        if (s == null) return;
        try {
            Path p = new Path();
            p.moveTo(x1, y1);
            p.lineTo(x2, y2);
            GestureDescription.StrokeDescription stroke =
                    new GestureDescription.StrokeDescription(p, 0, Math.max(10, durationMs));
            GestureDescription gd = new GestureDescription.Builder()
                    .addStroke(stroke)
                    .build();
            s.dispatchGesture(gd, null, null);
        } catch (Exception ignored) {}
    }
}
