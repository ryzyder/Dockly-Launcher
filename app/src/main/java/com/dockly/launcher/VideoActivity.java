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
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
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
public class VideoActivity extends Activity {
    static class Item { String name, group, url; }

    SharedPreferences prefs; float d;
    final Handler h = new Handler(Looper.getMainLooper());
    FrameLayout root, playerLayer; TextView status, overlay;
    LinearLayout groupCol, list;
    ScrollView listScroll;
    SurfaceView surface;
    ExoPlayer player;
    final List<Item> items = new ArrayList<>();
    String cur = "all"; int shown = 80;
    volatile boolean destroyed;
    boolean playing;
    final Runnable hideOverlay = () -> { if (overlay != null) overlay.setVisibility(View.GONE); };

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
        t.setFocusable(true); t.setClickable(true); t.setDefaultFocusHighlightEnabled(false);
        t.setBackground(glass(dp(40), dp(1.2f), 0x40FFFFFF, 0x18FFFFFF, false));
        t.setOnFocusChangeListener((v, f) -> {
            v.setBackground(f ? glass(dp(40), dp(2.5f), 0x66FFFFFF, 0x30FFFFFF, true) : glass(dp(40), dp(1.2f), 0x40FFFFFF, 0x18FFFFFF, false));
            v.animate().scaleX(f ? 1.08f : 1f).scaleY(f ? 1.08f : 1f).setDuration(150).start();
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
        root = new FrameLayout(this);
        root.setClipChildren(false);
        root.setBackground(Themes.make(getFilesDir(), prefs, null));

        TextView title = text("Video", 26, Color.WHITE, true);
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        tp.setMargins(dp(56), dp(24), 0, 0);
        root.addView(title, tp);
        status = text("", 14, 0xAAFFFFFF, false);
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        sp.setMargins(dp(56), dp(62), 0, 0);
        root.addView(status, sp);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setClipChildren(false); bar.setClipToPadding(false);
        bar.setPadding(dp(12), dp(10), dp(12), dp(10));
        bar.addView(pill("+ Lista", this::addListDialog));
        bar.addView(space());
        bar.addView(pill("Mis listas", this::manageLists));
        bar.addView(space());
        bar.addView(pill("Actualizar", this::reload));
        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        bp.setMargins(0, dp(14), dp(44), 0);
        root.addView(bar, bp);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        FrameLayout.LayoutParams bdp = new FrameLayout.LayoutParams(-1, -1);
        bdp.setMargins(dp(48), dp(96), dp(48), dp(32));
        root.addView(body, bdp);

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
        root.addView(playerLayer, new FrameLayout.LayoutParams(-1, -1));

        setContentView(root);
        reload();
    }

    @Override protected void onDestroy() { destroyed = true; releasePlayer(); super.onDestroy(); }

    @Override protected void onStop() { if (playing) stopPlayback(); super.onStop(); }

    // ---------- listas guardadas ----------
    List<String[]> savedLists() {      // {nombre, url}
        List<String[]> l = new ArrayList<>();
        for (String e : prefs.getStringSet("videoLists", new HashSet<String>())) {
            int i = e.indexOf('|');
            if (i > 0) l.add(new String[]{e.substring(0, i), e.substring(i + 1)});
        }
        return l;
    }

    void addListDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        final EditText name = new EditText(this); name.setSingleLine(true); name.setHint("Nombre (opcional)");
        final EditText url = new EditText(this); url.setSingleLine(true); url.setHint("Enlace de la lista (.m3u o .m3u8)");
        box.addView(name); box.addView(url);
        new AlertDialog.Builder(this).setTitle("Añadir lista de video").setView(box)
            .setPositiveButton("Añadir", (dlg, w) -> {
                String u = url.getText().toString().trim();
                if (!u.startsWith("http://") && !u.startsWith("https://")) { Toast.makeText(this, "El enlace debe empezar por http:// o https://", Toast.LENGTH_LONG).show(); return; }
                String n = name.getText().toString().trim().replace("|", " ");
                if (n.isEmpty()) n = "Lista " + (savedLists().size() + 1);
                Set<String> s = new HashSet<>(prefs.getStringSet("videoLists", new HashSet<String>()));
                s.add(n + "|" + u);
                prefs.edit().putStringSet("videoLists", s).apply();
                reload();
            }).setNegativeButton("Cancelar", null).show();
    }

