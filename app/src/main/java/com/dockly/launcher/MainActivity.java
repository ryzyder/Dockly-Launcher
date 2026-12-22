package com.dockly.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;

import java.util.*;
import java.io.*;
import android.net.*;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

public class MainActivity extends Activity {
    static boolean autoDone = false;
    /** Apagar / Reiniciar: desactivado de momento. Poner en true para volver a mostrar la ficha. */
    static final int AUTO_DELAY_MS = 6000;

    // apps de sistema que nunca deben aparecer en el launcher
    static final Set<String> ALWAYS_HIDDEN = new HashSet<>(Arrays.asList("com.android.traceur"));
    SharedPreferences prefs, uses;
    String lastOrder = "";
    final Handler h = new Handler(Looper.getMainLooper());
    LinearLayout appsRow, sysRow;
    TextView notice;
    Runnable relaunch;                 // vigilante: reabre la app de inicio
    View kioskView, netDot;
    boolean unlocked = false, askingDefault = false;
    int backTaps = 0; long lastBack = 0;
    String coverPkg;
    static final int HOLD_KIOSK_MS = 8000, RESUME_MS = 10000, IDLE_MS = 60000, KIOSK_TAPS = 10, KIOSK_WINDOW_MS = 2500;
    final Runnable netPoll = new Runnable() { @Override public void run() { refreshNet(); h.postDelayed(this, 10000); } };
    int lastCount = -1;
    float d;
    int rootW = 0, rootH = 0;
    LinearLayout dockRow;
    View spacer;
    ScrollView sv;
    LinearLayout content, topBar;
    FrameLayout rootView;
    Ambient ambient;


    /** Cristal estilo iOS: relleno translúcido, borde de luz degradado y brillo superior. */
    static class Glass extends Drawable {
        /** Estilo de cristal (Opciones > Apariencia): 0 = simple (rapido, para cajas lentas), 1 = normal, 2 = intenso. */
        static int level = 1;
        static void init(android.content.SharedPreferences prefs) { level = Math.max(0, Math.min(2, prefs.getInt("glass", 1))); }

        /** Copia pequeña y difuminada del fondo: cada pieza de cristal dibuja su trozo (desenfoque real, sin RenderEffect, vale desde Android 8). */
        static android.graphics.Bitmap frost;
        static final int FW = 192, FH = 108;
        static final android.graphics.Paint frostPaint = new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG);

        static void capture(android.graphics.drawable.Drawable bd) {
            if (level == 0 || bd == null) { frost = null; return; }
            android.graphics.Rect old = bd.copyBounds();
            try {
                android.graphics.Bitmap bm = android.graphics.Bitmap.createBitmap(FW, FH, android.graphics.Bitmap.Config.ARGB_8888);
                bd.setBounds(0, 0, FW, FH);
                bd.draw(new android.graphics.Canvas(bm));
                blur(bm, 3); blur(bm, 3);
                frost = bm;
                android.graphics.ColorMatrix cm = new android.graphics.ColorMatrix();
                cm.setSaturation(level == 2 ? 1.8f : 1.45f);
                frostPaint.setColorFilter(new android.graphics.ColorMatrixColorFilter(cm));
            } catch (Throwable t) { frost = null; }
            finally { bd.setBounds(old); }
        }

        /** Desenfoque de caja (horizontal + vertical) sobre el bitmap pequeño. */
        static void blur(android.graphics.Bitmap bm, int r) {
            int w = bm.getWidth(), h = bm.getHeight();
            int[] px = new int[w * h], tmp = new int[w * h];
            bm.getPixels(px, 0, w, 0, 0, w, h);
            for (int pass = 0; pass < 2; pass++) {
                int[] src = pass == 0 ? px : tmp, dst = pass == 0 ? tmp : px;
                int len = pass == 0 ? w : h, lines = pass == 0 ? h : w, step = pass == 0 ? 1 : w, lineStep = pass == 0 ? w : 1;
                for (int ln = 0; ln < lines; ln++) {
                    int base = ln * lineStep;
                    for (int i = 0; i < len; i++) {
                        int sr = 0, sg = 0, sb = 0, n = 0;
                        for (int k = -r; k <= r; k++) {
                            int j = Math.max(0, Math.min(len - 1, i + k));
                            int c = src[base + j * step];
                            sr += (c >> 16) & 255; sg += (c >> 8) & 255; sb += c & 255; n++;
                        }
                        dst[base + i * step] = 0xFF000000 | ((sr / n) << 16) | ((sg / n) << 8) | (sb / n);
                    }
                }
            }
            bm.setPixels(px, 0, w, 0, 0, w, h);
        }

        /** Foco con resorte (rebote suave estilo cristal liquido); en modo simple, la animacion lineal de siempre. */
        static void pop(View v, boolean f, float scale) {
            if (level == 0) { v.animate().scaleX(f ? scale : 1f).scaleY(f ? scale : 1f).setDuration(150).start(); return; }
            v.animate().scaleX(f ? scale : 1f).scaleY(f ? scale : 1f).setDuration(f ? 280 : 200)
                    .setInterpolator(f ? new android.view.animation.OvershootInterpolator(1.7f) : new android.view.animation.DecelerateInterpolator()).start();
        }

        final float radius, stroke; final int fillTop, fillBottom; final boolean strong; final int lv = level;
        final android.graphics.Paint pf = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        final android.graphics.Paint pb = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        final android.graphics.Paint ps = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        final android.graphics.Paint pg = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        final android.graphics.Paint pr = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        final android.graphics.RectF rf = new android.graphics.RectF();
        final android.graphics.RectF ri = new android.graphics.RectF();
        final android.graphics.Rect src = new android.graphics.Rect();
        final android.graphics.Path clip = new android.graphics.Path();
        final int[] loc = new int[2];
        Glass(float radius, float stroke, int fillTop, int fillBottom, boolean strong) {
            this.radius = radius; this.stroke = stroke; this.fillTop = fillTop; this.fillBottom = fillBottom; this.strong = strong;
            pb.setStyle(android.graphics.Paint.Style.STROKE); pb.setStrokeWidth(stroke);
            pr.setStyle(android.graphics.Paint.Style.STROKE); pr.setStrokeWidth(stroke * 1.4f);
        }
        @Override protected void onBoundsChange(android.graphics.Rect b) {
            float w = b.width(), h = b.height();
            pf.setShader(new android.graphics.LinearGradient(0, b.top, 0, b.bottom, fillTop, fillBottom, android.graphics.Shader.TileMode.CLAMP));
            int hi = strong ? 0xFFFFFFFF : (lv == 2 ? 0xEEFFFFFF : 0xCCFFFFFF), lo = strong ? 0x66FFFFFF : 0x22FFFFFF;
            pb.setShader(new android.graphics.LinearGradient(b.left, b.top, b.right, b.bottom,
                    new int[]{hi, lo, 0x11FFFFFF, strong ? 0xAAFFFFFF : (lv == 2 ? 0x99FFFFFF : 0x77FFFFFF)},
                    new float[]{0f, 0.35f, 0.7f, 1f}, android.graphics.Shader.TileMode.CLAMP));
            if (lv == 0) {
                ps.setShader(new android.graphics.LinearGradient(0, b.top, 0, b.top + h * 0.55f,
                        strong ? 0x55FFFFFF : 0x38FFFFFF, 0x00FFFFFF, android.graphics.Shader.TileMode.CLAMP));
                return;
            }
            // reflejo curvo desde la esquina superior izquierda, como la luz sobre un cristal abombado
            int sh = strong ? 0x50FFFFFF : (lv == 2 ? 0x38FFFFFF : 0x24FFFFFF);
            ps.setShader(new android.graphics.RadialGradient(b.left + w * 0.20f, b.top - h * 0.15f, Math.max(w, h) * 0.75f,
                    new int[]{sh, sh & 0x00FFFFFF | ((sh >>> 24) / 3 << 24), 0x00FFFFFF}, new float[]{0f, 0.45f, 1f},
                    android.graphics.Shader.TileMode.CLAMP));
            // luz refractada que sube desde el borde inferior (da grosor al cristal)
            pg.setShader(new android.graphics.LinearGradient(0, b.bottom, 0, b.bottom - h * 0.40f,
                    strong ? 0x40FFFFFF : (lv == 2 ? 0x34FFFFFF : 0x22FFFFFF), 0x00FFFFFF, android.graphics.Shader.TileMode.CLAMP));
            // aro interior tenue en la esquina opuesta a la luz
            pr.setShader(new android.graphics.LinearGradient(b.left, b.top, b.right, b.bottom,
                    new int[]{0x00FFFFFF, 0x00FFFFFF, lv == 2 ? 0x44FFFFFF : 0x2CFFFFFF},
                    new float[]{0f, 0.55f, 1f}, android.graphics.Shader.TileMode.CLAMP));
        }
        @Override public void draw(android.graphics.Canvas c) {
            android.graphics.Rect b = getBounds();
            float in = stroke / 2f;
            rf.set(b.left + in, b.top + in, b.right - in, b.bottom - in);
            float rr = Math.min(radius, Math.min(rf.width(), rf.height()) / 2f);
            boolean frosted = false;
            if (lv > 0 && frost != null && (fillTop >>> 24) > 0 && getCallback() instanceof View) {
                View v = (View) getCallback();
                View rv = v.getRootView();
                int W = rv.getWidth(), H = rv.getHeight();
                if (W > 0 && H > 0 && b.width() > 2 && b.height() > 2) {
                    v.getLocationInWindow(loc);
                    float fx = FW / (float) W, fy = FH / (float) H;
                    src.set(Math.round(loc[0] * fx), Math.round(loc[1] * fy), Math.round((loc[0] + b.width()) * fx), Math.round((loc[1] + b.height()) * fy));
                    src.intersect(0, 0, FW, FH);
                    if (src.width() > 0 && src.height() > 0) {
                        clip.rewind(); clip.addRoundRect(rf, rr, rr, android.graphics.Path.Direction.CW);
                        int sc = c.save();
                        c.clipPath(clip);
                        c.drawBitmap(frost, src, b, frostPaint);
                        c.drawColor(lv == 2 ? 0x1CFFFFFF : 0x14FFFFFF);   // velo claro del cristal esmerilado
                        c.restoreToCount(sc);
                        frosted = true;
                    }
                }
            }
            pf.setAlpha(frosted ? (lv == 2 ? 120 : 150) : 255);
            c.drawRoundRect(rf, rr, rr, pf);
            if (lv == 0) {   // modo simple: el reflejo de siempre (termina en transparente justo donde se recorta)
                int sv = c.save();
                c.clipRect(b.left, b.top, b.right, b.top + b.height() * 0.55f);
                c.drawRoundRect(rf, rr, rr, ps);
                c.restoreToCount(sv);
            } else {         // sin recortes: ambos brillos se desvanecen solos, sin linea divisoria
                c.drawRoundRect(rf, rr, rr, ps);
                c.drawRoundRect(rf, rr, rr, pg);
                float g = stroke * 1.6f;
                ri.set(rf.left + g, rf.top + g, rf.right - g, rf.bottom - g);
                float r2 = Math.max(0f, rr - g);
                if (ri.width() > 4 && ri.height() > 4) c.drawRoundRect(ri, r2, r2, pr);
            }
            c.drawRoundRect(rf, rr, rr, pb);
        }
        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(android.graphics.ColorFilter f) { }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    int dp(int v) { return Math.round(v * d); }
    float dp(float v) { return v * d; }

