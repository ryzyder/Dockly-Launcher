package com.dockly.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.C;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Apartado Video: reproduce listas M3U/M3U8 que añade el usuario y la pestaña «Videos» de su hoja.
 * Dockly no incluye ni ofrece listas ni contenido.
 */
@android.annotation.SuppressLint("UnsafeOptInUsageError")
public class VideoActivity extends Activity {
    static class Item { String name, group, url, logo; }

    /** Barra de progreso de cristal: lo reproducido y lo ya cargado. */
    static class Bar extends View {
        float played, buffered;
        final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        Bar(android.content.Context c) { super(c); }
        @Override protected void onDraw(android.graphics.Canvas cv) {
            float w = getWidth(), h = getHeight(), r = h / 2f;
            p.setColor(0x33FFFFFF); cv.drawRoundRect(0, 0, w, h, r, r, p);
            p.setColor(0x66FFFFFF); cv.drawRoundRect(0, 0, Math.max(h, w * buffered), h, r, r, p);
            p.setColor(0xFFFFFFFF); cv.drawRoundRect(0, 0, Math.max(h, w * played), h, r, r, p);
        }
    }

    SharedPreferences prefs; float d;
    boolean tv;                                       // true = sección TV (listas de canales); false = Video (videos sueltos)
    Set<String> favs = new HashSet<>();
    Set<String> hiddenUrls = new HashSet<>(), hiddenGroups = new HashSet<>();
    List<Item> playList = new ArrayList<>(); int playIdx;
    final StringBuilder digits = new StringBuilder();
    final java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(3);
    static final android.util.LruCache<String, android.graphics.Bitmap> logoCache = new android.util.LruCache<>(120);
    LinearLayout controls; Bar progress; TextView timeText;
    final Runnable ticker = new Runnable() {
        @Override public void run() { updateBar(); h.postDelayed(this, 500); }
    };
    final Handler h = new Handler(Looper.getMainLooper());
    FrameLayout root, playerLayer; TextView status, overlay;
    LinearLayout groupCol, list;
    ScrollView listScroll;
    SurfaceView surface;
    ExoPlayer player;
    final List<Item> items = new ArrayList<>();
    String cur = "all"; int shown = 80; volatile int sheetRows = -1;
    volatile boolean destroyed;
    volatile int valGen; String baseStatus = "";
    View bodyView, topBar;
    LinearLayout barRow;
    int lastListIdx = 0, visTotal = 0;
    Bar valBar; TextView cancelPill; volatile Set<String> currentDead = new HashSet<>();
    static final Map<String, long[]> probed = new java.util.concurrent.ConcurrentHashMap<>();      // url -> {hora, 1 viva / 0 caída}
    boolean playing;
    final Runnable hideOverlay = () -> { if (overlay != null) overlay.setVisibility(View.GONE); if (controls != null) controls.setVisibility(View.GONE); };

    int dp(int v) { return Math.round(v * d); }
    float dp(float v) { return v * d; }

    TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(sp); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    MainActivity.Glass glass(float r, float stroke, int a, int b, boolean strong) { return new MainActivity.Glass(r, stroke, a, b, strong); }

    TextView pill(String label, final Runnable click) {
        TextView t = text(label, 14, Color.WHITE, true);
        t.setPadding(dp(16), dp(8), dp(16), dp(8));
        t.setFocusable(true); t.setClickable(true); Pointer.hover(t); t.setDefaultFocusHighlightEnabled(false);
        t.setBackground(glass(dp(40), dp(1.2f), 0x40FFFFFF, 0x18FFFFFF, false));
        t.setDefaultFocusHighlightEnabled(false);
        t.setOnFocusChangeListener((v, f) -> {
            v.setBackground(f ? glass(dp(40), dp(2.5f), 0x66FFFFFF, 0x30FFFFFF, true) : glass(dp(40), dp(1.2f), 0x40FFFFFF, 0x18FFFFFF, false));
            MainActivity.Glass.pop(v, f, 1.08f);
        });
        t.setOnClickListener(v -> click.run());
        return t;
    }

    View space() { View v = new View(this); v.setLayoutParams(new LinearLayout.LayoutParams(dp(10), 1)); return v; }

    @Override protected void onCreate(Bundle b) {
        registerBackCallback();
        super.onCreate(b);
        d = getResources().getDisplayMetrics().density;
        prefs = getSharedPreferences("launcher", MODE_PRIVATE);
        MainActivity.Glass.init(prefs);
        tv = getIntent().getBooleanExtra("tv", false);
        favs = new HashSet<>(prefs.getStringSet("tvFav", new HashSet<String>()));
        hiddenUrls = new HashSet<>(prefs.getStringSet(tv ? "tvHidden" : "videoHidden", new HashSet<String>()));
        hiddenGroups = new HashSet<>(prefs.getStringSet(tv ? "tvHiddenGroups" : "videoHiddenGroups", new HashSet<String>()));
        root = new FrameLayout(this);
        root.setClipChildren(false);
        root.setBackground(Vista.section(this, prefs));

        TextView title = text(tv ? "TV" : Tr.t("Video"), 26, Color.WHITE, true);
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        tp.setMargins(dp(56), dp(24), 0, 0);
        root.addView(title, tp);
        status = text("", 14, 0xAAFFFFFF, false);
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        sp.setMargins(dp(56), dp(62), 0, 0);
        root.addView(status, sp);
        valBar = new Bar(this);
        valBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams vbp = new FrameLayout.LayoutParams(dp(460), dp(6), Gravity.TOP | Gravity.START);
        vbp.setMargins(dp(56), dp(86), 0, 0);
        root.addView(valBar, vbp);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setClipChildren(false); bar.setClipToPadding(false);
        bar.setPadding(dp(12), dp(10), dp(12), dp(10));
        bar.addView(pill(tv ? Tr.t("+ Lista") : Tr.t("+ Video"), this::addListDialog));
        bar.addView(space());
        bar.addView(pill(tv ? Tr.t("Mis listas") : Tr.t("Mis videos"), this::manageLists));
        bar.addView(space());
        bar.addView(pill(Tr.t("Actualizar"), this::reload));
        bar.addView(space());
        bar.addView(pill(Tr.t("Validar"), () -> validate(true)));
        cancelPill = pill(Tr.t("Cancelar"), this::cancelValidation);
        cancelPill.setVisibility(View.GONE);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
        clp.setMargins(dp(10), 0, 0, 0);
        bar.addView(cancelPill, clp);
        for (int i = 0; i < bar.getChildCount(); i++) { View v = bar.getChildAt(i); if (v.isFocusable()) v.setOnKeyListener(this::navBar); }
        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        bp.setMargins(0, dp(14), dp(44), 0);
        root.addView(bar, bp);
        barRow = bar;

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        FrameLayout.LayoutParams bdp = new FrameLayout.LayoutParams(-1, -1);
        bdp.setMargins(dp(48), dp(96), dp(48), dp(32));
        root.addView(body, bdp);
        bodyView = body; topBar = bar;

        ScrollView gs = new ScrollView(this);
        gs.setVerticalScrollBarEnabled(false);
        groupCol = new LinearLayout(this);
        groupCol.setOrientation(LinearLayout.VERTICAL);
        groupCol.setPadding(dp(12), dp(12), dp(12), dp(12));
        gs.addView(groupCol, new ScrollView.LayoutParams(-1, -2));
        gs.setBackground(glass(dp(26), dp(1.2f), 0x2AB4D2FF, 0x0C9BBCFF, false));
        body.addView(gs, new LinearLayout.LayoutParams(dp(260), -1));

        listScroll = new ScrollView(this);
        listScroll.setVerticalScrollBarEnabled(false);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(12), dp(12), dp(12), dp(40));
        listScroll.addView(list, new ScrollView.LayoutParams(-1, -2));
        listScroll.setBackground(glass(dp(26), dp(1.2f), 0x2AB4D2FF, 0x0C9BBCFF, false));
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(0, -1, 1f);
        ll.setMargins(dp(18), 0, 0, 0);
        body.addView(listScroll, ll);

