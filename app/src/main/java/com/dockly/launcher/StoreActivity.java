package com.dockly.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.widget.*;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.*;

/** Biblioteca: lee un catálogo CSV (Google Sheet publicado) y descarga/instala apps. */
public class StoreActivity extends Activity {
    static final String ACTION_INSTALL = "com.dockly.launcher.INSTALL_RESULT";
    static final int GAP = 16, TARGET = 150;

    static class Item {
        String nombre = "", paquete = "", enlace = "", foto = "", perfil = "", sha = "", descripcion = "", categoria = "";
        long version = 0;
        String versionRaw = "";
    }

    static final LruCache<String, Bitmap> photos = new LruCache<>(40);

    SharedPreferences prefs;
    final Handler h = new Handler(Looper.getMainLooper());
    float d;
    int rootW = 0, lastW = -1;
    LinearLayout list;
    TextView statusText, descBar;
    List<Item> items = null;
    boolean cancelled;
    GlassDialog progress;

    int dp(int v) { return Math.round(v * d); }
    int dp(float v) { return Math.round(v * d); }

    final BroadcastReceiver installResult = new BroadcastReceiver() {
        @SuppressWarnings("deprecation")
        @Override public void onReceive(Context c, Intent i) {
            int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -1);
            if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent conf = i.getParcelableExtra(Intent.EXTRA_INTENT);
                if (conf != null) { conf.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(conf); }
            } else if (st == PackageInstaller.STATUS_SUCCESS) {
                Toast.makeText(StoreActivity.this, Tr.t("Instalación completada"), Toast.LENGTH_LONG).show();
                if (getIntent().getBooleanExtra("emucore", false)) { finish(); return; }
                render();
            } else {
                String m = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                Toast.makeText(StoreActivity.this, Tr.t("No se pudo instalar: ") + (m == null ? Tr.t("error ") + st : m), Toast.LENGTH_LONG).show();
            }
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        d = getResources().getDisplayMetrics().density;
        prefs = getSharedPreferences("launcher", MODE_PRIVATE);

        FrameLayout root = new FrameLayout(this);
        root.setBackground(Themes.make(getFilesDir(), prefs, null));

