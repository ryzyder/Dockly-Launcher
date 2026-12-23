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
    String cur = "all"; int pageStart, pageSize=20, pageEnd, totalGames;
    volatile boolean busy, stopArt, destroyed;
    final ExecutorService pool = Executors.newFixedThreadPool(2);
    static final LruCache<String, Bitmap> mem = new LruCache<String,Bitmap>(3*1024*1024) {
        @Override protected int sizeOf(String k,Bitmap b){return b.getAllocationByteCount();}
    };
    File lib; List<File> libs = new ArrayList<>(); TextView dlAll, emuBtn;

    static class SheetItem { String name, sys, url, file, sha; Games.Game g; long bytes=-1; String titleKey; }
    final Map<Games.Game,SheetItem> remote=new java.util.IdentityHashMap<>();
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

    TextView profileButton;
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
        root.setBackground(Vista.section(this, prefs));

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
        bar.addView(pill(Tr.t("Escanear"), () -> { loadSheet(); scanAll(); }));
        bar.addView(space());
        artButton=pill(Tr.t("Carátulas"),this::covers);
        bar.addView(artButton);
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
        loadSheet();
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

    @Override protected void onDestroy() { destroyed = true; stopCovers(); pool.shutdownNow(); super.onDestroy(); }

    // ---------- columna de sistemas ----------
    void refreshSystems() {
        sysCol.removeAllViews();
        List<Games.Game> all = entries();
        Map<String, Integer> cnt = new HashMap<>();
        for (Games.Game g : all) cnt.put(g.sys, cnt.containsKey(g.sys) ? cnt.get(g.sys) + 1 : 1);
        profileButton=pill(Tr.t("Perfil")+" · "+profileName(profileId()),this::profiles);
        profileButton.setSingleLine(true);
        profileButton.setEllipsize(android.text.TextUtils.TruncateAt.END);
        profileButton.setTag("profile");
        profileButton.setOnKeyListener(this::navSys);
        sysCol.addView(profileButton,new LinearLayout.LayoutParams(-1,-2));
        addSysRow("all", Tr.t("Todos (") + all.size() + ")");
        for (Games.Sys s : Games.SYSTEMS) if (cnt.containsKey(s.id)) addSysRow(s.id, s.name + " (" + cnt.get(s.id) + ")");
        if (!"all".equals(cur) && !cnt.containsKey(cur)) cur = "all";
        int pend = 0;
        if (sheet != null) for (SheetItem it : sheet) if (it.titleKey==null&&!fileFor(it).exists()) pend++;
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
            Set<String> titles=new HashSet<>();
            for (Games.Game g:games) {
                have.add(g.key());
                titles.add(ArchiveIndex.titleKey(g.sys,ArchiveIndex.display(g.file)));
            }
            for (SheetItem it:sheet) {
                if(it.g==null||!have.add(it.g.key()))continue;
                if(it.titleKey!=null){
                    if(!titles.add(it.titleKey))continue;
                }else{
                    titles.add(ArchiveIndex.titleKey(it.sys,it.name));
                    if(fileFor(it).exists())continue;
                }
                l.add(it.g);
            }
        }
        return l;
    }

    SheetItem remoteOf(Games.Game g) {
        return remote.get(g);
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
        if(code==KeyEvent.KEYCODE_PAGE_DOWN||code==KeyEvent.KEYCODE_PAGE_UP){
            turnPage(code==KeyEvent.KEYCODE_PAGE_DOWN?1:-1,0);return true;
        }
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
            else if (more != null) turnPage(1,i%cols);
            else cards.get(i % cols).requestFocus();
            return true;
        }
        if (code == KeyEvent.KEYCODE_DPAD_UP) {
            if (i - cols >= 0) cards.get(i - cols).requestFocus();
            else if(pageStart>0)turnPage(-1,i%cols);
            else focusBar();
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
        if(!cur.equals(id)){pageStart=0;gridScroll.scrollTo(0,0);}
        cur = id;
        for (int i = 0; i < sysCol.getChildCount(); i++) {
            View v = sysCol.getChildAt(i);
            if (v!=profileButton && !v.hasFocus()) v.setBackground(id.equals(v.getTag()) ? glass(dp(14), dp(1f), 0x22FFFFFF, 0x10FFFFFF, false) : null);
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
            pageStart=pageEnd=totalGames=0;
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
        pageSize=cols*4;
        totalGames=l.size();
        if(pageStart>=totalGames)pageStart=Math.max(0,((totalGames-1)/pageSize)*pageSize);
        int end=pageEnd=Math.min(totalGames,pageStart+pageSize);
        LinearLayout row = null;
        for (int i = pageStart; i < end; i++) {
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
            TextView more = pill(Tr.t("Mostrar más (") + rest + ")", () -> turnPage(1,0));
            LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-2, -2);
            mp.setMargins(0, dp(8), 0, 0);
            more.setOnKeyListener(this::navCard);
            grid.addView(more, mp);
        }
        status.setText(l.size() + Tr.t(" juegos") + (totalGames>pageSize?"  ·  "+(pageStart+1)+"–"+pageEnd:"") + ("all".equals(cur) || Games.sys(cur) == null ? "" : " · " + Games.sys(cur).name));
    }

    void turnPage(int direction,int column){
        int start=pageStart+direction*pageSize;
        if(start<0||start>=totalGames)return;
        pageStart=start;
        fillGrid();
        int r=direction<0?(pageEnd-pageStart-1)/gridCols:0;
        if(grid.getChildAt(r) instanceof LinearLayout){
            LinearLayout row=(LinearLayout)grid.getChildAt(r);
            row.getChildAt(Math.min(row.getChildCount()-1,column)).requestFocus();
            gridScroll.scrollTo(0,direction<0?row.getBottom():0);
        }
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
            c.setAlpha(0.9f);
            TextView dl = text(Tr.t("↓ Descargar"), 12, Color.WHITE, true);
            dl.setPadding(dp(8), dp(4), dp(8), dp(4));
            dl.setBackground(glass(dp(20), dp(1f), 0x66000000, 0x66000000, false));
            FrameLayout.LayoutParams dp1 = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
            dp1.setMargins(0, dp(8), dp(8), 0);
            c.addView(dl, dp1);
            c.setOnClickListener(v -> downloadChoice(rem));
            c.setOnLongClickListener(v -> { downloadChoice(rem); return true; });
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
            for (byte x : md.digest(g.key().getBytes("UTF-8"))) {
                sb.append(Character.forDigit((x>>4)&15,16)).append(Character.forDigit(x&15,16));
            }
            return sb.toString();
        } catch (Exception e) { return Integer.toHexString(g.key().hashCode()); }
    }

    volatile boolean artRunning;
    private TextView artButton;
    static final long ART_LIMIT=48L*1024*1024;
    File artDir(){return new File(getFilesDir(),"games_art");}
    File artFile(Games.Game g) {
        String key=artKey(g);
        File webp=new File(artDir(),key+".webp");
        return webp.exists()?webp:new File(artDir(),key+".png");
    }

    static Bitmap thumbnail(File f){
        BitmapFactory.Options size=new BitmapFactory.Options();
        size.inJustDecodeBounds=true;
        BitmapFactory.decodeFile(f.getPath(),size);
        if(size.outWidth<1||size.outHeight<1||size.outWidth>16384||size.outHeight>16384)return null;
        BitmapFactory.Options options=new BitmapFactory.Options();
        options.inPreferredConfig=Bitmap.Config.RGB_565;
        int max=Math.max(size.outWidth,size.outHeight);
        options.inSampleSize=1;
        while(max/options.inSampleSize>640)options.inSampleSize*=2;
        Bitmap image=BitmapFactory.decodeFile(f.getPath(),options);
        if(image==null)return null;
        float scale=320f/Math.max(image.getWidth(),image.getHeight());
        if(scale>=1)return image;
        Bitmap small=Bitmap.createScaledBitmap(image,Math.max(1,Math.round(image.getWidth()*scale)),
            Math.max(1,Math.round(image.getHeight()*scale)),true);
        if(image!=small)image.recycle();
        return small;
    }

    void loadArt(final Games.Game g, final ImageView iv, final View placeholder) {
        final String k=artKey(g);
        Bitmap hit=mem.get(k);
        if(hit!=null){iv.setImageBitmap(hit);placeholder.setVisibility(View.GONE);return;}
        iv.setTag(k);
        pool.execute(()->{
            if(destroyed)return;
            File f=artFile(g);
            if(!f.isFile())return;
            Bitmap bm=thumbnail(f);
            if(bm==null)return;
            mem.put(k,bm);
            h.post(()->{if(!destroyed&&k.equals(iv.getTag())){iv.setImageBitmap(bm);placeholder.setVisibility(View.GONE);}});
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

    private volatile HttpURLConnection activeArt;
    private long artBytes;
    boolean artFull;
    private boolean fetchArt(Games.Game g){
        Games.Sys system=Games.sys(g.sys);
        List<String> names=candidates(g);
        File dir=artDir();
        dir.mkdirs();
        File tmp=new File(dir,token()+".part");
        File small=new File(dir,token()+".part");
        try{
            for(int i=0;i<=names.size();i++){
                boolean snap=i==names.size();
                for(String url:thumbUrls(system,snap?"Named_Snaps":"Named_Boxarts",names.get(snap?0:i))){
                    if(stopArt||destroyed)return false;
                    HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
                    activeArt=c;
                    try{
                        c.setConnectTimeout(7000);c.setReadTimeout(10000);
                        if(c.getResponseCode()!=200)continue;
                        try(InputStream in=c.getInputStream();FileOutputStream out=new FileOutputStream(tmp)){
                            ListSource.copy(in,out,3000000);
                        }
                        if(stopArt||destroyed)return false;
                        Bitmap bm=thumbnail(tmp);
                        if(bm==null)continue;
                        try(FileOutputStream out=new FileOutputStream(small)){
                            if(!bm.compress(Bitmap.CompressFormat.WEBP,76,out))continue;
                        }finally{bm.recycle();}
                        if(artBytes+small.length()>ART_LIMIT){artFull=true;return false;}
                        File target=new File(dir,artKey(g)+".webp");
                        if(!small.renameTo(target))return false;
                        artBytes+=target.length();
                        new File(dir,artKey(g)+".png").delete();
                        mem.remove(artKey(g));
                        return true;
                    }catch(IOException e){if(stopArt||destroyed)return false;}
                    finally{activeArt=null;c.disconnect();}
                }
            }
        }catch(IOException ignored){}
        finally{tmp.delete();small.delete();}
        return false;
    }

    void stopCovers(){
        stopArt=true;
        HttpURLConnection c=activeArt;
        if(c!=null)new Thread(c::disconnect).start();
    }

    void covers(){
        if(artRunning){stopCovers();return;}
        if(sheetMsg.equals(Tr.t("Cargando…"))){status.setText(Tr.t("Lista de juegos en preparación"));return;}
        List<Games.Game> all=entries();
        GlassDialog dialog=new GlassDialog(this,Tr.t("Descargar carátulas"))
            .message(Tr.t("Solo se descargan miniaturas, sin ROM. Puedes detener la descarga con el botón de carátulas.")+"\n"+Tr.t("Carátulas · 48 MB como máximo")).cancelable(true);
        List<Games.Game> page=filtered();
        int first=Math.min(pageStart,page.size()),last=Math.min(page.size(),first+pageSize);
        if(first<last)dialog.option(Tr.t("Juegos en pantalla")+" · "+(last-first),
            ()->startArt(page.subList(first,last),true));
        if(!games.isEmpty())dialog.option(Tr.t("Solo juegos locales")+" · "+games.size(),()->startArt(new ArrayList<>(games),true));
        if(!all.isEmpty())dialog.option(Tr.t("Todo el catálogo")+" · "+all.size(),()->startArt(all,true));
        Map<String,List<Games.Game>> groups=new HashMap<>();
        for(Games.Game g:all)groups.computeIfAbsent(g.sys,k->new ArrayList<>()).add(g);
        for(Games.Sys sys:Games.SYSTEMS){
            List<Games.Game> group=groups.get(sys.id);
            if(group!=null)dialog.option(sys.name+" · "+group.size(),()->startArt(group,true));
        }
        dialog.option(Tr.t("Liberar espacio de carátulas"),()->new GlassDialog(this,Tr.t("Liberar espacio de carátulas"))
            .message(Tr.t("Se quitarán las miniaturas descargadas. Se conservarán los juegos y las partidas.")+" "+Tr.t("También se desactivará la descarga automática en Ajustes."))
            .cancelable(true).button(Tr.t("Cancelar"),null).button(Tr.t("Eliminar"),this::clearCovers).show());
        dialog.show();
    }

    void clearCovers(){
        if(artRunning)return;
        artRunning=true;
        new Thread(()->{
            File[] fs=artDir().listFiles();
            if(fs!=null)for(File f:fs)if(f.isFile())f.delete();
            mem.evictAll();
            h.post(()->{
                artRunning=false;
                if(destroyed)return;
                for(Games.Game g:games)g.art=0;
                Games.save(getFilesDir(),games);
                // Avoid refilling the cache on the next scan.
                prefs.edit().putBoolean("autoArt",false).apply();
                refreshView();
            });
        }).start();
    }

    void startArt(List<Games.Game> requested,boolean manual){startArt(requested,manual,false);}
    void startArt(List<Games.Game> requested,boolean manual,boolean replace){
        if(artRunning)return;
        stopArt=false;artRunning=true;artFull=false;
        artButton.setText(Tr.t("Detener"));
        new Thread(()->{
            List<Games.Game> todo=new ArrayList<>();
            for(Games.Game g:requested){
                if(stopArt||destroyed)break;
                if(replace||(!artFile(g).isFile()&&(manual||g.art!=2)))todo.add(g);
            }
            artBytes=0;
            File[] fs=artDir().listFiles();
            if(fs!=null)for(File f:fs)artBytes+=f.length();
            int ok=0,done=0;
            for(Games.Game g:todo){
                if(stopArt||destroyed||artFull)break;
                if(artBytes>=ART_LIMIT||getFilesDir().getUsableSpace()<16L*1024*1024){artFull=true;break;}
                final String msg=Tr.t("Carátulas")+" · "+(done+1)+"/"+todo.size();
                h.post(()->{if(!destroyed)status.setText(msg);});
                boolean result=fetchArt(g);
                if(stopArt||destroyed||artFull)break;
                if(!replace||result||!artFile(g).isFile())g.art=result?1:2;
                done++;
                if(result)ok++;
            }
            final String summary=stopArt?Tr.t("Se detuvo la descarga de carátulas"):artFull?Tr.t(artBytes>=ART_LIMIT-262144?"Se alcanzó el límite de carátulas":"Espacio insuficiente"):
                todo.isEmpty()?Tr.t("Todas las carátulas están al día"):Tr.t("Carátulas listas")+" · "+ok+"/"+done;
            h.post(()->{
                artRunning=false;
                if(destroyed)return;
                stopArt=false;
                artButton.setText(Tr.t("Carátulas"));
                if(!todo.isEmpty()){Games.save(getFilesDir(),games);refreshView();}
                if(manual||!todo.isEmpty())status.setText(summary);
            });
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
                if(!sheetMsg.isEmpty())status.setText(sheetMsg);
                else if(sheet==null||sheet.isEmpty())status.setText(games.size() + Tr.t(" juegos encontrados"));
                if (prefs.getBoolean("autoArt", true) && !games.isEmpty()) startArt(new ArrayList<>(games),false);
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

    String profileId(){return prefs.getString("activePlayer","");}
    String profileName(String id){return prefs.getString("player."+id,Tr.t("Principal"));}
    List<String> players(){
        List<String> ids=new ArrayList<>();
        ids.add("");
        for(String id:prefs.getString("players","").split(","))if(id.matches("[0-9a-f]{32}"))ids.add(id);
        return ids;
    }
    boolean sessionsAvailable(){
        try {
            Bundle m=getPackageManager().getApplicationInfo(StoreActivity.EMUCORE_PKG,PackageManager.GET_META_DATA).metaData;
            return m!=null && m.getInt("dockly.emucore.api",1)>=2
                && getPackageManager().checkSignatures(getPackageName(),StoreActivity.EMUCORE_PKG)==PackageManager.SIGNATURE_MATCH;
        }catch(PackageManager.NameNotFoundException e){return false;}
    }
    void activate(String id){
        prefs.edit().putString("activePlayer",id).apply();
        profileButton.setText(Tr.t("Perfil")+" · "+profileName(id));
    }
    void profiles(){
        GlassDialog dlg=new GlassDialog(this,Tr.t("Perfil")+" · EmuCore").message(Tr.t("Cada perfil tiene sus propias partidas en EmuCore.")).cancelable(true);
        for(String id:players())dlg.option((profileId().equals(id)?"✓  ":"")+profileName(id),()->{
            if(!id.isEmpty()&&!sessionsAvailable()){profileWarning();return;}
            activate(id);
        });
        dlg.option("+  "+Tr.t("Crear perfil"),()->editPlayer(true));
        dlg.option(Tr.t("Renombrar perfil"),()->editPlayer(false));
        dlg.show();
    }
    void profileWarning(){
        new GlassDialog(this,"EmuCore").message(Tr.t("Este perfil necesita EmuCore 0.0.4 o posterior."))
                .cancelable(true).button(Tr.t("Cerrar"),null).show();
    }
    void editPlayer(boolean create){
        if(create&&!sessionsAvailable()){profileWarning();return;}
        EditText name=new EditText(this);name.setSingleLine(true);
        name.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(22)});
        if(!create)name.setText(profileName(profileId()));
        AlertDialog editor=new AlertDialog.Builder(this).setTitle(Tr.t(create?"Crear perfil":"Renombrar perfil")).setView(name)
            .setNegativeButton(Tr.t("Cancelar"),null).setPositiveButton(Tr.t("Guardar"),null).create();
        editor.show();
        editor.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String label=name.getText().toString().trim();
            String id=create?token():profileId();
            List<String> ids=players();
            if(label.isEmpty()){name.setError(Tr.t("Elige otro nombre"));return;}
            for(String other:ids)if(!id.equals(other)&&profileName(other).equalsIgnoreCase(label)){
                name.setError(Tr.t("Elige otro nombre"));return;
            }
            if(create)ids.add(id);
            ids.remove("");
            prefs.edit().putString("players",android.text.TextUtils.join(",",ids)).putString("player."+id,label).apply();
            activate(id);editor.dismiss();
        });
    }
    static String token(){return java.util.UUID.randomUUID().toString().replace("-","");}

    boolean tempAvailable(SheetItem it){
        if(!sessionsAvailable())return false;
        Games.Sys system=Games.sys(it.sys);
        String[] selected=chosen(system);
        return selected!=null && selected[0].equals("emucore") && Games.has(coresFor(system,Games.emu("emucore")),selected[1]);
    }
    void downloadChoice(SheetItem item){new GameSheet(this,item).show();}

    void fetchSingle(Games.Game game){
        artFull=false;
        artBytes=0;
        File[] fs=artDir().listFiles();
        if(fs!=null)for(File f:fs)artBytes+=f.length();
        if(artBytes>=ART_LIMIT||getFilesDir().getUsableSpace()<16L*1024*1024){artFull=true;return;}
        fetchArt(game);
    }

    void discardTemp(Uri uri){
        if(uri!=null)new Thread(()->{try{getContentResolver().delete(uri,null,null);}catch(Exception ignored){}}).start();
    }

    void launch(Games.Game g) { launch(g,null,0); }

    void launch(Games.Game g,Uri session,long bytes) {
        if (g.path.startsWith("/storage/") && !g.path.startsWith("/storage/emulated/") && !volumeMounted(g.path)) {
            Toast.makeText(this, Tr.t("La memoria externa de este juego no está conectada"), Toast.LENGTH_LONG).show(); return;
        }
        Games.Sys s = Games.sys(g.sys);
        String[] pc = chosen(s);
        if (pc == null) { discardTemp(session);noEmulator(s);return; }
        if ((session!=null||!profileId().isEmpty())&&(!pc[0].equals("emucore")||!sessionsAvailable())){
            discardTemp(session);profileWarning();return;
        }
        Games.Emu e = Games.emu(pc[0]);
        String pkg = installedPkg(e);
        try {
            Intent i;
            if (e.kind == Games.RETRO) {
                // EmuCore recibe el juego por URI (copia a su caché): no necesita permisos de almacenamiento, que en Android 11+ no
                // alcanzan para leer la carpeta de Dockly. RetroArch sí necesita la ruta real.
                final boolean viaUri = e.id.equals("emucore") && g.uri.startsWith("content://");
                if (session==null && !viaUri && g.path.isEmpty()) { Toast.makeText(this, Tr.t("RetroArch necesita la ruta real del archivo. Añade la carpeta desde el almacenamiento del equipo."), Toast.LENGTH_LONG).show(); return; }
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
                    i.putExtra("DOCKLY_PROFILE",profileId());
                    if(session!=null){
                        i.putExtra("DOCKLY_TEMP",session.toString());
                        i.putExtra("DOCKLY_BYTES",bytes);
                    }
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
            discardTemp(session);
            Toast.makeText(this, Tr.t("No se pudo abrir con ") + e.label + ": " + ex.getClass().getSimpleName(), Toast.LENGTH_LONG).show();
        }
    }

    void gameMenu(final Games.Game g) {
        final Games.Sys s = Games.sys(g.sys);
        final List<String> names = new ArrayList<>(); final List<Runnable> acts = new ArrayList<>();
        names.add(Tr.t("Emulador para ") + s.name + "…"); acts.add(() -> chooseEmulator(s));
        names.add(Tr.t("Buscar carátula de este juego"));
        acts.add(()->startArt(Collections.singletonList(g),true,true));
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

    int loadVersion;
    void loadSheet() {
        final String url = gamesUrl();
        final int version=++loadVersion;
        if (url.isEmpty() && !prefs.getBoolean("listRoms",false)) return;
        sheetMsg = Tr.t("Cargando…");
        new Thread(() -> {
            List<SheetItem> res=new ArrayList<>();
            StringBuilder error=new StringBuilder();
            if(!url.isEmpty())try{appendSheet(url,res);}
            catch(Exception e){error.append(Tr.t("No se pudo leer la hoja: ")).append(e.getMessage());}
            if(prefs.getBoolean("listRoms",false))try{
                for(ArchiveIndex.Entry e:ListSource.games(this).selected.values()){
                    SheetItem item=new SheetItem();
                    item.sys=e.system;item.name=e.title; item.url=e.url; item.file=safeName(e.file);
                    item.sha=e.sha; item.bytes=e.size; item.titleKey=e.key;
                    Games.Game g=new Games.Game();
                    g.sys=item.sys;g.name=item.name;g.file=item.file;g.path="";g.uri="";
                    item.g=g;res.add(item);
                }
            }catch(Exception e){error.append(" Dockly List · ").append(e.getClass().getSimpleName());}
            h.post(()->{
                if(destroyed||version!=loadVersion)return;
                sheet=res;sheetMsg=error.toString();
                remote.clear();
                for(SheetItem item:res)remote.put(item.g,item);
                refreshView();
                if(!sheetMsg.isEmpty())status.setText(sheetMsg);
            });
        }).start();
    }

    void appendSheet(String url,List<SheetItem> res)throws Exception {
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
        for (SheetItem it : sheet) if (it.titleKey==null&&!fileFor(it).exists()) todo.add(it);
        if (todo.isEmpty()) { Toast.makeText(this, Tr.t("No falta ningún archivo"), Toast.LENGTH_SHORT).show(); return; }
        new GlassDialog(this, Tr.t("Descargar todo")+" · "+todo.size()).message(Tr.t("Se conservarán todos los archivos en el equipo."))
            .cancelable(true).button(Tr.t("Cancelar"),null).button(Tr.t("Completa"),()->download(todo.get(0),todo,false)).show();
    }

    void download(final SheetItem it, final List<SheetItem> queue,boolean temporary) {
        if (!it.url.startsWith("https://")) { Toast.makeText(this, Tr.t("Solo se permiten enlaces https://"), Toast.LENGTH_LONG).show(); return; }
        if (busy) { Toast.makeText(this, Tr.t("Espera a que termine la tarea en curso"), Toast.LENGTH_SHORT).show(); return; }
        if(artRunning)stopCovers();
        if(temporary&&!tempAvailable(it)){profileWarning();return;}
        final Uri session=temporary?new Uri.Builder().scheme("content").authority(StoreActivity.EMUCORE_PKG+".session")
                .appendPath(token()).appendPath(it.file).build():null;
        busy = true;
        java.util.concurrent.atomic.AtomicBoolean cancel=new java.util.concurrent.atomic.AtomicBoolean();
        final GlassDialog dlg = new GlassDialog(this, it.name).message(Tr.t("Descargando…")).progress().cancelable(false)
            .button(Tr.t("Cancelar"), () -> cancel.set(true));
        dlg.show();
        new Thread(() -> {
            File dir = new File(lib, it.sys);
            File out = new File(dir, it.file), tmp = new File(dir,"."+token()+".part");
            String err = null;
            long got=0;
            HttpURLConnection c=null;
            try {
                if(!temporary&&!dir.isDirectory()&&!dir.mkdirs())throw new IOException(Tr.t("no se pudo guardar el archivo"));
                c = (HttpURLConnection) new URL(it.url).openConnection();
                c.setConnectTimeout(15000); c.setReadTimeout(30000); c.setInstanceFollowRedirects(true);
                c.setRequestProperty("Accept-Encoding","identity");
                if (c.getResponseCode() != 200 || !"https".equals(c.getURL().getProtocol())) throw new IOException("HTTP " + c.getResponseCode());
                long total=c.getContentLengthLong();
                if(total<0)total=it.bytes;
                if((temporary?getCacheDir():dir).getUsableSpace()<Math.max(0,total)+2097152L)throw new IOException(Tr.t("Espacio insuficiente"));
                MessageDigest md=it.sha.isEmpty()?null:MessageDigest.getInstance("SHA-256");
                try (InputStream in = c.getInputStream(); java.io.OutputStream fo = temporary?
                        getContentResolver().openOutputStream(session,"w"):new FileOutputStream(tmp)) {
                    if(fo==null)throw new IOException(Tr.t("no se pudo guardar el archivo"));
                    byte[] buf = new byte[65536]; int n,last=-1;
                    while ((n = in.read(buf)) > 0) {
                        if(cancel.get()||destroyed)throw new IOException();
                        got+=n;
                        if(it.bytes>0&&got>it.bytes)throw new IOException(Tr.t("Descarga incompleta"));
                        fo.write(buf,0,n);
                        if(md!=null)md.update(buf,0,n);
                        int step=total>0?(int)(got*100/total):(int)(got/1048576);
                        if(step!=last){
                            last=step;
                            final int pct=total>0?step:-1;
                            final String msg=Tr.t("Descargando… ")+step+(pct>=0?" %":" MB");
                            h.post(()->{dlg.setMessage(msg);dlg.setPercent(pct);});
                        }
                    }
                }
                if(cancel.get()||destroyed||got==0||(total>0&&total!=got)||(it.bytes>0&&it.bytes!=got))
                    throw new IOException(Tr.t("Descarga incompleta"));
                if(md!=null){
                    StringBuilder hex=new StringBuilder();
                    for(byte x:md.digest())hex.append(String.format("%02x",x));
                    if(!hex.toString().equalsIgnoreCase(it.sha))throw new IOException(Tr.t("el hash SHA-256 no coincide: archivo rechazado"));
                }
                if(!temporary&&(out.exists()||!tmp.renameTo(out)))throw new IOException(Tr.t("no se pudo guardar el archivo"));
            } catch(Exception e){
                if(!temporary)tmp.delete();
                err=e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();
            }finally{if(c!=null)c.disconnect();}
            final String ferr=err;
            final long length=got;
            h.post(()->{
                busy=false;
                dlg.dismiss();
                if(destroyed||isFinishing()||cancel.get()||ferr!=null){
                    discardTemp(session);
                    if(!destroyed&&!isFinishing()&&!cancel.get()&&ferr!=null)new GlassDialog(this,Tr.t("No se pudo descargar"))
                        .message(ferr).cancelable(true).button(Tr.t("Cerrar"),null).show();
                    return;
                }
                if(temporary){launch(it.g,session,length);return;}
                if(queue!=null&&queue.size()>1){
                    List<SheetItem> rest=queue.subList(1,queue.size());
                    download(rest.get(0),rest,false);
                }else{
                    Toast.makeText(this,Tr.t("Descarga completada. Escaneando…"),Toast.LENGTH_SHORT).show();
                    scanAll();
                }
            });
        }).start();
    }
}
