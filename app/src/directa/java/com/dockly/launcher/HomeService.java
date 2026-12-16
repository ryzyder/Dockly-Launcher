package com.dockly.launcher;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.content.SharedPreferences;
import android.view.accessibility.AccessibilityEvent;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * OPCIONAL y solo en la versión directa (no se incluye en el sabor «play»).
 * Algunas TV box reponen su launcher original al pulsar Inicio o al reiniciar. Si el usuario activa
 * «Mantener Dockly como inicio» y este servicio, Dockly se vuelve a abrir cuando aparece el launcher
 * original. Solo reacciona a esos dos paquetes (ver home_service.xml). Guarda un pequeño registro
 * de diagnóstico (paquete, hora y resultado) que se ve en Opciones.
 */
public class HomeService extends AccessibilityService {
    static final String PREF = "captureHome", LOG = "homeLog";
    long lastLaunch;

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e == null || e.getPackageName() == null) return;
        SharedPreferences prefs = getSharedPreferences("launcher", MODE_PRIVATE);
        String pkg = e.getPackageName().toString();
        boolean on = prefs.getBoolean(PREF, false);
        long now = android.os.SystemClock.uptimeMillis();
        String res;
        if (!on) res = "ignorado (opción desactivada)";
        else if (now - lastLaunch < 1500) res = "ignorado (pausa anti-bucle)";
        else {
            lastLaunch = now;
            Intent i = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            try { startActivity(i); res = "Dockly abierto"; }
            catch (Exception ex) { res = "ERROR: " + ex.getClass().getSimpleName(); }
        }
        log(prefs, pkg + " " + (e.getClassName() == null ? "" : e.getClassName().toString().substring(e.getClassName().toString().lastIndexOf('.') + 1)) + " → " + res);
    }

    void log(SharedPreferences prefs, String line) {
        String t = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        String[] old = prefs.getString(LOG, "").split("\n");
        StringBuilder sb = new StringBuilder(t + " " + line);
        for (int k = 0; k < Math.min(old.length, 7); k++) if (!old[k].isEmpty()) sb.append('\n').append(old[k]);
        prefs.edit().putString(LOG, sb.toString()).apply();
    }

    @Override public void onInterrupt() { }
}
