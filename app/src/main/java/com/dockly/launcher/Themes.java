package com.dockly.launcher;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/** Temas de fondo: degradado + destellos de color (para que el cristal tenga qué reflejar), o imagen propia. */
final class Themes {
    static final class Theme {
        final String id, name; final int[] grad; final float[][] glows; final int[] glowCols;
        Theme(String id, String name, int[] grad, float[][] glows, int[] glowCols) {
            this.id = id; this.name = name; this.grad = grad; this.glows = glows; this.glowCols = glowCols;
        }
    }

    // glows: {x, y, radio} relativos al ancho
    static final Theme[] ALL = {
        new Theme("midnight", Tr.t("Medianoche (por defecto)"), new int[]{0xFF070A14, 0xFF0B1B33, 0xFF04070D},
            new float[][]{{0.20f, 0.30f, 0.45f}, {0.85f, 0.40f, 0.40f}, {0.55f, 0.55f, 0.40f}},
            new int[]{0x553BA0C8, 0x44285AC8, 0x33C86A28}),
        new Theme("graphite", Tr.t("Grafito"), new int[]{0xFF0A0A0A, 0xFF171717, 0xFF050505},
            new float[][]{{0.30f, 0.30f, 0.50f}, {0.80f, 0.60f, 0.40f}},
            new int[]{0x20FFFFFF, 0x14FFFFFF}),
        new Theme("black", Tr.t("Negro puro"), new int[]{0xFF000000, 0xFF000000, 0xFF000000},
            new float[][]{}, new int[]{}),
    };

    static final String IMAGE = "image";

    /** Escenas animadas: id, nombre. */
    static final String[][] SCENES = {
        {"sunset", Tr.t("Atardecer (animado)")},
        {"aurora", Tr.t("Aurora boreal (animado)")},
        {"ocean_night", Tr.t("Océano: noche con luna (animado)")},
        {"ocean_beach", Tr.t("Océano: playa (animado)")},
    };

    static boolean isScene(String id) {
        for (String[] sc : SCENES) if (sc[0].equals(id)) return true;
        return false;
    }


    static Theme byId(String id) {
        for (Theme t : ALL) if (t.id.equals(id)) return t;
        return ALL[0];
    }

    /** Fondo según el tema guardado (lo usan el inicio y la Biblioteca). */
    static Drawable make(java.io.File filesDir, android.content.SharedPreferences prefs, Bitmap cached) {
        return make(filesDir, prefs, cached, null);
    }

    /** Igual, pero con un tema concreto (vista previa sin guardarlo). */
    static Drawable make(java.io.File filesDir, android.content.SharedPreferences prefs, Bitmap cached, String forceId) {
        Drawable d = build(filesDir, prefs, cached, forceId);
        MainActivity.Glass.capture(d);   // el cristal toma prestado un reflejo difuminado de este fondo
        return d;
    }