    void manageLists() {
        final List<String[]> ls = savedLists();
        if (ls.isEmpty()) { Toast.makeText(this, "Aún no has añadido listas. Usa «+ Lista».", Toast.LENGTH_LONG).show(); return; }
        String[] names = new String[ls.size()];
        for (int i = 0; i < names.length; i++) names[i] = ls.get(i)[0] + "  (quitar)";
        new AlertDialog.Builder(this).setTitle("Mis listas").setItems(names, (dlg, w) -> {
            Set<String> s = new HashSet<>(prefs.getStringSet("videoLists", new HashSet<String>()));
            s.remove(ls.get(w)[0] + "|" + ls.get(w)[1]);
            prefs.edit().putStringSet("videoLists", s).apply();
            reload();
        }).setNegativeButton("Cerrar", null).show();
    }

    // ---------- carga ----------
    /** URL de la pestaña «Videos» de la misma hoja que la Biblioteca (si está configurada). */
    String sheetUrl() {
        String u = StoreActivity.catalogUrl(prefs.getString("catalogUrl", ""));
        String tail = "/export?format=csv";
        if (u.startsWith("https://docs.google.com/spreadsheets/d/") && u.endsWith(tail))
            return u.substring(0, u.length() - tail.length()) + "/gviz/tq?tqx=out:csv&sheet=Videos";
        return "";
    }