        // capa del reproductor (oculta hasta reproducir)
        playerLayer = new FrameLayout(this);
        playerLayer.setBackgroundColor(Color.BLACK);
        playerLayer.setVisibility(View.GONE);
        surface = new SurfaceView(this);
        playerLayer.addView(surface, new FrameLayout.LayoutParams(-1, -1));
        overlay = text("", 20, Color.WHITE, true);
        overlay.setPadding(dp(22), dp(12), dp(22), dp(12));
        overlay.setBackground(glass(dp(30), dp(1.2f), 0x66000000, 0x44000000, false));
        FrameLayout.LayoutParams op = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        op.setMargins(dp(40), dp(32), 0, 0);
        playerLayer.addView(overlay, op);
        controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setPadding(dp(26), dp(14), dp(26), dp(16));
        controls.setBackground(glass(dp(26), dp(1.2f), 0x77000000, 0x55000000, false));
        timeText = text("", 15, Color.WHITE, true);
        progress = new Bar(this);
        controls.addView(timeText);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(-1, dp(8));
        barLp.setMargins(0, dp(8), 0, 0);
        controls.addView(progress, barLp);
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        cp.setMargins(dp(40), 0, dp(40), dp(32));
        playerLayer.addView(controls, cp);
        panelBox = new FrameLayout(this);
        panelBox.setVisibility(View.GONE);
        panelBox.setBackground(glass(dp(26), dp(1.2f), 0xCC0B1220, 0xCC0B1220, false));
        panelScroll = new ScrollView(this);
        panelScroll.setVerticalScrollBarEnabled(false);
        panelCol = new LinearLayout(this);
        panelCol.setOrientation(LinearLayout.VERTICAL);
        panelCol.setPadding(dp(10), dp(12), dp(10), dp(12));
        panelScroll.addView(panelCol, new ScrollView.LayoutParams(-1, -2));
        panelBox.addView(panelScroll, new FrameLayout.LayoutParams(-1, -1));
        FrameLayout.LayoutParams pbp = new FrameLayout.LayoutParams(dp(460), -1, Gravity.END);
        pbp.setMargins(0, dp(24), dp(24), dp(24));
        playerLayer.addView(panelBox, pbp);
        root.addView(playerLayer, new FrameLayout.LayoutParams(-1, -1));
        // mouse / air mouse: clic sobre la imagen = tecla OK (TV: abre la lista de canales; video: pausa/reanuda)
        playerLayer.setOnClickListener(v -> { if (playing && player != null && !panelOpen) handlePlayerKey(KeyEvent.KEYCODE_DPAD_CENTER); });

