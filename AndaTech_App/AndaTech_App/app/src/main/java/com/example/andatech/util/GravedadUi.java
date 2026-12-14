package com.example.andatech.util;

import android.content.Context;

import androidx.annotation.ColorInt;
import androidx.annotation.DrawableRes;
import androidx.annotation.StringRes;
import androidx.core.content.ContextCompat;

import com.example.andatech.R;
import com.example.andatech.modelo.Gravedad;
import com.example.andatech.modelo.TipoEvento;

/**
 * Colores, iconos y textos de cada gravedad y tipo de aviso. Los colores vienen de
 * values/colors.xml o values-night/colors.xml, así que se adaptan al modo día/noche.
 *  LEVE → amarillo · MODERADA → naranja · GRAVE → rojo · INFO → azul.
 */
public final class GravedadUi {
    private GravedadUi() { }

    @ColorInt
    public static int fondo(Context c, String gravedad) {
        switch (Gravedad.normalizar(gravedad)) {
            case Gravedad.GRAVE: return ContextCompat.getColor(c, R.color.grave_fondo);
            case Gravedad.MODERADA: return ContextCompat.getColor(c, R.color.moderada_fondo);
            case Gravedad.LEVE: return ContextCompat.getColor(c, R.color.leve_fondo);
            default: return ContextCompat.getColor(c, R.color.info_fondo);
        }
    }

    @ColorInt
    public static int texto(Context c, String gravedad) {
        switch (Gravedad.normalizar(gravedad)) {
            case Gravedad.GRAVE: return ContextCompat.getColor(c, R.color.grave_texto);
            case Gravedad.MODERADA: return ContextCompat.getColor(c, R.color.moderada_texto);
            case Gravedad.LEVE: return ContextCompat.getColor(c, R.color.leve_texto);
            default: return ContextCompat.getColor(c, R.color.info_texto);
        }
    }

    @ColorInt
    public static int acento(Context c, String gravedad) {
        switch (Gravedad.normalizar(gravedad)) {
            case Gravedad.GRAVE: return ContextCompat.getColor(c, R.color.grave_acento);
            case Gravedad.MODERADA: return ContextCompat.getColor(c, R.color.moderada_acento);
            case Gravedad.LEVE: return ContextCompat.getColor(c, R.color.leve_acento);
            default: return ContextCompat.getColor(c, R.color.info_acento);
        }
    }

    @StringRes
    public static int etiqueta(String gravedad) {
        switch (Gravedad.normalizar(gravedad)) {
            case Gravedad.GRAVE: return R.string.gravedad_grave;
            case Gravedad.MODERADA: return R.string.gravedad_moderada;
            case Gravedad.LEVE: return R.string.gravedad_leve;
            default: return R.string.gravedad_info;
        }
    }

    @DrawableRes
    public static int iconoTipo(String tipo) {
        if (tipo == null) return R.drawable.ic_info;
        switch (tipo) {
            case TipoEvento.CAIDA: return R.drawable.ic_caida;
            case TipoEvento.SOS: return R.drawable.ic_sos;
            case TipoEvento.OBSTACULO: return R.drawable.ic_obstaculo;
            case TipoEvento.TEMPERATURA: return R.drawable.ic_temperatura;
            case TipoEvento.BATERIA: return R.drawable.ic_bateria_baja;
            case TipoEvento.ZONA: return R.drawable.ic_zona;
            case TipoEvento.CONEXION: return R.drawable.ic_desconexion;
            case TipoEvento.INACTIVIDAD: return R.drawable.ic_inactividad;
            case TipoEvento.NOTA: return R.drawable.ic_nota;
            default: return R.drawable.ic_info;
        }
    }

    @StringRes
    public static int nombreTipo(String tipo) {
        if (tipo == null) return R.string.tipo_info;
        switch (tipo) {
            case TipoEvento.CAIDA: return R.string.tipo_caida;
            case TipoEvento.SOS: return R.string.tipo_sos;
            case TipoEvento.OBSTACULO: return R.string.tipo_obstaculo;
            case TipoEvento.TEMPERATURA: return R.string.tipo_temperatura;
            case TipoEvento.BATERIA: return R.string.tipo_bateria;
            case TipoEvento.ZONA: return R.string.tipo_zona;
            case TipoEvento.CONEXION: return R.string.tipo_conexion;
            case TipoEvento.INACTIVIDAD: return R.string.tipo_inactividad;
            case TipoEvento.NOTA: return R.string.tipo_nota;
            default: return R.string.tipo_info;
        }
    }

    /** Color del anillo / marcador del andador según su situación. */
    @ColorInt
    public static int colorEstadoAndador(Context c, com.example.andatech.modelo.Andador a) {
        if (a.alertaReciente()) return ContextCompat.getColor(c, R.color.estado_alerta);
        if (!a.estado.enLinea()) return ContextCompat.getColor(c, R.color.estado_desconectado);
        if (a.estado.bateriaBaja()) return ContextCompat.getColor(c, R.color.estado_aviso);
        return ContextCompat.getColor(c, R.color.estado_ok);
    }
}
