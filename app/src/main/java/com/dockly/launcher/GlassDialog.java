package com.dockly.launcher;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Diálogo de cristal (mismo estilo que el menú de Inicio) para avisos y descargas: título, mensaje, barra de progreso y botones. */
final class GlassDialog {
    private final Activity a;
    private final Dialog d;
    private final float den;
    private final FrameLayout root;
    private final LinearLayout box, buttons;
    private final TextView msg;
    private FrameLayout track;
    private View fill;

    GlassDialog(Activity act, String title) {
        a = act;
        den = a.getResources().getDisplayMetrics().density;
        d = new Dialog(a, android.R.style.Theme_Translucent_NoTitleBar);
        d.setCanceledOnTouchOutside(false);
        root = new FrameLayout(a);
        box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(26), dp(22), dp(26), dp(20));
        box.setBackground(new MainActivity.Glass(dp(26), dp(1.4f), 0xE6203048, 0xE60C1424, false));
        TextView t = text(title, 22, Color.WHITE, true);
        t.setPadding(0, 0, 0, dp(10));
        box.addView(t);
        msg = text("", 17, 0xCCFFFFFF, false);
        msg.setVisibility(View.GONE);
        box.addView(msg);
        buttons = new LinearLayout(a);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.END);
        buttons.setPadding(0, dp(16), 0, 0);
        root.addView(box, new FrameLayout.LayoutParams(dp(460), -2, Gravity.CENTER));
        d.setContentView(root);
        if (d.getWindow() != null) {
            d.getWindow().setBackgroundDrawable(new ColorDrawable(0x99000000));
            d.getWindow().setLayout(-1, -1);
        }
    }

    int dp(int v) { return Math.round(v * den); }
    float dp(float v) { return v * den; }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(a);
        t.setText(s); t.setTextSize(sp); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    GlassDialog message(String m) { msg.setText(m); msg.setVisibility(View.VISIBLE); return this; }

    /** Actualiza el texto (puede llamarse mientras el diálogo está abierto, desde el hilo de la interfaz). */
    void setMessage(String m) { message(m); }

    /** true: se cierra con Atrás o al tocar fuera. false: solo con sus botones. */
    GlassDialog cancelable(boolean c) {
        d.setCancelable(c);
        d.setCanceledOnTouchOutside(c);
        root.setOnClickListener(c ? v -> d.dismiss() : null);
        return this;
    }

    /** Añade una barra de progreso bajo el mensaje. */
    GlassDialog progress() {
        track = new FrameLayout(a);
        GradientDrawable tb = new GradientDrawable(); tb.setCornerRadius(dp(4)); tb.setColor(0x33FFFFFF);
        track.setBackground(tb);
        fill = new View(a);
        GradientDrawable fb = new GradientDrawable(); fb.setCornerRadius(dp(4)); fb.setColor(0xFF8AB4FF);
        fill.setBackground(fb);
        track.addView(fill, new FrameLayout.LayoutParams(0, -1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(6));
        lp.topMargin = dp(16);
        box.addView(track, lp);
        return this;
    }

    /** 0-100 rellena la barra; negativo = tamaño desconocido (barra tenue completa). */
    void setPercent(int pct) {
        if (track == null) return;
        int w = track.getWidth();
        if (w == 0) return;
        fill.setAlpha(pct < 0 ? 0.35f : 1f);
        fill.getLayoutParams().width = pct < 0 ? w : w * Math.min(100, pct) / 100;
        fill.requestLayout();
    }

    /** Botón de cristal. Al pulsarlo se cierra el diálogo y se ejecuta la acción (puede ser null). */
    GlassDialog button(String label, Runnable action) {
        final TextView b = text(label, 17, Color.WHITE, true);
        b.setPadding(dp(15), dp(11), dp(15), dp(11));
        b.setGravity(Gravity.CENTER);
        b.setFocusable(true); b.setClickable(true); Pointer.hover(b); b.setDefaultFocusHighlightEnabled(false);
        b.setBackground(new MainActivity.Glass(dp(14), dp(1.2f), 0x22FFFFFF, 0x10FFFFFF, false));
        b.setDefaultFocusHighlightEnabled(false);
        b.setOnFocusChangeListener((v, f) -> v.setBackground(f
                ? new MainActivity.Glass(dp(14), dp(2.5f), 0x30FFFFFF, 0x18FFFFFF, true)
                : new MainActivity.Glass(dp(14), dp(1.2f), 0x22FFFFFF, 0x10FFFFFF, false)));
        b.setOnClickListener(v -> { d.dismiss(); if (action != null) action.run(); });
        b.setOnKeyListener((v, code, ev) -> {
            if (ev.getAction() != KeyEvent.ACTION_DOWN) return false;
            int n = buttons.getChildCount(), i = buttons.indexOfChild(v);
            if (code == KeyEvent.KEYCODE_DPAD_LEFT) { buttons.getChildAt((i - 1 + n) % n).requestFocus(); return true; }
            if (code == KeyEvent.KEYCODE_DPAD_RIGHT) { buttons.getChildAt((i + 1) % n).requestFocus(); return true; }
            return code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN;   // el cursor no sale del diálogo
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        if (buttons.getChildCount() > 0) lp.leftMargin = dp(10);
        buttons.addView(b, lp);
        return this;
    }

    private LinearLayout options;
    GlassDialog option(String label,Runnable action) {
        if(options==null){
            android.widget.ScrollView scroll=new android.widget.ScrollView(a);
            options=new LinearLayout(a);
            options.setOrientation(LinearLayout.VERTICAL);
            scroll.addView(options);
            box.addView(scroll,new LinearLayout.LayoutParams(-1,dp(218)));
        }
        TextView v=text(label,17,Color.WHITE,true);
        v.setPadding(dp(14),dp(10),dp(14),dp(10));
        v.setFocusable(true);v.setClickable(true);Pointer.hover(v);v.setDefaultFocusHighlightEnabled(false);
        v.setOnFocusChangeListener((view,on)->view.setBackground(on?
            new MainActivity.Glass(dp(14),dp(2.5f),0x40FFFFFF,0x22FFFFFF,true):null));
        v.setOnClickListener(view->{d.dismiss();action.run();});
        options.addView(v,new LinearLayout.LayoutParams(-1,-2));
        return this;
    }

    void show() {
        if (buttons.getChildCount() > 0) box.addView(buttons, new LinearLayout.LayoutParams(-1, -2));
        d.show();
        if(options!=null)options.getChildAt(0).requestFocus();
        if (buttons.getChildCount() > 0) buttons.getChildAt(0).requestFocus();
    }

    void dismiss() { try { d.dismiss(); } catch (Exception ignored) { } }
    boolean isShowing() { return d.isShowing(); }
}