        setContentView(root);
        reload();
    }

    @Override protected void onDestroy() { destroyed = true; releasePlayer(); pool.shutdownNow(); super.onDestroy(); }

    @Override protected void onStop() { if (playing) stopPlayback(); super.onStop(); }

    // ---------- listas guardadas ----------
    String listKey() { return tv ? "videoLists" : "videoItems"; }

    List<String[]> savedLists() {      // {nombre, url}
        List<String[]> l = new ArrayList<>();
        for (String e : prefs.getStringSet(listKey(), new HashSet<String>())) {
            int i = e.indexOf('|');
            if (i > 0) l.add(new String[]{e.substring(0, i), e.substring(i + 1)});
        }
        return l;
    }

    void addListDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        final EditText name = new EditText(this); name.setSingleLine(true); name.setHint(Tr.t("Nombre (opcional)"));
        final EditText url = new EditText(this); url.setSingleLine(true); url.setHint(tv ? Tr.t("Enlace de la lista de canales (.m3u o .m3u8)") : Tr.t("Enlace del video (o de una lista)"));
        box.addView(name); box.addView(url);
        new AlertDialog.Builder(this).setTitle(tv ? Tr.t("Añadir lista de canales") : Tr.t("Añadir video")).setView(box)
            .setPositiveButton(Tr.t("Añadir"), (dlg, w) -> {
                String u = url.getText().toString().trim();
                if (!u.startsWith("http://") && !u.startsWith("https://")) { Toast.makeText(this, Tr.t("El enlace debe empezar por http:// o https://"), Toast.LENGTH_LONG).show(); return; }
                String n = name.getText().toString().trim().replace("|", " ");
                if (n.isEmpty()) n = (tv ? Tr.t("Lista ") : Tr.t("Video ")) + (savedLists().size() + 1);
                Set<String> s = new HashSet<>(prefs.getStringSet(listKey(), new HashSet<String>()));
                s.add(n + "|" + u);
                prefs.edit().putStringSet(listKey(), s).apply();
                reload();
            }).setNegativeButton(Tr.t("Cancelar"), null).show();
    }

    void manageLists() {
        final List<String[]> ls = savedLists();
        if (ls.isEmpty()) { Toast.makeText(this, tv ? Tr.t("Aún no has añadido listas. Usa «+ Lista».") : Tr.t("Aún no has añadido videos. Usa «+ Video»."), Toast.LENGTH_LONG).show(); return; }
        String[] names = new String[ls.size()];
        for (int i = 0; i < names.length; i++) names[i] = ls.get(i)[0] + Tr.t("  (quitar)");
        new AlertDialog.Builder(this).setTitle(tv ? Tr.t("Mis listas") : Tr.t("Mis videos")).setItems(names, (dlg, w) -> {
            Set<String> s = new HashSet<>(prefs.getStringSet(listKey(), new HashSet<String>()));
            s.remove(ls.get(w)[0] + "|" + ls.get(w)[1]);
            prefs.edit().putStringSet(listKey(), s).apply();
            reload();
        }).setNegativeButton(Tr.t("Cerrar"), null).show();
    }

    // ---------- carga ----------
    /** URL de la pestaña «Videos» (o «Canales» en TV) de la misma hoja que la Biblioteca (si está configurada). */
    String sheetUrl() {
        String u = StoreActivity.catalogUrl(prefs.getString("catalogUrl", ""));
        String tail = "/export?format=csv";
        if (u.startsWith("https://docs.google.com/spreadsheets/d/") && u.endsWith(tail))
            return u.substring(0, u.length() - tail.length()) + "/gviz/tq?tqx=out:csv&headers=1&sheet=" + (tv ? Tr.t("Canales") : Tr.t("Videos"));
        return "";
    }

    static String get(String url, int cap) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(StoreActivity.fresh(url)).openConnection();
        StoreActivity.noCache(c);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 10; TV) Dockly");
        c.setConnectTimeout(15000); c.setReadTimeout(25000); c.setInstanceFollowRedirects(true);
        if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
        String ct = c.getContentType() == null ? "" : c.getContentType().toLowerCase(Locale.ROOT);
        if (!ct.contains("mpegurl") && (ct.startsWith("video/") || ct.startsWith("audio/"))) throw new IOException(Tr.t("es un video, no una lista"));
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (InputStream in = c.getInputStream()) {
            byte[] buf = new byte[16384]; int n;
            while ((n = in.read(buf)) > 0) { bo.write(buf, 0, n); if (bo.size() > cap) throw new IOException(Tr.t("lista demasiado grande")); }
        }
        return bo.toString("UTF-8");
    }

    // ---------- caché de validación (se guarda en el equipo para no repetir comprobaciones) ----------
    static final long FRESH_MS = 24L * 3600 * 1000;           // un resultado vale 24 horas
    static java.io.File probeFile; static boolean probeLoaded;

    static synchronized void loadProbes(java.io.File dir) {
        if (probeLoaded) return;
        probeLoaded = true;
        new java.io.File(dir, "video_probe.txt").delete();               // caché de la comprobación anterior (menos estricta)
        probeFile = new java.io.File(dir, "video_probe2.txt");
        try (java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(new java.io.FileInputStream(probeFile), "UTF-8"))) {
            String line;
            while ((line = br.readLine()) != null) {
                int a = line.indexOf('|'), b = a < 0 ? -1 : line.indexOf('|', a + 1);
                if (b < 0) continue;
                try { probed.put(line.substring(b + 1), new long[]{Long.parseLong(line.substring(a + 1, b)), line.charAt(0) == '1' ? 1 : 0}); } catch (Exception ignored) { }
            }
        } catch (Exception ignored) { }
    }

    static synchronized void saveProbes() {
        if (probeFile == null) return;
        long now = System.currentTimeMillis();
        java.io.File tmp = new java.io.File(probeFile.getPath() + ".tmp");
        try (java.io.Writer w = new java.io.OutputStreamWriter(new java.io.FileOutputStream(tmp), "UTF-8")) {
            int n = 0;
            for (Map.Entry<String, long[]> e : probed.entrySet()) {
                if (now - e.getValue()[0] > FRESH_MS || ++n > 30000) continue;
                w.write((e.getValue()[1] == 1 ? "1|" : "0|") + e.getValue()[0] + "|" + e.getKey() + System.lineSeparator());
            }
        } catch (Exception e) { return; }
        if (probeFile.exists()) probeFile.delete();
        tmp.renameTo(probeFile);
    }

    /** -1 sin resultado reciente, 1 responde, 0 caído. */
    static int cachedState(String url) {
        long[] c = probed.get(url);
        if (c == null || System.currentTimeMillis() - c[0] > FRESH_MS) return -1;
        return (int) c[1];
    }

    static final String UA = "Mozilla/5.0 (Linux; Android 10; TV) Dockly";

    static class Resp { int code; String type = ""; String finalUrl; byte[] data = new byte[0]; }

    /** Pide los primeros bytes. Sigue las redirecciones a mano (también http<->https) para no dar por bueno un 3xx. */
    static Resp fetchHead(String url, int max, boolean range) throws IOException {
        String u = url;
        for (int hop = 0; hop < 5; hop++) {
            HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
            c.setConnectTimeout(4000); c.setReadTimeout(5000); c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", UA);
            if (range) c.setRequestProperty("Range", "bytes=0-" + (max - 1));
            int code = c.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new IOException(Tr.t("redirección sin destino"));
                u = new URL(new URL(u), loc).toString();
                continue;
            }
            Resp r = new Resp();
            r.code = code; r.finalUrl = u;
            String ct = c.getContentType();
            r.type = ct == null ? "" : ct.toLowerCase(Locale.ROOT);
            if (code == 200 || code == 206) {
                try (InputStream in = c.getInputStream()) {
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    byte[] buf = new byte[4096]; int n;
                    while (bo.size() < max && (n = in.read(buf, 0, Math.min(buf.length, max - bo.size()))) > 0) bo.write(buf, 0, n);
                    r.data = bo.toByteArray();
                }
            }
            c.disconnect();
            return r;
        }
        throw new IOException(Tr.t("demasiadas redirecciones"));
    }

    /** Comprobación real: lista (y su primer tramo de video) o los primeros bytes del flujo; descarta páginas de error. */
    static boolean probe(String url, int depth) {
        try {
            boolean maybeList = url.toLowerCase(Locale.ROOT).contains(".m3u");
            Resp r = fetchHead(url, 65536, !maybeList);
            if (r.code != 200 && r.code != 206) return false;                 // 403/451 (bloqueo por país), 404, etc.
            if (r.type.contains("text/html") || r.data.length == 0) return false;
            String head = new String(r.data, "UTF-8").replace(String.valueOf((char) 0xFEFF), "").trim();
            if (head.startsWith("#EXTM3U") || head.contains("#EXT-X-")) {
                String first = null;
                for (String ln : head.split(String.valueOf((char) 10))) {
                    String t = ln.trim();
                    if (!t.isEmpty() && !t.startsWith("#")) { first = t; break; }
                }
                if (first == null) return false;                              // lista vacía
                String child = new URL(new URL(r.finalUrl), first).toString();
                if (depth >= 2) return true;
                if (head.contains("#EXT-X-STREAM-INF")) return probe(child, depth + 1);      // lista maestra: mira la primera calidad
                Resp seg = fetchHead(child, 2048, true);                       // lista de tramos: mira que el primero exista
                if (seg.code != 200 && seg.code != 206) return false;
                return !seg.type.contains("text/html") && seg.data.length > 0 && seg.data[0] != '<';
            }
            if (head.startsWith("<") || head.startsWith("{")) return false;    // página o JSON de error
            return r.data.length >= 100 || r.type.startsWith("video/") || r.type.startsWith("audio/");
        } catch (Exception e) { return false; }
    }

    /** ¿Responde el enlace? Usa la caché guardada si es reciente. */
    static boolean isAlive(String url) {
        int st = cachedState(url);
        if (st >= 0) return st == 1;
        boolean ok = probe(url, 0);
        probed.put(url, new long[]{System.currentTimeMillis(), ok ? 1 : 0});
        return ok;
    }

    /** Quita de la lista (en pantalla) los enlaces caídos. Solo desde el hilo principal. */
    void removeDead(Set<String> dead) {
        if (dead.isEmpty()) return;
        java.util.Iterator<Item> itr = items.iterator();
        while (itr.hasNext()) if (dead.contains(itr.next().url)) itr.remove();
        Set<String> groups = new HashSet<>();
        for (Item it : items) groups.add(it.group);
        if (!"all".equals(cur) && !"fav".equals(cur) && !"hid".equals(cur) && !groups.contains(cur)) cur = "all";
        refreshGroups(); select(cur);
    }

    void showProgress(boolean on) {
        valBar.setVisibility(on ? View.VISIBLE : View.GONE);
        cancelPill.setVisibility(on ? View.VISIBLE : View.GONE);
    }

    void progress(int n, int total, int already, int deadN, long t0) {
        float frac = total == 0 ? 1f : n / (float) total;
        long el = System.currentTimeMillis() - t0;
        int did = Math.max(1, n - already);
        long left = el * (total - n) / did / 1000;
        String eta = n <= already ? "calculando…" : (left >= 90 ? "~" + (left / 60) + " min" : left + " s");
        status.setText(Tr.t("Validando ") + n + Tr.t(" de ") + total + " (" + Math.round(frac * 100) + " %) · " + deadN + Tr.t(" caídos · quedan ") + eta);
        valBar.played = frac; valBar.buffered = frac; valBar.invalidate();
    }

    /** Detiene la validación: se conserva y se aplica lo ya comprobado. */
    void cancelValidation() {
        valGen++;
        saveProbes();
        showProgress(false);
        int before = items.size();
        removeDead(new HashSet<>(currentDead));
        status.setText(baseStatus + Tr.t(" · Validación cancelada: ") + (before - items.size()) + Tr.t(" caídos quitados (lo comprobado se guardó)"));
    }

    /** Quita los enlaces que no responden. Lo ya comprobado en las últimas 24 h se aplica al instante; force = volver a comprobar todo. */
    void validate(final boolean force) {
        final int gen = ++valGen;
        loadProbes(getFilesDir());
        final List<String> urls = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Item it : items) if (seen.add(it.url)) urls.add(it.url);
        if (urls.isEmpty()) return;
        final String base = baseStatus;
        final List<String> todo = new ArrayList<>();
        final Set<String> dead = java.util.Collections.synchronizedSet(new HashSet<String>());
        int known = 0;
        for (String u : urls) {
            if (force) { probed.remove(u); todo.add(u); continue; }
            int st = cachedState(u);
            if (st < 0) todo.add(u); else { known++; if (st == 0) dead.add(u); }
        }
        final int total = urls.size(), already = known, before = items.size();
        currentDead = dead;
        removeDead(new HashSet<>(dead));                              // lo ya sabido se quita al momento
        if (todo.isEmpty()) {
            status.setText(base + " · " + (before - items.size()) + Tr.t(" caídos quitados (resultado guardado, sin comprobar de nuevo)"));
            return;
        }
        final long t0 = System.currentTimeMillis();
        showProgress(true);
        progress(already, total, already, dead.size(), t0);
        new Thread(() -> {
            java.util.concurrent.ExecutorService ex = java.util.concurrent.Executors.newFixedThreadPool(24);
            final java.util.concurrent.atomic.AtomicInteger done = new java.util.concurrent.atomic.AtomicInteger(already);
            for (final String u : todo) ex.execute(() -> {
                if (gen != valGen || destroyed) return;
                if (!isAlive(u)) dead.add(u);
                final int n = done.incrementAndGet();
                if (n % 5 == 0) h.post(() -> { if (gen == valGen) progress(n, total, already, dead.size(), t0); });
                if (n % 100 == 0) saveProbes();
            });
            ex.shutdown();
            try { ex.awaitTermination(90, java.util.concurrent.TimeUnit.MINUTES); } catch (InterruptedException e) { ex.shutdownNow(); }
            saveProbes();                                             // se guarda aunque se haya cancelado: lo comprobado no se pierde
            if (gen != valGen || destroyed) return;
            h.post(() -> {
                if (gen != valGen || destroyed) return;
                showProgress(false);
                removeDead(new HashSet<>(dead));
                status.setText(base + " · " + (before - items.size()) + Tr.t(" caídos quitados de ") + total + " (" + already + Tr.t(" ya estaban comprobados)"));
            });
        }).start();
    }

    /** Para comparar enlaces: sin esquema, sin «www.», sin fragmento ni barra final, y con el dominio en minúsculas. */
    static String normUrl(String u) {
        String t = u == null ? "" : u.trim();
        int hash = t.indexOf('#'); if (hash > 0) t = t.substring(0, hash);
        if (t.startsWith("https://")) t = t.substring(8); else if (t.startsWith("http://")) t = t.substring(7);
        if (t.startsWith("www.")) t = t.substring(4);
        int slash = t.indexOf('/');
        String host = slash < 0 ? t : t.substring(0, slash), rest = slash < 0 ? "" : t.substring(slash);
        while (rest.endsWith("/")) rest = rest.substring(0, rest.length() - 1);
        return host.toLowerCase(Locale.ROOT) + rest;
    }

    /** Extensiones de archivos de video/audio: no se descargan para ver si son listas. */
    static boolean isMediaFile(String url) {
        String u = url.toLowerCase(Locale.ROOT);
        int q = u.indexOf('?'); if (q > 0) u = u.substring(0, q);
        String[] ext = {".mp4", ".mkv", ".avi", ".webm", ".mov", ".ts", ".m4v", ".flv", ".mp3", ".aac", ".mpd", ".wmv", ".3gp"};
        for (String e : ext) if (u.endsWith(e)) return true;
        return false;
    }

    static String attr(String line, String key) {
        int i = line.indexOf(key + "=\"");
        if (i < 0) return "";
        int s = i + key.length() + 2, e = line.indexOf('"', s);
        return e < 0 ? "" : line.substring(s, e).trim();
    }

    /** Lista M3U (canales/vídeos) o, si es un único flujo HLS, un solo elemento. */
    static List<Item> parseM3u(String text, String defaultGroup, String srcUrl) {
        List<Item> out = new ArrayList<>();
        if (text.contains("#EXT-X-")) {                      // es un flujo HLS, no una lista
            Item it = new Item();
            String u = srcUrl; int q = u.indexOf('?'); if (q > 0) u = u.substring(0, q);
            it.name = u.substring(u.lastIndexOf('/') + 1); it.group = defaultGroup; it.url = srcUrl;
            out.add(it);
            return out;
        }
        String name = null, group = null, logo = null;
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("#EXTINF")) {
                int comma = line.indexOf(',', Math.max(0, line.lastIndexOf('"')));      // el nombre va tras la coma que sigue a los atributos
                name = comma >= 0 ? line.substring(comma + 1).trim() : "";
                group = attr(line, "group-title");
                logo = attr(line, "tvg-logo");
            } else if (line.startsWith("#")) {
                continue;
            } else if (line.startsWith("http://") || line.startsWith("https://")) {
                Item it = new Item();
                it.url = line;
                it.name = name == null || name.isEmpty() ? line.substring(line.lastIndexOf('/') + 1) : name;
                it.group = group == null || group.isEmpty() ? defaultGroup : group;
                it.logo = logo == null ? "" : logo;
                out.add(it);
                name = null; group = null; logo = null;
                if (out.size() >= 50000) break;
            }
        }
        return out;
    }

    /** Una URL es un video/canal suelto o una lista M3U completa: se decide por su contenido. */
    List<Item> resolve(String name, String url, String group, String logo, boolean strict) throws IOException {
        if (!isMediaFile(url)) {
            String body = null;
            try { body = get(url, 25000000); } catch (IOException e) { if (strict) throw e; }
            if (body != null && body.contains("#EXTINF")) {
                List<Item> got = parseM3u(body, group, url);
                if (!body.contains("#EXT-X-TARGETDURATION") && !body.contains("#EXT-X-STREAM-INF")) return got;
            } else if (body != null && strict && !body.contains("#EXT-X-")) {
                throw new IOException(Tr.t("no parece una lista M3U"));
            }
        }
        List<Item> one = new ArrayList<>();
        Item it = new Item(); it.name = name; it.group = group; it.url = url; it.logo = logo == null ? "" : logo;
        one.add(it);
        return one;
    }

    void reload() {
        valGen++;
        showProgress(false);
        status.setText(tv ? Tr.t("Cargando canales…") : Tr.t("Cargando videos…"));
        final List<String[]> ls = savedLists();
        final String sheet = sheetUrl();
        final String tab = tv ? Tr.t("Canales") : Tr.t("Videos");
        new Thread(() -> {
            final List<Item> res = new ArrayList<>();
            final StringBuilder errs = new StringBuilder();
            sheetRows = -1;
            for (String[] l : ls) {
                try {
                    List<Item> got = resolve(l[0], l[1], tv ? l[0] : Tr.t("Mis videos"), "", tv);
                    res.addAll(got);
                    errs.append(l[0]).append(": ").append(got.size()).append(tv ? Tr.t(" canales  ") : Tr.t(" videos  "));
                } catch (Exception e) { errs.append(l[0]).append(": ERROR ").append(e.getClass().getSimpleName()).append(" ").append(e.getMessage()).append("  "); }
            }
            if (!sheet.isEmpty()) {
                try {
                    List<List<String>> rows = StoreActivity.csv(get(sheet, 2000000));
                    int hi = StoreActivity.headerAt(rows, "nombre", "enlace");
                    if (hi >= 0) {
                        Map<String, Integer> col = new HashMap<>();
                        for (int i = 0; i < rows.get(hi).size(); i++) col.put(StoreActivity.norm(rows.get(hi).get(i)), i);
                        if (!col.containsKey("paquete")) {      // con «paquete» es la Biblioteca: no existe esa pestaña
                            sheetRows = rows.size() - hi - 1;
                            for (int r = hi + 1; r < rows.size(); r++) {
                                List<String> row = rows.get(r);
                                String nm = StoreActivity.cell(row, col, "nombre"), u = StoreActivity.cell(row, col, "enlace");
                                String g = StoreActivity.cell(row, col, "grupo");
                                if (g.isEmpty()) g = StoreActivity.cell(row, col, "categoria");
                                if (g.isEmpty()) g = tv ? Tr.t("Mi hoja") : Tr.t("Mis videos");
                                if (nm.isEmpty() || !(u.startsWith("http://") || u.startsWith("https://"))) continue;
                                try { res.addAll(resolve(nm, u, g, StoreActivity.cell(row, col, "logo"), false)); } catch (Exception ignored) { }
                            }
                        }
                    }
                } catch (Exception e) { errs.append(Tr.t("Hoja ")).append(tab).append(": ERROR ").append(e.getMessage()).append("  "); }
                if (sheetRows >= 0) errs.append(Tr.t("Hoja ")).append(tab).append(": ").append(sheetRows).append(Tr.t(" filas  "));
                else if (errs.indexOf(Tr.t("Hoja ") + tab) < 0) errs.append(Tr.t("Hoja ")).append(tab).append(Tr.t(": pestaña no encontrada  "));
            }
            try {
                DocklyList list=ListSource.current(this);
                int initial=res.size();
                for (DocklyList.Source src : tv ? list.channels : list.videos) {
                    Item it=new Item(); it.name=src.name; it.group=src.group; it.url=src.url; it.logo=src.logo;
                    res.add(it);
                }
                if(tv) for (DocklyList.Source src:list.playlists) {
                    try { res.addAll(resolve(src.name,src.url,src.name,"",true)); }
                    catch(Exception e){errs.append(src.name).append(" · ERROR  ");}
                }
                if(res.size()>initial)errs.append("Dockly List · ").append(res.size()-initial).append("  ");
            }catch(IOException e){errs.append("Dockly List · ERROR  ");}
            final int before = res.size();
            if (prefs.getBoolean("dedupe", true)) {                // filtro global: un mismo enlace solo una vez
                Set<String> seen = new HashSet<>();
                List<Item> uniq = new ArrayList<>();
                for (Item it : res) if (seen.add(normUrl(it.url))) uniq.add(it);
                res.clear(); res.addAll(uniq);
            }
            final int removed = before - res.size();
            h.post(() -> {
                if (destroyed) return;
                items.clear(); items.addAll(res);
                cur = "all";
                refreshGroups();
                select("all");
                baseStatus = items.isEmpty() ? (errs.length() > 0 ? Tr.t("Sin elementos · ") + errs : (tv ? Tr.t("Sin listas todavía") : Tr.t("Sin videos todavía"))) : items.size() + (tv ? Tr.t(" canales · ") : Tr.t(" videos · ")) + (removed > 0 ? removed + Tr.t(" repetidos quitados · ") : "") + errs;
                status.setText(baseStatus);
                if (prefs.getBoolean("validate", false) && !items.isEmpty()) validate(false);
            });
        }).start();
    }

    // ---------- interfaz ----------
    boolean isHidden(Item it) { return hiddenUrls.contains(it.url) || hiddenGroups.contains(it.group); }

    void saveHidden() {
        prefs.edit().putStringSet(tv ? "tvHidden" : "videoHidden", new HashSet<>(hiddenUrls))
            .putStringSet(tv ? "tvHiddenGroups" : "videoHiddenGroups", new HashSet<>(hiddenGroups)).apply();
    }

    void refreshGroups() {
        groupCol.removeAllViews();
        Map<String, Integer> cnt = new LinkedHashMap<>();
        int nf = 0, nh = 0, nv = 0;
        for (Item it : items) {
            if (isHidden(it)) { nh++; continue; }
            nv++;
            cnt.put(it.group, cnt.containsKey(it.group) ? cnt.get(it.group) + 1 : 1);
            if (favs.contains(it.url)) nf++;
        }
        addGroupRow("all", Tr.t("Todos (") + nv + ")");
        if (tv && nf > 0) addGroupRow("fav", Tr.t("★ Favoritos (") + nf + ")");
        for (Map.Entry<String, Integer> e : cnt.entrySet()) addGroupRow(e.getKey(), e.getKey() + " (" + e.getValue() + ")");
        if (nh > 0) addGroupRow("hid", Tr.t("Ocultos (") + nh + ")");
    }

    void addGroupRow(final String id, String label) {
        TextView tv = text(label, 16, Color.WHITE, true);
        tv.setTag(id); tv.setSingleLine(true); tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tv.setPadding(dp(16), dp(11), dp(16), dp(11));
        tv.setFocusable(true); tv.setClickable(true); Pointer.hover(tv); tv.setDefaultFocusHighlightEnabled(false);
        tv.setBackground(id.equals(cur) ? glass(dp(14), dp(1f), 0x22FFFFFF, 0x10FFFFFF, false) : null);
        tv.setDefaultFocusHighlightEnabled(false);
        tv.setOnFocusChangeListener((v, f) -> {
            if (f) { if (!id.equals(cur)) select(id); v.setBackground(glass(dp(14), dp(2.5f), 0x30FFFFFF, 0x18FFFFFF, true)); }
            else v.setBackground(id.equals(cur) ? glass(dp(14), dp(1f), 0x22FFFFFF, 0x10FFFFFF, false) : null);
        });
        tv.setOnClickListener(v -> { if (list.getChildCount() > 0) list.getChildAt(0).requestFocus(); });
        tv.setOnLongClickListener(v -> { groupMenu(id); return true; });
        tv.setOnKeyListener(this::navGroup);
        groupCol.addView(tv, new LinearLayout.LayoutParams(-1, -2));
    }

    void select(String id) {
        cur = id; shown = 80; lastListIdx = 0;
        for (int i = 0; i < groupCol.getChildCount(); i++) {
            View v = groupCol.getChildAt(i);
            if (!v.hasFocus()) v.setBackground(id.equals(v.getTag()) ? glass(dp(14), dp(1f), 0x22FFFFFF, 0x10FFFFFF, false) : null);
        }
        fillList();
    }

    // ---------- navegación con el mando: dos columnas independientes que dan la vuelta ----------
    void focusGroup() {
        for (int i = 0; i < groupCol.getChildCount(); i++) {
            View v = groupCol.getChildAt(i);
            if (cur.equals(v.getTag())) { v.requestFocus(); return; }
        }
        if (groupCol.getChildCount() > 0) groupCol.getChildAt(0).requestFocus();
    }

    void focusList() {
        int n = list.getChildCount();
        if (n > 0) list.getChildAt(Math.max(0, Math.min(lastListIdx, n - 1))).requestFocus();
    }

    boolean navGroup(View v, int code, KeyEvent ev) {
        if (ev.getAction() != KeyEvent.ACTION_DOWN) return false;
        int n = groupCol.getChildCount(), i = groupCol.indexOfChild(v);
        if (code == KeyEvent.KEYCODE_DPAD_DOWN && i == n - 1) { groupCol.getChildAt(0).requestFocus(); return true; }
        if (code == KeyEvent.KEYCODE_DPAD_UP) { if (i == 0) focusBar(); else groupCol.getChildAt(i - 1).requestFocus(); return true; }
        if (code == KeyEvent.KEYCODE_DPAD_RIGHT) { focusList(); return true; }
        if (code == KeyEvent.KEYCODE_DPAD_LEFT) return true;
        return false;
    }

    /** Barra de arriba (+ Lista/Video, Mis listas/videos, Actualizar, Validar): alcanzable con arriba desde el primer grupo. */
    List<View> barPills() {
        List<View> l = new ArrayList<>();
        if (barRow == null) return l;
        for (int i = 0; i < barRow.getChildCount(); i++) {
            View v = barRow.getChildAt(i);
            if (v.isFocusable() && v.getVisibility() == View.VISIBLE) l.add(v);
        }
        return l;
    }

    void focusBar() { List<View> l = barPills(); if (!l.isEmpty()) l.get(0).requestFocus(); }

    boolean navBar(View v, int code, KeyEvent ev) {
        if (ev.getAction() != KeyEvent.ACTION_DOWN) return false;
        List<View> l = barPills(); int i = l.indexOf(v), n = l.size();
        if (i < 0 || n == 0) return false;
        if (code == KeyEvent.KEYCODE_DPAD_LEFT) { if (i > 0) l.get(i - 1).requestFocus(); return true; }
        if (code == KeyEvent.KEYCODE_DPAD_RIGHT) { if (i < n - 1) l.get(i + 1).requestFocus(); return true; }
        if (code == KeyEvent.KEYCODE_DPAD_UP) return true;
        if (code == KeyEvent.KEYCODE_DPAD_DOWN) { focusGroup(); return true; }
        return false;
    }

    boolean navList(View v, int code, KeyEvent ev) {
        if (ev.getAction() != KeyEvent.ACTION_DOWN) return false;
        int n = list.getChildCount(), i = list.indexOfChild(v);
        if (code == KeyEvent.KEYCODE_DPAD_LEFT) { focusGroup(); return true; }
        if (code == KeyEvent.KEYCODE_DPAD_RIGHT) return true;
        if (code == KeyEvent.KEYCODE_DPAD_DOWN && i == n - 1) { lastListIdx = 0; list.getChildAt(0).requestFocus(); return true; }
        if (code == KeyEvent.KEYCODE_DPAD_UP && i == 0) {
            if (shown < visTotal) { shown = visTotal; fillList(); n = list.getChildCount(); }        // muestra todo para llegar al último canal
            if (n > 0) list.getChildAt(n - 1).requestFocus();
            return true;
        }
        return false;
    }

    /** Iconos de la lista principal: solo los cercanos al cursor. */
    void ensureListLogos(int center) {
        if (!tv) return;
        int from = Math.max(0, center - 12), to = Math.min(list.getChildCount(), center + 30);
        for (int k = from; k < to; k++) {
            View v = list.getChildAt(k);
            if (!(v instanceof LinearLayout) || !(v.getTag() instanceof Item)) continue;
            ImageView iv = (ImageView) ((LinearLayout) v).getChildAt(1);
            Item it = (Item) v.getTag();
            if (iv.getTag() == null && it.logo != null && !it.logo.isEmpty()) loadLogo(it.logo, iv);
        }
    }

    List<Item> visible() {
        List<Item> l = new ArrayList<>();
        for (Item it : items) {
            boolean hid = isHidden(it);
            if ("hid".equals(cur)) { if (hid) l.add(it); continue; }
            if (hid) continue;
            if ("all".equals(cur) || ("fav".equals(cur) ? favs.contains(it.url) : it.group.equals(cur))) l.add(it);
        }
        return l;
    }

    void afterHideChange() {
        saveHidden();
        refreshGroups();
        if (!"all".equals(cur) && visible().isEmpty()) cur = "all";
        select(cur);
        if (list.getChildCount() > 0) list.getChildAt(0).requestFocus();
    }

    /** Pulsación larga en un canal/video: favorito, ocultar o volver a mostrar. */
    void itemMenu(final Item it) {
        final List<String> names = new ArrayList<>(); final List<Runnable> acts = new ArrayList<>();
        if (isHidden(it)) {
            names.add(Tr.t("Mostrar de nuevo"));
            acts.add(() -> {
                hiddenUrls.remove(it.url);
                if (hiddenGroups.remove(it.group)) Toast.makeText(this, Tr.t("Grupo «") + it.group + Tr.t("» mostrado de nuevo"), Toast.LENGTH_SHORT).show();
                afterHideChange();
            });
        } else {
            if (tv) { names.add(favs.contains(it.url) ? Tr.t("Quitar de favoritos") : Tr.t("★ Añadir a favoritos")); acts.add(() -> toggleFav(it)); }
            names.add(tv ? Tr.t("Ocultar este canal") : Tr.t("Ocultar este video"));
            acts.add(() -> { hiddenUrls.add(it.url); Toast.makeText(this, Tr.t("Oculto. Lo encuentras en «Ocultos»"), Toast.LENGTH_SHORT).show(); afterHideChange(); });
        }
        names.add(Tr.t("Cancelar")); acts.add(() -> { });
        new AlertDialog.Builder(this).setTitle(it.name).setItems(names.toArray(new String[0]), (dlg, w) -> acts.get(w).run()).show();
    }

    /** Pulsación larga en un grupo: ocultarlo entero, o restaurar todo en «Ocultos». */
    void groupMenu(final String id) {
        if ("all".equals(id) || "fav".equals(id)) return;
        final List<String> names = new ArrayList<>(); final List<Runnable> acts = new ArrayList<>();
        if ("hid".equals(id)) {
            names.add(Tr.t("Mostrar todos los ocultos"));
            acts.add(() -> { hiddenUrls.clear(); hiddenGroups.clear(); afterHideChange(); });
        } else {
            names.add(Tr.t("Ocultar el grupo «") + id + "»");
            acts.add(() -> { hiddenGroups.add(id); Toast.makeText(this, Tr.t("Grupo oculto. Lo encuentras en «Ocultos»"), Toast.LENGTH_SHORT).show(); afterHideChange(); });
        }
        names.add(Tr.t("Cancelar")); acts.add(() -> { });
        new AlertDialog.Builder(this).setTitle("hid".equals(id) ? Tr.t("Ocultos") : id).setItems(names.toArray(new String[0]), (dlg, w) -> acts.get(w).run()).show();
    }

    void toggleFav(Item it) {
        if (!favs.remove(it.url)) favs.add(it.url);
        prefs.edit().putStringSet("tvFav", new HashSet<>(favs)).apply();
        Toast.makeText(this, favs.contains(it.url) ? Tr.t("Añadido a favoritos") : Tr.t("Quitado de favoritos"), Toast.LENGTH_SHORT).show();
        refreshGroups();
        if ("fav".equals(cur) && visible().isEmpty()) cur = "all";
        select(cur);
    }

    void loadLogo(final String url, final ImageView iv) {
        android.graphics.Bitmap cached = logoCache.get(url);
        if (cached != null) { iv.setImageBitmap(cached); return; }
        iv.setTag(url);
        try {
            pool.execute(() -> {
                try {
                    HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                    c.setConnectTimeout(8000); c.setReadTimeout(8000);
                    if (c.getResponseCode() != 200) return;
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    try (InputStream in = c.getInputStream()) {
                        byte[] buf = new byte[8192]; int n;
                        while ((n = in.read(buf)) > 0) { bo.write(buf, 0, n); if (bo.size() > 1500000) return; }
                    }
                    byte[] raw = bo.toByteArray();
                    android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options(); o.inJustDecodeBounds = true;
                    android.graphics.BitmapFactory.decodeByteArray(raw, 0, raw.length, o);
                    android.graphics.BitmapFactory.Options o2 = new android.graphics.BitmapFactory.Options();
                    o2.inSampleSize = Math.max(1, o.outWidth / 160);
                    final android.graphics.Bitmap bm = android.graphics.BitmapFactory.decodeByteArray(raw, 0, raw.length, o2);
                    if (bm == null) return;
                    logoCache.put(url, bm);
                    h.post(() -> { if (url.equals(iv.getTag())) iv.setImageBitmap(bm); });
                } catch (Throwable ignored) { }
            });
        } catch (Exception ignored) { }
    }

    void fillList() {
        list.removeAllViews();
        final List<Item> l = visible();
        visTotal = l.size();
        if (l.isEmpty()) {
            TextView t = text(tv
                ? Tr.t("No hay canales todavía.\n\n• «+ Lista»: añade el enlace de tu lista M3U o M3U8 (por ejemplo, de Pastebin).\n• O crea en tu hoja (la de la Biblioteca) una pestaña «Canales» con las columnas nombre, enlace, grupo y logo.\n\nEn la lista: OK reproduce y una pulsación larga permite marcar favorito u ocultar un canal (o un grupo entero desde la columna de la izquierda).\nDockly no incluye listas: usa solo contenido que tengas derecho a ver.")
                : Tr.t("No hay videos todavía.\n\n• «+ Video»: añade el enlace de un video.\n• O crea en tu hoja (la de la Biblioteca) una pestaña «Videos» con las columnas nombre, grupo y enlace.\n\nPara listas de canales usa la sección TV.\nDockly no incluye contenido: usa solo lo que tengas derecho a ver."), 16, 0xCCFFFFFF, false);
            t.setPadding(dp(10), dp(10), dp(10), dp(10));
            list.addView(t);
            return;
        }
        int end = Math.min(l.size(), shown);
        for (int i = 0; i < end; i++) {
            final Item it = l.get(i); final int idx = i;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL); row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(14), dp(8), dp(18), dp(8));
            if (tv) {
                TextView num = text(String.valueOf(i + 1), 15, 0xAAFFFFFF, true);
                num.setMinWidth(dp(44));
                row.addView(num);
                ImageView logo = new ImageView(this);
                logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
                LinearLayout.LayoutParams lg = new LinearLayout.LayoutParams(dp(48), dp(32));
                lg.setMargins(0, 0, dp(14), 0);
                row.addView(logo, lg);
            }
            TextView nm = text((tv && favs.contains(it.url) ? "★ " : "") + it.name, 17, Color.WHITE, true);
            nm.setSingleLine(true); nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.addView(nm, new LinearLayout.LayoutParams(0, -2, 1f));
            row.setTag(it);
            row.setFocusable(true); row.setClickable(true); Pointer.hover(row); row.setDefaultFocusHighlightEnabled(false);
            row.setDefaultFocusHighlightEnabled(false);
            row.setOnFocusChangeListener((v, f) -> {
                v.setBackground(f ? glass(dp(14), dp(2.5f), 0x30FFFFFF, 0x18FFFFFF, true) : null);
                if (f) { lastListIdx = idx; ensureListLogos(idx); }
            });
            row.setOnKeyListener(this::navList);
            row.setOnClickListener(v -> play(l, idx));
            row.setOnLongClickListener(v -> { itemMenu(it); return true; });
            list.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        if (l.size() > end) {
            final int rest = l.size() - end;
            TextView more = pill(Tr.t("Mostrar más (") + rest + ")", () -> { shown += 80; fillList(); });
            LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-2, -2);
            mp.setMargins(0, dp(8), 0, 0);
            more.setOnKeyListener(this::navList);
            list.addView(more, mp);
        }
        ensureListLogos(0);
    }

    // ---------- reproducción ----------
    void play(List<Item> l, int i) { playList = l; playIdx = i; startItem(l.get(i)); }

    void zap(int delta) {
        if (playList.size() < 2) return;
        playIdx = (playIdx + delta + playList.size()) % playList.size();
        startItem(playList.get(playIdx));
    }

    void digit(int dg) {
        digits.append(dg);
        showOverlay(Tr.t("Canal ") + digits, true);
        h.removeCallbacks(digitGo);
        h.postDelayed(digitGo, 1600);
    }

    final Runnable digitGo = () -> {
        int n;
        try { n = Integer.parseInt(digits.toString()); } catch (Exception e) { n = -1; }
        digits.setLength(0);
        if (n >= 1 && n <= playList.size()) { playIdx = n - 1; startItem(playList.get(playIdx)); }
        else showOverlay(Tr.t("No existe ese canal"), false);
    };

    void startItem(Item it) {
        releasePlayer();
        try {
            DefaultLoadControl lc = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(25000, 60000, 2500, 5000)     // más búfer: arranca con 2,5 s y mantiene hasta 60 s
                .setTargetBufferBytes(48 * 1024 * 1024)
                .setPrioritizeTimeOverSizeThresholds(false)
                .build();
            player = new ExoPlayer.Builder(this).setLoadControl(lc).build();
            player.setVideoSurfaceView(surface);
            player.addListener(new Player.Listener() {
                @Override public void onPlayerError(PlaybackException e) {
                    showOverlay(Tr.t("No se pudo reproducir: ") + e.getErrorCodeName(), true);
                }
                @Override public void onPlaybackStateChanged(int st) {
                    if (st == Player.STATE_BUFFERING) showOverlay(Tr.t("Cargando…"), true);
                    else if (st == Player.STATE_READY) showOverlay(title, false);
                    else if (st == Player.STATE_ENDED) stopPlayback();
                }
            });
            title = (tv ? (playIdx + 1) + " · " : "") + it.name;
            player.setMediaItem(MediaItem.fromUri(it.url));
            player.prepare();
            player.play();
            playing = true;
            h.removeCallbacks(ticker); h.post(ticker);
            playerLayer.setVisibility(View.VISIBLE);
            bodyView.setVisibility(View.INVISIBLE); topBar.setVisibility(View.INVISIBLE);      // que el foco no se escape a la lista de atrás
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            showOverlay(title, false);
        } catch (Exception e) {
            Toast.makeText(this, Tr.t("No se pudo iniciar el reproductor"), Toast.LENGTH_LONG).show();
            stopPlayback();
        }
    }

    String title = "";

    void showOverlay(String msg, boolean persistent) {
        overlay.setText(msg);
        overlay.setVisibility(View.VISIBLE);
        controls.setVisibility(View.VISIBLE);
        updateBar();
        h.removeCallbacks(hideOverlay);
        if (!persistent) h.postDelayed(hideOverlay, 3500);
    }

    static String clock(long ms) {
        long s = Math.max(0, ms / 1000), hh = s / 3600, mm = (s % 3600) / 60, ss = s % 60;
        return hh > 0 ? String.format(Locale.ROOT, "%d:%02d:%02d", hh, mm, ss) : String.format(Locale.ROOT, "%02d:%02d", mm, ss);
    }

    void updateBar() {
        if (player == null || controls == null || controls.getVisibility() != View.VISIBLE) return;
        long dur = player.getDuration(), pos = player.getCurrentPosition(), buf = player.getBufferedPosition();
        if (dur == C.TIME_UNSET || dur <= 0 || player.isCurrentMediaItemLive()) {
            timeText.setText(Tr.t("EN VIVO · ") + clock(buf - pos > 0 ? buf - pos : 0) + Tr.t(" de búfer"));
            progress.played = 1f; progress.buffered = 1f;
        } else {
            timeText.setText(clock(pos) + " / " + clock(dur) + Tr.t("   ·   cargado hasta ") + clock(buf));
            progress.played = Math.min(1f, pos / (float) dur); progress.buffered = Math.min(1f, buf / (float) dur);
        }
        progress.invalidate();
    }

    void releasePlayer() {
        h.removeCallbacks(ticker);
        if (player != null) { try { player.release(); } catch (Exception ignored) { } player = null; }
    }

    void stopPlayback() {
        closePanel();
        releasePlayer();
        playing = false;
        playerLayer.setVisibility(View.GONE);
        bodyView.setVisibility(View.VISIBLE); topBar.setVisibility(View.VISIBLE);
        if (list.getChildCount() > 0) list.getChildAt(Math.max(0, Math.min(playIdx, list.getChildCount() - 1))).requestFocus();     // vuelve al canal que veías
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    boolean panelOpen; FrameLayout panelBox; ScrollView panelScroll; LinearLayout panelCol;

    /** Lista de canales encima del video (OK en TV): elegir uno lo reproduce. */
    void openPanel() {
        if (playList.isEmpty()) return;
        panelCol.removeAllViews();
        int from = 0, to = Math.min(playList.size(), 5000);
        View focusMe = null;
        for (int i = from; i < to; i++) {
            final int idx = i; Item it = playList.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL); row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(14), dp(8), dp(14), dp(8));
            row.setTag(it);
            TextView num = text(String.valueOf(i + 1), 15, 0xAAFFFFFF, true);
            num.setMinWidth(dp(44));
            row.addView(num);
            ImageView logo = new ImageView(this);
            logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams lg = new LinearLayout.LayoutParams(dp(48), dp(32));
            lg.setMargins(0, 0, dp(12), 0);
            row.addView(logo, lg);
            TextView nm = text((favs.contains(it.url) ? "★ " : "") + it.name, 17, Color.WHITE, true);
            nm.setSingleLine(true); nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.addView(nm, new LinearLayout.LayoutParams(0, -2, 1f));
            row.setFocusable(true); row.setClickable(true); Pointer.hover(row); row.setDefaultFocusHighlightEnabled(false);
            row.setBackground(i == playIdx ? glass(dp(14), dp(1f), 0x33FFFFFF, 0x1AFFFFFF, false) : null);
            final boolean cur2 = i == playIdx;
            row.setDefaultFocusHighlightEnabled(false);
            row.setOnFocusChangeListener((v, f) -> {
                v.setBackground(f ? glass(dp(14), dp(2.5f), 0x40FFFFFF, 0x20FFFFFF, true) : (cur2 ? glass(dp(14), dp(1f), 0x33FFFFFF, 0x1AFFFFFF, false) : null));
                if (f) ensureLogos(idx);
            });
            row.setOnClickListener(v -> { playIdx = idx; closePanel(); startItem(playList.get(idx)); });
            panelCol.addView(row, new LinearLayout.LayoutParams(-1, -2));
            if (i == playIdx) focusMe = row;
        }
        panelBox.setVisibility(View.VISIBLE);
        panelOpen = true;
        final View fm = focusMe;
        ensureLogos(playIdx);
        if (fm != null) { fm.requestFocus(); panelScroll.post(() -> panelScroll.scrollTo(0, Math.max(0, fm.getTop() - dp(160)))); }
    }

    /** Carga los iconos de los canales cercanos al cursor (no los 2000 de golpe). */
    void ensureLogos(int center) {
        int from = Math.max(0, center - 12), to = Math.min(panelCol.getChildCount(), center + 28);
        for (int k = from; k < to; k++) {
            View v = panelCol.getChildAt(k);
            if (!(v instanceof LinearLayout) || !(v.getTag() instanceof Item)) continue;
            ImageView iv = (ImageView) ((LinearLayout) v).getChildAt(1);
            Item it = (Item) v.getTag();
            if (iv.getTag() == null && it.logo != null && !it.logo.isEmpty()) loadLogo(it.logo, iv);
        }
    }

    void closePanel() { panelBox.setVisibility(View.GONE); panelOpen = false; }

    /** Teclas durante la reproducción: se atienden antes que las vistas de la lista oculta. */
    boolean handlePlayerKey(int code) {
        if (tv && code >= KeyEvent.KEYCODE_0 && code <= KeyEvent.KEYCODE_9) { digit(code - KeyEvent.KEYCODE_0); return true; }
        boolean seekable = player.isCurrentMediaItemSeekable() && !player.isCurrentMediaItemLive();
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_NUMPAD_ENTER:
                if (tv) { openPanel(); return true; }
                if (player.isPlaying()) { player.pause(); showOverlay(Tr.t("Pausa · ") + title, true); } else { player.play(); showOverlay(title, false); }
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                if (player.isPlaying()) { player.pause(); showOverlay(Tr.t("Pausa · ") + title, true); } else { player.play(); showOverlay(title, false); }
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY: player.play(); showOverlay(title, false); return true;
            case KeyEvent.KEYCODE_MEDIA_PAUSE: player.pause(); showOverlay(Tr.t("Pausa · ") + title, true); return true;
            case KeyEvent.KEYCODE_CHANNEL_UP: case KeyEvent.KEYCODE_PAGE_UP: zap(1); return true;
            case KeyEvent.KEYCODE_CHANNEL_DOWN: case KeyEvent.KEYCODE_PAGE_DOWN: zap(-1); return true;
            case KeyEvent.KEYCODE_DPAD_UP:                      // como en una lista: arriba = anterior
                if (tv) { zap(-1); return true; }
                if (seekable) { player.seekTo(Math.max(0, player.getCurrentPosition() - 60000)); showOverlay("-1 min · " + title, false); }
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:                    // abajo = siguiente
                if (tv) { zap(1); return true; }
                if (seekable) { player.seekTo(player.getCurrentPosition() + 60000); showOverlay("+1 min · " + title, false); }
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT: case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                if (seekable) { player.seekTo(player.getCurrentPosition() + 10000); showOverlay("+10 s · " + title, false); }
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT: case KeyEvent.KEYCODE_MEDIA_REWIND:
                if (seekable) { player.seekTo(Math.max(0, player.getCurrentPosition() - 10000)); showOverlay("-10 s · " + title, false); }
                return true;
            default: return false;               // volumen, inicio, etc.: los gestiona el sistema
        }
    }

    @android.annotation.SuppressLint("GestureBackNavigation")
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (playing && panelOpen && e.getAction() == KeyEvent.ACTION_DOWN) {
            int c = e.getKeyCode();
            if (c == KeyEvent.KEYCODE_DPAD_UP || c == KeyEvent.KEYCODE_DPAD_DOWN) {
                int n = panelCol.getChildCount();
                View f = panelCol.getFocusedChild();
                int i = f == null ? -1 : panelCol.indexOfChild(f);
                if (n > 0 && (i < 0 || (c == KeyEvent.KEYCODE_DPAD_UP && i == 0) || (c == KeyEvent.KEYCODE_DPAD_DOWN && i == n - 1))) {
                    int target = i < 0 ? Math.min(playIdx, n - 1) : (c == KeyEvent.KEYCODE_DPAD_UP ? n - 1 : 0);      // da la vuelta: del primero al último y al revés
                    final View t = panelCol.getChildAt(target);
                    t.requestFocus();
                    panelScroll.post(() -> panelScroll.scrollTo(0, Math.max(0, t.getTop() - dp(160))));
                    return true;
                }
            } else if (c == KeyEvent.KEYCODE_DPAD_LEFT || c == KeyEvent.KEYCODE_DPAD_RIGHT) {
                return true;                                  // el cursor no sale del panel
            }
        }
        if (playing && player != null && !panelOpen && e.getKeyCode() != KeyEvent.KEYCODE_BACK) {
            if (e.getAction() == KeyEvent.ACTION_DOWN) { if (handlePlayerKey(e.getKeyCode())) return true; }
            else if (e.getAction() == KeyEvent.ACTION_UP && isPlayerKey(e.getKeyCode())) return true;
        }
        return super.dispatchKeyEvent(e);
    }

    static boolean isPlayerKey(int c) {
        return c == KeyEvent.KEYCODE_DPAD_CENTER || c == KeyEvent.KEYCODE_ENTER || c == KeyEvent.KEYCODE_DPAD_UP || c == KeyEvent.KEYCODE_DPAD_DOWN
            || c == KeyEvent.KEYCODE_DPAD_LEFT || c == KeyEvent.KEYCODE_DPAD_RIGHT || (c >= KeyEvent.KEYCODE_0 && c <= KeyEvent.KEYCODE_9);
    }

    void handleBack() { if (panelOpen) closePanel(); else if (playing) stopPlayback(); else finish(); }

    @SuppressWarnings("deprecation") @android.annotation.SuppressLint("GestureBackNavigation")
    @Override public void onBackPressed() { handleBack(); }

    private void registerBackCallback() {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::handleBack);
        }
    }
}