    @Override protected void onCreate(Bundle b) {
        registerBackCallback();
        super.onCreate(b);
        d = getResources().getDisplayMetrics().density;
        prefs = getSharedPreferences("launcher", MODE_PRIVATE);
        Glass.init(prefs);
        uses = getSharedPreferences("uses", MODE_PRIVATE);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        FrameLayout root = new FrameLayout(this);
        root.setBackground(makeBackdrop());
        ambient = new Ambient(this, prefs);
        root.addView(ambient.view(), new FrameLayout.LayoutParams(-1, -1));

        // barra superior (arriba a la derecha): ajustes de Dockly, ajustes de Android, Wi-Fi y hora
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setClipChildren(false); top.setClipToPadding(false);
        top.setPadding(dp(8), dp(8), dp(8), dp(8));
        View wb = topButton("wifi", 0xFF0A84C6, () -> start(new Intent(Settings.ACTION_WIFI_SETTINGS)));
        netDot = new View(this);
        FrameLayout.LayoutParams ndp = new FrameLayout.LayoutParams(dp(9), dp(9), Gravity.TOP | Gravity.RIGHT);
        ndp.topMargin = dp(3); ndp.rightMargin = dp(3);
        ((FrameLayout) wb).addView(netDot, ndp);
        top.addView(topButton("opts", 0xFF6A5ACD, this::optionsMenu));
        top.addView(topButton("\u2699", 0xFF5A6B85, () -> start(new Intent(Settings.ACTION_SETTINGS))));
        top.addView(wb);
        TextClock clk = new TextClock(this);
        clk.setFormat24Hour("HH:mm"); clk.setFormat12Hour("h:mm");
        clk.setTextColor(Color.WHITE); clk.setTextSize(16); clk.setTypeface(Typeface.DEFAULT_BOLD);
        clk.setPadding(dp(16), dp(6), dp(16), dp(6));
        clk.setBackground(new Glass(dp(40), dp(1.2f), 0x40FFFFFF, 0x18FFFFFF, false));
        top.addView(clk);
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.RIGHT);
        cp.topMargin = dp(20); cp.rightMargin = dp(44);
        root.addView(top, cp);
        topBar = top;
        for (int i = 0; i < top.getChildCount(); i++) trackFocus(top.getChildAt(i), null, 0);

