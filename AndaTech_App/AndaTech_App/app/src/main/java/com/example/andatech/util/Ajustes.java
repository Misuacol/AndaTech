package com.example.andatech.util;

import android.content.Context;
import android.content.SharedPreferences;

/** Ajustes locales del dispositivo (SharedPreferences): tema, broker MQTT y vigilancia. */
public final class Ajustes {
    private static final String FICHERO = "andatech_ajustes";

    public static final String TEMA = "tema";
    public static final String TEMA_AUTO_ULTIMO_NOCHE = "tema_auto_noche";
    public static final String MQTT_BROKER = "mqtt_broker";
    public static final String MQTT_USUARIO = "mqtt_usuario";
    public static final String MQTT_CLAVE = "mqtt_clave";
    public static final String MQTT_PREFIJO = "mqtt_prefijo";
    public static final String MQTT_AUTO = "mqtt_auto";
    public static final String VIGILANCIA = "vigilancia_segundo_plano";
    public static final String AVISO_PERMISOS_MOSTRADO = "aviso_permisos";

    /** Broker público por defecto. La Raspberry Pi reenvía aquí los mensajes de los andadores. */
    public static final String BROKER_POR_DEFECTO = "tcp://broker.hivemq.com:1883";
    public static final String PREFIJO_POR_DEFECTO = "andatech";

    private Ajustes() { }

    public static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(FICHERO, Context.MODE_PRIVATE);
    }

    public static String texto(Context c, String clave, String porDefecto) {
        return prefs(c).getString(clave, porDefecto);
    }

    public static boolean booleano(Context c, String clave, boolean porDefecto) {
        return prefs(c).getBoolean(clave, porDefecto);
    }

    public static void guardar(Context c, String clave, String valor) {
        prefs(c).edit().putString(clave, valor).apply();
    }

    public static void guardar(Context c, String clave, boolean valor) {
        prefs(c).edit().putBoolean(clave, valor).apply();
    }

    public static String broker(Context c) {
        return texto(c, MQTT_BROKER, BROKER_POR_DEFECTO);
    }

    public static String prefijo(Context c) {
        String p = texto(c, MQTT_PREFIJO, PREFIJO_POR_DEFECTO);
        return p == null || p.trim().isEmpty() ? PREFIJO_POR_DEFECTO : p.trim();
    }
}
