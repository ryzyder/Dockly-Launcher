package com.dockly.launcher;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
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
 *
 * El launcher original emite varios eventos seguidos (FrameLayout, MainActivity…). Se espera a que
 * termine la ráfaga (DELAY_MS tras el último) y entonces se abre Dockly, para que Google no quede encima.
 */
public class HomeService extends AccessibilityService {
    static final String PREF = "captureHome", LOG = "homeLog";
    static final long DELAY_MS = 150, BURST_GAP_MS = 800, WINDOW_MS = 6000;
    static final int MAX_LAUNCHES = 10;                // tope anti-bucle: aperturas por ventana de WINDOW_MS
    long lastBurst;

    final Handler h = new Handler(Looper.getMainLooper());
    final long[] stamps = new long[MAX_LAUNCHES];
    int idx;
    String lastPkg = "";

    final Runnable launch = new Runnable() {
        @Override public void run() {
            SharedPreferences prefs = getSharedPreferences("launcher", MODE_PRIVATE);
            long now = android.os.SystemClock.uptimeMillis();
            long oldest = stamps[idx];
            String res;
            if (!prefs.getBoolean(PREF, false)) res = "ignorado (opción desactivada)";
            else if (oldest != 0 && now - oldest < WINDOW_MS) res = "ignorado (tope anti-bucle)";
            else {
                stamps[idx] = now; idx = (idx + 1) % MAX_LAUNCHES;
                Intent i = new Intent(HomeService.this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                try { startActivity(i); res = "Dockly abierto"; }
                catch (Exception ex) { res = "ERROR: " + ex.getClass().getSimpleName(); }
            }
            log(prefs, lastPkg + " → " + res);
        }
    };

    // Si el usuario desactiva la opción en Dockly, el servicio se apaga solo (no hace falta ir a Ajustes).
    final SharedPreferences.OnSharedPreferenceChangeListener offListener = (p, key) -> {
        if (PREF.equals(key) && !p.getBoolean(PREF, false)) {
            h.removeCallbacks(launch);
            disableSelf();
        }
    };

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        getSharedPreferences("launcher", MODE_PRIVATE).registerOnSharedPreferenceChangeListener(offListener);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e == null || e.getPackageName() == null) return;
        lastPkg = e.getPackageName().toString();
        h.removeCallbacks(launch);
        long now = android.os.SystemClock.uptimeMillis();
        if (now - lastBurst > BURST_GAP_MS) launch.run();   // primer evento de una pulsación: abrir ya
        lastBurst = now;
        h.postDelayed(launch, DELAY_MS);                     // y otra vez al terminar la ráfaga, por si Google volvió delante
    }

    void log(SharedPreferences prefs, String line) {
        String t = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        String[] old = prefs.getString(LOG, "").split("\n");
        StringBuilder sb = new StringBuilder(t + " " + line);
        for (int k = 0; k < Math.min(old.length, 7); k++) if (!old[k].isEmpty()) sb.append('\n').append(old[k]);
        prefs.edit().putString(LOG, sb.toString()).apply();
    }

    @Override public void onInterrupt() { h.removeCallbacks(launch); }
    @Override public boolean onUnbind(Intent i) {
        h.removeCallbacks(launch);
        getSharedPreferences("launcher", MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(offListener);
        return super.onUnbind(i);
    }
}
