package com.dockly.launcher;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.List;

/** Sirve a los emuladores los archivos de la carpeta gestionada por Dockly (solo lectura). */
public class GameProvider extends ContentProvider {
    static final String AUTH = "com.dockly.launcher.games";

    /** Todas las carpetas gestionadas: la del almacenamiento interno y la de cada memoria externa conectada (SD/USB). */
    static List<File> roots(android.content.Context c) {
        List<File> out = new java.util.ArrayList<>();
        File[] ds = c.getExternalFilesDirs("games");
        if (ds != null) for (File d : ds) if (d != null) out.add(d);
        if (out.isEmpty()) out.add(new File(c.getFilesDir(), "games"));
        return out;
    }

    /** Carpeta donde se guardan las descargas: la de la memoria externa si el usuario lo eligió y hay una conectada. */
    static File root(android.content.Context c) {
        List<File> rs = roots(c);
        if (rs.size() > 1 && c.getSharedPreferences("launcher", android.content.Context.MODE_PRIVATE).getBoolean("dlExternal", false))
            return rs.get(1);
        return rs.get(0);
    }

    static Uri uriFor(String sys, String file) {
        return new Uri.Builder().scheme("content").authority(AUTH).appendPath("f").appendPath(sys).appendPath(file).build();
    }

    File resolve(Uri u) throws FileNotFoundException {
        List<String> seg = u.getPathSegments();
        if (seg.size() != 3 || !"f".equals(seg.get(0))) throw new FileNotFoundException();
        try {
            for (File r : roots(getContext())) {
                File base = r.getCanonicalFile();
                File f = new File(new File(base, seg.get(1)), seg.get(2)).getCanonicalFile();
                if (f.getPath().startsWith(base.getPath() + File.separator) && f.isFile()) return f;
            }
        } catch (java.io.IOException e) { /* sin archivo */ }
        throw new FileNotFoundException();
    }

    @Override public boolean onCreate() { return true; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        return ParcelFileDescriptor.open(resolve(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri uri, String[] proj, String sel, String[] args, String sort) {
        try {
            File f = resolve(uri);
            MatrixCursor c = new MatrixCursor(new String[]{"_display_name", "_size"});
            c.addRow(new Object[]{f.getName(), f.length()});
            return c;
        } catch (FileNotFoundException e) { return null; }
    }

    @Override public String getType(Uri uri) { return "application/octet-stream"; }
    @Override public Uri insert(Uri uri, ContentValues v) { return null; }
    @Override public int delete(Uri uri, String s, String[] a) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}