        notice = text("", 16, 0xFFFFD27F, true);
        FrameLayout.LayoutParams np = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.LEFT);
        np.topMargin = dp(32); np.leftMargin = dp(48);
        root.addView(notice, np);

        // zona inferior: banda translúcida (apps) y segunda fila asomando (sistema)
        sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.setClipToPadding(false); sv.setClipChildren(false);
        sv.setSmoothScrollingEnabled(true);
        LinearLayout col = new LinearLayout(this);
        content = col;
        col.setOrientation(LinearLayout.VERTICAL);
        col.setClipChildren(false); col.setClipToPadding(false);
        col.setPadding(dp(12), dp(0), dp(12), dp(56));
        sv.addView(col);

        spacer = new View(this);
        col.addView(spacer, new LinearLayout.LayoutParams(-1, 0));
        // banda de cristal: solo la primera fila (como tvOS)
        dockRow = new LinearLayout(this);
        dockRow.setBackground(new Glass(dp(26), dp(1.2f), 0x2AB4D2FF, 0x0C9BBCFF, false));
        dockRow.setClipChildren(false); dockRow.setClipToPadding(false);
        dockRow.setPadding(dp(26), dp(26), dp(26), dp(26));
        dockRow.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, -2);
        dlp.leftMargin = dp(40); dlp.rightMargin = dp(40);
        col.addView(dockRow, dlp);
        // resto de filas: sin panel, aparecen al deslizar hacia abajo
        appsRow = new LinearLayout(this);
        appsRow.setOrientation(LinearLayout.VERTICAL);
        appsRow.setClipChildren(false); appsRow.setClipToPadding(false);
        appsRow.setPadding(dp(66), dp(26), dp(0), dp(0));
        col.addView(appsRow, new LinearLayout.LayoutParams(-1, -2));

        HorizontalScrollView hs2 = new HorizontalScrollView(this);
        hs2.setHorizontalScrollBarEnabled(false);
        hs2.setClipToPadding(false); hs2.setClipChildren(false);
        sysRow = new LinearLayout(this);
        sysRow.setClipChildren(false); sysRow.setClipToPadding(false);
        sysRow.setPadding(dp(66), dp(22), dp(66), dp(40));
        sysRow.setGravity(Gravity.LEFT);
        hs2.addView(sysRow);
        col.addView(hs2, new LinearLayout.LayoutParams(-1, -2));

        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(-1, -1);
        sp.topMargin = 0; sp.bottomMargin = 0;
        root.addView(sv, sp);

        sv.setOnScrollChangeListener((v, x, y, ox, oy) -> {
            // la barra superior se desvanece cuando el marco de cristal sube hacia ella
            float dockTop = dockRow.getTop() - y;
            float a = Math.max(0f, Math.min(1f, (dockTop - dp(40)) / dp(60)));
            topBar.setAlpha(a);
        });
        kioskView = new FrameLayout(this);
        kioskView.setBackground(makeBackdrop());
        ((FrameLayout) kioskView).addView(text("Dockly", 26, 0x66FFFFFF, true), new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        kioskView.setVisibility(View.GONE);
        root.addView(kioskView, new FrameLayout.LayoutParams(-1, -1));
        rootView = root;
        setContentView(root);
        rootW = getResources().getDisplayMetrics().widthPixels;
        rootH = getResources().getDisplayMetrics().heightPixels;
        root.addOnLayoutChangeListener((v, l, t, r, bt, ol, ot, or2, ob) -> {
            int w = r - l, hh = bt - t;
            if (w > 0 && (w != lastW || hh != lastH)) {
                lastW = w; lastH = hh; rootW = w; rootH = hh;
                buildSystem(); buildApps();
            }
        });
        hideBars();

        if (!autoDone) {
            autoDone = true;
            if (isDefaultHome()) scheduleAuto();
            else askDefault();
        }
    }

    TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(sp); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    void hideBars() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    // ---------- tiles ----------
    int TW = 150, TH = 100;   // se recalculan según el tamaño de la pantalla
    int lastW = -1, lastH = -1;
    static final int TARGET_TILE_DP = 150, GAP_DP = 16;

    int dominant(Drawable ic) {
        try {
            android.graphics.Bitmap bm = android.graphics.Bitmap.createBitmap(24, 24, android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas c = new android.graphics.Canvas(bm);
            ic.setBounds(0, 0, 24, 24); ic.draw(c);
            long r = 0, g = 0, b = 0, n = 0;
            for (int y = 0; y < 24; y++) for (int x = 0; x < 24; x++) {
                int p = bm.getPixel(x, y);
                if (Color.alpha(p) < 200) continue;
                r += Color.red(p); g += Color.green(p); b += Color.blue(p); n++;
            }
            if (n == 0) return 0xFF3A4A6B;
            float[] hsv = new float[3];
            Color.RGBToHSV((int) (r / n), (int) (g / n), (int) (b / n), hsv);
            hsv[1] = Math.min(1f, hsv[1] * 1.1f); hsv[2] = Math.max(0.35f, Math.min(0.85f, hsv[2]));
            return Color.HSVToColor(hsv);
        } catch (Exception e) { return 0xFF3A4A6B; }
    }

    View tile(Drawable icon, Drawable banner, int color, String label, boolean badge, Runnable click, Runnable longClick) {
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        t.setFocusable(true); t.setClickable(true); Pointer.hover(t); t.setLongClickable(longClick != null);
        t.setClipChildren(false);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(dp(TW), -2);
        tp.rightMargin = dp(GAP_DP);
        t.setLayoutParams(tp);

        FrameLayout card = new FrameLayout(this);
        GradientDrawable cbg = new GradientDrawable();
        cbg.setCornerRadius(dp(12)); cbg.setColor(color);
        card.setBackground(cbg);
        card.setClipToOutline(true);
        card.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(12));
            }
        });
        ImageView iv = new ImageView(this);
        if (banner != null) {
            // carátula de TV: si es ~16:9 llena la ficha exacta; si no, se centra y se rellena el borde con su color
            float bw = Math.max(1, banner.getIntrinsicWidth()), bh = Math.max(1, banner.getIntrinsicHeight());
            float ratio = (bw / bh) / ((float) TW / TH);
            if (Math.abs(ratio - 1f) < 0.12f) {
                iv.setScaleType(ImageView.ScaleType.FIT_XY);
            } else {
                int bc = dominant(banner);
                int bd = Color.argb(255, (int) (Color.red(bc) * 0.6f), (int) (Color.green(bc) * 0.6f), (int) (Color.blue(bc) * 0.6f));
                card.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{bc, bd}));
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            }
            iv.setImageDrawable(banner);
            card.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        } else {
            int dark = Color.argb(255, (int) (Color.red(color) * 0.55f), (int) (Color.green(color) * 0.55f), (int) (Color.blue(color) * 0.55f));
            GradientDrawable gd = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{color, dark});
            card.setBackground(gd);
            if (android.os.Build.VERSION.SDK_INT >= 26 && icon instanceof android.graphics.drawable.AdaptiveIconDrawable) {
                // icono adaptable sin máscara redonda: fondo a sangre y primer plano centrado (rectangular)
                android.graphics.drawable.AdaptiveIconDrawable ad = (android.graphics.drawable.AdaptiveIconDrawable) icon;
                ImageView bgv = new ImageView(this);
                bgv.setImageDrawable(ad.getBackground());
                bgv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                card.addView(bgv, new FrameLayout.LayoutParams(-1, -1));
                iv.setImageDrawable(ad.getForeground());
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                card.addView(iv, new FrameLayout.LayoutParams(dp(TH * 9 / 10), dp(TH * 9 / 10), Gravity.CENTER));
            } else {
                iv.setImageDrawable(icon);
                int sz = dp(TH * 6 / 10);
                card.addView(iv, new FrameLayout.LayoutParams(sz, sz, Gravity.CENTER));
            }
        }
        if (badge) {
            TextView b = text("INICIO", 9, Color.BLACK, true);
            b.setPadding(dp(6), dp(1), dp(6), dp(1));
            GradientDrawable bb = new GradientDrawable(); bb.setCornerRadius(dp(8)); bb.setColor(0xFFFFD27F);
            b.setBackground(bb);
            FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.RIGHT);
            bp.topMargin = dp(6); bp.rightMargin = dp(6);
            card.addView(b, bp);
        }
        TextView lb = text(label, 13, Color.WHITE, true);
        lb.setGravity(Gravity.CENTER); lb.setSingleLine(true);
        lb.setEllipsize(android.text.TextUtils.TruncateAt.END);
        lb.setPadding(dp(8), dp(14), dp(8), dp(8));
        lb.setShadowLayer(dp(3), 0, dp(1), Color.BLACK);
        lb.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x00000000, 0xCC000000}));
        lb.setAlpha(0f);
        card.addView(lb, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        card.setForeground(new Glass(dp(12), dp(1.2f), 0x00FFFFFF, 0x00FFFFFF, false));
        t.addView(card, new LinearLayout.LayoutParams(dp(TW), dp(TH)));
        t.setDefaultFocusHighlightEnabled(false);

        t.setDefaultFocusHighlightEnabled(false);
        t.setOnFocusChangeListener((v, f) -> {
            Glass.pop(v, f, 1.2f);
            lb.animate().alpha(f ? 1f : 0f).setDuration(150).start();
            if (f) {
                if (Integer.valueOf(0).equals(v.getTag())) sv.smoothScrollTo(0, 0);
                else {   // muestra la ficha ampliada completa, con margen arriba y abajo
                    android.graphics.Rect r = new android.graphics.Rect(0, 0, v.getWidth(), v.getHeight());
                    content.offsetDescendantRectToMyCoords(v, r);
                    int m = dp(TH / 5 + 28);
                    r.top -= m; r.bottom += m;
                    sv.requestChildRectangleOnScreen(content, r, false);
                }
            }
            card.setForeground(f ? new Glass(dp(12), dp(2.5f), 0x00FFFFFF, 0x00FFFFFF, true) : new Glass(dp(12), dp(1.2f), 0x00FFFFFF, 0x00FFFFFF, false));
        });
        t.setOnClickListener(v -> click.run());
        if (longClick != null) t.setOnLongClickListener(v -> { longClick.run(); return true; });
        return t;
    }

    Drawable ring() {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(18)); g.setStroke(dp(2), 0xAAFFFFFF); g.setColor(Color.TRANSPARENT);
        return g;
    }

    Drawable glyph(String ch) {
        final boolean power = ch.equals("\u23FB");
        final boolean wifi = ch.equals("wifi");
        final boolean gear = ch.equals("\u2699");
        final boolean opts = ch.equals("opts");
        final boolean games = ch.equals("games");
        final boolean video = ch.equals("video");
        final boolean tvg = ch.equals("tv");
        final boolean lib = ch.equals("lib");
        return new Drawable() {
            final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            { p.setColor(Color.WHITE); p.setTextAlign(android.graphics.Paint.Align.CENTER); p.setTextSize(dp(40)); }
            @Override public void draw(android.graphics.Canvas c) {
                android.graphics.Rect r = getBounds();
                if (wifi) {
                    p.setStyle(android.graphics.Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(2f, r.width() * 0.09f)); p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                    float cx = r.centerX(), cy = r.centerY() + r.height() * 0.28f;
                    for (int i = 1; i <= 3; i++) {
                        float rad = r.width() * 0.19f * i;
                        c.drawArc(new android.graphics.RectF(cx - rad, cy - rad, cx + rad, cy + rad), -135, 90, false, p);
                    }
                    p.setStyle(android.graphics.Paint.Style.FILL);
                    c.drawCircle(cx, cy - r.width() * 0.02f, r.width() * 0.07f, p);
                } else if (tvg) {
                    // televisor con antenas
                    float cx = r.centerX(), cy = r.centerY() + r.height() * 0.06f, w = r.width() * 0.38f, hh = r.height() * 0.26f;
                    p.setStyle(android.graphics.Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(2f, r.width() * 0.07f)); p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                    c.drawRoundRect(new android.graphics.RectF(cx - w, cy - hh, cx + w, cy + hh), hh * 0.3f, hh * 0.3f, p);
                    c.drawLine(cx, cy - hh, cx - w * 0.45f, cy - hh - hh * 0.55f, p);
                    c.drawLine(cx, cy - hh, cx + w * 0.45f, cy - hh - hh * 0.55f, p);
                } else if (lib) {
                    // estante con tres libros de distinta altura (uno inclinado) sobre una base
                    float cx = r.centerX(), cy = r.centerY(), w = r.width() * 0.34f, hh = r.height() * 0.30f;
                    p.setStyle(android.graphics.Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(2f, r.width() * 0.07f)); p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                    float bw = w * 0.52f, gap = w * 0.16f, base = cy + hh;
                    float x0 = cx - (bw * 3 + gap * 2) / 2f;
                    c.drawRoundRect(new android.graphics.RectF(x0, base - hh * 1.5f, x0 + bw, base), bw * 0.2f, bw * 0.2f, p);
                    float x1 = x0 + bw + gap;
                    c.drawRoundRect(new android.graphics.RectF(x1, base - hh * 1.9f, x1 + bw, base), bw * 0.2f, bw * 0.2f, p);
                    float x2 = x1 + bw + gap;
                    int sv2 = c.save();
                    c.rotate(14f, x2 + bw, base);
                    c.drawRoundRect(new android.graphics.RectF(x2 + gap * 0.6f, base - hh * 1.6f, x2 + gap * 0.6f + bw, base), bw * 0.2f, bw * 0.2f, p);
                    c.restoreToCount(sv2);
                    c.drawLine(cx - w * 1.15f, base + hh * 0.18f, cx + w * 1.15f, base + hh * 0.18f, p);
                } else if (video) {
                    // pantalla redondeada con triángulo de reproducción
                    float cx = r.centerX(), cy = r.centerY(), w = r.width() * 0.40f, hh = r.height() * 0.30f;
                    p.setStyle(android.graphics.Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(2f, r.width() * 0.07f)); p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                    c.drawRoundRect(new android.graphics.RectF(cx - w, cy - hh, cx + w, cy + hh), hh * 0.35f, hh * 0.35f, p);
                    p.setStyle(android.graphics.Paint.Style.FILL);
                    android.graphics.Path tri = new android.graphics.Path();
                    tri.moveTo(cx - w * 0.22f, cy - hh * 0.45f); tri.lineTo(cx + w * 0.32f, cy); tri.lineTo(cx - w * 0.22f, cy + hh * 0.45f); tri.close();
                    c.drawPath(tri, p);
                } else if (games) {
                    // mando: cuerpo redondeado, cruceta a la izquierda y dos botones a la derecha
                    float cx = r.centerX(), cy = r.centerY(), w = r.width() * 0.40f, hh = r.height() * 0.24f;
                    p.setStyle(android.graphics.Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(2f, r.width() * 0.07f)); p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                    c.drawRoundRect(new android.graphics.RectF(cx - w, cy - hh, cx + w, cy + hh), hh, hh, p);
                    p.setStyle(android.graphics.Paint.Style.FILL);
                    float dx = cx - w * 0.52f, s = hh * 0.48f, t = hh * 0.17f;
                    c.drawRect(dx - s, cy - t, dx + s, cy + t, p);
                    c.drawRect(dx - t, cy - s, dx + t, cy + s, p);
                    c.drawCircle(cx + w * 0.40f, cy - hh * 0.22f, hh * 0.20f, p);
                    c.drawCircle(cx + w * 0.62f, cy + hh * 0.22f, hh * 0.20f, p);
                } else if (opts) {
                    p.setStyle(android.graphics.Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(2f, r.width() * 0.08f)); p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                    float cx = r.centerX(), cy = r.centerY(), w = r.width() * 0.36f, dy = r.height() * 0.27f;
                    float[] kn = {-0.35f, 0.3f, -0.1f};
                    for (int i = 0; i < 3; i++) {
                        float y = cy + (i - 1) * dy;
                        p.setStyle(android.graphics.Paint.Style.STROKE);
                        c.drawLine(cx - w, y, cx + w, y, p);
                        p.setStyle(android.graphics.Paint.Style.FILL);
                        c.drawCircle(cx + kn[i] * w * 2f, y, r.width() * 0.09f, p);
                    }
                } else if (gear) {
                    float cx = r.centerX(), cy = r.centerY(), R = Math.min(r.width(), r.height()) * 0.42f;
                    android.graphics.Path path = new android.graphics.Path();
                    path.addCircle(cx, cy, R * 0.74f, android.graphics.Path.Direction.CW);
                    for (int i = 0; i < 8; i++) {
                        android.graphics.Path tooth = new android.graphics.Path();
                        tooth.addRoundRect(new android.graphics.RectF(cx - R * 0.17f, cy - R, cx + R * 0.17f, cy - R * 0.5f),
                                R * 0.06f, R * 0.06f, android.graphics.Path.Direction.CW);
                        android.graphics.Matrix m = new android.graphics.Matrix();
                        m.postRotate(i * 45f, cx, cy);
                        tooth.transform(m);
                        path.op(tooth, android.graphics.Path.Op.UNION);
                    }
                    android.graphics.Path hole = new android.graphics.Path();
                    hole.addCircle(cx, cy, R * 0.32f, android.graphics.Path.Direction.CW);
                    path.op(hole, android.graphics.Path.Op.DIFFERENCE);
                    p.setStyle(android.graphics.Paint.Style.FILL);
                    c.drawPath(path, p);
                } else if (power) {
                    p.setStyle(android.graphics.Paint.Style.STROKE);
                    p.setStrokeWidth(dp(5)); p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                    float cx = r.centerX(), cy = r.centerY(), rad = r.width() * 0.34f;
                    c.drawArc(new android.graphics.RectF(cx - rad, cy - rad, cx + rad, cy + rad), -50, 280, false, p);
                    c.drawLine(cx, cy - rad * 1.15f, cx, cy - rad * 0.1f, p);
                    p.setStyle(android.graphics.Paint.Style.FILL);
                } else {
                    c.drawText(ch, r.centerX(), r.centerY() + dp(14), p);
                }
            }
            @Override public void setAlpha(int a) { }
            @Override public void setColorFilter(android.graphics.ColorFilter f) { }
            @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
        };
    }

    View topButton(String glyphKey, int color, Runnable click) {
        final int R = 10;                       // misma lógica que las fichas: esquinas rectas suaves
        FrameLayout card = new FrameLayout(this);
        int dark = Color.argb(255, (int) (Color.red(color) * 0.55f), (int) (Color.green(color) * 0.55f), (int) (Color.blue(color) * 0.55f));
        GradientDrawable gd = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{color, dark});
        gd.setCornerRadius(dp(R));
        card.setBackground(gd);
        card.setClipToOutline(true);
        card.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(R));
            }
        });
        ImageView iv = new ImageView(this);
        iv.setImageDrawable(glyph(glyphKey));
        card.addView(iv, new FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER));
        card.setForeground(new Glass(dp(R), dp(1.2f), 0x00FFFFFF, 0x00FFFFFF, false));
        card.setFocusable(true); card.setClickable(true); Pointer.hover(card);
        card.setDefaultFocusHighlightEnabled(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(46), dp(34));
        lp.rightMargin = dp(12);
        card.setLayoutParams(lp);
        card.setDefaultFocusHighlightEnabled(false);
        card.setOnFocusChangeListener((v, f) -> {
            card.setForeground(f ? new Glass(dp(R), dp(2.5f), 0x00FFFFFF, 0x00FFFFFF, true)
                                 : new Glass(dp(R), dp(1.2f), 0x00FFFFFF, 0x00FFFFFF, false));
            Glass.pop(v, f, 1.2f);
            if (f) sv.smoothScrollTo(0, 0);
        });
        card.setOnClickListener(v -> click.run());
        return card;
    }

    /** Calcula columnas y tamaño de ficha para llenar el ancho disponible. Devuelve columnas. */
    int computeGrid() {
        int widthDp = Math.round(rootW / d);
        int avail = widthDp - 2 * (12 + 40) - 2 * 26;                       // márgenes de la banda
        int cols = Math.max(2, Math.round((float) (avail + GAP_DP) / (TARGET_TILE_DP + GAP_DP)));
        TW = Math.max(90, (avail - (cols - 1) * GAP_DP) / cols);
        TH = TW * 9 / 16;                                    // formato TV 16:9 (banner 320x180)
        if (spacer != null && rootH > 0) {
            int sp = Math.max(0, rootH - dp(TH + 52 + 70 + 16));   // banda abajo, 2.ª fila asoma
            ViewGroup.LayoutParams lp = spacer.getLayoutParams();
            if (lp.height != sp) { lp.height = sp; spacer.setLayoutParams(lp); }
        }
        return cols;
    }

    void buildSystem() {
        computeGrid();
        sysRow.removeAllViews();
        if (prefs.getBoolean("tvTile", true))
            sysRow.addView(tile(glyph("tv"), null, 0xFF0F766E, "TV", false, () -> start(new Intent(this, VideoActivity.class).putExtra("tv", true)), null));
        if (prefs.getBoolean("videoTile", true))
            sysRow.addView(tile(glyph("video"), null, 0xFFC2410C, Tr.t("Video"), false, () -> start(new Intent(this, VideoActivity.class)), null));
        if (prefs.getBoolean("gamesTile", true))
            sysRow.addView(tile(glyph("games"), null, 0xFF7A3FB5, Tr.t("Juegos"), false, () -> start(new Intent(this, GamesActivity.class)), null));
        if (prefs.getBoolean("libTile", true))
            sysRow.addView(tile(glyph("lib"), null, 0xFF1D6FB8, Tr.t("Biblioteca"), false, this::openLibrary, null));
        for (int i = 0; i < sysRow.getChildCount(); i++) trackFocus(sysRow.getChildAt(i), null, 0);
        if (!prefs.getStringSet("hidden", Collections.<String>emptySet()).isEmpty()) {
            sysRow.addView(tile(glyph("\u21BA"), null, 0xFF5A6B85, Tr.t("Mostrar apps ocultas"), false, () -> {
                prefs.edit().remove("hidden").apply();
                buildSystem(); buildApps();
            }, null));
        }
    }

    /** Abre la Biblioteca; si aún no hay hoja configurada, pide primero su ID. */
    void openLibrary() {
        if (prefs.getString("catalogUrl", "").trim().isEmpty()) catalogUrlDialog(true);
        else start(new Intent(this, StoreActivity.class));
    }

    List<ResolveInfo> queryApps() {
        PackageManager pm = getPackageManager();
        Map<String, ResolveInfo> m = new LinkedHashMap<>();
        for (String cat : new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(cat);
            for (ResolveInfo r : pm.queryIntentActivities(i, 0)) {
                String p = r.activityInfo.packageName;
                if (p.equals(getPackageName()) || m.containsKey(p) || ALWAYS_HIDDEN.contains(p)
                        || prefs.getStringSet("hidden", Collections.<String>emptySet()).contains(p)) continue;
                m.put(p, r);
            }
        }
        List<ResolveInfo> l = new ArrayList<>(m.values());
        final PackageManager fpm = pm;
        final List<String> pins = getPins();
        Collections.sort(l, (a, c) -> {
            String pa = a.activityInfo.packageName, pc = c.activityInfo.packageName;
            int ia = pins.indexOf(pa), ic = pins.indexOf(pc);           // fijadas a mano, primero y en su orden
            if (ia >= 0 || ic >= 0) { if (ia < 0) return 1; if (ic < 0) return -1; return ia - ic; }
            int ua = uses.getInt("n_" + pa, 0), uc = uses.getInt("n_" + pc, 0);
            if (ua != uc) return uc - ua;                              // más usadas primero
            long ta = uses.getLong("t_" + pa, 0), tc = uses.getLong("t_" + pc, 0);
            if (ta != tc) return ta < tc ? 1 : -1;                     // empate: la usada más recientemente
            return a.loadLabel(fpm).toString().compareToIgnoreCase(c.loadLabel(fpm).toString());
        });
        return l;
    }

    void buildApps() {
        PackageManager pm = getPackageManager();
        List<ResolveInfo> apps = queryApps();
        lastCount = apps.size();
        StringBuilder sig = new StringBuilder();
        for (ResolveInfo r0 : apps) sig.append(r0.activityInfo.packageName).append('|');
        lastOrder = sig.toString();
        String def = prefs.getString("auto", null);
        appsRow.removeAllViews(); dockRow.removeAllViews();
        int cols = computeGrid();
        LinearLayout cur = null;
        int idx = 0;
        for (ResolveInfo r : apps) {
            if (idx % cols == 0) {
                if (idx == 0) cur = dockRow;
                else {
                    cur = new LinearLayout(this);
                    cur.setClipChildren(false); cur.setClipToPadding(false);
                    cur.setPadding(0, 0, 0, dp(26));
                    appsRow.addView(cur);
                }
            }
            idx++;
            final String pkg = r.activityInfo.packageName;
            final String lbl = r.loadLabel(pm).toString();
            Drawable ic = r.loadIcon(pm);
            Drawable bn = r.activityInfo.loadBanner(pm);
            if (bn == null) bn = r.activityInfo.applicationInfo.loadBanner(pm);
            Drawable custom = loadCover(pkg);
            if (custom != null) bn = custom;
            View tv = tile(ic, bn, dominant(ic), lbl, pkg.equals(def), () -> launch(pkg),
                    () -> appMenu(pkg, lbl));
            tv.setTag(cur == dockRow ? 0 : 1);
            trackFocus(tv, pkg, dominant(ic));
            cur.addView(tv);
        }
        for (int i = -1; i < appsRow.getChildCount(); i++) {
            ViewGroup row = i < 0 ? dockRow : (ViewGroup) appsRow.getChildAt(i);
            int n = row.getChildCount();
            if (n > 0 && row.getChildAt(n - 1).getLayoutParams() instanceof LinearLayout.LayoutParams) {
                ((LinearLayout.LayoutParams) row.getChildAt(n - 1).getLayoutParams()).rightMargin = 0;
            }
        }
        if (apps.isEmpty()) dockRow.addView(text(Tr.t("No hay aplicaciones instaladas"), 16, 0xAAFFFFFF, false));
        if (dockRow.getChildCount() > 0) dockRow.getChildAt(0).requestFocus();
    }

    /** Cuando la ficha recibe el foco, el fondo ambiental cambia según la app (pkg == null: lo apaga). */
    String ambPkg; int ambColor;

    void trackFocus(View v, final String pkg, final int color) {
        final View.OnFocusChangeListener old = v.getOnFocusChangeListener();
        v.setOnFocusChangeListener((view, f) -> {
            if (old != null) old.onFocusChange(view, f);
            if (f && ambient != null) { ambPkg = pkg; ambColor = color; if (pkg == null) ambient.clear(); else ambient.focus(pkg, color); }
        });
    }

    /** Vuelve a pintar el fondo de la ficha enfocada (tras asignar o quitar fondos). */
    void refreshAmbient() {
        if (ambient == null) return;
        if (ambPkg == null) ambient.clear(); else ambient.focus(ambPkg, ambColor);
    }

    // ---------- clave de TMDB (la pone el propio usuario) ----------
    void tmdbKeyDialog() {
        final EditText et = new EditText(this);
        et.setSingleLine(true); et.setText(prefs.getString("tmdbKey", ""));
        et.setHint(Tr.t("Clave API de TMDB (32 caracteres)"));
        new AlertDialog.Builder(this).setTitle(Tr.t("Clave de TMDB")).setView(et)
            .setMessage(Tr.t("Crea una cuenta gratuita en themoviedb.org → Ajustes → API (uso personal) y pega aquí tu clave. Se guarda solo en este equipo."))
            .setPositiveButton(Tr.t("Guardar"), (dlg, w) -> saveTmdbKey(et.getText().toString().trim()))
            .setNegativeButton(Tr.t("Cancelar"), null).show();
    }

    void saveTmdbKey(final String k) {
        prefs.edit().putString("tmdbKey", k).apply();
        if (k.isEmpty()) { optionsMenu(); return; }
        new Thread(() -> {
            final int code = Ambient.testKey(k);
            runOnUiThread(() -> {
                Toast.makeText(this, code == 200 ? Tr.t("Clave válida") : code == 401 ? Tr.t("TMDB rechaza esa clave") : Tr.t("No se pudo comprobar la clave (¿sin Internet?)"), Toast.LENGTH_LONG).show();
                if (code == 401) prefs.edit().remove("tmdbKey").apply();
                if (code == 200 && prefs.getInt("ambient", 1) != 2) prefs.edit().putInt("ambient", 2).apply();
                optionsMenu();
            });
        }).start();
    }

    void importTmdbKey() {
        File f = new File(getExternalFilesDir(null), "tmdb.txt");
        String k = f.exists() ? Ambient.keyFromFile(f) : null;
        if (k == null) {
            new AlertDialog.Builder(this).setTitle(Tr.t("Importar clave"))
                .setMessage(Tr.t("Copia un archivo tmdb.txt con tu clave en la carpeta:\n") + f.getParent())
                .setPositiveButton(Tr.t("Entendido"), null).show();
        } else saveTmdbKey(k);
    }

    void tmdbAbout() {
        new AlertDialog.Builder(this).setTitle("TMDB")
            .setMessage("This product uses the TMDB API but is not endorsed or certified by TMDB.\n\nWatch provider data: JustWatch.\n\n"
                + Tr.t("Los fondos de películas se descargan de TMDB solo si activas la función con tu propia clave. Las marcas e imágenes pertenecen a sus dueños."))
            .setPositiveButton(Tr.t("Cerrar"), null).show();
    }

    void start(Intent i) {
        try { i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(i); }
        catch (Exception e) { Toast.makeText(this, Tr.t("No disponible en este equipo"), Toast.LENGTH_SHORT).show(); }
    }

    void launch(String pkg) { launch(pkg, true); }

    void launch(String pkg, boolean count) {
        if (count) uses.edit().putInt("n_" + pkg, uses.getInt("n_" + pkg, 0) + 1)
                .putLong("t_" + pkg, System.currentTimeMillis()).apply();
        Intent i = getPackageManager().getLeanbackLaunchIntentForPackage(pkg);
        if (i == null) i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i != null) start(i);
    }

    // ---------- launcher predeterminado ----------
    boolean isDefaultHome() {
        boolean res;
        try {
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                android.app.role.RoleManager rm = (android.app.role.RoleManager) getSystemService(ROLE_SERVICE);
                if (rm != null && rm.isRoleAvailable(android.app.role.RoleManager.ROLE_HOME)) {
                    res = rm.isRoleHeld(android.app.role.RoleManager.ROLE_HOME);
                    android.util.Log.d("Dockly", "isDefaultHome(role)=" + res);
                    return res;
                }
            }
        } catch (Exception e) { android.util.Log.d("Dockly", "role check failed " + e); }
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        ResolveInfo r = getPackageManager().resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY);
        res = r != null && getPackageName().equals(r.activityInfo.packageName);
        android.util.Log.d("Dockly", "isDefaultHome(resolve)=" + res);
        return res;
    }

    void askDefault() {
        android.util.Log.d("Dockly", "askDefault noAsk=" + prefs.getBoolean("noAskHome", false));
        if (prefs.getBoolean("noAskHome", false)) { scheduleAuto(); return; }
        askingDefault = true;
        new AlertDialog.Builder(this)
                .setTitle(Tr.t("¿Usar Dockly Launcher como inicio?"))
                .setMessage(Tr.t("Se abrirá al encender el equipo y al pulsar el botón Home."))
                .setPositiveButton(Tr.t("Sí"), (d, w) -> requestDefaultHome())
                .setNegativeButton(Tr.t("Ahora no"), (d, w) -> scheduleAuto())
                .setNeutralButton(Tr.t("No volver a preguntar"), (d, w) -> {
                    prefs.edit().putBoolean("noAskHome", true).apply(); scheduleAuto();
                })
                .setOnCancelListener(d -> scheduleAuto())
                .setOnDismissListener(d -> askingDefault = false)
                .show();
    }

    void requestDefaultHome() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                android.app.role.RoleManager rm = (android.app.role.RoleManager) getSystemService(ROLE_SERVICE);
                if (rm != null && rm.isRoleAvailable(android.app.role.RoleManager.ROLE_HOME)) {
                    startActivityForResult(rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_HOME), 77);
                    return;
                }
            }
            start(new Intent(Settings.ACTION_HOME_SETTINGS));
        } catch (Exception e) {
            try { start(new Intent(Settings.ACTION_HOME_SETTINGS)); }
            catch (Exception e2) { Toast.makeText(this, Tr.t("Elige el launcher al pulsar Home"), Toast.LENGTH_LONG).show(); }
        }
    }

    // ---------- orden manual (fijadas) ----------
    List<String> getPins() {
        String v = prefs.getString("pins", "");
        List<String> l = new ArrayList<>();
        if (!v.isEmpty()) for (String x : v.split(",")) if (!x.isEmpty()) l.add(x);
        return l;
    }
    void savePins(List<String> l) {
        StringBuilder sb = new StringBuilder();
        for (String x : l) { if (sb.length() > 0) sb.append(','); sb.append(x); }
        prefs.edit().putString("pins", sb.toString()).apply();
        buildApps();
    }

    // ---------- temas y fondo ----------
    android.graphics.Bitmap wallBmp;

    android.graphics.drawable.Drawable makeBackdrop() {
        return Themes.make(getFilesDir(), prefs, wallBmp);
    }

    void applyTheme() {
        rootView.setBackground(makeBackdrop());
        kioskView.setBackground(makeBackdrop());
        if (panelRoot != null) { previewing = false; panelRoot.setBackground(makeBackdrop()); }
    }

    void pickWallpaper() {
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), 89);
        } catch (Exception e) {
            File dir = getExternalFilesDir("wallpaper");
            new AlertDialog.Builder(this).setTitle(Tr.t("Imagen propia"))
                .setMessage(Tr.t("Este equipo no tiene selector de imágenes. Copia una imagen (JPG o PNG, 16:9) con el nombre wallpaper.jpg en la carpeta: ")
                    + (dir == null ? Tr.t("(no disponible)") : dir.getAbsolutePath()) + Tr.t(" y vuelve a abrir esta opción."))
                .setPositiveButton(Tr.t("Entendido"), null).show();
        }
    }

    @android.annotation.SuppressLint("ThreadConstraint")
    void saveWallpaper(Intent data) {
        try (InputStream in = getContentResolver().openInputStream(data.getData())) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[16384]; int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            byte[] raw = bo.toByteArray();
            BitmapFactory.Options o = new BitmapFactory.Options(); o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(raw, 0, raw.length, o);
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = Math.max(1, o.outWidth / 1920);
            Bitmap bm = BitmapFactory.decodeByteArray(raw, 0, raw.length, o2);
            if (bm == null) throw new IOException(Tr.t("imagen no válida"));
            try (FileOutputStream fo = new FileOutputStream(new File(getFilesDir(), "wallpaper.jpg"))) {
                bm.compress(Bitmap.CompressFormat.JPEG, 90, fo);
            }
            wallBmp = bm;
            prefs.edit().putString("theme", Themes.IMAGE).apply();
            applyTheme();
        } catch (Exception e) {
            Toast.makeText(this, Tr.t("No se pudo usar esa imagen"), Toast.LENGTH_LONG).show();
        }
    }

    // ---------- carátula propia ----------
    Drawable loadCover(String pkg) {
        File f = new File(getFilesDir(), "cover_" + pkg + ".png");
        if (!f.exists()) {
            File dir = getExternalFilesDir("covers");
            if (dir != null) for (String ext : new String[]{".png", ".jpg", ".jpeg", ".webp"}) {
                File e = new File(dir, pkg + ext);
                if (e.exists()) { f = e; break; }
            }
        }
        if (!f.exists()) return null;
        Bitmap bm = BitmapFactory.decodeFile(f.getAbsolutePath());
        return bm == null ? null : new android.graphics.drawable.BitmapDrawable(getResources(), bm);
    }

    void pickCover(String pkg) {
        coverPkg = pkg;
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
            startActivityForResult(i, 88);
        } catch (Exception e) {
            File dir = getExternalFilesDir("covers");
            new AlertDialog.Builder(this).setTitle(Tr.t("Carátula propia"))
                    .setMessage(Tr.t("Este equipo no tiene selector de imágenes.\n\nCopia una imagen (16:9, PNG o JPG) con el nombre:\n") + pkg
                            + Tr.t(".png\n\nen la carpeta:\n") + (dir == null ? Tr.t("(no disponible)") : dir.getAbsolutePath()))
                    .setPositiveButton(Tr.t("Entendido"), null).show();
        }
    }

    // ---------- fondos propios por app (hasta 5; se usan cuando la app no tiene fondos de película) ----------
    String bgPkg;

    void clearAppBg(String pkg) {
        File[] old = new File(getFilesDir(), "appbg/" + pkg).listFiles();
        if (old != null) for (File f : old) f.delete();
    }

    void pickAppBg(String pkg) {
        bgPkg = pkg;
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), 87);
            Toast.makeText(this, Tr.t("Elige imágenes (máx. 5 por app): las nuevas reemplazan a las más antiguas"), Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            openInternalPicker();          // equipos sin selector del sistema
        }
    }

    void openInternalPicker() {
        if (!ImagePicker.hasPermission(this)) { requestPermissions(new String[]{ImagePicker.permission()}, ImagePicker.REQ_PERM); return; }
        ImagePicker.show(this, Tr.t("Fondos de esta app"), Ambient.MAX_OWN, this::saveAppBgUris);
    }

    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        super.onRequestPermissionsResult(req, perms, results);
        if (req == ImagePicker.REQ_PERM) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) openInternalPicker();
            else new AlertDialog.Builder(this).setTitle(Tr.t("Fondos de esta app"))
                .setMessage(Tr.t("Sin permiso para leer imágenes no se pueden elegir fondos. Puedes concederlo en Ajustes de Android → Apps → permisos."))
                .setPositiveButton(Tr.t("Entendido"), null).show();
        }
    }

    void saveAppBgs(Intent data) {
        List<android.net.Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) for (int i = 0; i < data.getClipData().getItemCount(); i++) uris.add(data.getClipData().getItemAt(i).getUri());
        else if (data.getData() != null) uris.add(data.getData());
        saveAppBgUris(uris);
    }

    void saveAppBgUris(List<android.net.Uri> uris) {
        File dir = new File(getFilesDir(), "appbg/" + bgPkg); dir.mkdirs();
        int saved = 0;
        List<File> fresh = new ArrayList<>();
        for (android.net.Uri u : uris) {
            if (saved >= Ambient.MAX_OWN) break;
            try (InputStream in = getContentResolver().openInputStream(u)) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[16384]; int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                byte[] raw = bo.toByteArray();
                BitmapFactory.Options o = new BitmapFactory.Options(); o.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(raw, 0, raw.length, o);
                BitmapFactory.Options o2 = new BitmapFactory.Options();
                o2.inSampleSize = Math.max(1, o.outWidth / 1280);
                Bitmap bm = BitmapFactory.decodeByteArray(raw, 0, raw.length, o2);
                if (bm == null) continue;
                File f = new File(dir, "wall." + System.currentTimeMillis() + "_" + saved + ".jpg");
                try (FileOutputStream fo = new FileOutputStream(f)) { bm.compress(Bitmap.CompressFormat.JPEG, 88, fo); }
                fresh.add(f); saved++;
            } catch (Exception ignored) { }
        }
        if (saved == 0) { Toast.makeText(this, Tr.t("No se pudo usar esa imagen"), Toast.LENGTH_LONG).show(); return; }
        // límite de 5: si se pasa, se reemplazan las más antiguas
        File[] all = dir.listFiles((d, nm) -> nm.endsWith(".jpg"));
        if (all != null && all.length > Ambient.MAX_OWN) {
            Arrays.sort(all, (x, y) -> Long.compare(x.lastModified(), y.lastModified()));
            for (int i = 0; i < all.length - Ambient.MAX_OWN; i++) all[i].delete();
        }
        refreshAmbient();
        Toast.makeText(this, saved + Tr.t(" fondo(s) guardados"), Toast.LENGTH_SHORT).show();
    }

    @android.annotation.SuppressLint("ThreadConstraint")
    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == 87 && res == RESULT_OK && data != null && bgPkg != null) { saveAppBgs(data); return; }
        if (IdFile.result(this, prefs, req, res, data, this::optionsMenu)) return;
        if (req == 89 && res == RESULT_OK && data != null && data.getData() != null) { saveWallpaper(data); return; }
        if (req == 88 && res == RESULT_OK && data != null && data.getData() != null && coverPkg != null) {
            try (InputStream in = getContentResolver().openInputStream(data.getData())) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[16384]; int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                byte[] raw = bo.toByteArray();
                BitmapFactory.Options o = new BitmapFactory.Options(); o.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(raw, 0, raw.length, o);
                BitmapFactory.Options o2 = new BitmapFactory.Options();
                o2.inSampleSize = Math.max(1, o.outWidth / 1280);
                Bitmap bm = BitmapFactory.decodeByteArray(raw, 0, raw.length, o2);
                try (FileOutputStream fo = new FileOutputStream(new File(getFilesDir(), "cover_" + coverPkg + ".png"))) {
                    if (bm == null) throw new IOException(Tr.t("imagen no válida"));
                    bm.compress(Bitmap.CompressFormat.PNG, 100, fo);
                }
                buildApps();
            } catch (Exception e) {
                Toast.makeText(this, Tr.t("No se pudo usar esa imagen"), Toast.LENGTH_LONG).show();
            }
        }
    }

    // ---------- menú de cristal (sustituye a los diálogos de lista del sistema) ----------
    void glassMenu(String title, String[] items, final java.util.function.IntConsumer onPick) {
        final android.app.Dialog d = new android.app.Dialog(this, android.R.style.Theme_Translucent_NoTitleBar);
        FrameLayout fl = new FrameLayout(this);
        fl.setOnClickListener(v -> d.dismiss());
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(20), dp(22), dp(20));
        box.setBackground(new Glass(dp(26), dp(1.4f), 0xE6203048, 0xE60C1424, false));
        TextView t = text(title, 22, Color.WHITE, true);
        t.setPadding(dp(14), 0, dp(14), dp(10));
        box.addView(t);
        final LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(col, new ScrollView.LayoutParams(-1, -2));
        box.addView(sv, new LinearLayout.LayoutParams(-1, -2));
        for (int i = 0; i < items.length; i++) {
            final int idx = i;
            TextView r = text(items[i], 18, Color.WHITE, true);
            r.setPadding(dp(16), dp(12), dp(16), dp(12));
            r.setFocusable(true); r.setClickable(true); Pointer.hover(r); r.setDefaultFocusHighlightEnabled(false);
            r.setDefaultFocusHighlightEnabled(false);
            r.setOnFocusChangeListener((v, f) -> {
                v.setBackground(f ? new Glass(dp(14), dp(2.5f), 0x30FFFFFF, 0x18FFFFFF, true) : null);
                if (f) v.requestRectangleOnScreen(new android.graphics.Rect(0, 0, v.getWidth(), v.getHeight()), false);
            });
            r.setOnClickListener(v -> { d.dismiss(); onPick.accept(idx); });
            r.setOnKeyListener((v, code, ev) -> {
                if (ev.getAction() != android.view.KeyEvent.ACTION_DOWN) return false;
                int n = col.getChildCount();
                if (code == android.view.KeyEvent.KEYCODE_DPAD_DOWN) { col.getChildAt((idx + 1) % n).requestFocus(); return true; }
                if (code == android.view.KeyEvent.KEYCODE_DPAD_UP) { col.getChildAt((idx - 1 + n) % n).requestFocus(); return true; }
                return code == android.view.KeyEvent.KEYCODE_DPAD_LEFT || code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT;
            });
            col.addView(r, new LinearLayout.LayoutParams(-1, -2));
        }
        int maxH = (int) (getResources().getDisplayMetrics().heightPixels * 0.86f);
        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(dp(460), -2, Gravity.CENTER);
        fl.addView(box, bp);
        box.setMinimumHeight(0);
        d.setContentView(fl);
        if (d.getWindow() != null) {
            d.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x99000000));
            d.getWindow().setLayout(-1, -1);
        }
        d.show();
        sv.getLayoutParams().height = -2;
        sv.post(() -> { if (box.getHeight() > maxH) { sv.getLayoutParams().height = maxH - dp(80); sv.requestLayout(); } });
        if (col.getChildCount() > 0) col.getChildAt(0).requestFocus();
    }

    // ---------- menú de una app ----------
    void appMenu(String pkg, String lbl) {
        final boolean isDef = pkg.equals(prefs.getString("auto", null));
        final List<String> pins = getPins();
        final int pi = pins.indexOf(pkg);
        final List<String> names = new ArrayList<>();
        final List<Runnable> acts = new ArrayList<>();
        names.add(isDef ? Tr.t("Quitar inicio automático") : Tr.t("Abrir al iniciar el sistema"));
        acts.add(() -> { if (isDef) prefs.edit().remove("auto").apply(); else prefs.edit().putString("auto", pkg).apply(); buildApps(); onUserInput(); });
        names.add(Tr.t("Abrir ahora")); acts.add(() -> launch(pkg));
        if (pi < 0) { names.add(Tr.t("Fijar al inicio")); acts.add(() -> { List<String> l = getPins(); l.add(pkg); savePins(l); }); }
        else {
            if (pi > 0) { names.add(Tr.t("Mover antes")); acts.add(() -> { List<String> l = getPins(); Collections.swap(l, pi, pi - 1); savePins(l); }); }
            if (pi < pins.size() - 1) { names.add(Tr.t("Mover después")); acts.add(() -> { List<String> l = getPins(); Collections.swap(l, pi, pi + 1); savePins(l); }); }
            names.add(Tr.t("Quitar fijado")); acts.add(() -> { List<String> l = getPins(); l.remove(pkg); savePins(l); });
        }
        names.add(Tr.t("Elegir carátula…")); acts.add(() -> pickCover(pkg));
        if (new File(getFilesDir(), "cover_" + pkg + ".png").exists()) {
            names.add(Tr.t("Quitar carátula")); acts.add(() -> { new File(getFilesDir(), "cover_" + pkg + ".png").delete(); buildApps(); });
        }
        names.add(Tr.t("Asignar fondo…")); acts.add(() -> pickAppBg(pkg));
        if (!Ambient.ownBgs(this, pkg).isEmpty()) {
            names.add(Tr.t("Quitar fondos de esta app")); acts.add(() -> { clearAppBg(pkg); refreshAmbient(); });
        }
        if (!pkg.equals(getPackageName())) {
            names.add(Tr.t("Eliminar / borrar datos…"));
            acts.add(() -> removeMenu(pkg, lbl));
        }
        names.add(Tr.t("Ocultar de la lista"));
        acts.add(() -> {
            Set<String> hs = new HashSet<>(prefs.getStringSet("hidden", Collections.<String>emptySet()));
            hs.add(pkg);
            prefs.edit().putStringSet("hidden", hs).apply();
            buildSystem(); buildApps();
        });
        names.add(Tr.t("Cancelar")); acts.add(() -> { });
        glassMenu(lbl, names.toArray(new String[0]), w -> acts.get(w).run());
    }

    // ---------- eliminar / borrar caché y datos ----------
    void removeMenu(String pkg, String lbl) {
        final String[] opts = {Tr.t("Desinstalar"), Tr.t("Borrar caché (en Ajustes)"), Tr.t("Borrar datos (en Ajustes)"), Tr.t("Cancelar")};
        glassMenu(lbl, opts, w -> {
            if (w == 0) {
                try { startActivity(new Intent(Intent.ACTION_DELETE, android.net.Uri.parse("package:" + pkg))); }
                catch (Exception e) { Toast.makeText(this, Tr.t("No se pudo abrir el desinstalador"), Toast.LENGTH_LONG).show(); }
            } else if (w == 1) {
                clearApp(pkg, true);
            } else if (w == 2) {
                clearApp(pkg, false);
            }
        });
    }

    // Android no permite borrar caché/datos de otras apps: se abre su ficha en Ajustes.
    void clearApp(final String pkg, final boolean cacheOnly) {
        Toast.makeText(this, cacheOnly ? Tr.t("Pulsa Almacenamiento > Borrar caché") : Tr.t("Pulsa Almacenamiento > Borrar datos"), Toast.LENGTH_LONG).show();
        try { startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + pkg))); }
        catch (Exception e) { Toast.makeText(this, Tr.t("No se pudo abrir Ajustes"), Toast.LENGTH_LONG).show(); }
    }

    // ---------- mantener Dockly como inicio (solo versión directa) ----------
    boolean homeServiceEnabled() {
        String en = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return en != null && en.contains(getPackageName() + "/" + getPackageName() + ".HomeService");
    }

    void toggleHomeCapture(boolean on) {
        if (on) { prefs.edit().putBoolean("captureHome", false).apply(); optionsMenu(); return; }
        if (homeServiceEnabled()) { prefs.edit().putBoolean("captureHome", true).apply(); optionsMenu(); return; }
        new AlertDialog.Builder(this).setTitle(Tr.t("Mantener Dockly como inicio"))
            .setMessage(Tr.t("Algunas TV box reponen su launcher original al reiniciar. Si activas el servicio de accesibilidad «Dockly Launcher», ")
                + Tr.t("Dockly volverá a mostrarse cuando se abra el launcher original. ")
                + Tr.t("Solo detecta cuándo se abre ese launcher. No lee ni guarda lo que hay en pantalla. Puedes desactivarlo aquí o en Accesibilidad."))
            .setPositiveButton(Tr.t("Continuar"), (d, w) -> {
                prefs.edit().putBoolean("captureHome", true).apply();
                try { start(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
                catch (Exception e) { Toast.makeText(this, Tr.t("No se pudo abrir Accesibilidad"), Toast.LENGTH_LONG).show(); }
            })
            .setNegativeButton(Tr.t("Cancelar"), null).show();
    }

    // ---------- opciones del launcher ----------
    // ---------- panel de opciones por categorías ----------
    static class Row {
        final String label, desc; final java.util.function.Supplier<String> value; final Runnable act, onFocus; final boolean closes;
        Row(String label, String desc, java.util.function.Supplier<String> value, Runnable act, boolean closes) {
            this(label, desc, value, act, closes, null);
        }
        Row(String label, String desc, java.util.function.Supplier<String> value, Runnable act, boolean closes, Runnable onFocus) {
            this.label = label; this.desc = desc; this.value = value; this.act = act; this.closes = closes; this.onFocus = onFocus;
        }
    }

    android.app.Dialog panelDlg; FrameLayout panelRoot; LinearLayout panelCats, panelItems;
    View panelBody, panelTitle, panelVer; TextView panelHint, panelFullHint; boolean fullPreview; long fullSince;
    final Runnable endFull = () -> exitFullPreview();
    final List<String> pcNames = new ArrayList<>(); final List<List<Row>> pcRows = new ArrayList<>(); int pcSel = 0;

    boolean previewing = false;

    Row themeRow(final String id, String name, final String cur) {
        return new Row(name, null, () -> id.equals(cur) ? Tr.t("✓ en uso") : "",
            () -> { prefs.edit().putString("theme", id).apply(); applyTheme(); }, false, () -> previewTheme(id));
    }

    /** Vista previa: solo cambia el fondo del panel, no guarda nada. */
    void previewTheme(String id) {
        if (panelRoot == null) return;
        previewing = true;
        panelRoot.setBackground(Themes.make(getFilesDir(), prefs, null, id));
    }

    void enterFullPreview() {
        if (panelRoot == null || fullPreview) return;
        fullPreview = true; fullSince = android.os.SystemClock.uptimeMillis();
        panelBody.setVisibility(View.GONE); panelTitle.setVisibility(View.GONE); panelVer.setVisibility(View.GONE); panelHint.setVisibility(View.GONE);
        panelFullHint.setVisibility(View.VISIBLE);
        h.removeCallbacks(endFull); h.postDelayed(endFull, 12000);
    }

    void exitFullPreview() {
        h.removeCallbacks(endFull);
        if (!fullPreview) return;
        fullPreview = false;
        if (panelBody == null) return;
        panelBody.setVisibility(View.VISIBLE); panelTitle.setVisibility(View.VISIBLE); panelVer.setVisibility(View.VISIBLE);
        panelFullHint.setVisibility(View.GONE);
        panelHint.setVisibility(pcSel < pcNames.size() && Tr.t("Apariencia").equals(pcNames.get(pcSel)) ? View.VISIBLE : View.GONE);
    }

    void restoreBackdrop() {
        if (previewing && panelRoot != null) { previewing = false; panelRoot.setBackground(makeBackdrop()); }
    }

    void addCat(String name, List<Row> rows) { if (!rows.isEmpty()) { pcNames.add(name); pcRows.add(rows); } }

    void buildCats() {
        pcNames.clear(); pcRows.clear();
        final boolean wd = prefs.getBoolean("watchdog", true), kk = prefs.getBoolean("kiosk", false);

        List<Row> look = new ArrayList<>();
        String c0 = prefs.getString("theme", "midnight");
        final String cur = "ocean".equals(c0) ? "ocean_night" : c0;
        for (Themes.Theme th : Themes.ALL) look.add(themeRow(th.id, th.name.replace(Tr.t(" (por defecto)"), ""), cur));
        for (String[] sc : Themes.SCENES) look.add(themeRow(sc[0], sc[1], cur));
        final boolean hasImg = new File(getFilesDir(), "wallpaper.jpg").exists();
        look.add(new Row(Tr.t("Imagen propia"), hasImg ? Tr.t("Tu imagen guardada") : Tr.t("Elige una imagen de tu equipo"),
            () -> Themes.IMAGE.equals(cur) ? Tr.t("✓ en uso") : "",
            () -> { if (hasImg) { prefs.edit().putString("theme", Themes.IMAGE).apply(); applyTheme(); } else pickWallpaper(); },
            false, hasImg ? () -> previewTheme(Themes.IMAGE) : null));
        if (hasImg) {
            look.add(new Row(Tr.t("Cambiar imagen propia…"), null, () -> "", this::pickWallpaper, false));
            look.add(new Row(Tr.t("Quitar imagen propia"), null, () -> "", () -> {
                new File(getFilesDir(), "wallpaper.jpg").delete(); wallBmp = null;
                if (Themes.IMAGE.equals(cur)) prefs.edit().putString("theme", "midnight").apply();
                applyTheme();
            }, false));
        }
        final boolean an = prefs.getBoolean("anim", true);
        look.add(new Row(Tr.t("Animaciones"), Tr.t("Desactívalas para ahorrar recursos"), () -> an ? "ACTIVADAS" : Tr.t("estáticas"),
            () -> { prefs.edit().putBoolean("anim", !an).apply(); applyTheme(); }, false));
        final int bl = prefs.getInt("blur", 1);
        look.add(new Row(Tr.t("Difuminado del fondo"), Tr.t("Más difuminado = fondo más suave y oscuro"), () -> bl == 0 ? "bajo" : bl == 1 ? "medio" : "alto",
            () -> { prefs.edit().putInt("blur", (bl + 1) % 3).apply(); applyTheme(); }, false));
        final int gl = prefs.getInt("glass", 1);
        look.add(new Row(Tr.t("Estilo de cristal"), Tr.t("Simple = más rápido en equipos lentos; Intenso = más brillo y relieve"),
            () -> gl == 0 ? Tr.t("simple") : gl == 1 ? "normal" : Tr.t("intenso"),
            () -> { prefs.edit().putInt("glass", (gl + 1) % 3).apply(); Glass.init(prefs); recreate(); }, false));
        addCat(Tr.t("Apariencia"), look);

        List<Row> amb = new ArrayList<>();
        final int am = prefs.getInt("ambient", 1);
        final boolean hasKey = !prefs.getString("tmdbKey", "").trim().isEmpty();
        amb.add(new Row(Tr.t("Fondo según la app"), Tr.t("Al enfocar una app, el fondo cambia: color de su icono o fondos de películas (TMDB, con tu clave)"),
            () -> am == 0 ? Tr.t("desactivado") : am == 1 ? Tr.t("color del icono") : Tr.t("películas (TMDB)"),
            () -> { prefs.edit().putInt("ambient", (am + 1) % 3).apply(); if (ambient != null) ambient.clear(); optionsMenu(); }, false));
        amb.add(new Row(Tr.t("Clave de TMDB"), Tr.t("Gratis en themoviedb.org (uso personal). Solo se guarda en este equipo"),
            () -> hasKey ? Tr.t("✓ configurada") : Tr.t("sin configurar"), this::tmdbKeyDialog, false));
        amb.add(new Row(Tr.t("Importar clave desde archivo"), Tr.t("Lee tmdb.txt de la carpeta de Dockly (útil con USB)"), () -> "", this::importTmdbKey, false));
        amb.add(new Row(Tr.t("Borrar fondos guardados"), Tr.t("Libera el espacio de las imágenes descargadas"), () -> "",
            () -> { if (ambient != null) ambient.clearCache(); Toast.makeText(this, Tr.t("Fondos borrados"), Toast.LENGTH_SHORT).show(); }, false));
        amb.add(new Row(Tr.t("Acerca de TMDB"), Tr.t("Atribución y condiciones"), () -> "", this::tmdbAbout, false));
        addCat(Tr.t("Fondo por app"), amb);

        List<Row> home = new ArrayList<>();
        home.add(new Row(Tr.t("Vigilante de la app de inicio"), Tr.t("Reabre la app de inicio si se cierra"), () -> wd ? "ACTIVADO" : "desactivado",
            () -> { prefs.edit().putBoolean("watchdog", !wd).apply(); onUserInput(); }, false));
        home.add(new Row(Tr.t("Modo kiosco"), Tr.t("Bloquea el launcher tras 1 min sin uso (Atrás ×10 lo abre)"), () -> kk ? "ACTIVADO" : "desactivado", () -> {
            if (!kk && autoPkg() == null) {
                Toast.makeText(this, Tr.t("Primero marca una app con «Abrir al iniciar el sistema»"), Toast.LENGTH_LONG).show();
            } else {
                prefs.edit().putBoolean("kiosk", !kk).apply();
                unlocked = true;
                onUserInput();
                if (!kk) Toast.makeText(this, Tr.t("Kiosco activo. Se bloqueará tras 1 min sin uso. Para abrir el menú: Atrás ×10"), Toast.LENGTH_LONG).show();
            }
        }, false));
        if (BuildConfig.HOME_CAPTURE) {
            final boolean cap = prefs.getBoolean("captureHome", false) && homeServiceEnabled();
            home.add(new Row(Tr.t("Mantener Dockly como inicio"), Tr.t("Accesibilidad: vuelve a Dockly si el launcher original toma el control"), () -> cap ? "ACTIVADO" : "desactivado",
                () -> toggleHomeCapture(cap), false));
            home.add(new Row(Tr.t("Diagnóstico de accesibilidad"), Tr.t("Últimos eventos del servicio"), () -> "", () -> {
                String lg = prefs.getString("homeLog", "");
                new AlertDialog.Builder(this).setTitle(Tr.t("Diagnóstico"))
                    .setMessage(Tr.t("Servicio activo: ") + (homeServiceEnabled() ? Tr.t("sí") : "no") + Tr.t("\nOpción: ") + (prefs.getBoolean("captureHome", false) ? "activada" : "desactivada")
                        + Tr.t("\n\nÚltimos eventos:\n") + (lg.isEmpty() ? Tr.t("(ninguno todavía: pulsa Inicio y vuelve aquí)") : lg))
                    .setPositiveButton(Tr.t("Cerrar"), null).show();
            }, false));
        }
        addCat(Tr.t("Inicio y kiosco"), home);

        List<Row> apps = new ArrayList<>();
        final int nh = prefs.getStringSet("hidden", Collections.<String>emptySet()).size();
        if (nh > 0) apps.add(new Row(Tr.t("Mostrar apps ocultas"), Tr.t("Vuelve a mostrar las apps que ocultaste"), () -> nh + Tr.t(" ocultas"),
            () -> { prefs.edit().remove("hidden").apply(); buildSystem(); buildApps(); }, false));
        addCat("Apps", apps);

        List<Row> lib = new ArrayList<>();
        final boolean lt = prefs.getBoolean("libTile", true);
        lib.add(new Row(Tr.t("Acceso en la pantalla de inicio"), Tr.t("Muestra el icono de Biblioteca junto a tus apps"), () -> lt ? "ACTIVADO" : "desactivado",
            () -> { prefs.edit().putBoolean("libTile", !lt).apply(); buildSystem(); }, false));
        lib.add(new Row(Tr.t("ID de la hoja"), Tr.t("Cambia la hoja de Google Sheets del catálogo"), () -> {
            String u = prefs.getString("catalogUrl", "").trim();
            return u.isEmpty() ? Tr.t("sin configurar") : (u.length() > 14 ? u.substring(0, 12) + "…" : u);
        }, () -> catalogUrlDialog(false), false));
        lib.add(new Row(Tr.t("Importar ID desde archivo"), Tr.t("Lee un archivo .idsx (por ejemplo desde una USB) y configura la hoja"), () -> "", () -> IdFile.pick(this), false));
        addCat(Tr.t("Biblioteca"), lib);

        List<Row> gm = new ArrayList<>();
        gm.add(new Row(Tr.t("Abrir juegos"), Tr.t("Tus copias, emuladores y carátulas"), () -> "", () -> start(new Intent(this, GamesActivity.class)), true));
        final boolean gt = prefs.getBoolean("gamesTile", true), aa = prefs.getBoolean("autoArt", true);
        gm.add(new Row(Tr.t("Acceso en la pantalla de inicio"), Tr.t("Muestra el icono de Juegos junto a tus apps"), () -> gt ? "ACTIVADO" : "desactivado",
            () -> { prefs.edit().putBoolean("gamesTile", !gt).apply(); buildSystem(); }, false));
        gm.add(new Row(Tr.t("Buscar carátulas automáticamente"), Tr.t("Descarga portadas públicas (libretro) por el nombre del archivo"), () -> aa ? "ACTIVADO" : "desactivado",
            () -> prefs.edit().putBoolean("autoArt", !aa).apply(), false));
        addCat(Tr.t("Juegos"), gm);

        List<Row> vd = new ArrayList<>();
        vd.add(new Row(Tr.t("Abrir video"), Tr.t("Videos sueltos: tu pestaña «Videos» y los que añadas"), () -> "", () -> start(new Intent(this, VideoActivity.class)), true));
        final boolean vt = prefs.getBoolean("videoTile", true);
        vd.add(new Row(Tr.t("Acceso en la pantalla de inicio"), Tr.t("Muestra el icono de Video junto a tus apps"), () -> vt ? "ACTIVADO" : "desactivado",
            () -> { prefs.edit().putBoolean("videoTile", !vt).apply(); buildSystem(); }, false));
        final boolean dd = prefs.getBoolean("dedupe", true);
        vd.add(new Row(Tr.t("Quitar enlaces repetidos"), Tr.t("Filtro global en Video y TV: un mismo enlace solo aparece una vez"), () -> dd ? "ACTIVADO" : "desactivado",
            () -> prefs.edit().putBoolean("dedupe", !dd).apply(), false));
        final boolean vl = prefs.getBoolean("validate", false);
        vd.add(new Row(Tr.t("Validar enlaces al cargar"), Tr.t("Quita los enlaces caídos. Recuerda el resultado 24 h para no repetir. El botón «Validar» vuelve a comprobar todo"), () -> vl ? "ACTIVADO" : "desactivado",
            () -> prefs.edit().putBoolean("validate", !vl).apply(), false));
        addCat(Tr.t("Video"), vd);

        List<Row> tvr = new ArrayList<>();
        tvr.add(new Row(Tr.t("Abrir TV"), Tr.t("Listas de canales M3U/M3U8, favoritos y zapping"), () -> "", () -> start(new Intent(this, VideoActivity.class).putExtra("tv", true)), true));
        final boolean tt = prefs.getBoolean("tvTile", true);
        tvr.add(new Row(Tr.t("Acceso en la pantalla de inicio"), Tr.t("Muestra el icono de TV junto a tus apps"), () -> tt ? "ACTIVADO" : "desactivado",
            () -> { prefs.edit().putBoolean("tvTile", !tt).apply(); buildSystem(); }, false));
        tvr.add(new Row(Tr.t("Quitar enlaces repetidos"), Tr.t("Filtro global: un mismo enlace solo aparece una vez"), () -> dd ? "ACTIVADO" : "desactivado",
            () -> prefs.edit().putBoolean("dedupe", !dd).apply(), false));
        tvr.add(new Row(Tr.t("Validar enlaces al cargar"), Tr.t("Quita los enlaces caídos. Recuerda el resultado 24 h para no repetir. El botón «Validar» vuelve a comprobar todo"), () -> vl ? "ACTIVADO" : "desactivado",
            () -> prefs.edit().putBoolean("validate", !vl).apply(), false));
        addCat("TV", tvr);

        List<Row> net = new ArrayList<>();
        net.add(new Row(Tr.t("Información de red"), Tr.t("Conexión, IP y estado"), () -> "", this::networkInfo, false));
        addCat(Tr.t("Red"), net);

        List<Row> upd = new ArrayList<>();
        if (BuildConfig.SELF_UPDATE) upd.add(new Row(Tr.t("Buscar actualización"), Tr.t("Instalada: ") + BuildConfig.VERSION_NAME, () -> "",
            () -> start(new Intent(this, UpdateActivity.class)), true));
        addCat(Tr.t("Actualizaciones"), upd);
    }

    void optionsMenu() {
        if (panelDlg != null && panelDlg.isShowing()) { refreshPanel(-1); return; }
        panelDlg = new android.app.Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen);
        FrameLayout root = new FrameLayout(this);
        root.setBackground(makeBackdrop());
        panelRoot = root;

        TextView title = text(Tr.t("Opciones"), 28, Color.WHITE, true);
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        tp.setMargins(dp(48), dp(26), 0, 0);
        root.addView(title, tp);
        panelTitle = title;
        TextView ver = text("Dockly " + BuildConfig.VERSION_NAME, 13, 0x99FFFFFF, false);
        FrameLayout.LayoutParams vp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        vp.setMargins(0, dp(38), dp(48), 0);
        root.addView(ver, vp);
        panelVer = ver;

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(-1, -1);
        bp.setMargins(dp(48), dp(84), dp(48), dp(36));
        root.addView(body, bp);
        panelBody = body;
        panelHint = text(Tr.t("Mantén OK sobre un tema para verlo a pantalla completa"), 13, 0xAAFFFFFF, false);
        FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        hp.setMargins(0, 0, 0, dp(10));
        root.addView(panelHint, hp);
        panelFullHint = text(Tr.t("Pulsa cualquier botón para volver"), 16, 0xCCFFFFFF, true);
        panelFullHint.setVisibility(View.GONE);
        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        fp.setMargins(0, 0, 0, dp(28));
        root.addView(panelFullHint, fp);

        panelCats = new LinearLayout(this);
        panelCats.setOrientation(LinearLayout.VERTICAL);
        panelCats.setPadding(dp(12), dp(12), dp(12), dp(12));
        ScrollView cs = new ScrollView(this);
        cs.setVerticalScrollBarEnabled(false);
        cs.addView(panelCats, new ScrollView.LayoutParams(-1, -2));
        cs.setBackground(new Glass(dp(26), dp(1.2f), 0x2AB4D2FF, 0x0C9BBCFF, false));
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(dp(250), -2);
        body.addView(cs, cl);

        ScrollView sc = new ScrollView(this);
        sc.setFillViewport(false);
        panelItems = new LinearLayout(this);
        panelItems.setOrientation(LinearLayout.VERTICAL);
        panelItems.setPadding(dp(12), dp(12), dp(12), dp(12));
        sc.addView(panelItems, new ScrollView.LayoutParams(-1, -2));
        sc.setBackground(new Glass(dp(26), dp(1.2f), 0x2AB4D2FF, 0x0C9BBCFF, false));
        LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(0, -1, 1f);
        il.setMargins(dp(18), 0, 0, 0);
        body.addView(sc, il);

        panelDlg.setContentView(root);
        panelDlg.setOnKeyListener((d, code, ev) -> {
            if (!fullPreview) return false;
            if (ev.getAction() == android.view.KeyEvent.ACTION_DOWN && ev.getRepeatCount() == 0 && android.os.SystemClock.uptimeMillis() - fullSince > 400) exitFullPreview();
            return true;                                   // mientras dura la vista completa, ninguna tecla llega al panel
        });
        panelDlg.setOnDismissListener(d -> { h.removeCallbacks(endFull); fullPreview = false; panelDlg = null; panelRoot = null; panelCats = null; panelItems = null; });
        pcSel = 0;
        refreshPanel(-1);
        panelDlg.show();
        if (panelDlg.getWindow() != null) panelDlg.getWindow().setLayout(-1, -1);
        if (panelCats.getChildCount() > 0) panelCats.getChildAt(0).requestFocus();
    }

    boolean panelRebuilding;      // mientras se reconstruye el panel, el foco que salta a la primera categoría no debe cambiar de categoría

    void refreshPanel(int rowIdx) {
        if (panelCats == null) return;
        panelRebuilding = true;
        try { refreshPanelInner(rowIdx); } finally { panelRebuilding = false; }
    }

    void refreshPanelInner(int rowIdx) {
        buildCats();
        if (pcSel >= pcNames.size()) pcSel = 0;
        panelCats.removeAllViews();
        for (int i = 0; i < pcNames.size(); i++) {
            final int ci = i;
            TextView tv = text(pcNames.get(i), 18, Color.WHITE, true);
            tv.setPadding(dp(18), dp(12), dp(18), dp(12));
            tv.setFocusable(true); tv.setClickable(true); Pointer.hover(tv);
            tv.setBackground(i == pcSel ? new Glass(dp(14), dp(1f), 0x22FFFFFF, 0x10FFFFFF, false) : null);
            tv.setDefaultFocusHighlightEnabled(false);
            tv.setOnFocusChangeListener((v, f) -> {
                if (f) v.requestRectangleOnScreen(new android.graphics.Rect(0, 0, v.getWidth(), v.getHeight()), false);
                if (f && panelRebuilding) v.setBackground(new Glass(dp(14), dp(2.5f), 0x30FFFFFF, 0x18FFFFFF, true));
                else if (f) { restoreBackdrop(); pcSel = ci; styleCats(); fillItems(); v.setBackground(new Glass(dp(14), dp(2.5f), 0x30FFFFFF, 0x18FFFFFF, true)); }
                else v.setBackground(ci == pcSel ? new Glass(dp(14), dp(1f), 0x22FFFFFF, 0x10FFFFFF, false) : null);
            });
            tv.setOnClickListener(v -> {
                if (pcSel != ci) { restoreBackdrop(); pcSel = ci; styleCats(); fillItems(); }   // con mouse el clic también elige la categoría
                if (panelItems.getChildCount() > 0) panelItems.getChildAt(0).requestFocus();
            });
            tv.setOnKeyListener((v, code, ev) -> navPanel(panelCats, v, code, ev, true));
            panelCats.addView(tv, new LinearLayout.LayoutParams(-1, -2));
        }
        fillItems();
        if (rowIdx >= 0 && rowIdx < panelItems.getChildCount()) panelItems.getChildAt(rowIdx).requestFocus();
        else if (rowIdx < 0 && pcSel < panelCats.getChildCount()) panelCats.getChildAt(pcSel).requestFocus();
    }

    /** Menú de opciones: dos columnas independientes, cada una da la vuelta; izquierda/derecha cambian de columna. */
    boolean navPanel(LinearLayout col, View v, int code, android.view.KeyEvent ev, boolean cats) {
        if (ev.getAction() != android.view.KeyEvent.ACTION_DOWN || fullPreview) return false;
        int n = col.getChildCount(), i = col.indexOfChild(v);
        if (n == 0 || i < 0) return false;
        if (code == android.view.KeyEvent.KEYCODE_DPAD_DOWN) { col.getChildAt((i + 1) % n).requestFocus(); return true; }
        if (code == android.view.KeyEvent.KEYCODE_DPAD_UP) { col.getChildAt((i - 1 + n) % n).requestFocus(); return true; }
        if (cats) {
            if (code == android.view.KeyEvent.KEYCODE_DPAD_LEFT) return true;
            if (code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) { if (panelItems.getChildCount() > 0) panelItems.getChildAt(0).requestFocus(); return true; }
        } else {
            if (code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) return true;
            if (code == android.view.KeyEvent.KEYCODE_DPAD_LEFT) {
                if (pcSel >= 0 && pcSel < panelCats.getChildCount()) panelCats.getChildAt(pcSel).requestFocus();
                return true;
            }
        }
        return false;
    }

    void styleCats() {
        for (int i = 0; i < panelCats.getChildCount(); i++) {
            View v = panelCats.getChildAt(i);
            if (!v.hasFocus()) v.setBackground(i == pcSel ? new Glass(dp(14), dp(1f), 0x22FFFFFF, 0x10FFFFFF, false) : null);
        }
    }

    void fillItems() {
        if (panelItems == null) return;
        if (panelHint != null && !fullPreview) panelHint.setVisibility(pcSel < pcNames.size() && Tr.t("Apariencia").equals(pcNames.get(pcSel)) ? View.VISIBLE : View.GONE);
        panelItems.removeAllViews();
        if (pcSel < 0 || pcSel >= pcRows.size()) return;
        final List<Row> rows = pcRows.get(pcSel);
        for (int i = 0; i < rows.size(); i++) {
            final Row r = rows.get(i); final int idx = i;
            final LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(18), dp(12), dp(18), dp(12));
            LinearLayout left = new LinearLayout(this);
            left.setOrientation(LinearLayout.VERTICAL);
            left.addView(text(r.label, 18, Color.WHITE, true));
            if (r.desc != null && !r.desc.isEmpty()) {
                TextView d2 = text(r.desc, 13, 0xAAFFFFFF, false);
                left.addView(d2);
            }
            row.addView(left, new LinearLayout.LayoutParams(0, -2, 1f));
            String val = r.value.get();
            if (val != null && !val.isEmpty()) {
                TextView vt = text(val, 16, ("ACTIVADO".equals(val) || val.startsWith("✓")) ? 0xFF30D158 : 0xFFB8C4D9, true);
                vt.setPadding(dp(16), 0, 0, 0);
                row.addView(vt);
            }
            row.setFocusable(true); row.setClickable(true); Pointer.hover(row);
            row.setDefaultFocusHighlightEnabled(false);
            row.setOnFocusChangeListener((v, f) -> {
                if (f) v.requestRectangleOnScreen(new android.graphics.Rect(0, -dp(24), v.getWidth(), v.getHeight() + dp(24)), false);
                v.setBackground(f ? new Glass(dp(14), dp(2.5f), 0x30FFFFFF, 0x18FFFFFF, true) : null);
                if (f) { if (r.onFocus != null) r.onFocus.run(); else restoreBackdrop(); }
            });
            row.setOnClickListener(v -> {
                if (r.closes && panelDlg != null) panelDlg.dismiss();
                r.act.run();
                if (!r.closes) refreshPanel(idx);
            });
            row.setOnKeyListener((v, code, ev) -> navPanel(panelItems, v, code, ev, false));
            if (r.onFocus != null) row.setOnLongClickListener(v -> { enterFullPreview(); return true; });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.setMargins(0, dp(2), 0, dp(2));
            panelItems.addView(row, lp);
        }
    }

    void catalogUrlDialog(final boolean thenOpen) {
        final EditText et = new EditText(this);
        et.setSingleLine(true); et.setText(prefs.getString("catalogUrl", ""));
        et.setHint(Tr.t("ID de la hoja (o su enlace). «demo» = ejemplo"));
        new AlertDialog.Builder(this).setTitle(Tr.t("ID de Google Sheet del catálogo")).setView(et)
                .setPositiveButton(Tr.t("Guardar"), (dlg, w) -> {
                    String v = et.getText().toString().trim();
                    prefs.edit().putString("catalogUrl", v).apply();
                    if (thenOpen && !v.isEmpty()) start(new Intent(this, StoreActivity.class)); else optionsMenu();
                })
                .setNegativeButton(Tr.t("Cancelar"), null).show();
    }

    // ---------- red ----------
    void refreshNet() {
        int col = 0xFFE5484D;                       // rojo: sin red
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            Network n = cm.getActiveNetwork();
            NetworkCapabilities nc = n == null ? null : cm.getNetworkCapabilities(n);
            if (nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
                col = nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ? 0xFF30D158 : 0xFFFFB020;   // verde / ámbar
        } catch (Exception ignored) { }
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL); g.setColor(col); g.setStroke(dp(1), 0xAA000000);
        if (netDot != null) netDot.setBackground(g);
    }

    void networkInfo() {
        String tipo = Tr.t("Sin conexión"), ip = "-", estado = Tr.t("Sin red");
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            Network n = cm.getActiveNetwork();
            if (n != null) {
                NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc != null) {
                    if (nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) tipo = "Wi-Fi";
                    else if (nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) tipo = "Ethernet";
                    else if (nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) tipo = Tr.t("Datos móviles");
                    else tipo = Tr.t("Otra");
                    estado = nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ? Tr.t("Con internet")
                            : nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ? Tr.t("Conectada, sin internet verificado") : Tr.t("Sin internet");
                }
                LinkProperties lp = cm.getLinkProperties(n);
                if (lp != null) for (LinkAddress la : lp.getLinkAddresses())
                    if (la.getAddress() instanceof java.net.Inet4Address && !la.getAddress().isLoopbackAddress()) { ip = la.getAddress().getHostAddress(); break; }
            }
        } catch (Exception ignored) { }
        new AlertDialog.Builder(this).setTitle(Tr.t("Información de red"))
                .setMessage(Tr.t("Conexión: ") + tipo + Tr.t("\nEstado: ") + estado + "\nIP: " + ip)
                .setPositiveButton(Tr.t("Cerrar"), null).show();
    }

    // ---------- vigilante y kiosco ----------
    String autoPkg() {
        String pkg = prefs.getString("auto", null);
        if (pkg == null) return null;
        PackageManager pm = getPackageManager();
        return (pm.getLaunchIntentForPackage(pkg) != null || pm.getLeanbackLaunchIntentForPackage(pkg) != null) ? pkg : null;
    }

    boolean kioskLocked() { return prefs.getBoolean("kiosk", false) && autoPkg() != null && !unlocked; }

    void applyKiosk() {
        boolean locked = kioskLocked();
        kioskView.setVisibility(locked ? View.VISIBLE : View.GONE);
        int vis = locked ? View.INVISIBLE : View.VISIBLE;
        sv.setVisibility(vis); topBar.setVisibility(vis); notice.setVisibility(vis);
    }

    void arm(long ms) {
        disarm();
        final String pkg = autoPkg();
        if (pkg == null) return;
        relaunch = () -> { relaunch = null; notice.setText(""); unlocked = false; launch(pkg, false); };
        h.postDelayed(relaunch, ms);
    }

    void disarm() { if (relaunch != null) { h.removeCallbacks(relaunch); relaunch = null; } }

    void scheduleAuto() {
        final String pkg = autoPkg();
        if (pkg == null) return;
        String name = pkg;
        try { name = getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(pkg, 0)).toString(); }
        catch (Exception ignored) { }
        if (!kioskLocked()) notice.setText(Tr.t("Abriendo ") + name + Tr.t(" en unos segundos… pulsa cualquier botón para cancelar"));
        arm(kioskLocked() ? HOLD_KIOSK_MS : AUTO_DELAY_MS);
    }

    /** Cualquier tecla o toque: cancela la cuenta atrás y reinicia el temporizador de inactividad. */
    void onUserInput() {
        if (autoPkg() == null) { disarm(); return; }
        if (kioskLocked()) { arm(HOLD_KIOSK_MS); return; }          // da tiempo a completar Atrás ×10
        notice.setText("");
        if (prefs.getBoolean("watchdog", true) || prefs.getBoolean("kiosk", false)) arm(IDLE_MS);
        else disarm();
    }

    @Override public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        if (e.getAction() == android.view.KeyEvent.ACTION_DOWN) onUserInput();
        return super.dispatchKeyEvent(e);
    }
    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_DOWN) onUserInput();
        return super.dispatchTouchEvent(e);
    }
    /** Mouse / air mouse: mover el puntero o girar la rueda también cancela la cuenta atrás. */
    @Override public boolean dispatchGenericMotionEvent(MotionEvent e) {
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_HOVER_MOVE || a == MotionEvent.ACTION_SCROLL) onUserInput();
        return super.dispatchGenericMotionEvent(e);
    }

    private android.content.BroadcastReceiver usbRx;

    @Override protected void onStart() {
        super.onStart();
        if (usbRx == null) {
            usbRx = new android.content.BroadcastReceiver() {
                @Override public void onReceive(android.content.Context c, Intent i) { IdFile.onMounted(MainActivity.this, prefs); }
            };
            IntentFilter f = new IntentFilter(Intent.ACTION_MEDIA_MOUNTED);
            f.addDataScheme("file");
            try { registerReceiver(usbRx, f); } catch (Exception e) { usbRx = null; }
        }
    }

    @Override protected void onStop() {
        if (usbRx != null) { try { unregisterReceiver(usbRx); } catch (Exception ignored) { } usbRx = null; }
        super.onStop();
    }

    @Override protected void onResume() {
        super.onResume();
        if (panelDlg != null && panelDlg.isShowing()) refreshPanel(-1);
        hideBars();
        List<ResolveInfo> now = queryApps();
        StringBuilder sg = new StringBuilder();
        for (ResolveInfo r0 : now) sg.append(r0.activityInfo.packageName).append('|');
        if (lastCount != now.size() || !sg.toString().equals(lastOrder)) buildApps();
        h.removeCallbacks(netPoll); netPoll.run();
        applyKiosk();
        if (relaunch == null && !askingDefault && autoPkg() != null) {
            if (kioskLocked()) arm(HOLD_KIOSK_MS);
            else if (prefs.getBoolean("watchdog", true) || prefs.getBoolean("kiosk", false)) arm(RESUME_MS);
        }
    }

    @Override protected void onPause() {
        super.onPause();
        disarm();                          // mientras otra app está al frente no hay vigilancia
        h.removeCallbacks(netPoll);
    }

    void handleBack() {
        long t = android.os.SystemClock.uptimeMillis();
        if (t - lastBack > KIOSK_WINDOW_MS) backTaps = 0;
        lastBack = t; backTaps++;
        if (kioskLocked() && backTaps >= KIOSK_TAPS) {
            backTaps = 0; unlocked = true;
            applyKiosk(); arm(IDLE_MS);
            Toast.makeText(this, Tr.t("Menú abierto"), Toast.LENGTH_SHORT).show();
        }
        /* es el inicio: Atrás no sale */
    }

    @SuppressWarnings("deprecation") @android.annotation.SuppressLint("GestureBackNavigation")
    @Override public void onBackPressed() { handleBack(); }

    private void registerBackCallback() {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::handleBack);
        }
    }
}
