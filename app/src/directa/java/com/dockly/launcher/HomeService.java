package com.dockly.launcher;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.content.SharedPreferences;
import android.view.accessibility.AccessibilityEvent;

/**
 * OPCIONAL y solo en la versión directa (no se incluye en el sabor «play»).
 * Algunas TV box reponen su launcher original al reiniciar. Si el usuario activa
 * «Mantener Dockly como inicio» y este servicio, Dockly se vuelve a abrir cuando
 * aparece el launcher original. Solo reacciona a esos dos paquetes (ver home_service.xml).
 */
public class HomeService extends AccessibilityService {
    static final String PREF = "captureHome";
    long lastLaunch;

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e == null || e.getPackageName() == null) return;
        SharedPreferences prefs = getSharedPreferences("launcher", MODE_PRIVATE);
        if (!prefs.getBoolean(PREF, false)) return;
        long now = android.os.SystemClock.uptimeMillis();
        if (now - lastLaunch < 1500) return;           // evita bucles
        lastLaunch = now;
        Intent i = new Intent(this, MainActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        try { startActivity(i); } catch (Exception ignored) { }
    }

    @Override public void onInterrupt() { }
}
