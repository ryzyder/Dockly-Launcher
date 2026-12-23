package com.dockly.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Fondo ambiental según la app enfocada (estilo Apple TV).
 *  modo 0 = desactivado · 1 = color del icono · 2 = fondos de películas (TMDB, con la clave del propio usuario)
 * Las imágenes NO vienen en la app: se piden a TMDB con la clave que el usuario escribe en Opciones y se guardan en caché.
 */
final class Ambient {
    /** Plataformas de TMDB (watch provider) por paquete de Android. */
    static final Map<String, Integer> PROVIDERS = new HashMap<>();
    static {
        for (String p : new String[]{"com.netflix.ninja", "com.netflix.mediaclient"}) PROVIDERS.put(p, 8);
        for (String p : new String[]{"com.amazon.amazonvideo.livingroom", "com.amazon.avod.thirdpartyclient", "com.amazon.avod"}) PROVIDERS.put(p, 119);
        for (String p : new String[]{"com.disney.disneyplus", "com.disney.disneyplus.tv"}) PROVIDERS.put(p, 337);
        for (String p : new String[]{"com.wbd.stream", "com.hbo.hbonow", "com.hbo.max.tv"}) PROVIDERS.put(p, 1899);
        for (String p : new String[]{"com.cbs.ott", "com.cbs.app", "com.cbs.tve"}) PROVIDERS.put(p, 531);
        PROVIDERS.put("com.apple.atve.androidtv.appletv", 350);
        PROVIDERS.put("com.crunchyroll.crunchyroid", 283);
        PROVIDERS.put("com.hulu.livingroomplus", 15);
        PROVIDERS.put("com.hulu.plus", 15);
    }

    private static final long STALE_MS = 7L * 24 * 3600 * 1000;
    private static final int MAX_IMGS = 8;

    private final Context ctx;
    private final SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final FrameLayout box;
    private final View tint;
    private final ImageView[] img = new ImageView[2];
    private int front = 0;
    private final View scrim;
    private volatile int token;
    private int showingProvider=-1,idx=0;
    private Runnable pending;
    private List<File> files = new ArrayList<>();
    private Runnable rot;

