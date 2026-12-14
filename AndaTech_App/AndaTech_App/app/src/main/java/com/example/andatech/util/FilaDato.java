package com.example.andatech.util;

import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.DrawableRes;

import com.example.andatech.R;

/** Añade filas "etiqueta · valor" (layout fila_dato) a un contenedor vertical. */
public final class FilaDato {
    private FilaDato() { }

    public static View anadir(LinearLayout contenedor, @DrawableRes int icono, CharSequence etiqueta, CharSequence valor) {
        View fila = LayoutInflater.from(contenedor.getContext()).inflate(R.layout.fila_dato, contenedor, false);
        ImageView ic = fila.findViewById(R.id.iconoDato);
        if (icono != 0) {
            ic.setImageResource(icono);
            ic.setVisibility(View.VISIBLE);
        }
        ((TextView) fila.findViewById(R.id.etiquetaDato)).setText(etiqueta);
        ((TextView) fila.findViewById(R.id.valorDato)).setText(valor);
        contenedor.addView(fila);
        return fila;
    }
}