        TextView title = new TextView(this);
        title.setText(Tr.t("Biblioteca")); title.setTextSize(26); title.setTextColor(Color.WHITE); title.setTypeface(Typeface.DEFAULT_BOLD);
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.LEFT);
        tp.topMargin = dp(26); tp.leftMargin = dp(56);
        root.addView(title, tp);

        statusText = new TextView(this);
        statusText.setTextSize(14); statusText.setTextColor(0xAAFFFFFF);
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.LEFT);
        sp.topMargin = dp(66); sp.leftMargin = dp(56);
        root.addView(statusText, sp);

        TextView reload = new TextView(this);
        reload.setText(Tr.t("Actualizar lista")); reload.setTextSize(15); reload.setTextColor(Color.WHITE); reload.setTypeface(Typeface.DEFAULT_BOLD);
        reload.setPadding(dp(18), dp(8), dp(18), dp(8));
        reload.setFocusable(true); reload.setClickable(true); Pointer.hover(reload); reload.setDefaultFocusHighlightEnabled(false);
        reload.setBackground(new MainActivity.Glass(dp(40), dp(1.2f), 0x40FFFFFF, 0x18FFFFFF, false));
        reload.setOnFocusChangeListener((v, f) -> {
            v.setBackground(f ? new MainActivity.Glass(dp(40), dp(2.5f), 0x66FFFFFF, 0x30FFFFFF, true)
                              : new MainActivity.Glass(dp(40), dp(1.2f), 0x40FFFFFF, 0x18FFFFFF, false));
            v.animate().scaleX(f ? 1.1f : 1f).scaleY(f ? 1.1f : 1f).setDuration(150).start();
        });
        reload.setOnClickListener(v -> load());
        FrameLayout.LayoutParams rp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.RIGHT);
        rp.topMargin = dp(28); rp.rightMargin = dp(60);
        root.addView(reload, rp);

        TextView cfg = new TextView(this);
        cfg.setText(Tr.t("Cambiar ID de Sheet")); cfg.setTextSize(15); cfg.setTextColor(Color.WHITE); cfg.setTypeface(Typeface.DEFAULT_BOLD);
        cfg.setPadding(dp(18), dp(8), dp(18), dp(8));
        cfg.setFocusable(true); cfg.setClickable(true); Pointer.hover(cfg); cfg.setDefaultFocusHighlightEnabled(false);
        cfg.setBackground(new MainActivity.Glass(dp(40), dp(1.2f), 0x40FFFFFF, 0x18FFFFFF, false));
        cfg.setOnFocusChangeListener((v, f) -> {
            v.setBackground(f ? new MainActivity.Glass(dp(40), dp(2.5f), 0x66FFFFFF, 0x30FFFFFF, true)
                              : new MainActivity.Glass(dp(40), dp(1.2f), 0x40FFFFFF, 0x18FFFFFF, false));
            v.animate().scaleX(f ? 1.1f : 1f).scaleY(f ? 1.1f : 1f).setDuration(150).start();
        });
        cfg.setOnClickListener(v -> sheetDialog());
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.RIGHT);
        cp.topMargin = dp(28); cp.rightMargin = dp(60) + dp(170);
        root.addView(cfg, cp);

        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.setClipToPadding(false); sv.setClipChildren(false);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setClipChildren(false); list.setClipToPadding(false);
        list.setPadding(dp(52), dp(20), dp(52), dp(120));
        sv.addView(list);
        FrameLayout.LayoutParams svp = new FrameLayout.LayoutParams(-1, -1);
        svp.topMargin = dp(100);
        root.addView(sv, svp);

        descBar = new TextView(this);
        descBar.setTextSize(15); descBar.setTextColor(Color.WHITE);
        descBar.setPadding(dp(24), dp(14), dp(24), dp(14));
        descBar.setBackground(new MainActivity.Glass(dp(22), dp(1.2f), 0x30FFFFFF, 0x10FFFFFF, false));
        descBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams dbp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        dbp.leftMargin = dp(52); dbp.rightMargin = dp(52); dbp.bottomMargin = dp(22);
        root.addView(descBar, dbp);

        setContentView(root);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        rootW = getResources().getDisplayMetrics().widthPixels;
        root.addOnLayoutChangeListener((v, l, t, r, bt, ol, ot, or2, ob) -> {
            int w = r - l;
            if (w > 0 && w != lastW) { lastW = w; rootW = w; if (items != null) render(); }
        });

        IntentFilter f = new IntentFilter(ACTION_INSTALL);
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(installResult, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiverCompat(f);

        load();
        if (getIntent().getBooleanExtra("emucore", false)) installEmuCore();
    }

    // Botón "Instalar EmuCore" de Juegos: toma la última release pública y usa la descarga/instalación de la Biblioteca.
    static final String EMUCORE_PKG = "com.dockly.emucore";
    static final String EMUCORE_API = "https://api.github.com/repos/ryzyder/Dockly-EmuCore/releases/latest";
    static final String EMUCORE_PREFIX = "https://github.com/ryzyder/Dockly-EmuCore/releases/download/";

    void installEmuCore() {
        final GlassDialog wait = new GlassDialog(this, "Dockly EmuCore").message(Tr.t("Buscando la última versión…")).progress().cancelable(true);
        wait.show();
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(EMUCORE_API).openConnection();
                c.setConnectTimeout(15000); c.setReadTimeout(20000);
                c.setRequestProperty("Accept", "application/vnd.github+json");
                c.setRequestProperty("User-Agent", "Dockly-Launcher");
                if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
                StringBuilder sb = new StringBuilder();
                try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(c.getInputStream(), "UTF-8"))) {
                    char[] buf = new char[8192]; int n;
                    while ((n = r.read(buf)) > 0 && sb.length() < 1000000) sb.append(buf, 0, n);
                }
                org.json.JSONObject j = new org.json.JSONObject(sb.toString());
                org.json.JSONArray as = j.getJSONArray("assets");
                final Item it = new Item();
                for (int i = 0; i < as.length(); i++) {
                    org.json.JSONObject a = as.getJSONObject(i);
                    String url = a.optString("browser_download_url", "");
                    if (a.optString("name", "").endsWith(".apk") && url.startsWith(EMUCORE_PREFIX)) {
                        it.enlace = url;
                        it.sha = a.optString("digest", "").replace("sha256:", "").trim().toLowerCase(Locale.ROOT);
                        break;
                    }
                }
                if (it.enlace.isEmpty()) throw new IOException(Tr.t("la versión publicada no incluye un APK"));
                it.nombre = "Dockly EmuCore"; it.paquete = EMUCORE_PKG;
                it.versionRaw = j.optString("tag_name", "");
                h.post(() -> { wait.dismiss(); onItem(it); });
            } catch (final Exception e) {
                h.post(() -> { wait.dismiss(); new GlassDialog(this, Tr.t("No se pudo obtener EmuCore")).message(String.valueOf(e.getMessage())).cancelable(true).button(Tr.t("Cerrar"), null).show(); });
            }
        }).start();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        try { unregisterReceiver(installResult); } catch (Exception ignored) { }
    }

    @Override protected void onResume() { super.onResume(); if (items != null) render(); }

    // ---------- catálogo ----------
    void sheetDialog() {
        final EditText et = new EditText(this);
        et.setSingleLine(true); et.setText(prefs.getString("catalogUrl", ""));
        et.setHint(Tr.t("ID de la hoja (o su enlace). «demo» = ejemplo"));
        new AlertDialog.Builder(this).setTitle(Tr.t("ID de Google Sheet del catálogo")).setView(et)
                .setPositiveButton(Tr.t("Guardar"), (dlg, w) -> { prefs.edit().putString("catalogUrl", et.getText().toString().trim()).apply(); load(); })
                .setNegativeButton(Tr.t("Cancelar"), null).show();
    }

    /** Acepta: «demo», un ID de hoja, o cualquier URL de docs.google.com/spreadsheets. Devuelve la URL de exportación CSV. */
    static String catalogUrl(String in) {
        in = in == null ? "" : in.trim();
        // ===== TEMPORAL (solo pruebas del autor): la clave 39945755 equivale al ID de su hoja. BORRAR ESTAS 2 LÍNEAS EN LA VERSIÓN SIGUIENTE A LA 1.2.0. =====
        if (in.equals("39945755")) in = "1-dwUOvugQs_aA4jebay-RgfiT6ACopSHWPIYp9XAzPo";
        // ===== FIN TEMPORAL =====
        if (in.equals("demo")) return in;
        if (in.matches("[A-Za-z0-9_-]{25,}")) return "https://docs.google.com/spreadsheets/d/" + in + "/export?format=csv";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("docs\\.google\\.com/spreadsheets/d/([A-Za-z0-9_-]+)").matcher(in);
        if (m.find() && !in.contains("output=csv") && !in.contains("format=csv")) {
            java.util.regex.Matcher g = java.util.regex.Pattern.compile("gid=(\\d+)").matcher(in);
            return "https://docs.google.com/spreadsheets/d/" + m.group(1) + "/export?format=csv" + (g.find() ? "&gid=" + g.group(1) : "");
        }
        return in;
    }

    /** Convierte enlaces «compartir» de Google Drive en enlaces directos. */
    static String direct(String u, boolean image) {
        if (u == null) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("drive\\.google\\.com/(?:file/d/|open\\?id=|uc\\?(?:export=\\w+&)?id=)([A-Za-z0-9_-]+)").matcher(u);
        if (m.find()) return "https://drive.google.com/uc?export=" + (image ? "view" : "download") + "&id=" + m.group(1);
        return u;
    }

    /** true si la versión del catálogo es mayor que la instalada (entera = versionCode; con puntos = versionName). */
    static boolean newer(String sheet, long code, String name) {
        sheet = sheet == null ? "" : sheet.trim();
        if (sheet.isEmpty()) return false;
        if (sheet.matches("\\d+")) { try { return Long.parseLong(sheet) > code; } catch (Exception e) { return false; } }
        String[] a = sheet.split("[^0-9]+"), b = (name == null ? "" : name).split("[^0-9]+");
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            long x = i < a.length && !a[i].isEmpty() ? Long.parseLong(a[i]) : 0, y = i < b.length && !b[i].isEmpty() ? Long.parseLong(b[i]) : 0;
            if (x != y) return x > y;
        }
        return false;
    }
    void load() {
        final String url = catalogUrl(prefs.getString("catalogUrl", ""));
        if (url.isEmpty()) { statusText.setText(Tr.t("Falta el ID de Google Sheet (Opciones > Biblioteca: ID de Google Sheet).")); return; }
        list.removeAllViews();
        statusText.setText(Tr.t("Cargando catálogo…"));
        new Thread(() -> {
            try {
                List<Item> res = url.equals("demo") ? demo() : parse(fetch(url));
                h.post(() -> { items = res; render(); });
            } catch (Exception e) {
                h.post(() -> { items = null; statusText.setText(Tr.t("No se pudo leer el catálogo: ") + e.getMessage()); });
            }
        }).start();
    }

    List<Item> demo() {
        String[][] rows = {
                {"App Tótem", "com.ejemplo.totem", "2", "demo", "", "totem", "Emisión de turnos para el público. Pantalla táctil a pantalla completa."},
                {"App Pantalla", "com.ejemplo.pantalla", "2", "demo", "", "pantalla", "Muestra los turnos llamados en la sala de espera."},
                {"Visor de Anuncios", "com.ejemplo.anuncios", "12", "demo", "", "pantalla", "Reproduce anuncios y avisos del centro en bucle."},
                {"Encuesta de Salida", "com.ejemplo.encuesta", "5", "demo", "", "totem", "Encuesta de satisfacción de una pregunta al terminar la atención."},
                {"Reloj de Sala", "com.ejemplo.reloj", "2", "demo", "", "ambas", "Reloj grande con fecha para salas y pasillos."}};
        List<Item> l = new ArrayList<>();
        for (String[] r : rows) {
            Item it = new Item();
            it.nombre = r[0]; it.paquete = r[1]; it.version = Long.parseLong(r[2]); it.enlace = r[3]; it.foto = r[4]; it.perfil = r[5]; it.descripcion = r[6];
            l.add(it);
        }
        return l;
    }

    /** Evita la copia guardada de Google: añade un parámetro cambiante a las hojas y pide no usar caché. */
    static String fresh(String u) {
        if (u.startsWith("https://docs.google.com/")) return u + (u.contains("?") ? "&" : "?") + "_=" + System.currentTimeMillis();
        return u;
    }

    /** Fila de títulos: la 0, o la 1 si Google dejó la primera vacía (pestañas solo con texto). -1 si no hay. */
    static int headerAt(List<List<String>> rows, String... need) {
        for (int r = 0; r < Math.min(3, rows.size()); r++) {
            Set<String> have = new HashSet<>();
            for (String c : rows.get(r)) have.add(norm(c));
            boolean ok = true;
            for (String n : need) if (!have.contains(n)) ok = false;
            if (ok) return r;
        }
        return -1;
    }

    static void noCache(HttpURLConnection c) { c.setUseCaches(false); c.setRequestProperty("Cache-Control", "no-cache"); }

    String fetch(String u) throws IOException {
        if (!u.startsWith("https://")) throw new IOException(Tr.t("la URL debe empezar por https://"));
        HttpURLConnection c = (HttpURLConnection) new URL(fresh(u)).openConnection();
        noCache(c);
        c.setConnectTimeout(15000); c.setReadTimeout(20000); c.setInstanceFollowRedirects(true);
        if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
        try (InputStream in = c.getInputStream(); ByteArrayOutputStream bo = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192]; int n; long tot = 0;
            while ((n = in.read(buf)) > 0) { bo.write(buf, 0, n); tot += n; if (tot > 2_000_000) throw new IOException(Tr.t("catálogo demasiado grande")); }
            return bo.toString("UTF-8");
        }
    }

    static List<List<String>> csv(String t) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        boolean q = false;
        if (t.startsWith("\uFEFF")) t = t.substring(1);
        for (int i = 0; i < t.length(); i++) {
            char ch = t.charAt(i);
            if (q) {
                if (ch == '"') { if (i + 1 < t.length() && t.charAt(i + 1) == '"') { sb.append('"'); i++; } else q = false; }
                else sb.append(ch);
            } else if (ch == '"') q = true;
            else if (ch == ',') { row.add(sb.toString()); sb.setLength(0); }
            else if (ch == '\n' || ch == '\r') {
                if (ch == '\r' && i + 1 < t.length() && t.charAt(i + 1) == '\n') i++;
                row.add(sb.toString()); sb.setLength(0);
                rows.add(row); row = new ArrayList<>();
            } else sb.append(ch);
        }
        if (sb.length() > 0 || !row.isEmpty()) { row.add(sb.toString()); rows.add(row); }
        return rows;
    }

    static String norm(String s) {
        return java.text.Normalizer.normalize(s == null ? "" : s, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "").trim().toLowerCase(Locale.ROOT);
    }

    List<Item> parse(String text) throws IOException {
        List<List<String>> rows = csv(text);
        if (rows.isEmpty()) throw new IOException(Tr.t("catálogo vacío"));
        Map<String, Integer> col = new HashMap<>();
        for (int i = 0; i < rows.get(0).size(); i++) col.put(norm(rows.get(0).get(i)), i);
        if (!col.containsKey("nombre") || !col.containsKey("paquete") || !col.containsKey("enlace"))
            throw new IOException(Tr.t("faltan columnas (nombre, paquete, enlace). ¿Está publicada la hoja como CSV?"));
        List<Item> res = new ArrayList<>();
        for (int r = 1; r < rows.size(); r++) {
            List<String> row = rows.get(r);
            Item it = new Item();
            it.nombre = cell(row, col, "nombre"); it.paquete = cell(row, col, "paquete"); it.enlace = cell(row, col, "enlace");
            it.descripcion = cell(row, col, "descripcion"); it.foto = cell(row, col, "foto"); it.categoria = cell(row, col, "perfil"); it.perfil = norm(it.categoria); it.sha = cell(row, col, "sha256").toLowerCase(Locale.ROOT);
            it.versionRaw = cell(row, col, "version");
            try { it.version = Long.parseLong(it.versionRaw); } catch (Exception e) { it.version = 0; }
            it.enlace = direct(it.enlace, false); it.foto = direct(it.foto, true);
            if (it.nombre.isEmpty() || it.paquete.isEmpty()) continue;
            res.add(it);
        }
        return res;
    }

    static String cell(List<String> row, Map<String, Integer> col, String name) {
        Integer i = col.get(name);
        return (i == null || i >= row.size()) ? "" : row.get(i).trim();
    }

    // ---------- interfaz ----------
    boolean visible(Item it) {
        String dev = prefs.getString("perfil", "todos");
        if (dev.equals("todos")) return true;
        return it.perfil.isEmpty() || it.perfil.equals("ambas") || it.perfil.equals("todos") || it.perfil.equals(dev);
    }

    long installedVersion(String pkg) {
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(pkg, 0);
            return android.os.Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
        } catch (PackageManager.NameNotFoundException e) { return -1; }
    }

    void render() {
        list.removeAllViews();
        statusText.setText(items.size() + Tr.t(" app(s) disponibles"));
        if (items.isEmpty()) {
            TextView t = new TextView(this); t.setText(Tr.t("El catálogo no tiene apps.")); t.setTextColor(0xAAFFFFFF); t.setTextSize(16);
            list.addView(t); return;
        }
        int widthDp = Math.round(rootW / d);
        int avail = widthDp - 2 * 52;
        int cols = Math.max(2, Math.round((float) (avail + GAP) / (TARGET + GAP)));
        int tw = Math.max(90, (avail - (cols - 1) * GAP) / cols), th = tw * 9 / 16;
        // grupos por categoría (columna perfil del Sheet), en orden de aparición
        LinkedHashMap<String, List<Item>> groups = new LinkedHashMap<>();
        for (Item it : items) {
            String k = it.categoria.isEmpty() ? "General" : it.categoria;
            String key = norm(k);
            boolean found = false;
            for (String e : groups.keySet()) if (norm(e).equals(key)) { groups.get(e).add(it); found = true; break; }
            if (!found) { List<Item> l = new ArrayList<>(); l.add(it); groups.put(k.substring(0, 1).toUpperCase() + k.substring(1), l); }
        }
        boolean first = true;
        for (Map.Entry<String, List<Item>> g : groups.entrySet()) {
            TextView h2 = new TextView(this);
            h2.setText(g.getKey()); h2.setTextSize(18); h2.setTextColor(0xCCFFFFFF); h2.setTypeface(Typeface.DEFAULT_BOLD);
            h2.setPadding(dp(4), dp(6), 0, dp(12));
            list.addView(h2);
            List<Item> shown = g.getValue();
            LinearLayout row = null;
            for (int i = 0; i < shown.size(); i++) {
                if (i % cols == 0) {
                    row = new LinearLayout(this);
                    row.setClipChildren(false); row.setClipToPadding(false);
                    row.setPadding(0, 0, 0, dp(26));
                    list.addView(row);
                }
                View tile = tile(shown.get(i), tw, th);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(tw), dp(th));
                lp.rightMargin = (i % cols == cols - 1 || i == shown.size() - 1) ? 0 : dp(GAP);
                row.addView(tile, lp);
                if (first) { tile.requestFocus(); first = false; }
            }
        }
    }

    View tile(final Item it, int tw, int th) {
        final int R = 12;
        FrameLayout card = new FrameLayout(this);
        int base = Color.HSVToColor(new float[]{Math.abs(it.nombre.hashCode()) % 360, 0.55f, 0.55f});
        card.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{base, Color.HSVToColor(new float[]{Math.abs(it.nombre.hashCode()) % 360, 0.6f, 0.3f})}));
        card.setClipToOutline(true);
        card.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v, android.graphics.Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(R)); }
        });
        final ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.FIT_XY);
        card.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        TextView initial = new TextView(this);
        initial.setText(it.nombre.isEmpty() ? "?" : it.nombre.substring(0, 1).toUpperCase());
        initial.setTextSize(34); initial.setTextColor(0x66FFFFFF); initial.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(initial, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        loadPhoto(it.foto, iv, initial);

        TextView name = new TextView(this);
        name.setText(it.nombre); name.setTextSize(13); name.setTextColor(Color.WHITE); name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setSingleLine(true); name.setEllipsize(android.text.TextUtils.TruncateAt.END); name.setGravity(Gravity.CENTER);
        name.setPadding(dp(8), dp(14), dp(8), dp(8));
        name.setShadowLayer(dp(3), 0, dp(1), Color.BLACK);
        name.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x00000000, 0xCC000000}));
        card.addView(name, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        final boolean installed = installedVersion(it.paquete) >= 0, upd = installed && needsUpdate(it);
        String label; int col;
        if (!installed) { label = "INSTALAR"; col = 0xFF0A84C6; }
        else if (upd) { label = "ACTUALIZAR"; col = 0xFFFFB020; }
        else { label = "INSTALADA"; col = 0xFF30D158; }
        TextView pill = new TextView(this);
        pill.setText(label); pill.setTextSize(9); pill.setTextColor(upd ? Color.BLACK : Color.WHITE); pill.setTypeface(Typeface.DEFAULT_BOLD);
        pill.setPadding(dp(6), dp(1), dp(6), dp(1));
        GradientDrawable pb = new GradientDrawable(); pb.setCornerRadius(dp(8)); pb.setColor(col);
        pill.setBackground(pb);
        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.RIGHT);
        pp.topMargin = dp(6); pp.rightMargin = dp(6);
        card.addView(pill, pp);

        card.setForeground(new MainActivity.Glass(dp(R), dp(1.2f), 0x00FFFFFF, 0x00FFFFFF, false));
        card.setFocusable(true); card.setClickable(true); Pointer.hover(card); card.setDefaultFocusHighlightEnabled(false);
        card.setOnFocusChangeListener((v, f) -> {
            card.setForeground(f ? new MainActivity.Glass(dp(R), dp(2.5f), 0x00FFFFFF, 0x00FFFFFF, true)
                                 : new MainActivity.Glass(dp(R), dp(1.2f), 0x00FFFFFF, 0x00FFFFFF, false));
            v.animate().scaleX(f ? 1.14f : 1f).scaleY(f ? 1.14f : 1f).setDuration(150).start();
            if (f) {
                String info = it.nombre + (it.versionRaw.isEmpty() ? "" : Tr.t("  ·  versión ") + it.versionRaw);
                String desc = it.descripcion.isEmpty() ? Tr.t("Sin descripción.") : it.descripcion;
                descBar.setText(info + "\n" + desc);
                descBar.setVisibility(View.VISIBLE);
            }
        });
        card.setOnClickListener(v -> onItem(it));
        return card;
    }

    void loadPhoto(final String url, final ImageView iv, final View placeholder) {
        if (url == null || !url.startsWith("https://")) return;
        Bitmap c = photos.get(url);
        if (c != null) { iv.setImageBitmap(c); placeholder.setVisibility(View.GONE); return; }
        new Thread(() -> {
            try {
                HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
                con.setConnectTimeout(10000); con.setReadTimeout(15000); con.setInstanceFollowRedirects(true);
                if (con.getResponseCode() != 200) return;
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                try (InputStream in = con.getInputStream()) {
                    byte[] buf = new byte[8192]; int n; long tot = 0;
                    while ((n = in.read(buf)) > 0) { bo.write(buf, 0, n); tot += n; if (tot > 6_000_000) return; }
                }
                byte[] raw = bo.toByteArray();
                BitmapFactory.Options o = new BitmapFactory.Options(); o.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(raw, 0, raw.length, o);
                BitmapFactory.Options o2 = new BitmapFactory.Options(); o2.inSampleSize = Math.max(1, o.outWidth / 960);
                final Bitmap bm = BitmapFactory.decodeByteArray(raw, 0, raw.length, o2);
                if (bm == null) return;
                photos.put(url, bm);
                h.post(() -> { iv.setImageBitmap(bm); placeholder.setVisibility(View.GONE); });
            } catch (Exception ignored) { }
        }).start();
    }

    // ---------- descarga e instalación ----------
    boolean needsUpdate(Item it) {
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(it.paquete, 0);
            long code = android.os.Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
            return newer(it.versionRaw, code, pi.versionName);
        } catch (PackageManager.NameNotFoundException e) { return false; }
    }

    void onItem(Item it) {
        boolean installed = installedVersion(it.paquete) >= 0;
        if (installed && !needsUpdate(it)) {
            Intent i = getPackageManager().getLeanbackLaunchIntentForPackage(it.paquete);
            if (i == null) i = getPackageManager().getLaunchIntentForPackage(it.paquete);
            if (i != null) startActivity(i);
            else Toast.makeText(this, Tr.t("Ya está instalada"), Toast.LENGTH_SHORT).show();
            return;
        }
        if (it.enlace.equals("demo")) { Toast.makeText(this, Tr.t("Modo demo: no se descarga nada"), Toast.LENGTH_LONG).show(); return; }
        if (!it.enlace.startsWith("https://")) { Toast.makeText(this, Tr.t("Solo se permiten enlaces https://"), Toast.LENGTH_LONG).show(); return; }
        if (!getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(this, Tr.t("Permite instalar apps desde «Dockly Launcher» y vuelve a intentarlo"), Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
            return;
        }
        download(it);
    }

    void download(final Item it) {
        cancelled = false;
        progress = new GlassDialog(this, it.nombre).message(Tr.t("Descargando…")).progress().cancelable(false)
                .button(Tr.t("Cancelar"), () -> cancelled = true);
        progress.show();
        new Thread(() -> {
            File out = new File(getCacheDir(), "dl_" + it.paquete + ".apk");
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(it.enlace).openConnection();
                c.setConnectTimeout(15000); c.setReadTimeout(30000); c.setInstanceFollowRedirects(true);
                if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
                long total = c.getContentLengthLong(), got = 0; int lastPct = -1;
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                try (InputStream in = c.getInputStream(); FileOutputStream fo = new FileOutputStream(out)) {
                    byte[] buf = new byte[65536]; int n;
                    while ((n = in.read(buf)) > 0) {
                        if (cancelled) throw new IOException("cancelado");
                        fo.write(buf, 0, n); md.update(buf, 0, n); got += n;
                        int pct = total > 0 ? (int) (got * 100 / total) : -1;
                        if (pct != lastPct) { lastPct = pct; final String m = pct >= 0 ? Tr.t("Descargando… ") + pct + " %" : Tr.t("Descargando… ") + (got / 1024) + " KB"; final int fp = pct; h.post(() -> { progress.setMessage(m); progress.setPercent(fp); }); }
                    }
                }
                StringBuilder hex = new StringBuilder();
                for (byte x : md.digest()) hex.append(String.format("%02x", x));
                if (!it.sha.isEmpty() && !hex.toString().equalsIgnoreCase(it.sha)) { out.delete(); throw new IOException(Tr.t("el hash SHA-256 no coincide: archivo rechazado")); }
                try (InputStream chk = new FileInputStream(out)) {
                    if (chk.read() != 'P' || chk.read() != 'K') { out.delete(); throw new IOException(Tr.t("el enlace no devuelve un APK (¿es un enlace de Drive con aviso?)")); }
                }
                h.post(() -> { progress.setMessage(Tr.t("Instalando…")); progress.setPercent(-1); });
                install(out, it.paquete);
                h.post(() -> progress.dismiss());
            } catch (final Exception e) {
                out.delete();
                h.post(() -> { progress.dismiss(); if (!cancelled) new GlassDialog(this, Tr.t("No se pudo descargar")).message(String.valueOf(e.getMessage())).cancelable(true).button(Tr.t("Cerrar"), null).show(); });
            }
        }).start();
    }

    void install(File f, String pkg) throws IOException {
        PackageInstaller pi = getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        sp.setAppPackageName(pkg);              // el instalador rechaza un APK con otro paquete distinto al del catálogo
        int id = pi.createSession(sp);
        try (PackageInstaller.Session s = pi.openSession(id)) {
            try (OutputStream os = s.openWrite("apk", 0, f.length()); InputStream in = new FileInputStream(f)) {
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                s.fsync(os);
            }
            Intent i = new Intent(ACTION_INSTALL).setPackage(getPackageName());
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (android.os.Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            s.commit(PendingIntent.getBroadcast(this, id, i, flags).getIntentSender());
        }
    }

    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
    private void registerReceiverCompat(IntentFilter f) { registerReceiver(installResult, f); }
}
