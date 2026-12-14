package com.example.andatech.util;

import android.content.Context;
import android.content.res.Configuration;

import androidx.appcompat.app.AppCompatDelegate;

/**
 * Modo día / noche de la app.
 *  - SISTEMA: sigue el ajuste del móvil.
 *  - CLARO / OSCURO: fijo.
 *  - AUTO: lo decide el SENSOR DE LUZ del móvil (ver SensorLuzTema).
 */
public final class Tema {
    public static final String SISTEMA = "sistema";
    public static final String CLARO = "claro";
    public static final String OSCURO = "oscuro";
    public static final String AUTO = "auto";

    private Tema() { }

    public static String modo(Context c) {
        return Ajustes.texto(c, Ajustes.TEMA, SISTEMA);
    }

    /** Se llama en Application.onCreate y cada vez que el usuario cambia el ajuste. */
    public static void aplicar(Context c) {
        String modo = modo(c);
        int nocturno;
        switch (modo) {
            case CLARO:
                nocturno = AppCompatDelegate.MODE_NIGHT_NO;
                break;
            case OSCURO:
                nocturno = AppCompatDelegate.MODE_NIGHT_YES;
                break;
            case AUTO:
                nocturno = Ajustes.booleano(c, Ajustes.TEMA_AUTO_ULTIMO_NOCHE, false)
                        ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO;
                break;
            default:
                nocturno = AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
        }
        if (AppCompatDelegate.getDefaultNightMode() != nocturno) {
            AppCompatDelegate.setDefaultNightMode(nocturno);
        }
    }

    public static void cambiar(Context c, String modo) {
        Ajustes.guardar(c, Ajustes.TEMA, modo);
        aplicar(c);
    }

    /** Alterna rápidamente entre día y noche (interruptor del menú lateral). */
    public static void alternar(Context c) {
        cambiar(c, esNoche(c) ? CLARO : OSCURO);
    }

    public static boolean esNoche(Context c) {
        int modo = c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return modo == Configuration.UI_MODE_NIGHT_YES;
    }
}
