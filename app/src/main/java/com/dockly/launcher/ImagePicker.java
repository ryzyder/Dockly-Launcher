package com.dockly.launcher;

import android.app.Activity;
import android.app.Dialog;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Size;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Selector de imágenes propio para equipos sin selector del sistema (muchas TV box).
 * Lee las imágenes que Android tiene indexadas en el equipo y en el pendrive (MediaStore), las agrupa por carpeta
 * y permite marcar varias. No pide acceso a todos los archivos: solo el permiso de leer imágenes.
 */
final class ImagePicker {
    interface Done { void ok(List<Uri> picked); }

    static final int REQ_PERM = 91;

    private ImagePicker() {}

    static String permission() {
        return Build.VERSION.SDK_INT >= 33 ? "android.permission.READ_MEDIA_IMAGES" : "android.permission.READ_EXTERNAL_STORAGE";
    }

    static boolean hasPermission(Activity a) {
        return a.checkSelfPermission(permission()) == PackageManager.PERMISSION_GRANTED;
    }

    private static final class Img { Uri uri; String name; }

    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final ExecutorService IO = Executors.newFixedThreadPool(2);

    static void show(final Activity a, final String title, final int max, final Done done) {
        final float d = a.getResources().getDisplayMetrics().density;
        final Dialog dlg = new Dialog(a, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen);
        final FrameLayout root = new FrameLayout(a);
        root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFF0B1220, 0xFF14213D}));

        final TextView head = text(a, title, 24, Color.WHITE, true);
        FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        hp.setMargins((int) (40 * d), (int) (24 * d), 0, 0);
        root.addView(head, hp);
        final TextView hint = text(a, "", 14, 0xAAFFFFFF, false);
        FrameLayout.LayoutParams hp2 = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        hp2.setMargins((int) (40 * d), (int) (58 * d), 0, 0);
        root.addView(hint, hp2);

        final ScrollView sv = new ScrollView(a);
        sv.setVerticalScrollBarEnabled(false);
        sv.setClipToPadding(false);
        final LinearLayout body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding((int) (40 * d), 0, (int) (40 * d), (int) (24 * d));
        sv.addView(body);
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(-1, -1);
        sp.topMargin = (int) (92 * d); sp.bottomMargin = (int) (74 * d);
        root.addView(sv, sp);

        final LinearLayout bar = new LinearLayout(a);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        final TextView ok = button(a, Tr.t("Aceptar"), d), cancel = button(a, Tr.t("Cancelar"), d);
        bar.addView(cancel); bar.addView(ok);
        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(-1, (int) (60 * d), Gravity.BOTTOM);
        bp.setMargins((int) (40 * d), 0, (int) (40 * d), (int) (8 * d));
        root.addView(bar, bp);

        final Map<String, List<Img>> folders = new LinkedHashMap<>();
        final List<Uri> chosen = new ArrayList<>();
        final String[] openFolder = {null};

        final Runnable showFolders = new Runnable() {
            @Override public void run() {
                openFolder[0] = null;
                body.removeAllViews();
                hint.setText(folders.isEmpty() ? Tr.t("No hay imágenes en este equipo ni en el pendrive") : Tr.t("Elige una carpeta"));
                View first = null;
                for (final Map.Entry<String, List<Img>> e : folders.entrySet()) {
                    TextView row = text(a, e.getKey() + "   (" + e.getValue().size() + ")", 18, Color.WHITE, true);
                    row.setPadding((int) (18 * d), (int) (14 * d), (int) (18 * d), (int) (14 * d));
                    row.setFocusable(true); row.setClickable(true);
                    row.setDefaultFocusHighlightEnabled(false);
                    row.setBackground(rr(0x22FFFFFF, 0, d));
                    row.setOnFocusChangeListener((v, f) -> v.setBackground(f ? rr(0x55FFFFFF, 0xFFFFFFFF, d) : rr(0x22FFFFFF, 0, d)));
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                    lp.bottomMargin = (int) (8 * d);
                    row.setOnClickListener(v -> { openFolder[0] = e.getKey(); showImages(a, d, body, hint, e.getValue(), chosen, max, sv, ok); });
                    body.addView(row, lp);
                    if (first == null) first = row;
                }
                if (first != null) first.requestFocus(); else cancel.requestFocus();
                sv.scrollTo(0, 0);
            }
        };

        ok.setOnClickListener(v -> { dlg.dismiss(); if (!chosen.isEmpty()) done.ok(new ArrayList<>(chosen)); });
        cancel.setOnClickListener(v -> dlg.dismiss());
        dlg.setOnKeyListener((di, code, ev) -> {
            if (code == KeyEvent.KEYCODE_BACK && ev.getAction() == KeyEvent.ACTION_UP) {
                if (openFolder[0] != null) { showFolders.run(); return true; }
                dlg.dismiss(); return true;
            }
            return code == KeyEvent.KEYCODE_BACK;
        });
        ok.setAlpha(0.5f);
        dlg.setContentView(root);
        dlg.show();
        hint.setText(Tr.t("Buscando imágenes…"));

        IO.execute(() -> {
            final Map<String, List<Img>> found = query(a);
            UI.post(() -> { if (!dlg.isShowing()) return; folders.putAll(found); showFolders.run(); });
        });
    }

    private static void showImages(final Activity a, final float d, final LinearLayout body, final TextView hint,
                                   List<Img> imgs, final List<Uri> chosen, final int max, final ScrollView sv, final TextView ok) {
        body.removeAllViews();
        sv.scrollTo(0, 0);
        final int cols = 4, gap = (int) (10 * d);
        int w = a.getResources().getDisplayMetrics().widthPixels - (int) (80 * d);
        final int cw = (w - gap * (cols - 1)) / cols, ch = cw * 9 / 16;
        hint.setText(Tr.t("OK marca o desmarca (máx. ") + max + Tr.t("). Atrás vuelve a las carpetas"));
        LinearLayout row = null;
        View first = null;
        for (int i = 0; i < imgs.size(); i++) {
            if (i % cols == 0) {
                row = new LinearLayout(a);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
                rp.bottomMargin = gap;
                body.addView(row, rp);
            }
            final Img im = imgs.get(i);
            final FrameLayout cell = new FrameLayout(a);
            cell.setFocusable(true); cell.setClickable(true);
            cell.setDefaultFocusHighlightEnabled(false);
            final ImageView iv = new ImageView(a);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setBackgroundColor(0xFF1F2A44);
            cell.addView(iv, new FrameLayout.LayoutParams(-1, -1));
            final TextView badge = text(a, "", 16, Color.WHITE, true);
            badge.setGravity(Gravity.CENTER);
            badge.setBackground(rr(0xFF0A84C6, 0xFFFFFFFF, d));
            badge.setVisibility(chosen.contains(im.uri) ? View.VISIBLE : View.GONE);
            FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams((int) (30 * d), (int) (30 * d), Gravity.TOP | Gravity.END);
            bp.setMargins(0, (int) (6 * d), (int) (6 * d), 0);
            cell.addView(badge, bp);
            cell.setBackground(rr(0, 0, d));
            cell.setOnFocusChangeListener((v, f) -> {
                cell.setForeground(f ? rr(0, 0xFFFFFFFF, d) : null);
                MainActivity.Glass.pop(v, f, 1.06f);
            });
            cell.setOnClickListener(v -> {
                if (chosen.contains(im.uri)) chosen.remove(im.uri);
                else if (chosen.size() < max) chosen.add(im.uri);
                refreshBadges(body, chosen);
                ok.setAlpha(chosen.isEmpty() ? 0.5f : 1f);
            });
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(cw, ch);
            if (i % cols != cols - 1) cp.rightMargin = gap;
            cell.setTag(im.uri);
            row.addView(cell, cp);
            loadThumb(a, im.uri, iv, cw, ch);
            if (first == null) first = cell;
        }
        refreshBadges(body, chosen);
        ok.setAlpha(chosen.isEmpty() ? 0.5f : 1f);
        if (first != null) first.requestFocus();
    }

    private static void refreshBadges(LinearLayout body, List<Uri> chosen) {
        for (int r = 0; r < body.getChildCount(); r++) {
            ViewGroup row = (ViewGroup) body.getChildAt(r);
            for (int c = 0; c < row.getChildCount(); c++) {
                FrameLayout cell = (FrameLayout) row.getChildAt(c);
                TextView badge = (TextView) cell.getChildAt(1);
                int n = chosen.indexOf((Uri) cell.getTag());
                badge.setVisibility(n >= 0 ? View.VISIBLE : View.GONE);
                if (n >= 0) badge.setText(String.valueOf(n + 1));
            }
        }
    }

    private static void loadThumb(final Activity a, final Uri u, final ImageView iv, final int w, final int h) {
        iv.setTag(u);
        IO.execute(() -> {
            Bitmap bm = null;
            ContentResolver cr = a.getContentResolver();
            try {
                if (Build.VERSION.SDK_INT >= 29) bm = cr.loadThumbnail(u, new Size(w, h), null);
            } catch (Exception ignored) { }
            if (bm == null) {
                try (InputStream in = cr.openInputStream(u)) {
                    BitmapFactory.Options o = new BitmapFactory.Options(); o.inJustDecodeBounds = true;
                    BitmapFactory.decodeStream(in, null, o);
                    o.inSampleSize = Math.max(1, Math.max(o.outWidth / w, o.outHeight / h));
                    o.inJustDecodeBounds = false; o.inPreferredConfig = Bitmap.Config.RGB_565;
                    try (InputStream in2 = cr.openInputStream(u)) { bm = BitmapFactory.decodeStream(in2, null, o); }
                } catch (Exception ignored) { }
            }
            final Bitmap res = bm;
            if (res != null) UI.post(() -> { if (u.equals(iv.getTag())) iv.setImageBitmap(res); });
        });
    }

    /** Imágenes indexadas por Android (equipo + pendrive), agrupadas por carpeta, las más recientes primero. */
    private static Map<String, List<Img>> query(Activity a) {
        Map<String, List<Img>> m = new LinkedHashMap<>();
        Uri base = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        String[] cols = Build.VERSION.SDK_INT >= 29
            ? new String[]{MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.WIDTH, "relative_path", "volume_name"}
            : new String[]{MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.WIDTH, MediaStore.Images.Media.DATA};
        try (Cursor c = a.getContentResolver().query(base, cols, null, null, MediaStore.Images.Media.DATE_ADDED + " DESC")) {
            if (c == null) return m;
            while (c.moveToNext()) {
                int w = c.getInt(2);
                if (w > 0 && w < 640) continue;                           // iconos y miniaturas
                Img im = new Img();
                im.uri = ContentUris.withAppendedId(base, c.getLong(0));
                im.name = c.getString(1);
                String folder, vol = null;
                if (Build.VERSION.SDK_INT >= 29) {
                    folder = c.getString(3); vol = c.getString(4);
                    if (folder == null) folder = "";
                    if (folder.endsWith("/")) folder = folder.substring(0, folder.length() - 1);
                    if (folder.isEmpty()) folder = "/";
                } else {
                    String p = c.getString(3); int i = p == null ? -1 : p.lastIndexOf('/');
                    folder = i > 0 ? p.substring(0, i) : "/";
                }
                boolean usb = vol != null && !vol.equals("external_primary");
                String key = (usb ? "USB · " : "") + folder;
                List<Img> l = m.get(key);
                if (l == null) { l = new ArrayList<>(); m.put(key, l); }
                l.add(im);
            }
        } catch (Exception ignored) { }
        return m;
    }

    // ---------- pequeñas ayudas de vista ----------
    private static TextView text(Activity a, String s, int sp, int color, boolean bold) {
        TextView t = new TextView(a);
        t.setText(s); t.setTextColor(color); t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        if (bold) t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        return t;
    }

    private static TextView button(Activity a, String s, float d) {
        final TextView t = text(a, s, 16, Color.WHITE, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding((int) (26 * d), (int) (10 * d), (int) (26 * d), (int) (10 * d));
        t.setFocusable(true); t.setClickable(true);
        t.setDefaultFocusHighlightEnabled(false);
        t.setBackground(rr(0x33FFFFFF, 0x55FFFFFF, d));
        t.setOnFocusChangeListener((v, f) -> v.setBackground(f ? rr(0x66FFFFFF, 0xFFFFFFFF, d) : rr(0x33FFFFFF, 0x55FFFFFF, d)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = (int) (12 * d);
        t.setLayoutParams(lp);
        return t;
    }

    private static GradientDrawable rr(int fill, int stroke, float d) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(12 * d);
        g.setColor(fill);
        if (stroke != 0) g.setStroke((int) (2.5f * d), stroke);
        return g;
    }
}