    static String get(String url, int cap) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(StoreActivity.fresh(url)).openConnection();
        StoreActivity.noCache(c);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 10; TV) Dockly");
        c.setConnectTimeout(15000); c.setReadTimeout(25000); c.setInstanceFollowRedirects(true);
        if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (InputStream in = c.getInputStream()) {
            byte[] buf = new byte[16384]; int n;
            while ((n = in.read(buf)) > 0) { bo.write(buf, 0, n); if (bo.size() > cap) throw new IOException("lista demasiado grande"); }
        }
        return bo.toString("UTF-8");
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
        String name = null, group = null;
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("#EXTINF")) {
                int comma = line.indexOf(',', Math.max(0, line.lastIndexOf('"')));      // el nombre va tras la coma que sigue a los atributos
                name = comma >= 0 ? line.substring(comma + 1).trim() : "";
                group = attr(line, "group-title");
            } else if (line.startsWith("#")) {
                continue;
            } else if (line.startsWith("http://") || line.startsWith("https://")) {
                Item it = new Item();
                it.url = line;
                it.name = name == null || name.isEmpty() ? line.substring(line.lastIndexOf('/') + 1) : name;
                it.group = group == null || group.isEmpty() ? defaultGroup : group;
                out.add(it);
                name = null; group = null;
                if (out.size() >= 50000) break;
            }
        }
        return out;
    }

    void reload() {
        status.setText("Cargando listas…");
        final List<String[]> ls = savedLists();
        final String sheet = sheetUrl();
        new Thread(() -> {
            final List<Item> res = new ArrayList<>();
            final StringBuilder errs = new StringBuilder();
            for (String[] l : ls) {
                try {
                    List<Item> got = parseM3u(get(l[1], 25000000), l[0], l[1]);
                    res.addAll(got);
                    errs.append(l[0]).append(": ").append(got.size()).append(" encontrados  ");
                } catch (Exception e) { errs.append(l[0]).append(": ERROR ").append(e.getClass().getSimpleName()).append(" ").append(e.getMessage()).append("  "); }
            }
            if (!sheet.isEmpty()) {
                try {
                    List<List<String>> rows = StoreActivity.csv(get(sheet, 2000000));
                    if (!rows.isEmpty()) {
                        Map<String, Integer> col = new HashMap<>();
                        for (int i = 0; i < rows.get(0).size(); i++) col.put(StoreActivity.norm(rows.get(0).get(i)), i);
                        if (col.containsKey("nombre") && col.containsKey("enlace") && !col.containsKey("paquete")) {      // con «paquete» es la Biblioteca: no existe la pestaña Videos
                            for (int r = 1; r < rows.size(); r++) {
                                List<String> row = rows.get(r);
                                Item it = new Item();
                                it.name = StoreActivity.cell(row, col, "nombre");
                                it.url = StoreActivity.cell(row, col, "enlace");
                                String g = StoreActivity.cell(row, col, "grupo");
                                if (g.isEmpty()) g = StoreActivity.cell(row, col, "categoria");
                                it.group = g.isEmpty() ? "Mi hoja" : g;
                                if (it.name.isEmpty() || !(it.url.startsWith("http://") || it.url.startsWith("https://"))) continue;
                                if (it.url.endsWith(".m3u") || it.url.endsWith(".m3u8")) {
                                    // un enlace a una lista completa dentro de la hoja
                                    try { res.addAll(parseM3u(get(it.url, 25000000), it.group, it.url)); continue; } catch (Exception ignored) { }
                                }
                                res.add(it);
                            }
                        }
                    }
                } catch (Exception ignored) { }              // la pestaña «Videos» es opcional
            }
            h.post(() -> {
                if (destroyed) return;
                items.clear(); items.addAll(res);
                cur = "all";
                refreshGroups();
                select("all");
                status.setText(items.isEmpty() ? (errs.length() > 0 ? "Sin elementos · " + errs : "Sin listas todavía") : items.size() + " elementos · " + errs);
            });
        }).start();
    }

    // ---------- interfaz ----------
    void refreshGroups() {
        groupCol.removeAllViews();
        Map<String, Integer> cnt = new LinkedHashMap<>();
        for (Item it : items) cnt.put(it.group, cnt.containsKey(it.group) ? cnt.get(it.group) + 1 : 1);
        addGroupRow("all", "Todos (" + items.size() + ")");
        for (Map.Entry<String, Integer> e : cnt.entrySet()) addGroupRow(e.getKey(), e.getKey() + " (" + e.getValue() + ")");
    }

    void addGroupRow(final String id, String label) {
        TextView tv = text(label, 16, Color.WHITE, true);
        tv.setTag(id); tv.setSingleLine(true); tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tv.setPadding(dp(16), dp(11), dp(16), dp(11));
        tv.setFocusable(true); tv.setClickable(true); tv.setDefaultFocusHighlightEnabled(false);
        tv.setBackground(id.equals(cur) ? glass(dp(14), dp(1f), 0x22FFFFFF, 0x10FFFFFF, false) : null);
        tv.setOnFocusChangeListener((v, f) -> {
            if (f) { if (!id.equals(cur)) select(id); v.setBackground(glass(dp(14), dp(2.5f), 0x30FFFFFF, 0x18FFFFFF, true)); }
            else v.setBackground(id.equals(cur) ? glass(dp(14), dp(1f), 0x22FFFFFF, 0x10FFFFFF, false) : null);
        });
        tv.setOnClickListener(v -> { if (list.getChildCount() > 0) list.getChildAt(0).requestFocus(); });
        groupCol.addView(tv, new LinearLayout.LayoutParams(-1, -2));
    }

    void select(String id) {
        cur = id; shown = 80;
        for (int i = 0; i < groupCol.getChildCount(); i++) {
            View v = groupCol.getChildAt(i);
            if (!v.hasFocus()) v.setBackground(id.equals(v.getTag()) ? glass(dp(14), dp(1f), 0x22FFFFFF, 0x10FFFFFF, false) : null);
        }
        fillList();
    }

    void fillList() {
        list.removeAllViews();
        List<Item> l = new ArrayList<>();
        for (Item it : items) if ("all".equals(cur) || it.group.equals(cur)) l.add(it);
        if (l.isEmpty()) {
            TextView t = text("No hay videos todavía.\n\n• «+ Lista»: añade el enlace de tu lista M3U o M3U8.\n• O crea en tu hoja (la de la Biblioteca) una pestaña «Videos» con las columnas nombre, grupo y enlace.\n\nDockly no incluye listas: usa solo contenido que tengas derecho a ver.", 16, 0xCCFFFFFF, false);
            t.setPadding(dp(10), dp(10), dp(10), dp(10));
            list.addView(t);
            return;
        }
        int end = Math.min(l.size(), shown);
        for (int i = 0; i < end; i++) {
            final Item it = l.get(i);
            TextView row = text(it.name, 17, Color.WHITE, true);
            row.setSingleLine(true); row.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.setPadding(dp(18), dp(12), dp(18), dp(12));
            row.setFocusable(true); row.setClickable(true); row.setDefaultFocusHighlightEnabled(false);
            row.setOnFocusChangeListener((v, f) -> v.setBackground(f ? glass(dp(14), dp(2.5f), 0x30FFFFFF, 0x18FFFFFF, true) : null));
            row.setOnClickListener(v -> play(it));
            list.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        if (l.size() > end) {
            final int rest = l.size() - end;
            TextView more = pill("Mostrar más (" + rest + ")", () -> { shown += 80; fillList(); });
            LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-2, -2);
            mp.setMargins(0, dp(8), 0, 0);
            list.addView(more, mp);
        }
    }

    // ---------- reproducción ----------
    void play(Item it) {
        releasePlayer();
        try {
            player = new ExoPlayer.Builder(this).build();
            player.setVideoSurfaceView(surface);
            player.addListener(new Player.Listener() {
                @Override public void onPlayerError(PlaybackException e) {
                    showOverlay("No se pudo reproducir: " + e.getErrorCodeName(), true);
                }
                @Override public void onPlaybackStateChanged(int st) {
                    if (st == Player.STATE_BUFFERING) showOverlay("Cargando…", true);
                    else if (st == Player.STATE_READY) showOverlay(title, false);
                    else if (st == Player.STATE_ENDED) stopPlayback();
                }
            });
            title = it.name;
            player.setMediaItem(MediaItem.fromUri(it.url));
            player.prepare();
            player.play();
            playing = true;
            playerLayer.setVisibility(View.VISIBLE);
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            showOverlay(it.name, false);
        } catch (Exception e) {
            Toast.makeText(this, "No se pudo iniciar el reproductor", Toast.LENGTH_LONG).show();
            stopPlayback();
        }
    }

    String title = "";

    void showOverlay(String msg, boolean persistent) {
        overlay.setText(msg);
        overlay.setVisibility(View.VISIBLE);
        h.removeCallbacks(hideOverlay);
        if (!persistent) h.postDelayed(hideOverlay, 3500);
    }

    void releasePlayer() {
        if (player != null) { try { player.release(); } catch (Exception ignored) { } player = null; }
    }

    void stopPlayback() {
        releasePlayer();
        playing = false;
        playerLayer.setVisibility(View.GONE);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    @Override public boolean onKeyDown(int code, KeyEvent e) {
        if (playing && player != null) {
            switch (code) {
                case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                    if (player.isPlaying()) { player.pause(); showOverlay("Pausa · " + title, true); } else { player.play(); showOverlay(title, false); }
                    return true;
                case KeyEvent.KEYCODE_MEDIA_PLAY: player.play(); showOverlay(title, false); return true;
                case KeyEvent.KEYCODE_MEDIA_PAUSE: player.pause(); showOverlay("Pausa · " + title, true); return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT: case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                    if (player.isCurrentMediaItemSeekable() && !player.isCurrentMediaItemLive()) { player.seekTo(player.getCurrentPosition() + 10000); showOverlay("+10 s · " + title, false); }
                    return true;
                case KeyEvent.KEYCODE_DPAD_LEFT: case KeyEvent.KEYCODE_MEDIA_REWIND:
                    if (player.isCurrentMediaItemSeekable() && !player.isCurrentMediaItemLive()) { player.seekTo(Math.max(0, player.getCurrentPosition() - 10000)); showOverlay("-10 s · " + title, false); }
                    return true;
                default: showOverlay(title, false); return true;
            }
        }
        return super.onKeyDown(code, e);
    }

    void handleBack() { if (playing) stopPlayback(); else finish(); }

    @SuppressWarnings("deprecation") @android.annotation.SuppressLint("GestureBackNavigation")
    @Override public void onBackPressed() { handleBack(); }

    private void registerBackCallback() {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::handleBack);
        }
    }
}
