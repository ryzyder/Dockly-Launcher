package com.dockly.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.util.LruCache;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Apartado Juegos: detecta emuladores instalados, escanea carpetas del usuario (y la carpeta gestionada por Dockly),
 * descarga carátulas públicas (libretro thumbnails) y lanza cada juego con su emulador.
 * No incluye ni ofrece contenido: el usuario usa sus propias copias.
 */
public class GamesActivity extends Activity {
    static final int REQ_TREE = 101, REQ_PERM = 102;
    static final String CLOUD = "cloud";

    SharedPreferences prefs; float d;
    final Handler h = new Handler(Looper.getMainLooper());
    int gridCols = 3;
    LinearLayout barRow;
    FrameLayout root; TextView status; LinearLayout sysCol, grid; ScrollView gridScroll;
    List<Games.Game> games = new ArrayList<>();
    String cur = "all"; int shown = 48;
    volatile boolean busy, stopArt, destroyed;
    final ExecutorService pool = Executors.newFixedThreadPool(2);
    static final LruCache<String, Bitmap> mem = new LruCache<>(60);
    File lib; List<File> libs = new ArrayList<>(); TextView dlAll, emuBtn;

    static class SheetItem { String name, sys, url, file, sha; Games.Game g; }
    List<SheetItem> sheet = null; String sheetMsg = "";

    int dp(int v) { return Math.round(v * d); }
    float dp(float v) { return v * d; }

    // ---------- interfaz (estilo cristal) ----------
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

    /** Carpetas gestionadas por Dockly (interna y externas) y la de descargas según el ajuste. */
    void refreshLibs() {
        libs = GameProvider.roots(this);
        lib = GameProvider.root(this);
        for (File f : libs) f.mkdirs();
    }

    boolean inLibs(String path) {
        for (File f : libs) if (path.startsWith(f.getAbsolutePath())) return true;
        return false;
    }

    /** Memorias extraíbles conectadas (SD/USB): {ruta raíz, UUID}. Vacío si no hay ninguna. */
    List<String[]> removableVolumes() {
        List<String[]> out = new ArrayList<>();
        try {
            android.os.storage.StorageManager sm = (android.os.storage.StorageManager) getSystemService(STORAGE_SERVICE);
            for (android.os.storage.StorageVolume v : sm.getStorageVolumes()) {
                if (!v.isRemovable() || v.isPrimary() || !android.os.Environment.MEDIA_MOUNTED.equals(v.getState())) continue;
                String uuid = v.getUuid();
                if (uuid == null) continue;
                out.add(new String[]{"/storage/" + uuid, uuid});
            }
        } catch (Exception ignored) { }
        return out;
    }

    static final String[] ROM_DIRS = {"roms", "ROMs", "Roms", "ROM", "juegos", "Juegos", "games", "Games"};

    /** Carpeta de ROM en la raíz de una memoria externa (la primera que exista), o null. */
    File romDirOf(String root) {
        for (String n : ROM_DIRS) { File d = new File(root, n); if (d.isDirectory()) return d; }
        return null;
    }

    boolean hasTreeFor(String uuid) {
        for (String t : prefs.getStringSet("gameTrees", new HashSet<String>())) {
            try { if (DocumentsContract.getTreeDocumentId(Uri.parse(t)).startsWith(uuid + ":")) return true; } catch (Exception ignored) { }
        }
        return false;
    }