    Ambient(Context c, SharedPreferences p) {
        ctx = c; prefs = p;
        box = new FrameLayout(c);
        box.setClickable(false); box.setFocusable(false);
        tint = new View(c); tint.setAlpha(0f);
        box.addView(tint, new FrameLayout.LayoutParams(-1, -1));
        for (int i = 0; i < 2; i++) {
            img[i] = new ImageView(c);
            img[i].setScaleType(ImageView.ScaleType.CENTER_CROP);
            img[i].setAlpha(0f);
            box.addView(img[i], new FrameLayout.LayoutParams(-1, -1));
        }
        scrim = new View(c);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{0x66000000, 0x33000000, 0xCC000000});
        scrim.setBackground(g); scrim.setAlpha(0f);
        box.addView(scrim, new FrameLayout.LayoutParams(-1, -1));
    }

    View view() { return box; }

    int mode() { return prefs.getInt("ambient", 1); }
    String key() { return prefs.getString("tmdbKey", "").trim(); }

    /** El usuario enfoca una app: cambia el fondo. */
    void focus(String pkg, int color) {
        if(pending!=null)ui.removeCallbacks(pending);
        token++;
        stopRotation();
        ui.postDelayed(pending=()->applyFocus(pkg,color),320);
    }
    private void applyFocus(String pkg,int color){
        int m=mode();
        token++;
        stopRotation();
        if (m == 0) { hide(); return; }
        Integer prov = pkg == null ? null : PROVIDERS.get(pkg);
        if (m == 2 && prov != null && !key().isEmpty()) {
            List<File> f = cached(prov);
            if (!f.isEmpty()) { playImages(prov, f); stale(prov); return; }
            refresh(prov, token);          // aún sin imágenes: mientras tanto, el fondo propio o el color
        }
        List<File> own = pkg == null ? new ArrayList<File>() : ownBgs(ctx, pkg);
        if (!own.isEmpty()) { playImages(pkg.hashCode(), own); return; }
        showColor(pkg == null ? 0 : color);
    }

    void clear(){ if(pending!=null)ui.removeCallbacks(pending);token++;stopRotation();hide(); }
    void pause(){
        token++;ui.removeCallbacksAndMessages(null);stopRotation();showingProvider=-1;
        tint.animate().cancel();scrim.animate().cancel();tint.setAlpha(0);scrim.setAlpha(0);
        for(ImageView v:img){v.animate().cancel();v.setAlpha(0);v.setImageDrawable(null);}
    }
    void dispose(){pause();io.shutdownNow();}
    static Bitmap sample(File f,int w,int h,boolean opaque){
        BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;
        BitmapFactory.decodeFile(f.getPath(),o);
        o.inSampleSize=1;
        while(o.outWidth/o.inSampleSize>w*1.5f || o.outHeight/o.inSampleSize>h*1.5f)o.inSampleSize*=2;
        o.inJustDecodeBounds=false;
        if(opaque)o.inPreferredConfig=Bitmap.Config.RGB_565;
        return BitmapFactory.decodeFile(f.getPath(),o);
    }

    private void hide() {
        tint.animate().alpha(0f).setDuration(350).start();
        scrim.animate().alpha(0f).setDuration(350).start();
        for(ImageView v:img)if(v.getDrawable()!=null){v.animate().cancel();v.animate().alpha(0f).setDuration(220).withEndAction(()->v.setImageDrawable(null)).start();}
        showingProvider = -1;
    }

    private void showColor(int color) {
        if (color == 0 || "black".equals(prefs.getString("theme","vista"))) { hide(); return; }
        int c = Color.argb(0x28, Color.red(color), Color.green(color), Color.blue(color));
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{c, Color.argb(0x14, Color.red(color), Color.green(color), Color.blue(color)), 0x00000000});
        tint.setBackground(g);
        tint.animate().alpha(1f).setDuration(450).start();
        scrim.animate().alpha(0f).setDuration(350).start();
        for(ImageView v:img)if(v.getDrawable()!=null){v.animate().cancel();v.animate().alpha(0f).setDuration(220).withEndAction(()->v.setImageDrawable(null)).start();}
        showingProvider = -1;
    }

    // ---------- imágenes ----------
    private File dir(int prov) { return new File(ctx.getFilesDir(), "tmdb/" + prov); }

    private List<File> cached(int prov) {
        File[] fs = dir(prov).listFiles((d, n) -> n.endsWith(".jpg"));
        if (fs == null) return new ArrayList<>();
        Arrays.sort(fs);
        return new ArrayList<>(Arrays.asList(fs));
    }

    private void stale(int prov) {
        File[] fs = dir(prov).listFiles();
        long newest = 0;
        if (fs != null) for (File f : fs) newest = Math.max(newest, f.lastModified());
        if (System.currentTimeMillis() - newest > STALE_MS) refresh(prov, -1);
    }

    private void playImages(final int prov, List<File> f) {
        if (showingProvider == prov && !files.isEmpty()) { if (files.size() > 1) scheduleRotation(); return; }   // ya se está mostrando esta plataforma
        showingProvider = prov;
        files = f;
        idx = (int) (System.currentTimeMillis() / 1000 % f.size());
        tint.animate().alpha(0f).setDuration(350).start();
        scrim.animate().alpha(1f).setDuration(500).start();
        showNext();
    }

    private void showNext() {
        if (files.isEmpty()) return;
        final File file = files.get(idx % files.size());
        final int my = token;
        io.execute(() -> {
            if(my!=token)return;
            final Bitmap bm=sample(file,1280,720,true);
            ui.post(() -> {
                if (bm == null || my != token) return;
                ImageView in = img[1 - front], out = img[front];
                in.animate().cancel();
                in.setImageBitmap(bm);
                in.setScaleX(1f); in.setScaleY(1f);
                in.animate().alpha(1f).setDuration(360).start();
                out.animate().cancel();
                out.animate().alpha(0f).setDuration(360).withEndAction(()->out.setImageDrawable(null)).start();
                front = 1 - front;
                if (files.size() > 1) scheduleRotation();
            });
        });
    }

    private void scheduleRotation() {
        stopRotation();
        final int my = token;
        rot = () -> { if (my != token) return; idx++; showNext(); };
        ui.postDelayed(rot, 30000);
    }

    private void stopRotation() { if (rot != null) { ui.removeCallbacks(rot); rot = null; } }

    // ---------- red ----------
    /** Descarga (en segundo plano) los fondos de una plataforma. {@code tk} = ficha enfocada que espera el resultado, o -1. */
    void refresh(final int prov, final int tk) {
        final String k = key();
        if (k.isEmpty()) return;
        io.execute(() -> {
            try {
                String cc = Locale.getDefault().getCountry();
                if (cc == null || cc.length() != 2) cc = "US";
                List<String> paths = new ArrayList<>();
                List<String> a = backdrops("movie", prov, cc, k), b = backdrops("tv", prov, cc, k);
                for (int i = 0; paths.size() < MAX_IMGS && (i < a.size() || i < b.size()); i++) {
                    if (i < a.size() && !paths.contains(a.get(i))) paths.add(a.get(i));
                    if (paths.size() < MAX_IMGS && i < b.size() && !paths.contains(b.get(i))) paths.add(b.get(i));
                }
                if (paths.isEmpty()) return;
                File d = dir(prov); d.mkdirs();
                File[] old = d.listFiles(); if (old != null) for (File f : old) f.delete();
                int n = 0;
                for (String p : paths) {
                    File out = new File(d, String.format(Locale.US, "%02d.jpg", n));
                    if (download("https://image.tmdb.org/t/p/w1280" + p, out)) n++;
                }
                if (n > 0 && tk == token) ui.post(() -> { if (tk == token) { List<File> f = cached(prov); if (!f.isEmpty()) playImages(prov, f); } });
            } catch (Exception ignored) { }
        });
    }

    private static List<String> backdrops(String type, int prov, String cc, String key) throws Exception {
        String u = "https://api.themoviedb.org/3/discover/" + type + "?api_key=" + key
            + "&with_watch_providers=" + prov + "&watch_region=" + cc
            + "&with_watch_monetization_types=flatrate&sort_by=popularity.desc&include_adult=false";
        JSONArray r = new JSONObject(get(u)).getJSONArray("results");
        List<String> l = new ArrayList<>();
        for (int i = 0; i < r.length() && l.size() < MAX_IMGS; i++) {
            String p = r.getJSONObject(i).optString("backdrop_path", "");
            if (p.startsWith("/")) l.add(p);
        }
        return l;
    }

    private static String get(String u) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        c.setConnectTimeout(10000); c.setReadTimeout(15000);
        try (InputStream in = c.getInputStream()) {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192]; int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toString("UTF-8");
        } finally { c.disconnect(); }
    }

    private static boolean download(String u, File out) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(u).openConnection();
            c.setConnectTimeout(10000); c.setReadTimeout(20000);
            try (InputStream in = c.getInputStream(); FileOutputStream fo = new FileOutputStream(out)) {
                byte[] buf = new byte[16384]; int n;
                while ((n = in.read(buf)) > 0) fo.write(buf, 0, n);
            }
            return out.length() > 1000;
        } catch (Exception e) { out.delete(); return false; }
        finally { if (c != null) c.disconnect(); }
    }

    /** Comprueba la clave contra TMDB; devuelve el código HTTP (200 = válida) o -1 sin red. */
    static int testKey(String key) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL("https://api.themoviedb.org/3/configuration?api_key=" + key).openConnection();
            c.setConnectTimeout(8000); c.setReadTimeout(8000);
            int code = c.getResponseCode(); c.disconnect(); return code;
        } catch (Exception e) { return -1; }
    }

    static final int MAX_OWN = 5;

    /** Fondos propios de una app (hasta 5, rotan solos): los elegidos desde su menú, o archivos «paquete.jpg», «paquete_2.jpg»… en la carpeta «backgrounds». */
    static List<File> ownBgs(Context c, String pkg) {
        List<File> l = new ArrayList<>();
        File[] fs = new File(c.getFilesDir(), "appbg/" + pkg).listFiles((d, n) -> n.endsWith(".jpg"));
        if (fs != null) { Arrays.sort(fs); l.addAll(Arrays.asList(fs)); }
        if (l.isEmpty()) {
            File dir = c.getExternalFilesDir("backgrounds");
            File[] ex = dir == null ? null : dir.listFiles((d, n) -> {
                String m = n.toLowerCase(Locale.US);
                return n.startsWith(pkg) && (m.endsWith(".jpg") || m.endsWith(".jpeg") || m.endsWith(".png") || m.endsWith(".webp"));
            });
            if (ex != null) { Arrays.sort(ex); for (File f : ex) if (l.size() < MAX_OWN) l.add(f); }
        }
        return l;
    }

    /** Borra las imágenes guardadas. */
    void clearCache() {
        File d = new File(ctx.getFilesDir(), "tmdb");
        File[] ps = d.listFiles();
        if (ps != null) for (File p : ps) { File[] fs = p.listFiles(); if (fs != null) for (File f : fs) f.delete(); p.delete(); }
        clear();
    }

    /** Lee una clave (32 caracteres hexadecimales) de un archivo de texto; null si no hay. */
    static String keyFromFile(File f) {
        try (InputStream in = new java.io.FileInputStream(f)) {
            byte[] b = new byte[(int) Math.min(f.length(), 4096)]; int n = in.read(b);
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\b[0-9a-fA-F]{32}\\b").matcher(new String(b, 0, Math.max(n, 0), "UTF-8"));
            return m.find() ? m.group().toLowerCase(Locale.US) : null;
        } catch (Exception e) { return null; }
    }
}
