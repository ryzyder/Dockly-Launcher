package com.dockly.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.Locale;

/** Archivos «.idsx»: texto con el ID (o enlace) de una hoja de Google. Se importan con el selector del sistema o desde una USB. */
final class IdFile {
    static final int REQ = 90;
    private static boolean asking;

    private IdFile() { }

    /** Primera línea no vacía si es un ID de hoja o un enlace de Google Sheets; si no, null. */
    static String parse(String text) {
        if (text == null) return null;
        for (String line : text.replace(String.valueOf((char) 0xFEFF), "").split("\n")) {
            String t = line.trim();
            if (t.isEmpty()) continue;
            if (t.matches("[A-Za-z0-9_-]{25,}") || t.startsWith("https://docs.google.com/spreadsheets/d/")) return t;
            return null;
        }
        return null;
    }

    private static String readStream(InputStream in) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[1024]; int n;
        while ((n = in.read(buf)) > 0) { bo.write(buf, 0, n); if (bo.size() > 4096) return null; }
        return bo.toString("UTF-8");
    }

    static String read(ContentResolver cr, Uri u) {
        try (InputStream in = cr.openInputStream(u)) { return in == null ? null : parse(readStream(in)); } catch (Exception e) { return null; }
    }

    /** Abre el selector de archivos del sistema (no necesita permisos). */
    static void pick(Activity a) {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
            a.startActivityForResult(i, REQ);
        } catch (Exception e) {
            Toast.makeText(a, Tr.t("Este equipo no tiene selector de archivos"), Toast.LENGTH_LONG).show();
        }
    }

    /** Llamar desde onActivityResult. Devuelve true si el resultado era de este selector. */
    static boolean result(Activity a, SharedPreferences p, int req, int res, Intent data, Runnable after) {
        if (req != REQ) return false;
        if (res == Activity.RESULT_OK && data != null && data.getData() != null) {
            String id = read(a.getContentResolver(), data.getData());
            if (id == null) Toast.makeText(a, Tr.t("El archivo no contiene un ID de hoja válido"), Toast.LENGTH_LONG).show();
            else confirm(a, p, id, after);
        }
        return true;
    }

    /** Busca un .idsx en la raíz de las memorias externas montadas (si el sistema deja leerlas). */
    static String findOnVolumes() {
        File[] vols = new File("/storage").listFiles();
        if (vols == null) return null;
        for (File v : vols) {
            String n = v.getName();
            if (n.equals("emulated") || n.equals("self")) continue;
            File[] fs = v.listFiles();
            if (fs == null) continue;
            for (File f : fs) {
                if (!f.isFile() || !f.getName().toLowerCase(Locale.ROOT).endsWith(".idsx")) continue;
                try (FileInputStream in = new FileInputStream(f)) { String id = parse(readStream(in)); if (id != null) return id; } catch (Exception ignored) { }
            }
        }
        return null;
    }

    /** Al montarse una USB: la busca en segundo plano y propone usar el ID. Si no puede leerla, avisa de la otra vía. */
    static void onMounted(final Activity a, final SharedPreferences p) {
        new Thread(() -> {
            final String id = findOnVolumes();
            new Handler(Looper.getMainLooper()).post(() -> {
                if (a.isFinishing()) return;
                if (id == null) Toast.makeText(a, Tr.t("USB detectada. Para importar un ID: Opciones > Biblioteca > Importar ID desde archivo"), Toast.LENGTH_LONG).show();
                else if (!id.equals(p.getString("catalogUrl", "")) && !id.equals(p.getString("idsxIgnored", ""))) confirm(a, p, id, null);
            });
        }).start();
    }

    static void confirm(final Activity a, final SharedPreferences p, final String id, final Runnable after) {
        if (asking) return;
        asking = true;
        String shown = id.length() > 40 ? id.substring(0, 18) + "…" + id.substring(id.length() - 10) : id;
        new AlertDialog.Builder(a).setTitle(Tr.t("ID de hoja encontrado"))
            .setMessage(shown + Tr.t("\n\n¿Usarlo para la Biblioteca y los Juegos? Cambia la hoja que usa Dockly."))
            .setPositiveButton(Tr.t("Usar"), (d, w) -> { p.edit().putString("catalogUrl", id).apply(); Toast.makeText(a, Tr.t("Hoja configurada"), Toast.LENGTH_SHORT).show(); if (after != null) after.run(); })
            .setNegativeButton(Tr.t("Ahora no"), (d, w) -> p.edit().putString("idsxIgnored", id).apply())
            .setOnDismissListener(d -> asking = false).show();
    }
}
