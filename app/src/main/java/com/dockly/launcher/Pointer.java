package com.dockly.launcher;

import android.view.MotionEvent;
import android.view.View;

/** Soporte de mouse / air mouse: al pasar el puntero la vista toma el foco (reutiliza el resalte del mando). */
final class Pointer {
    /** Quita el resalte de foco por defecto (solo existe desde Android 8; en 7.1 no hace falta). */
    static void noHighlight(android.view.View v) {
        if (android.os.Build.VERSION.SDK_INT >= 26) v.setDefaultFocusHighlightEnabled(false);
    }

    private Pointer() {}

    /** Llamar en toda vista enfocable y pulsable. En modo táctil (mouse) sin esto la vista nunca recibe foco. */
    static void hover(View v) {
        v.setFocusableInTouchMode(true);
        // Con el dedo, el primer toque solo daba el foco y el clic llegaba con el segundo.
        // Dando el foco al bajar el dedo, al soltar la vista ya lo tiene y hace clic.
        v.setOnTouchListener((x, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN && !x.hasFocus()) x.requestFocus();
            return false;
        });
        v.setOnHoverListener((x, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_HOVER_ENTER && !x.hasFocus()) x.requestFocus();
            return false;
        });
    }
}
