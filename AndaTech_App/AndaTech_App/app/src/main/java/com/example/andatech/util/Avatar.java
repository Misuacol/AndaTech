package com.example.andatech.util;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.core.view.ViewCompat;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions;

/** Foto circular de una persona o, si no tiene foto, sus iniciales sobre un color propio. */
public final class Avatar {
    private static final int[] COLORES = {
            Color.parseColor("#1F4FBF"), Color.parseColor("#6D4ED8"), Color.parseColor("#0F8B8D"),
            Color.parseColor("#1E9E5A"), Color.parseColor("#D9711C"), Color.parseColor("#C2417B"),
            Color.parseColor("#3D5A80"), Color.parseColor("#8E44AD")};

    private Avatar() { }

    public static int colorPara(String nombre) {
        int h = nombre == null ? 0 : Math.abs(nombre.hashCode());
        return COLORES[h % COLORES.length];
    }

    /**
     * @param foto      ImageView donde va la foto (circular)
     * @param iniciales TextView con fondo circular que se muestra si no hay foto
     */
    public static void mostrar(ImageView foto, TextView iniciales, String url, String nombre) {
        boolean hayFoto = url != null && !url.isEmpty();
        if (iniciales != null) {
            iniciales.setText(Texto.iniciales(nombre));
            ViewCompat.setBackgroundTintList(iniciales, ColorStateList.valueOf(colorPara(nombre)));
            iniciales.setVisibility(hayFoto ? View.INVISIBLE : View.VISIBLE);
        }
        if (hayFoto) {
            foto.setVisibility(View.VISIBLE);
            Glide.with(foto).load(url).circleCrop().transition(DrawableTransitionOptions.withCrossFade()).into(foto);
        } else {
            Glide.with(foto).clear(foto);
            foto.setImageDrawable(null);
            foto.setVisibility(iniciales == null ? View.VISIBLE : View.INVISIBLE);
        }
    }
}
