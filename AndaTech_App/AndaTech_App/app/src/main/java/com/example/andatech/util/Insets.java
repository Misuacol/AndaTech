package com.example.andatech.util;

import android.view.View;
import android.view.ViewGroup;

import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

/**
 * Pantalla completa (edge-to-edge, obligatorio con targetSdk 35+): aplica como relleno el
 * espacio de la barra de estado, la barra de navegación y el teclado.
 */
public final class Insets {
    private Insets() { }

    /** Relleno superior = barra de estado (para la Toolbar/AppBar). */
    public static void arriba(View v) {
        final int base = v.getPaddingTop();
        ViewCompat.setOnApplyWindowInsetsListener(v, (vista, insets) -> {
            androidx.core.graphics.Insets b = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            vista.setPadding(vista.getPaddingLeft(), base + b.top, vista.getPaddingRight(), vista.getPaddingBottom());
            return insets;
        });
    }

    /** Relleno inferior = barra de navegación o teclado (lo que sea mayor). */
    public static void abajo(View v) {
        final int base = v.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(v, (vista, insets) -> {
            androidx.core.graphics.Insets nav = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            androidx.core.graphics.Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            vista.setPadding(vista.getPaddingLeft(), vista.getPaddingTop(), vista.getPaddingRight(),
                    base + Math.max(nav.bottom, ime.bottom));
            return insets;
        });
    }

    /** Margen inferior (para botones flotantes). */
    public static void margenAbajo(View v) {
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (!(lp instanceof ViewGroup.MarginLayoutParams)) return;
        final int base = ((ViewGroup.MarginLayoutParams) lp).bottomMargin;
        ViewCompat.setOnApplyWindowInsetsListener(v, (vista, insets) -> {
            androidx.core.graphics.Insets nav = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            ViewGroup.MarginLayoutParams p = (ViewGroup.MarginLayoutParams) vista.getLayoutParams();
            p.bottomMargin = base + nav.bottom;
            vista.setLayoutParams(p);
            return insets;
        });
    }

    /** Arriba y abajo a la vez (pantallas sencillas sin Toolbar). */
    public static void todo(View v) {
        final int top = v.getPaddingTop();
        final int bottom = v.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(v, (vista, insets) -> {
            androidx.core.graphics.Insets b = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            androidx.core.graphics.Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            vista.setPadding(vista.getPaddingLeft(), top + b.top, vista.getPaddingRight(),
                    bottom + Math.max(b.bottom, ime.bottom));
            return insets;
        });
    }
}