    private static Drawable build(java.io.File filesDir, android.content.SharedPreferences prefs, Bitmap cached, String forceId) {
        String id = forceId != null ? forceId : prefs.getString("theme", "midnight");
        if ("ocean".equals(id)) id = "ocean_night";
        if (isScene(id)) return new Scene(id, prefs.getBoolean("anim", true), prefs.getInt("blur", 1));
        if (IMAGE.equals(id)) {
            Bitmap bm = cached;
            if (bm == null) {
                java.io.File f = new java.io.File(filesDir, "wallpaper.jpg");
                if (f.exists()) bm = android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath());
            }
            if (bm != null) return new Backdrop(ALL[0], bm);
        }
        return new Backdrop(byId(id), null);
    }

    static final class Backdrop extends Drawable {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Theme t; final Bitmap bmp;
        Backdrop(Theme t, Bitmap bmp) { this.t = t; this.bmp = bmp; }

        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            float w = b.width(), h = b.height();
            if (bmp != null) {
                // imagen recortada al centro (cubre toda la pantalla) + velo oscuro para que se lea el texto
                float s = Math.max(w / bmp.getWidth(), h / bmp.getHeight());
                int sw = Math.round(w / s), sh = Math.round(h / s);
                int sx = (bmp.getWidth() - sw) / 2, sy = (bmp.getHeight() - sh) / 2;
                c.drawBitmap(bmp, new Rect(sx, sy, sx + sw, sy + sh), b, p);
                p.setShader(new LinearGradient(0, 0, 0, h, new int[]{0x66000000, 0x33000000, 0xAA000000}, null, Shader.TileMode.CLAMP));
                c.drawRect(b, p);
                p.setShader(null);
                return;
            }
            p.setShader(new LinearGradient(0, 0, w, h, t.grad, null, Shader.TileMode.CLAMP));
            c.drawRect(b, p);
            for (int i = 0; i < t.glows.length; i++) {
                float x = w * t.glows[i][0], y = h * t.glows[i][1], r = w * t.glows[i][2];
                int col = t.glowCols[i];
                p.setShader(new RadialGradient(x, y, r, col, col & 0x00FFFFFF, Shader.TileMode.CLAMP));
                c.drawCircle(x, y, r, p);
            }
            p.setShader(null);
        }
        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(ColorFilter f) { }
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }

    /** Escena animada ligera. Dibuja con pocos elementos y limita los fotogramas; baja sola si el equipo va lento. */
    static final class Scene extends Drawable {
        final String id; final boolean animate;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path path = new Path();
        final long t0 = android.os.SystemClock.uptimeMillis();
        boolean running = true; float avgMs; int interval = 50;
        float cw, ch;
        Shader sky, scrim; Shader[] cur = new Shader[3];
        Bitmap sprite; float[][] bokeh = new float[0][]; int[] bokehCol = new int[0]; float[][] stars = new float[0][];
        android.graphics.PorterDuffColorFilter[] tint = new android.graphics.PorterDuffColorFilter[0];
        final android.graphics.RectF rf = new android.graphics.RectF();
        Shader sunGlow, sunCore, moonGlow;
        final Runnable tick = new Runnable() { @Override public void run() { invalidateSelf(); } };

        // difuminado: se dibuja a 1/div de tamaño y se amplía (suaviza y abarata el dibujo)
        final int div, dimTop, dimBot;
        Bitmap off; Canvas offC; final Paint bp = new Paint(Paint.FILTER_BITMAP_FLAG);

        Scene(String id, boolean animate, int blur) {
            this.id = id; this.animate = animate;
            int lv = Math.max(0, Math.min(2, blur));
            div = lv == 0 ? 3 : lv == 1 ? 5 : 8;
            dimTop = lv == 0 ? 0x30 : lv == 1 ? 0x40 : 0x55;
            dimBot = lv == 0 ? 0x55 : lv == 1 ? 0x66 : 0x80;
            p.setFilterBitmap(true);
            sprite = makeSprite();
        }

        static Bitmap makeSprite() {
            int n = 96;
            Bitmap b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
            q.setShader(new RadialGradient(n / 2f, n / 2f, n / 2f,
                new int[]{0x30FFFFFF, 0x40FFFFFF, 0xC0FFFFFF, 0x00FFFFFF}, new float[]{0f, 0.62f, 0.88f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(n / 2f, n / 2f, n / 2f, q);
            return b;
        }

        void ensure(float w, float h) {
            if (w == cw && h == ch) return;
            cw = w; ch = h;
            java.util.Random r = new java.util.Random(7);
            int nb, ns;
            int[] pal;
            switch (id) {
                case "sunset":
                    nb = 22; ns = 0; pal = new int[]{0xFFFFC46B, 0xFFFF8A9B, 0xFFFFE0A8, 0xFFD6609B};
                    sunGlow = new RadialGradient(w * 0.5f, h * 0.80f, w * 0.55f, 0x99FFD08A, 0x00FFD08A, Shader.TileMode.CLAMP);
                    sunCore = new RadialGradient(w * 0.5f, h * 0.80f, w * 0.16f, 0xCCFFE9B0, 0x00FFE9B0, Shader.TileMode.CLAMP);
                    sky = new LinearGradient(0, 0, 0, h, new int[]{0xFF1B1038, 0xFF5B1F5E, 0xFFC93F6B, 0xFFF0803D, 0xFFFFB866},
                        new float[]{0f, 0.30f, 0.58f, 0.82f, 1f}, Shader.TileMode.CLAMP);
                    break;
                case "aurora":
                    nb = 10; ns = 70; pal = new int[]{0xFF7CF0C8, 0xFF6AB8FF, 0xFFB49BFF};
                    sky = new LinearGradient(0, 0, 0, h, new int[]{0xFF02060F, 0xFF061529, 0xFF0A222E}, null, Shader.TileMode.CLAMP);
                    int[] ac = {0xFF3DDC97, 0xFF22D3EE, 0xFF8B5CF6};
                    for (int k = 0; k < 3; k++)
                        cur[k] = new LinearGradient(0, 0, 0, 1,
                            new int[]{0x00000000 | (ac[k] & 0xFFFFFF), 0xB0000000 | (ac[k] & 0xFFFFFF), 0x60000000 | (ac[k] & 0xFFFFFF), 0x00000000 | (ac[k] & 0xFFFFFF)},
                            new float[]{0f, 0.40f, 0.75f, 1f}, Shader.TileMode.CLAMP);
                    break;
                case "ocean_night":
                    nb = 8; ns = 50; pal = new int[]{0xFF9CC4FF, 0xFFBFD8FF, 0xFF6FA0E0};
                    moonGlow = new RadialGradient(w * 0.78f, h * 0.20f, w * 0.22f, 0x66BFD8FF, 0x00BFD8FF, Shader.TileMode.CLAMP);
                    sky = new LinearGradient(0, 0, 0, h, new int[]{0xFF040A1C, 0xFF0A1D3C, 0xFF123A5E, 0xFF0A2A4A, 0xFF03101F},
                        new float[]{0f, 0.30f, 0.55f, 0.56f, 1f}, Shader.TileMode.CLAMP);
                    break;
                default: // ocean_beach
                    nb = 26; ns = 0; pal = new int[]{0xFFFFFFFF, 0xFFE8FFFB, 0xFFBFF3F0};
                    sky = new LinearGradient(0, 0, 0, h, new int[]{0xFF0E86AE, 0xFF18A9C4, 0xFF3FD0D4, 0xFF8EE6DC},
                        new float[]{0f, 0.35f, 0.7f, 1f}, Shader.TileMode.CLAMP);
            }
            scrim = new LinearGradient(0, 0, 0, h, new int[]{dimTop << 24, 0x20000000, dimBot << 24}, null, Shader.TileMode.CLAMP);
            bokeh = new float[nb][6]; bokehCol = new int[nb]; tint = new android.graphics.PorterDuffColorFilter[nb];
            for (int i = 0; i < nb; i++) {
                bokeh[i][0] = r.nextFloat();                         // x
                bokeh[i][1] = r.nextFloat() * 1.2f;                  // y inicial
                bokeh[i][2] = 0.012f + r.nextFloat() * 0.05f;       // radio (fracción del ancho)
                bokeh[i][3] = 0.004f + r.nextFloat() * 0.010f;      // velocidad
                bokeh[i][4] = r.nextFloat() * 6.28f;                 // fase
                bokeh[i][5] = 0.25f + r.nextFloat() * 0.45f;        // opacidad
                bokehCol[i] = pal[r.nextInt(pal.length)];
                tint[i] = new android.graphics.PorterDuffColorFilter(bokehCol[i], android.graphics.PorterDuff.Mode.SRC_IN);
            }
            stars = new float[ns][3];
            for (int i = 0; i < ns; i++) { stars[i][0] = r.nextFloat(); stars[i][1] = r.nextFloat() * 0.5f; stars[i][2] = r.nextFloat() * 6.28f; }
        }

        void drawBokeh(Canvas c, float w, float h, float t, boolean rise) {
            for (int i = 0; i < bokeh.length; i++) {
                float[] k = bokeh[i];
                float y = rise ? 1.1f - ((k[1] + t * k[3]) % 1.2f) : k[1] % 1.0f;
                float x = k[0] + 0.02f * (float) Math.sin(t * 0.15f + k[4]);
                float rad = k[2] * w;
                float a = k[5] * (0.65f + 0.35f * (float) Math.sin(t * 0.5f + k[4]));
                p.setColorFilter(tint[i]);
                p.setAlpha((int) (255 * a));
                rf.set(x * w - rad, y * h - rad, x * w + rad, y * h + rad);
                c.drawBitmap(sprite, null, rf, p);
            }
            p.setColorFilter(null); p.setAlpha(255);
        }

        void drawStars(Canvas c, float w, float h, float t) {
            float s = w / 1280f;
            p.setShader(null); p.setColor(0xFFFFFFFF);
            for (float[] st : stars) {
                p.setAlpha((int) (70 + 150 * (0.5f + 0.5f * (float) Math.sin(t * 1.1f + st[2]))));
                c.drawCircle(st[0] * w, st[1] * h, (0.8f + (st[2] % 1f)) * s, p);
            }
            p.setAlpha(255);
        }

        void drawMoon(Canvas c, float w, float h, float t) {
            float s = w / 1280f, mx = w * 0.78f, my = h * 0.20f, hz = h * 0.555f;
            p.setShader(null); p.setStyle(Paint.Style.FILL);
            p.setColor(0xFFF4F1DE); c.drawCircle(mx, my, w * 0.038f, p);
            p.setColor(0x22000000); c.drawCircle(mx - w * 0.012f, my - w * 0.004f, w * 0.008f, p);
            for (int i = 0; i < 14; i++) {                              // reflejo de la luna temblando
                float yy = hz + (i + 0.5f) * h * 0.030f;
                float ww = (w * 0.05f) * (1f - i / 16f) * (0.7f + 0.3f * (float) Math.sin(t * 1.3f + i * 0.9f));
                float off2 = (float) Math.sin(t * 0.8f + i) * w * 0.006f;
                p.setColor(((int) (130 * (1f - i / 15f)) << 24) | 0xF4F1DE);
                rf.set(mx + off2 - ww, yy, mx + off2 + ww, yy + 3 * s);
                c.drawRoundRect(rf, 3 * s, 3 * s, p);
            }
        }

        /** Franja ondulada rellena hacia abajo. */
        void waveFill(Canvas c, float w, float h, float y0, float amp, float k, float ph, int col) {
            path.reset(); path.moveTo(0, h);
            for (float x = 0; x <= w + 24; x += 24)
                path.lineTo(x, y0 + amp * (float) Math.sin(x / w * k + ph) + amp * 0.4f * (float) Math.sin(x / w * k * 2.3f + ph * 1.4f));
            path.lineTo(w, h); path.close();
            p.setShader(null); p.setStyle(Paint.Style.FILL); p.setColor(col);
            c.drawPath(path, p);
        }

        void waveLine(Canvas c, float w, float y0, float amp, float k, float ph, int col, float stroke) {
            path.reset();
            for (float x = 0; x <= w + 24; x += 24) {
                float y = y0 + amp * (float) Math.sin(x / w * k + ph);
                if (x == 0) path.moveTo(x, y); else path.lineTo(x, y);
            }
            p.setShader(null); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(stroke); p.setColor(col);
            c.drawPath(path, p);
            p.setStyle(Paint.Style.FILL);
        }

        @Override public void draw(Canvas c) {
            try { drawScene(c); }
            catch (Throwable e) {                       // nunca cerrar el launcher por un fallo de dibujo
                p.setShader(null); p.setColorFilter(null); p.setAlpha(255); p.setStyle(Paint.Style.FILL);
                p.setColor(0xFF0B1B33); c.drawRect(getBounds(), p);
            }
        }

        void drawScene(Canvas outC) {
            long st = android.os.SystemClock.uptimeMillis();
            Rect b = getBounds();
            if (b.isEmpty()) return;
            float w = b.width(), h = b.height();
            ensure(w, h);
            // el lienzo reducido no crece con la resolución: en 4K cuesta lo mismo que en 1080p
            int ow = Math.max(1, Math.min(Math.round(w / div), 480)), oh = Math.max(1, Math.round(h * ow / w));
            if (off == null || off.getWidth() != ow || off.getHeight() != oh) {
                off = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888);
                offC = new Canvas(off);
            }
            Canvas c = offC;
            c.save(); c.scale(ow / w, oh / h);
            float t = animate ? (st - t0) / 1000f : 20f;
            float s = w / 1280f;
            p.setStyle(Paint.Style.FILL); p.setColorFilter(null); p.setAlpha(255);
            p.setShader(sky); c.drawRect(b, p); p.setShader(null);

            switch (id) {
                case "sunset": {
                    float dy = h * 0.015f * (float) Math.sin(t * 0.12f);
                    c.save(); c.translate(0, dy);
                    p.setShader(sunGlow); c.drawCircle(w * 0.5f, h * 0.80f, w * 0.55f, p);
                    p.setShader(sunCore); c.drawCircle(w * 0.5f, h * 0.80f, w * 0.16f, p); p.setShader(null);
                    c.restore();
                    drawBokeh(c, w, h, t, true);
                    break;
                }
                case "aurora": {
                    float[] base = {0.28f, 0.36f, 0.22f}, amp = {0.05f, 0.07f, 0.04f}, hk = {0.28f, 0.32f, 0.22f}, sp = {0.25f, 0.18f, 0.31f};
                    float sw = 2f * w / ow;                         // franjas de 2 píxeles de la imagen reducida
                    p.setAntiAlias(false);
                    for (int k = 0; k < 3; k++) {
                        p.setShader(cur[k]);
                        for (float x = 0; x < w; x += sw) {
                            float u = (x + sw / 2f) / w;
                            float yTop = h * (base[k] + amp[k] * (float) Math.sin(u * 6f + k * 1.7f + t * sp[k])
                                + 0.02f * (float) Math.sin(u * 13f + t * 0.4f) - 0.06f);
                            float hh = h * (hk[k] * (0.75f + 0.25f * (float) Math.sin(u * 4f + t * 0.3f + k)) + 0.10f);
                            float ray = 0.70f + 0.30f * (float) Math.sin(u * 40f + k * 2f + t * 0.6f);
                            p.setAlpha((int) (215 * ray));
                            c.save(); c.translate(x, yTop); c.scale(1f, hh);
                            c.drawRect(0, 0, sw, 1f, p);
                            c.restore();
                        }
                    }
                    p.setAntiAlias(true); p.setShader(null); p.setAlpha(255);
                    drawBokeh(c, w, h, t, true);
                    break;
                }
                case "ocean_night": {
                    float hz = h * 0.555f;
                    p.setShader(moonGlow); c.drawCircle(w * 0.78f, h * 0.20f, w * 0.22f, p); p.setShader(null);
                    for (int k = 0; k < 4; k++)
                        waveLine(c, w, hz + h * (0.07f + 0.10f * k), h * 0.008f * (1 + k * 0.4f), 7f + k * 2f, t * (0.35f + 0.1f * k) + k * 2f, 0x33A8C8FF - k * 0x06000000, (1.5f + k) * s);
                    drawBokeh(c, w, h, t, false);
                    break;
                }
                default: { // ocean_beach
                    float shore = h * 0.90f + h * 0.025f * (float) Math.sin(t * 0.45f);
                    for (int k = 0; k < 3; k++)
                        waveLine(c, w, h * (0.22f + 0.2f * k), h * 0.012f, 5f + k * 1.5f, t * (0.30f + 0.08f * k) + k * 1.9f, 0x44FFFFFF, (2f + k) * s);
                    waveFill(c, w, h, shore, h * 0.012f, 8f, t * 0.5f, 0xFFEBDDB8);       // arena
                    waveLine(c, w, shore, h * 0.012f, 8f, t * 0.5f, 0xCCFFFFFF, 5 * s);    // espuma
                    drawBokeh(c, w, h * 0.9f, t, false);                                   // destellos del sol en el agua
                    break;
                }
            }
            c.restore();
            outC.drawBitmap(off, null, b, bp);                 // ampliar = difuminar
            if (id.equals("aurora") || id.equals("ocean_night")) drawStars(outC, w, h, t);   // formas nítidas a resolución completa
            if (id.equals("ocean_night")) drawMoon(outC, w, h, t);
            p.setShader(scrim); outC.drawRect(b, p); p.setShader(null);

            if (animate && running) {
                float ms = android.os.SystemClock.uptimeMillis() - st;
                avgMs = avgMs * 0.9f + ms * 0.1f;
                interval = avgMs > 22 ? 120 : avgMs > 12 ? 66 : 42;
                scheduleSelf(tick, android.os.SystemClock.uptimeMillis() + interval);
            }
        }

        @Override public boolean setVisible(boolean visible, boolean restart) {
            boolean ch2 = super.setVisible(visible, restart);
            running = visible;
            if (visible && animate) invalidateSelf(); else unscheduleSelf(tick);
            return ch2;
        }
        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(ColorFilter f) { }
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }
}
