package com.dockly.launcher;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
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
        new Theme("midnight", Tr.t("Medianoche"), new int[]{0xFF070A14, 0xFF0B1B33, 0xFF04070D},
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

}