    /** Android 11+: no se puede leer la carpeta roms de la memoria externa sin permiso; se ofrece elegirla una sola vez por unidad. */
    void offerExternal() {
        if (android.os.Build.VERSION.SDK_INT < 29 || offering) return;
        Set<String> asked = new HashSet<>(prefs.getStringSet("extAsked", new HashSet<String>()));
        for (String[] v : removableVolumes()) {
            if (asked.contains(v[1]) || hasTreeFor(v[1])) continue;
            if (android.os.Build.VERSION.SDK_INT < 30 && romDirOf(v[0]) != null) continue;   // Android 10: se lee directo
            offering = true;
            asked.add(v[1]); prefs.edit().putStringSet("extAsked", asked).apply();
            final String uuid = v[1];
            new AlertDialog.Builder(this).setTitle(Tr.t("Memoria externa detectada"))
                .setMessage(Tr.t("Se conectó una memoria externa. ¿Quieres usar la carpeta roms de esa memoria? Se abrirá el selector de carpetas en esa unidad."))
                .setPositiveButton(Tr.t("Elegir carpeta"), (dlg, w) -> {
                    offering = false;
                    try {
                        for (android.os.storage.StorageVolume sv : ((android.os.storage.StorageManager) getSystemService(STORAGE_SERVICE)).getStorageVolumes()) {
                            if (uuid.equals(sv.getUuid())) {
                                startActivityForResult(sv.createOpenDocumentTreeIntent().addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION), REQ_TREE);
                                return;
                            }
                        }
                    } catch (Exception e) { addFolder(); }
                })
                .setNegativeButton(Tr.t("Ahora no"), (dlg, w) -> offering = false)
                .setOnCancelListener(dlg -> offering = false).show();
            return;
        }
    }

    /** Ajuste: guardar las descargas en la memoria interna o en la externa. */
    void storageDialog() {
        final List<File> rs = GameProvider.roots(this);
        if (rs.size() < 2) {
            new AlertDialog.Builder(this).setTitle(Tr.t("Guardar descargas"))
                .setMessage(Tr.t("No hay memoria externa conectada. Los juegos se guardan en:\n") + rs.get(0).getAbsolutePath())
                .setPositiveButton(Tr.t("Cerrar"), null).show();
            return;
        }
        final boolean ext = prefs.getBoolean("dlExternal", false);
        new AlertDialog.Builder(this).setTitle(Tr.t("Guardar descargas en"))
            .setItems(new String[]{(ext ? "" : "✓ ") + Tr.t("Memoria interna"), (ext ? "✓ " : "") + Tr.t("Memoria externa")}, (dlg, w) -> {
                prefs.edit().putBoolean("dlExternal", w == 1).apply();
                refreshLibs();
                Toast.makeText(this, Tr.t("Descargas en: ") + lib.getAbsolutePath(), Toast.LENGTH_LONG).show();
            }).show();
    }

    boolean offering;


    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        d = getResources().getDisplayMetrics().density;
        prefs = getSharedPreferences("launcher", MODE_PRIVATE);
        MainActivity.Glass.init(prefs);
        refreshLibs();

        root = new FrameLayout(this);
        root.setClipChildren(false);
        root.setBackground(Themes.make(getFilesDir(), prefs, null));

        TextView title = text(Tr.t("Juegos"), 26, Color.WHITE, true);
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        tp.setMargins(dp(56), dp(24), 0, 0);
        root.addView(title, tp);
        status = text("", 14, 0xAAFFFFFF, false);
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        sp.setMargins(dp(56), dp(62), 0, 0);
        root.addView(status, sp);

        barRow = new LinearLayout(this);
        LinearLayout bar = barRow;
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setClipChildren(false); bar.setClipToPadding(false);
        bar.setPadding(dp(12), dp(10), dp(12), dp(10));
        emuBtn = pill(Tr.t("Instalar EmuCore"), () -> startActivity(new Intent(this, StoreActivity.class).putExtra("emucore", true)));
        bar.addView(emuBtn);
        bar.addView(space());
        bar.addView(pill(Tr.t("+ Carpeta"), this::addFolder));
        bar.addView(space());
        bar.addView(pill(Tr.t("Almacenamiento"), this::storageDialog));
        bar.addView(space());
        dlAll = pill(Tr.t("Descargar todo"), this::downloadAll);
        dlAll.setVisibility(View.GONE);
        bar.addView(dlAll);
        bar.addView(space());
        bar.addView(pill(Tr.t("Escanear"), () -> { if (!gamesUrl().isEmpty()) loadSheet(); scanAll(); }));
        bar.addView(space());
        bar.addView(pill(Tr.t("Carátulas"), () -> startArt(true)));
        bar.addView(space());
        bar.addView(pill(Tr.t("Emuladores"), this::emulatorsInfo));
        for (int i = 0; i < bar.getChildCount(); i++) { View v = bar.getChildAt(i); if (v.isFocusable()) v.setOnKeyListener(this::navBar); }
        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        bp.setMargins(0, dp(14), dp(44), 0);
        root.addView(bar, bp);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        FrameLayout.LayoutParams bdp = new FrameLayout.LayoutParams(-1, -1);
        bdp.setMargins(dp(48), dp(96), dp(48), dp(32));
        root.addView(body, bdp);

        ScrollView sysScroll = new ScrollView(this);
        sysScroll.setVerticalScrollBarEnabled(false);
        sysCol = new LinearLayout(this);
        sysCol.setOrientation(LinearLayout.VERTICAL);
        sysCol.setPadding(dp(12), dp(12), dp(12), dp(12));
        sysScroll.addView(sysCol, new ScrollView.LayoutParams(-1, -2));
        sysScroll.setBackground(glass(dp(26), dp(1.2f), 0x2AB4D2FF, 0x0C9BBCFF, false));
        body.addView(sysScroll, new LinearLayout.LayoutParams(dp(250), -1));

        gridScroll = new ScrollView(this);
        gridScroll.setVerticalScrollBarEnabled(false);
        gridScroll.setClipToPadding(false); gridScroll.setClipChildren(false);
        grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setClipChildren(false); grid.setClipToPadding(false);
        grid.setPadding(dp(14), dp(14), dp(14), dp(60));
        gridScroll.addView(grid, new ScrollView.LayoutParams(-1, -2));
        gridScroll.setBackground(glass(dp(26), dp(1.2f), 0x2AB4D2FF, 0x0C9BBCFF, false));
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(0, -1, 1f);
        gl.setMargins(dp(18), 0, 0, 0);
        body.addView(gridScroll, gl);

        setContentView(root);
        games = Games.load(getFilesDir());
        cur = "all";
        refreshSystems();
        select(cur);
        if (!gamesUrl().isEmpty()) loadSheet();
        scanAll();                                   // recoge lo que haya en la carpeta de Dockly y en las carpetas añadidas
    }

    @Override protected void onResume() {
        super.onResume();
        refreshEmuBtn();
        if (lib != null) { refreshLibs(); offerExternal(); }
    }

    // El botón "Instalar EmuCore" solo se ve mientras EmuCore no está instalado.
    void refreshEmuBtn() {
        if (emuBtn == null) return;
        boolean installed;
        try { getPackageManager().getPackageInfo(StoreActivity.EMUCORE_PKG, 0); installed = true; }
        catch (PackageManager.NameNotFoundException e) { installed = false; }
        emuBtn.setVisibility(installed ? View.GONE : View.VISIBLE);
    }

    View space() { View v = new View(this); v.setLayoutParams(new LinearLayout.LayoutParams(dp(10), 1)); return v; }

    @Override protected void onDestroy() { destroyed = true; stopArt = true; pool.shutdownNow(); super.onDestroy(); }

    // ---------- columna de sistemas ----------
    void refreshSystems() {
        sysCol.removeAllViews();
        List<Games.Game> all = entries();
        Map<String, Integer> cnt = new HashMap<>();
        for (Games.Game g : all) cnt.put(g.sys, cnt.containsKey(g.sys) ? cnt.get(g.sys) + 1 : 1);
        addSysRow("all", Tr.t("Todos (") + all.size() + ")");
        for (Games.Sys s : Games.SYSTEMS) if (cnt.containsKey(s.id)) addSysRow(s.id, s.name + " (" + cnt.get(s.id) + ")");
        if (!"all".equals(cur) && !cnt.containsKey(cur)) cur = "all";
        int pend = 0;
        if (sheet != null) for (SheetItem it : sheet) if (!fileFor(it).exists()) pend++;
        if (dlAll != null) { dlAll.setText(Tr.t("Descargar todo (") + pend + ")"); dlAll.setVisibility(pend > 0 ? View.VISIBLE : View.GONE); }
    }

    /** Reconstruye sistemas y cuadrícula conservando dónde estaba el cursor (los escaneos y descargas la refrescan en segundo plano). */
    void refreshView() {
        boolean inSys = sysCol.hasFocus();
        int gi = -1;
        if (!inSys && grid.hasFocus()) {
            View f = grid.findFocus(); int k = 0;
            for (int r = 0; r < grid.getChildCount() && gi < 0; r++) {
                View c = grid.getChildAt(r);
                if (c instanceof LinearLayout) { LinearLayout row = (LinearLayout) c; for (int j = 0; j < row.getChildCount(); j++, k++) if (row.getChildAt(j) == f) { gi = k; break; } }
            }
        }
        refreshSystems(); select(cur);
        if (inSys) focusSys();
        else if (gi >= 0) {
            List<View> cards = new ArrayList<>();
            for (int r = 0; r < grid.getChildCount(); r++) { View c = grid.getChildAt(r); if (c instanceof LinearLayout) for (int j = 0; j < ((LinearLayout) c).getChildCount(); j++) cards.add(((LinearLayout) c).getChildAt(j)); }
            if (!cards.isEmpty()) cards.get(Math.min(gi, cards.size() - 1)).requestFocus();
        }
    }

    /** Juegos locales + los de la hoja que aún no están descargados. */
    List<Games.Game> entries() {
        List<Games.Game> l = new ArrayList<>(games);
        if (sheet != null) {
            Set<String> have = new HashSet<>();
            for (Games.Game g : games) have.add(g.key());
            for (SheetItem it : sheet) if (!fileFor(it).exists() && it.g != null && !have.contains(it.g.key())) l.add(it.g);
        }
        return l;
    }

    SheetItem remoteOf(Games.Game g) {
        if (sheet != null) for (SheetItem it : sheet) if (it.g == g) return it;
        return null;
    }

    void addSysRow(final String id, String label) {
        TextView tv = text(label, 17, Color.WHITE, true);
        tv.setTag(id);
        tv.setPadding(dp(16), dp(11), dp(16), dp(11));
        tv.setFocusable(true); tv.setClickable(true); Pointer.hover(tv); tv.setDefaultFocusHighlightEnabled(false);
        tv.setBackground(id.equals(cur) ? glass(dp(14), dp(1f), 0x22FFFFFF, 0x10FFFFFF, false) : null);
        tv.setDefaultFocusHighlightEnabled(false);
        tv.setOnFocusChangeListener((v, f) -> {
            if (f) { if (!id.equals(cur)) select(id); v.setBackground(glass(dp(14), dp(2.5f), 0x30FFFFFF, 0x18FFFFFF, true)); }
            else v.setBackground(id.equals(cur) ? glass(dp(14), dp(1f), 0x22FFFFFF, 0x10FFFFFF, false) : null);
        });
        tv.setOnClickListener(v -> { if (grid.getChildCount() > 0) grid.getChildAt(0).requestFocus(); });
        tv.setOnKeyListener(this::navSys);
        sysCol.addView(tv, new LinearLayout.LayoutParams(-1, -2));
    }

    // ---------- navegación con el mando ----------
    boolean navSys(View v, int code, KeyEvent ev) {
        if (ev.getAction() != KeyEvent.ACTION_DOWN) return false;
        int n = sysCol.getChildCount(), i = sysCol.indexOfChild(v);
        if (code == KeyEvent.KEYCODE_DPAD_DOWN) { sysCol.getChildAt((i + 1) % n).requestFocus(); return true; }
        if (code == KeyEvent.KEYCODE_DPAD_UP) { if (i == 0) focusBar(); else sysCol.getChildAt(i - 1).requestFocus(); return true; }
        if (code == KeyEvent.KEYCODE_DPAD_LEFT) return true;
        if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (grid.getChildCount() > 0) { View f = grid.getChildAt(0); if (f instanceof LinearLayout && ((LinearLayout) f).getChildCount() > 0) f = ((LinearLayout) f).getChildAt(0); f.requestFocus(); }
            return true;
        }
        return false;
    }

    boolean navCard(View v, int code, KeyEvent ev) {
        if (ev.getAction() != KeyEvent.ACTION_DOWN) return false;
        List<View> cards = new ArrayList<>();
        View more = null;
        for (int r = 0; r < grid.getChildCount(); r++) {
            View c = grid.getChildAt(r);
            if (c instanceof LinearLayout) { LinearLayout row = (LinearLayout) c; for (int k = 0; k < row.getChildCount(); k++) cards.add(row.getChildAt(k)); }
            else if (c.isFocusable()) more = c;
        }
        int n = cards.size(), cols = Math.max(1, gridCols);
        if (n == 0) return false;
        if (v == more) {
            if (code == KeyEvent.KEYCODE_DPAD_UP) { cards.get(n - 1).requestFocus(); return true; }
            if (code == KeyEvent.KEYCODE_DPAD_DOWN) { cards.get(0).requestFocus(); return true; }
            if (code == KeyEvent.KEYCODE_DPAD_LEFT) { focusSys(); return true; }
            return code == KeyEvent.KEYCODE_DPAD_RIGHT;
        }
        int i = cards.indexOf(v);
        if (i < 0) return false;
        if (code == KeyEvent.KEYCODE_DPAD_LEFT) { if (i % cols == 0) focusSys(); else cards.get(i - 1).requestFocus(); return true; }
        if (code == KeyEvent.KEYCODE_DPAD_RIGHT) { if (i % cols != cols - 1 && i + 1 < n) cards.get(i + 1).requestFocus(); return true; }
        if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (i + cols < n) cards.get(i + cols).requestFocus();
            else if (i / cols < (n - 1) / cols) cards.get(n - 1).requestFocus();     // última fila más corta
            else if (more != null) more.requestFocus();
            else cards.get(i % cols).requestFocus();
            return true;
        }
        if (code == KeyEvent.KEYCODE_DPAD_UP) {
            if (i - cols >= 0) cards.get(i - cols).requestFocus(); else focusBar();
            return true;
        }
        return false;
    }

    /** Barra de arriba (+ Carpeta, Escanear, Carátulas, Emuladores...): alcanzable con arriba desde la primera fila. */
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
        if (code == KeyEvent.KEYCODE_DPAD_DOWN) { focusSys(); return true; }
        return false;
    }

    void focusSys() {
        for (int i = 0; i < sysCol.getChildCount(); i++) if (cur.equals(sysCol.getChildAt(i).getTag())) { sysCol.getChildAt(i).requestFocus(); return; }
        if (sysCol.getChildCount() > 0) sysCol.getChildAt(0).requestFocus();
    }

    void select(String id) {
        cur = id; shown = 48;
        for (int i = 0; i < sysCol.getChildCount(); i++) {
            View v = sysCol.getChildAt(i);
            if (!v.hasFocus()) v.setBackground(id.equals(v.getTag()) ? glass(dp(14), dp(1f), 0x22FFFFFF, 0x10FFFFFF, false) : null);
        }
        fillGrid();
    }

    // ---------- cuadrícula de juegos ----------
    List<Games.Game> filtered() {
        List<Games.Game> l = new ArrayList<>();
        for (Games.Game g : entries()) if ("all".equals(cur) || g.sys.equals(cur)) l.add(g);
        Collections.sort(l, new Comparator<Games.Game>() {
            @Override public int compare(Games.Game a, Games.Game b2) { return a.name.compareToIgnoreCase(b2.name); }
        });
        return l;
    }

    void fillGrid() {
        grid.removeAllViews();
        List<Games.Game> l = filtered();
        if (l.isEmpty()) {
            TextView t = text(Tr.t("No hay juegos todavía.\n\n• «+ Carpeta»: elige la carpeta donde tienes tus copias.\n• Si tu hoja de la Biblioteca tiene una pestaña «Juegos», aparecerá aquí para descargar.\n• Después pulsa «Escanear»."), 16, 0xCCFFFFFF, false);
            t.setPadding(dp(10), dp(10), dp(10), dp(10));
            grid.addView(t);
            return;
        }
        int width = getResources().getDisplayMetrics().widthPixels;
        int cardW = dp(150), gap = dp(12);
        int avail = width - dp(48) * 2 - dp(250) - dp(18) - dp(28);
        int cols = Math.max(2, avail / (cardW + gap));
        gridCols = cols;
        int end = Math.min(l.size(), shown);
        LinearLayout row = null;
        for (int i = 0; i < end; i++) {
            if (i % cols == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setClipChildren(false);
                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-2, -2);
                rp.setMargins(0, 0, 0, gap);
                grid.addView(row, rp);
            }
            View c = card(l.get(i));
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(cardW, dp(200));
            cp.setMargins(0, 0, gap, 0);
            row.addView(c, cp);
        }
        if (l.size() > end) {
            final int rest = l.size() - end;
            TextView more = pill(Tr.t("Mostrar más (") + rest + ")", () -> { shown += 48; fillGrid(); });
            LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-2, -2);
            mp.setMargins(0, dp(8), 0, 0);
            more.setOnKeyListener(this::navCard);
            grid.addView(more, mp);
        }
        status.setText(l.size() + Tr.t(" juegos") + ("all".equals(cur) || Games.sys(cur) == null ? "" : " · " + Games.sys(cur).name));
    }

    View card(final Games.Game g) {
        final Games.Sys s = Games.sys(g.sys);
        FrameLayout c = new FrameLayout(this);
        c.setFocusable(true); c.setClickable(true); Pointer.hover(c); c.setDefaultFocusHighlightEnabled(false);
        int dark = Color.argb(255, (int) (Color.red(s.color) * 0.5f), (int) (Color.green(s.color) * 0.5f), (int) (Color.blue(s.color) * 0.5f));
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{s.color, dark});
        bg.setCornerRadius(dp(14));
        c.setBackground(bg);
        c.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(14)); }
        });
        c.setClipToOutline(true);
        final ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);   // ajusta sin recortar y centra; el fondo de color rellena el resto
        iv.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(14)); }
        });
        iv.setClipToOutline(true);
        c.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        final TextView ph = text(g.name.isEmpty() ? "?" : g.name.substring(0, 1).toUpperCase(Locale.ROOT), 44, 0x55FFFFFF, true);
        c.addView(ph, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        TextView lb = text(g.name, 12, Color.WHITE, true);
        lb.setMaxLines(2); lb.setEllipsize(android.text.TextUtils.TruncateAt.END);
        lb.setPadding(dp(10), dp(18), dp(10), dp(8));
        lb.setShadowLayer(dp(3), 0, dp(1), Color.BLACK);
        lb.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x00000000, 0xCC000000}));
        c.addView(lb, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        if (g.art == 2 && remoteOf(g) == null) {
            TextView nt = text(Tr.t("sin carátula"), 10, 0xCCFFFFFF, true);
            nt.setPadding(dp(7), dp(3), dp(7), dp(3));
            nt.setBackground(glass(dp(20), dp(1f), 0x55000000, 0x55000000, false));
            FrameLayout.LayoutParams ntp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
            ntp.setMargins(dp(8), dp(8), 0, 0);
            c.addView(nt, ntp);
        }
        c.setOnKeyListener(this::navCard);
        c.setForeground(glass(dp(14), dp(1.2f), 0x00FFFFFF, 0x00FFFFFF, false));
        c.setDefaultFocusHighlightEnabled(false);
        c.setOnFocusChangeListener((v, f) -> {
            ((FrameLayout) v).setForeground(f ? glass(dp(14), dp(2.5f), 0x00FFFFFF, 0x00FFFFFF, true) : glass(dp(14), dp(1.2f), 0x00FFFFFF, 0x00FFFFFF, false));
            MainActivity.Glass.pop(v, f, 1.06f);
            v.setTranslationZ(f ? dp(8) : 0);      // por encima de las vecinas sin cambiarlas de orden
        });
        final SheetItem rem = remoteOf(g);
        if (rem != null) {
            c.setAlpha(0.62f);
            TextView dl = text(Tr.t("↓ Descargar"), 12, Color.WHITE, true);
            dl.setPadding(dp(8), dp(4), dp(8), dp(4));
            dl.setBackground(glass(dp(20), dp(1f), 0x66000000, 0x66000000, false));
            FrameLayout.LayoutParams dp1 = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
            dp1.setMargins(0, dp(8), dp(8), 0);
            c.addView(dl, dp1);
            c.setOnClickListener(v -> download(rem, null));
            c.setOnLongClickListener(v -> { download(rem, null); return true; });
        } else {
            c.setOnClickListener(v -> launch(g));
            c.setOnLongClickListener(v -> { gameMenu(g); return true; });
        }
        loadArt(g, iv, ph);
        return c;
    }

    // ---------- carátulas ----------
    String artKey(Games.Game g) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            StringBuilder sb = new StringBuilder();
            for (byte x : md.digest(g.key().getBytes("UTF-8"))) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Exception e) { return Integer.toHexString(g.key().hashCode()); }
    }

    File artFile(Games.Game g) {
        File dir = new File(getFilesDir(), "games_art");
        dir.mkdirs();
        return new File(dir, artKey(g) + ".png");
    }

    void loadArt(final Games.Game g, final ImageView iv, final View placeholder) {
        final String k = artKey(g);
        Bitmap m = mem.get(k);
        if (m != null) { iv.setImageBitmap(m); placeholder.setVisibility(View.GONE); return; }
        final File f = artFile(g);
        if (!f.exists()) return;
        iv.setTag(k);
        pool.execute(() -> {
            try {
                BitmapFactory.Options o = new BitmapFactory.Options(); o.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(f.getPath(), o);
                BitmapFactory.Options o2 = new BitmapFactory.Options();
                o2.inSampleSize = Math.max(1, o.outWidth / 320);
                final Bitmap bm = BitmapFactory.decodeFile(f.getPath(), o2);
                if (bm == null) return;
                mem.put(k, bm);
                h.post(() -> { if (k.equals(iv.getTag())) { iv.setImageBitmap(bm); placeholder.setVisibility(View.GONE); } });
            } catch (Throwable ignored) { }
        });
    }

    static String sanitize(String s) {
        StringBuilder b = new StringBuilder();
        String bad = "&*/:`<>?|\"";
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            b.append(bad.indexOf(c) >= 0 || c == (char) 92 ? '_' : c);
        }
        return b.toString();
    }

    static String stripBrackets(String raw) {
        StringBuilder b = new StringBuilder(); int depth = 0;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '[') depth++;
            else if (c == ']') { if (depth > 0) depth--; }
            else if (depth == 0) b.append(c);
        }
        return b.toString().trim();
    }

    List<String> candidates(Games.Game g) {
        String raw = g.file;
        int dot = raw.lastIndexOf('.');
        if (dot > 0) raw = raw.substring(0, dot);
        LinkedHashSet<String> set = new LinkedHashSet<>();
        set.add(sanitize(raw));
        String nb = stripBrackets(raw);
        set.add(sanitize(nb));
        int p = nb.indexOf(" (");
        String base = p > 0 ? nb.substring(0, p) : nb;
        String[] regions = {"(USA)", "(Europe)", "(Japan)", "(World)", "(USA, Europe)"};
        for (String r : regions) set.add(sanitize(base + " " + r));
        return new ArrayList<>(set);
    }

    /** Orígenes públicos de carátulas de libretro: el repositorio en GitHub (fiable) y el servidor thumbnails. */
    List<String> thumbUrls(Games.Sys s, String folder, String name) throws IOException {
        String n = URLEncoder.encode(name, "UTF-8").replace("+", "%20");
        String repo = s.thumb.replace(' ', '_').replace('&', '_');
        List<String> l = new ArrayList<>();
        l.add("https://raw.githubusercontent.com/libretro-thumbnails/" + repo + "/master/" + folder + "/" + n + ".png");
        l.add("https://thumbnails.libretro.com/" + URLEncoder.encode(s.thumb, "UTF-8").replace("+", "%20") + "/" + folder + "/" + n + ".png");
        return l;
    }

    String firstExisting(Games.Sys s, String folder, String name) throws IOException {
        for (String u : thumbUrls(s, folder, name)) if (exists(u)) return u;
        return null;
    }

    boolean exists(String u) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
            c.setRequestMethod("HEAD"); c.setConnectTimeout(8000); c.setReadTimeout(8000);
            int code = c.getResponseCode(); c.disconnect();
            return code == 200;
        } catch (Exception e) { return false; }
    }

    boolean fetchArt(Games.Game g) {
        Games.Sys s = Games.sys(g.sys);
        try {
            String found = null;
            List<String> names = candidates(g);
            for (String n : names) { found = firstExisting(s, "Named_Boxarts", n); if (found != null) break; if (stopArt) return false; }
            if (found == null) found = firstExisting(s, "Named_Snaps", names.get(0));
            if (found == null) return false;
            HttpURLConnection c = (HttpURLConnection) new URL(found).openConnection();
            c.setConnectTimeout(10000); c.setReadTimeout(15000);
            if (c.getResponseCode() != 200) return false;
            File out = artFile(g), tmp = new File(out.getPath() + ".part");
            try (InputStream in = c.getInputStream(); FileOutputStream fo = new FileOutputStream(tmp)) {
                byte[] buf = new byte[16384]; int n; long tot = 0;
                while ((n = in.read(buf)) > 0) { fo.write(buf, 0, n); tot += n; if (tot > 3000000) throw new IOException(Tr.t("demasiado grande")); }
            }
            mem.remove(artKey(g));
            if (out.exists()) out.delete();
            return tmp.renameTo(out);
        } catch (Exception e) { return false; }
    }

    /** Descarga carátulas públicas (libretro) de los juegos que aún no se han buscado. force = reintentar las que fallaron. */
    void startArt(final boolean force) {
        if (busy) { Toast.makeText(this, Tr.t("Espera a que termine la tarea en curso"), Toast.LENGTH_SHORT).show(); return; }
        final List<Games.Game> todo = new ArrayList<>();
        for (Games.Game g : games) if (g.art == 0 || (force && g.art == 2)) todo.add(g);
        if (todo.isEmpty()) { status.setText(Tr.t("Todas las carátulas están al día")); return; }
        busy = true; stopArt = false;
        new Thread(() -> {
            int ok = 0, i = 0;
            for (Games.Game g : todo) {
                if (stopArt || destroyed) break;
                i++;
                final String msg = Tr.t("Carátulas: ") + i + "/" + todo.size();
                h.post(() -> status.setText(msg));
                boolean r = fetchArt(g);
                g.art = r ? 1 : 2;
                if (r) ok++;
                if (i % 20 == 0) Games.save(getFilesDir(), games);
                try { Thread.sleep(60); } catch (InterruptedException e) { break; }
            }
            Games.save(getFilesDir(), games);
            final int fok = ok;
            busy = false;
            final int fmiss = todo.size() - ok;
            h.post(() -> { if (!destroyed) { status.setText(Tr.t("Carátulas: ") + fok + Tr.t(" encontradas · ") + fmiss + Tr.t(" sin carátula")); select(cur); } });
        }).start();
    }

    // ---------- escaneo ----------
    void addFolder() {
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION), REQ_TREE);
        } catch (Exception e) {
            pathDialog();
        }
    }

    void pathDialog() {
        final EditText et = new EditText(this);
        et.setSingleLine(true); et.setText("/storage/emulated/0/ROMs");
        new AlertDialog.Builder(this).setTitle(Tr.t("Este equipo no tiene selector de carpetas"))
            .setMessage(Tr.t("Escribe la ruta de la carpeta con tus juegos. Puede pedir permiso de almacenamiento y en Android 11 o superior puede no funcionar."))
            .setView(et)
            .setPositiveButton(Tr.t("Añadir"), (dlg, w) -> {
                String p = et.getText().toString().trim();
                if (p.isEmpty()) return;
                Set<String> s = new HashSet<>(prefs.getStringSet("gamePaths", new HashSet<String>()));
                s.add(p); prefs.edit().putStringSet("gamePaths", s).apply();
                if (android.os.Build.VERSION.SDK_INT >= 23 && checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
                    requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_PERM);
                else scanAll();
            }).setNegativeButton(Tr.t("Cancelar"), null).show();
    }

    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req == REQ_PERM) scanAll();
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (IdFile.result(this, prefs, req, res, data, () -> { sheet = null; sheetMsg = ""; loadSheet(); })) return;
        if (req == REQ_TREE && res == RESULT_OK && data != null && data.getData() != null) {
            Uri u = data.getData();
            try { getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) { }
            Set<String> s = new HashSet<>(prefs.getStringSet("gameTrees", new HashSet<String>()));
            s.add(u.toString());
            prefs.edit().putStringSet("gameTrees", s).apply();
            scanAll();
        }
    }

    static String docIdToPath(String id) {
        int c = id.indexOf(':');
        if (c < 0 || c == id.length() - 1) return "";
        String vol = id.substring(0, c), rel = id.substring(c + 1);
        return "primary".equals(vol) ? "/storage/emulated/0/" + rel : "/storage/" + vol + "/" + rel;
    }

    void addGame(List<Games.Game> out, String fileName, List<String> folders, String uri, String path) {
        addGame(out, fileName, folders, uri, path, null);
    }

    void addGame(List<Games.Game> out, String fileName, List<String> folders, String uri, String path, Games.Sys forced) {
        if (fileName.lastIndexOf('.') < 0) return;
        Games.Sys s = forced != null ? forced : Games.classify(fileName, folders);
        if (s == null) return;
        String ext = fileName.substring(fileName.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        boolean tracks = ext.equals("bin") || ext.equals("img") || ext.equals("ccd") || ext.equals("mdf");
        if (tracks && (s.id.equals("psx") || s.id.equals("saturn") || s.id.equals("dc") || s.id.equals("pce"))) return;   // se lanza el .cue
        Games.Game g = new Games.Game();
        g.sys = s.id; g.file = fileName; g.uri = uri; g.path = path == null ? "" : path;
        int dot = fileName.lastIndexOf('.');
        g.name = Games.display(dot > 0 ? fileName.substring(0, dot) : fileName);
        out.add(g);
    }

    void walkFiles(File dir, List<String> folders, List<Games.Game> out, int depth, boolean managed) {
        if (depth > 8 || out.size() > 20000) return;
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (f.isDirectory()) {
                List<String> nf = new ArrayList<>(folders); nf.add(f.getName());
                walkFiles(f, nf, out, depth + 1, managed);
            } else if (!f.getName().endsWith(".part")) {
                String uri = Uri.fromFile(f).toString();
                if (managed) {
                    File parent = f.getParentFile();
                    uri = GameProvider.uriFor(parent == null ? "" : parent.getName(), f.getName()).toString();
                }
                Games.Sys forced = managed && !folders.isEmpty() ? Games.sys(folders.get(0)) : null;   // carpeta de Dockly: la carpeta es el sistema
                addGame(out, f.getName(), folders, uri, f.getAbsolutePath(), forced);
            }
        }
    }

    void walkTree(Uri tree, String docId, List<String> folders, List<Games.Game> out, int depth) {
        if (depth > 8 || out.size() > 20000) return;
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
        try (Cursor c = getContentResolver().query(children, new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null)) {
            if (c == null) return;
            while (c.moveToNext()) {
                String id = c.getString(0), name = c.getString(1), mime = c.getString(2);
                if (name == null) continue;
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    List<String> nf = new ArrayList<>(folders); nf.add(name);
                    walkTree(tree, id, nf, out, depth + 1);
                } else {
                    addGame(out, name, folders, DocumentsContract.buildDocumentUriUsingTree(tree, id).toString(), docIdToPath(id));
                }
            }
        } catch (Exception ignored) { }
    }

    void scanAll() {
        if (busy) return;
        busy = true;
        status.setText(Tr.t("Buscando juegos…"));
        new Thread(() -> {
            List<Games.Game> res = new ArrayList<>();
            for (File l : libs) walkFiles(l, new ArrayList<String>(), res, 0, true);        // carpetas gestionadas por Dockly (interna y externas)
            for (String[] v : removableVolumes()) {                                         // Android 10 o menos: carpeta roms de la SD/USB, directa
                File rd = android.os.Build.VERSION.SDK_INT < 30 ? romDirOf(v[0]) : null;
                if (rd != null && (android.os.Build.VERSION.SDK_INT < 23 || checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED)) {
                    List<String> fl = new ArrayList<>(); fl.add(rd.getName());
                    walkFiles(rd, fl, res, 0, false);
                }
            }
            for (String t : prefs.getStringSet("gameTrees", new HashSet<String>())) {
                try { Uri u = Uri.parse(t); walkTree(u, DocumentsContract.getTreeDocumentId(u), new ArrayList<String>(), res, 0); } catch (Exception ignored) { }
            }
            for (String p : prefs.getStringSet("gamePaths", new HashSet<String>())) {
                File f = new File(p);
                List<String> fl = new ArrayList<>(); fl.add(f.getName());
                if (f.isDirectory()) walkFiles(f, fl, res, 0, false);
            }
            Map<String, Games.Game> old = new HashMap<>();
            for (Games.Game g : games) old.put(g.key(), g);
            Set<String> seen = new HashSet<>();
            List<Games.Game> uniq = new ArrayList<>();
            Set<String> have = new HashSet<>();
            for (Games.Game g : res) have.add(g.key());
            for (Games.Game g : games) {            // memoria externa desconectada: se conservan sus juegos para cuando vuelva
                if (!have.contains(g.key()) && g.path.startsWith("/storage/") && !g.path.startsWith("/storage/emulated/") && !volumeMounted(g.path)) res.add(g);
            }
            for (Games.Game g : res) {
                if (!seen.add(g.key())) continue;
                Games.Game o = old.get(g.key());
                if (o != null) g.art = o.art;
                uniq.add(g);
            }
            games = uniq;
            Games.save(getFilesDir(), games);
            busy = false;
            h.post(() -> {
                if (destroyed) return;
                refreshView();
                status.setText(games.size() + Tr.t(" juegos encontrados"));
                if (prefs.getBoolean("autoArt", true) && !games.isEmpty()) startArt(false);
            });
        }).start();
    }

    /** ¿Está conectada la unidad de /storage/<id>/...? */
    static boolean volumeMounted(String path) {
        String[] p = path.split("/");
        return p.length > 2 && new File("/storage/" + p[2]).exists();
    }

    // ---------- emuladores ----------
    String installedPkg(Games.Emu e) {
        PackageManager pm = getPackageManager();
        for (String p : e.pkgs) { try { pm.getPackageInfo(p, 0); return p; } catch (PackageManager.NameNotFoundException ignored) { } }
        return null;
    }

    /** Núcleos que ofrece un emulador para un sistema. EmuCore trae solo los de su meta-data dockly.emucore.cores; sin ella se asumen todos. */
    String[] coresFor(Games.Sys s, Games.Emu e) {
        if (!e.id.equals("emucore")) return s.cores;
        String pkg = installedPkg(e);
        if (pkg == null) return new String[0];
        try {
            android.os.Bundle md = getPackageManager().getApplicationInfo(pkg, PackageManager.GET_META_DATA).metaData;
            String v = md == null ? null : md.getString("dockly.emucore.cores");
            if (v == null) return s.cores;
            String[] have = Games.split(v);
            List<String> out = new ArrayList<>();
            for (String c : s.cores) if (Games.has(have, c)) out.add(c);
            return out.toArray(new String[0]);
        } catch (PackageManager.NameNotFoundException ex) { return new String[0]; }
    }

    void emulatorsInfo() {
        StringBuilder sb = new StringBuilder();
        for (Games.Emu e : Games.EMUS) sb.append(installedPkg(e) != null ? "✓ " : "✗ ").append(e.label).append(installedPkg(e) != null ? "" : Tr.t("  (no instalado)")).append("\n");
        sb.append(Tr.t("\nDockly no incluye emuladores: instala los que quieras desde tu tienda de apps. "))
          .append(Tr.t("Con RetroArch, instala también el núcleo del sistema (Cargar núcleo > Descargar un núcleo).\n\n"))
          .append(Tr.t("Carpeta de Dockly para tus copias:\n")).append(lib.getAbsolutePath());
        new AlertDialog.Builder(this).setTitle(Tr.t("Emuladores")).setMessage(sb.toString()).setPositiveButton(Tr.t("Cerrar"), null).show();
    }

    /** {emuId, núcleo} elegidos para un sistema, o null si no hay ninguno instalado. */
    String[] chosen(Games.Sys s) {
        String pref = prefs.getString("emu_" + s.id, "");
        if (!pref.isEmpty()) {
            String[] pc = pref.split("\\|", -1);
            Games.Emu e = Games.emu(pc[0]);
            if (e != null && installedPkg(e) != null) return new String[]{pc[0], pc.length > 1 ? pc[1] : ""};
        }
        for (String id : s.emus) {
            Games.Emu e = Games.emu(id);
            if (e == null || installedPkg(e) == null) continue;
            String[] cs = coresFor(s, e);
            if (e.id.equals("emucore") && cs.length == 0) continue;     // EmuCore instalado pero sin núcleo para este sistema
            return new String[]{id, e.kind == Games.RETRO && cs.length > 0 ? cs[0] : ""};
        }
        return null;
    }

    void chooseEmulator(final Games.Sys s) {
        final List<String> names = new ArrayList<>(); final List<String[]> vals = new ArrayList<>();
        for (String id : s.emus) {
            Games.Emu e = Games.emu(id);
            if (e == null || installedPkg(e) == null) continue;
            if (e.kind == Games.RETRO) { for (String core : coresFor(s, e)) { names.add(e.label + Tr.t(" · núcleo ") + core); vals.add(new String[]{id, core}); } }
            else { names.add(e.label); vals.add(new String[]{id, ""}); }
        }
        if (names.isEmpty()) { noEmulator(s); return; }
        new AlertDialog.Builder(this).setTitle(Tr.t("Emulador para ") + s.name).setItems(names.toArray(new String[0]), (dlg, w) -> {
            String[] v = vals.get(w);
            prefs.edit().putString("emu_" + s.id, v[0] + "|" + v[1]).apply();
            Toast.makeText(this, Tr.t("Guardado"), Toast.LENGTH_SHORT).show();
        }).show();
    }

    void noEmulator(Games.Sys s) {
        StringBuilder sb = new StringBuilder(Tr.t("No hay ningún emulador instalado para ") + s.name + Tr.t(".\n\nCompatibles con Dockly:\n"));
        for (String id : s.emus) { Games.Emu e = Games.emu(id); if (e != null) sb.append("• ").append(e.label).append("\n"); }
        new AlertDialog.Builder(this).setTitle(Tr.t("Falta un emulador")).setMessage(sb.toString()).setPositiveButton(Tr.t("Entendido"), null).show();
    }

    void launch(Games.Game g) {
        if (g.path.startsWith("/storage/") && !g.path.startsWith("/storage/emulated/") && !volumeMounted(g.path)) {
            Toast.makeText(this, Tr.t("La memoria externa de este juego no está conectada"), Toast.LENGTH_LONG).show(); return;
        }
        Games.Sys s = Games.sys(g.sys);
        String[] pc = chosen(s);
        if (pc == null) { noEmulator(s); return; }
        Games.Emu e = Games.emu(pc[0]);
        String pkg = installedPkg(e);
        try {
            Intent i;
            if (e.kind == Games.RETRO) {
                // EmuCore recibe el juego por URI (copia a su caché): no necesita permisos de almacenamiento, que en Android 11+ no
                // alcanzan para leer la carpeta de Dockly. RetroArch sí necesita la ruta real.
                final boolean viaUri = e.id.equals("emucore") && g.uri.startsWith("content://");
                if (!viaUri && g.path.isEmpty()) { Toast.makeText(this, Tr.t("RetroArch necesita la ruta real del archivo. Añade la carpeta desde el almacenamiento del equipo."), Toast.LENGTH_LONG).show(); return; }
                i = new Intent(Intent.ACTION_MAIN);
                i.setComponent(new ComponentName(pkg, "com.retroarch.browser.retroactivity.RetroActivityFuture"));
                if (viaUri) { i.setData(Uri.parse(g.uri)); i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); }
                i.putExtra("ROM", viaUri ? g.uri : g.path);
                // EmuCore trae sus núcleos como librerías nativas (lib<núcleo>_libretro_android.so); RetroArch los usa desde su carpeta cores/.
                i.putExtra("LIBRETRO", e.id.equals("emucore")
                        ? getPackageManager().getApplicationInfo(pkg, 0).nativeLibraryDir + "/lib" + pc[1] + "_libretro_android.so"
                        : "/data/data/" + pkg + "/cores/" + pc[1] + "_libretro_android.so");
                i.putExtra("CONFIGFILE", "/storage/emulated/0/Android/data/" + pkg + "/files/retroarch.cfg");
                i.putExtra("QUITFOCUS", "");
                // EmuCore: al salir (Select+Start) vuelve a esta pantalla de Juegos (GamesActivity no es exportada, va como PendingIntent).
                if (e.id.equals("emucore")) {
                    Intent back = new Intent(this, GamesActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    i.putExtra("DOCKLY_RETURN", android.app.PendingIntent.getActivity(this, 7, back,
                            android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT));
                }
            } else {
                i = new Intent(e.action == null ? Intent.ACTION_VIEW : e.action);
                if (e.cls != null) i.setClassName(pkg, e.cls); else i.setPackage(pkg);
                i.setData(Uri.parse(g.uri));
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                if (e.extra != null) i.putExtra(e.extra, e.extraUri || g.path.isEmpty() ? g.uri : g.path);
            }
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception ex) {
            Toast.makeText(this, Tr.t("No se pudo abrir con ") + e.label + ": " + ex.getClass().getSimpleName(), Toast.LENGTH_LONG).show();
        }
    }

    void gameMenu(final Games.Game g) {
        final Games.Sys s = Games.sys(g.sys);
        final List<String> names = new ArrayList<>(); final List<Runnable> acts = new ArrayList<>();
        names.add(Tr.t("Emulador para ") + s.name + "…"); acts.add(() -> chooseEmulator(s));
        names.add(Tr.t("Buscar carátula de este juego"));
        acts.add(() -> pool.execute(() -> {
            final boolean r = fetchArt(g); g.art = r ? 1 : 2; Games.save(getFilesDir(), games);
            h.post(() -> { Toast.makeText(this, r ? Tr.t("Carátula encontrada") : Tr.t("No se encontró carátula"), Toast.LENGTH_SHORT).show(); if (r) select(cur); });
        }));
        final File f = g.path.isEmpty() ? null : new File(g.path);
        final boolean managed = f != null && inLibs(f.getAbsolutePath());
        if (managed) { names.add(Tr.t("Eliminar archivo de la carpeta de Dockly")); acts.add(() -> confirmDelete(g, f)); }
        names.add(Tr.t("Quitar de la lista")); acts.add(() -> { games.remove(g); Games.save(getFilesDir(), games); refreshSystems(); select(cur); });
        names.add(Tr.t("Cancelar")); acts.add(() -> { });
        new AlertDialog.Builder(this).setTitle(g.name + (g.art == 1 ? Tr.t("  ·  carátula encontrada") : g.art == 2 ? Tr.t("  ·  sin carátula") : "")).setItems(names.toArray(new String[0]), (dlg, w) -> acts.get(w).run()).show();
    }

    void confirmDelete(final Games.Game g, final File f) {
        new AlertDialog.Builder(this).setTitle(Tr.t("¿Eliminar archivo?")).setMessage(f.getName() + Tr.t("\nSe borra de la carpeta de Dockly."))
            .setPositiveButton(Tr.t("Eliminar"), (dlg, w) -> { f.delete(); games.remove(g); Games.save(getFilesDir(), games); refreshSystems(); select(cur); })
            .setNegativeButton(Tr.t("Cancelar"), null).show();
    }

    // ---------- lista de la hoja (misma hoja que la Biblioteca, pestaña «Juegos») ----------
    File fileFor(SheetItem it) {
        for (File l : libs) { File f = new File(new File(l, it.sys), it.file); if (f.exists()) return f; }
        return new File(new File(lib, it.sys), it.file);
    }

    /** Misma hoja que la Biblioteca (si no hay una propia): lee la pestaña llamada «Juegos». Con #gid= se respeta la pestaña indicada. */
    String gamesUrl() {
        String in = prefs.getString("gamesSheet", "");
        if (in.trim().isEmpty()) in = prefs.getString("catalogUrl", "");
        String u = StoreActivity.catalogUrl(in);
        String tail = "/export?format=csv";
        if (u.startsWith("https://docs.google.com/spreadsheets/d/") && u.endsWith(tail))
            return u.substring(0, u.length() - tail.length()) + "/gviz/tq?tqx=out:csv&headers=1&sheet=Juegos";
        return u.equals("demo") ? "" : u;
    }

    void loadSheet() {
        final String url = gamesUrl();
        if (url.isEmpty()) return;
        sheetMsg = Tr.t("Cargando…");
        new Thread(() -> {
            try {
                if (!url.startsWith("https://")) throw new IOException(Tr.t("la URL debe empezar por https://"));
                HttpURLConnection c = (HttpURLConnection) new URL(StoreActivity.fresh(url)).openConnection();
                StoreActivity.noCache(c);
                c.setConnectTimeout(15000); c.setReadTimeout(20000); c.setInstanceFollowRedirects(true);
                if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                try (InputStream in = c.getInputStream()) {
                    byte[] buf = new byte[8192]; int n;
                    while ((n = in.read(buf)) > 0) { bo.write(buf, 0, n); if (bo.size() > 2000000) throw new IOException(Tr.t("hoja demasiado grande")); }
                }
                List<List<String>> rows = StoreActivity.csv(bo.toString("UTF-8"));
                if (rows.isEmpty()) throw new IOException(Tr.t("hoja vacía"));
                int hi = StoreActivity.headerAt(rows, "nombre", "sistema", "enlace");
                if (hi < 0) throw new IOException(Tr.t("no se encontró la pestaña «Juegos» con las columnas nombre, sistema y enlace"));
                Map<String, Integer> col = new HashMap<>();
                for (int i = 0; i < rows.get(hi).size(); i++) col.put(StoreActivity.norm(rows.get(hi).get(i)), i);
                final List<SheetItem> res = new ArrayList<>();
                for (int r = hi + 1; r < rows.size(); r++) {
                    List<String> row = rows.get(r);
                    SheetItem it = new SheetItem();
                    it.name = StoreActivity.cell(row, col, "nombre");
                    String sysTxt = StoreActivity.cell(row, col, "sistema");
                    it.url = StoreActivity.direct(StoreActivity.cell(row, col, "enlace"), false);
                    it.file = StoreActivity.cell(row, col, "archivo");
                    it.sha = StoreActivity.cell(row, col, "sha256").toLowerCase(Locale.ROOT);
                    Games.Sys s = findSys(sysTxt);
                    if (s == null || it.name.isEmpty() || it.url.isEmpty()) continue;
                    it.sys = s.id;
                    if (it.file.isEmpty()) it.file = safeName(it.name) + guessExt(it.url, s);
                    it.file = safeName(it.file);
                    Games.Game sg = new Games.Game();
                    sg.sys = s.id; sg.name = it.name; sg.file = it.file; sg.uri = ""; sg.path = "";
                    it.g = sg;
                    res.add(it);
                }
                h.post(() -> { if (destroyed) return; sheet = res; sheetMsg = ""; refreshView(); });
            } catch (final Exception e) {
                h.post(() -> { if (destroyed) return; sheet = null; sheetMsg = Tr.t("No se pudo leer la hoja: ") + e.getMessage(); status.setText(sheetMsg); });
            }
        }).start();
    }

    Games.Sys findSys(String txt) {
        String n = Games.norm(txt);
        if (n.isEmpty()) return null;
        for (Games.Sys s : Games.SYSTEMS) {
            if (Games.norm(s.id).equals(n) || Games.norm(s.name).equals(n)) return s;
            for (String k : s.keys) if (Games.norm(k).equals(n)) return s;
        }
        return null;
    }

    static String safeName(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) { char c = s.charAt(i); b.append("/:*?\"<>|".indexOf(c) >= 0 || c == (char) 92 ? '_' : c); }
        String r = b.toString().trim();
        while (r.startsWith(".")) r = r.substring(1);
        return r.isEmpty() ? "juego" : r;
    }

    static String guessExt(String url, Games.Sys s) {
        int q = url.indexOf('?'); String u = q > 0 ? url.substring(0, q) : url;
        int sl = u.lastIndexOf('/'), dot = u.lastIndexOf('.');
        if (dot > sl && u.length() - dot <= 6) return u.substring(dot);
        return s.exts.length > 0 ? "." + s.exts[0] : (s.amb.length > 0 ? "." + s.amb[0] : ".bin");
    }

    void downloadAll() {
        final List<SheetItem> todo = new ArrayList<>();
        for (SheetItem it : sheet) if (!fileFor(it).exists()) todo.add(it);
        if (todo.isEmpty()) { Toast.makeText(this, Tr.t("No falta ningún archivo"), Toast.LENGTH_SHORT).show(); return; }
        download(todo.get(0), todo);
    }

    /** Descarga a la carpeta gestionada por Dockly. Si queue != null, sigue con el resto al terminar. */
    void download(final SheetItem it, final List<SheetItem> queue) {
        if (!it.url.startsWith("https://")) { Toast.makeText(this, Tr.t("Solo se permiten enlaces https://"), Toast.LENGTH_LONG).show(); return; }
        if (busy) { Toast.makeText(this, Tr.t("Espera a que termine la tarea en curso"), Toast.LENGTH_SHORT).show(); return; }
        busy = true;
        final boolean[] cancel = {false};
        final GlassDialog dlg = new GlassDialog(this, it.name).message(Tr.t("Descargando…")).progress().cancelable(false)
            .button(Tr.t("Cancelar"), () -> cancel[0] = true);
        dlg.show();
        new Thread(() -> {
            File dir = new File(lib, it.sys); dir.mkdirs();
            File out = new File(dir, it.file), tmp = new File(out.getPath() + ".part");
            String err = null;
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(it.url).openConnection();
                c.setConnectTimeout(15000); c.setReadTimeout(30000); c.setInstanceFollowRedirects(true);
                if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
                long total = c.getContentLengthLong(), got = 0; int last = -1;
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                try (InputStream in = c.getInputStream(); FileOutputStream fo = new FileOutputStream(tmp)) {
                    byte[] buf = new byte[65536]; int n;
                    while ((n = in.read(buf)) > 0) {
                        if (cancel[0]) throw new IOException("cancelado");
                        fo.write(buf, 0, n); md.update(buf, 0, n); got += n;
                        int pct = total > 0 ? (int) (got * 100 / total) : -1;
                        if (pct != last) { last = pct; final String m = pct >= 0 ? Tr.t("Descargando… ") + pct + " %" : Tr.t("Descargando… ") + (got / 1048576) + " MB"; final int fp = pct; h.post(() -> { dlg.setMessage(m); dlg.setPercent(fp); }); }
                    }
                }
                StringBuilder hex = new StringBuilder();
                for (byte x : md.digest()) hex.append(String.format("%02x", x));
                if (!it.sha.isEmpty() && !hex.toString().equalsIgnoreCase(it.sha)) throw new IOException(Tr.t("el hash SHA-256 no coincide: archivo rechazado"));
                if (out.exists()) out.delete();
                if (!tmp.renameTo(out)) throw new IOException(Tr.t("no se pudo guardar el archivo"));
            } catch (Exception e) { tmp.delete(); err = String.valueOf(e.getMessage()); }
            final String ferr = err;
            busy = false;
            h.post(() -> {
                dlg.dismiss();
                if (destroyed) return;
                if (ferr != null) { if (!cancel[0]) new GlassDialog(this, Tr.t("No se pudo descargar")).message(ferr).cancelable(true).button(Tr.t("Cerrar"), null).show(); return; }
                if (queue != null && queue.size() > 1) { List<SheetItem> rest = new ArrayList<>(queue.subList(1, queue.size())); download(rest.get(0), rest); }
                else { Toast.makeText(this, Tr.t("Descarga completada. Escaneando…"), Toast.LENGTH_SHORT).show(); scanAll(); }
                refreshView();
            });
        }).start();
    }
}
