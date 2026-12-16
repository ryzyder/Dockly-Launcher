package com.dockly.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/**
 * Autoactualización desde GitHub Releases. SOLO para la versión distribuida fuera de Google Play
 * (BuildConfig.SELF_UPDATE). Play prohíbe que una app se actualice por otro medio que no sea Play.
 */
public class UpdateActivity extends Activity {
    static final String REPO = "ryzyder/Dockly-Launcher";
    static final String ACTION_UPDATE = "com.dockly.launcher.UPDATE_RESULT";

    final Handler h = new Handler(Looper.getMainLooper());
    AlertDialog progress;
    volatile boolean cancelled;

    final BroadcastReceiver result = new BroadcastReceiver() {
        @SuppressWarnings("deprecation")
        @Override public void onReceive(Context c, Intent i) {
            int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -1);
            if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent conf = i.getParcelableExtra(Intent.EXTRA_INTENT);
                if (conf != null) { conf.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(conf); }
            } else if (st != PackageInstaller.STATUS_SUCCESS) {
                String m = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                Toast.makeText(UpdateActivity.this, "No se pudo actualizar: " + (m == null ? "error " + st : m), Toast.LENGTH_LONG).show();
                finish();
            }
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!BuildConfig.SELF_UPDATE) { finish(); return; }
        IntentFilter f = new IntentFilter(ACTION_UPDATE);
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(result, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiverCompat(f);
        check();
    }

    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
    private void registerReceiverCompat(IntentFilter f) { registerReceiver(result, f); }

    @Override protected void onDestroy() {
        super.onDestroy();
        try { unregisterReceiver(result); } catch (Exception ignored) { }
    }

    void message(String title, String msg) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(msg)
            .setPositiveButton("Cerrar", (d, w) -> finish()).setOnCancelListener(d -> finish()).show();
    }

    void check() {
        progress = new AlertDialog.Builder(this).setTitle("Actualizaciones").setMessage("Buscando…")
            .setOnCancelListener(d -> finish()).create();
        progress.show();
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL("https://api.github.com/repos/" + REPO + "/releases/latest").openConnection();
                c.setConnectTimeout(15000); c.setReadTimeout(20000);
                c.setRequestProperty("Accept", "application/vnd.github+json");
                if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
                String body;
                try (InputStream in = c.getInputStream()) {
                    java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[8192]; int n;
                    while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                    body = bo.toString("UTF-8");
                }
                JSONObject rel = new JSONObject(body);
                final String tag = rel.optString("tag_name", "");
                String url = null, sha = "";
                JSONArray assets = rel.optJSONArray("assets");
                for (int i = 0; assets != null && i < assets.length(); i++) {
                    JSONObject a = assets.getJSONObject(i);
                    if (a.optString("name").endsWith(".apk")) {
                        url = a.optString("browser_download_url");
                        String dg = a.optString("digest", "");
                        if (dg.startsWith("sha256:")) sha = dg.substring(7);
                        break;
                    }
                }
                final String fu = url, fs = sha, notes = rel.optString("body", "");
                final String cur = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
                h.post(() -> {
                    progress.dismiss();
                    if (fu == null) message("Actualizaciones", "La última versión no incluye un APK.");
                    else if (!newer(tag, cur)) message("Actualizaciones", "Ya tienes la última versión (" + cur + ").");
                    else offer(tag, cur, notes, fu, fs);
                });
            } catch (final Exception e) {
                h.post(() -> { progress.dismiss(); message("No se pudo comprobar", String.valueOf(e.getMessage())); });
            }
        }).start();
    }

    void offer(final String tag, String cur, String notes, final String url, final String sha) {
        String n = notes.length() > 400 ? notes.substring(0, 400) + "…" : notes;
        new AlertDialog.Builder(this).setTitle("Nueva versión " + tag)
            .setMessage("Instalada: " + cur + (n.isEmpty() ? "" : "\n\n" + n))
            .setPositiveButton("Actualizar", (d, w) -> {
                if (!getPackageManager().canRequestPackageInstalls()) {
                    Toast.makeText(this, "Permite instalar apps desde «Dockly Launcher» y vuelve a intentarlo", Toast.LENGTH_LONG).show();
                    startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
                    finish();
                } else download(url, sha);
            })
            .setNegativeButton("Ahora no", (d, w) -> finish()).setOnCancelListener(d -> finish()).show();
    }

    static boolean newer(String tag, String cur) {
        int[] a = nums(tag), b = nums(cur);
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            int x = i < a.length ? a[i] : 0, y = i < b.length ? b[i] : 0;
            if (x != y) return x > y;
        }
        return false;
    }

    static int[] nums(String s) {
        String[] p = s.replaceAll("[^0-9.]", "").split("\\.");
        int[] r = new int[p.length];
        for (int i = 0; i < p.length; i++) { try { r[i] = Integer.parseInt(p[i]); } catch (Exception e) { r[i] = 0; } }
        return r;
    }

    void download(final String url, final String sha) {
        if (!url.startsWith("https://github.com/")) { message("Actualizaciones", "Origen no permitido."); return; }
        cancelled = false;
        progress = new AlertDialog.Builder(this).setTitle("Actualizando").setMessage("Descargando…")
            .setNegativeButton("Cancelar", (d, w) -> { cancelled = true; finish(); }).setCancelable(false).create();
        progress.show();
        new Thread(() -> {
            File out = new File(getCacheDir(), "self_update.apk");
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(15000); c.setReadTimeout(30000); c.setInstanceFollowRedirects(true);
                if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
                long total = c.getContentLengthLong(), got = 0; int last = -1;
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                try (InputStream in = c.getInputStream(); FileOutputStream fo = new FileOutputStream(out)) {
                    byte[] buf = new byte[65536]; int n;
                    while ((n = in.read(buf)) > 0) {
                        if (cancelled) throw new IOException("cancelado");
                        fo.write(buf, 0, n); md.update(buf, 0, n); got += n;
                        int pct = total > 0 ? (int) (got * 100 / total) : -1;
                        if (pct != last) { last = pct; final String m = pct >= 0 ? "Descargando… " + pct + " %" : "Descargando…"; h.post(() -> progress.setMessage(m)); }
                    }
                }
                StringBuilder hex = new StringBuilder();
                for (byte x : md.digest()) hex.append(String.format("%02x", x));
                if (!sha.isEmpty() && !hex.toString().equalsIgnoreCase(sha)) { out.delete(); throw new IOException("el hash SHA-256 no coincide: archivo rechazado"); }
                try (InputStream chk = new FileInputStream(out)) {
                    if (chk.read() != 'P' || chk.read() != 'K') { out.delete(); throw new IOException("el archivo descargado no es un APK"); }
                }
                h.post(() -> progress.setMessage("Instalando…"));
                install(out);
            } catch (final Exception e) {
                out.delete();
                h.post(() -> { progress.dismiss(); if (!cancelled) message("No se pudo descargar", String.valueOf(e.getMessage())); });
            }
        }).start();
    }

    void install(File f) throws IOException {
        PackageInstaller pi = getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        sp.setAppPackageName(getPackageName());   // solo se acepta un APK con nuestro paquete y firma
        int id = pi.createSession(sp);
        try (PackageInstaller.Session s = pi.openSession(id)) {
            try (OutputStream os = s.openWrite("apk", 0, f.length()); InputStream in = new FileInputStream(f)) {
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                s.fsync(os);
            }
            Intent i = new Intent(ACTION_UPDATE).setPackage(getPackageName());
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (android.os.Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            s.commit(PendingIntent.getBroadcast(this, id, i, flags).getIntentSender());
        }
    }
}
