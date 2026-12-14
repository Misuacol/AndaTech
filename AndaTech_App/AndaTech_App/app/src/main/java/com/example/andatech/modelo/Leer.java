package com.example.andatech.modelo;

import com.google.firebase.Timestamp;
import com.google.firebase.firestore.GeoPoint;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * Lectura segura de los datos que llegan de Firestore. Los documentos los escriben la app y
 * la Raspberry Pi (Python), así que un número puede llegar como Long o Double, o no llegar.
 * Estas funciones nunca lanzan excepción: devuelven el valor por defecto.
 */
public final class Leer {
    private Leer() { }

    public static String texto(Map<String, Object> m, String clave, String porDefecto) {
        if (m == null) return porDefecto;
        Object v = m.get(clave);
        return v == null ? porDefecto : String.valueOf(v);
    }

    public static Double doble(Map<String, Object> m, String clave) {
        if (m == null) return null;
        Object v = m.get(clave);
        return v instanceof Number ? ((Number) v).doubleValue() : null;
    }

    public static long entero(Map<String, Object> m, String clave, long porDefecto) {
        if (m == null) return porDefecto;
        Object v = m.get(clave);
        return v instanceof Number ? ((Number) v).longValue() : porDefecto;
    }

    public static Integer enteroONulo(Map<String, Object> m, String clave) {
        if (m == null) return null;
        Object v = m.get(clave);
        return v instanceof Number ? ((Number) v).intValue() : null;
    }

    public static Boolean booleano(Map<String, Object> m, String clave) {
        if (m == null) return null;
        Object v = m.get(clave);
        return v instanceof Boolean ? (Boolean) v : null;
    }

    public static boolean booleano(Map<String, Object> m, String clave, boolean porDefecto) {
        Boolean b = booleano(m, clave);
        return b == null ? porDefecto : b;
    }

    public static Date fecha(Map<String, Object> m, String clave) {
        if (m == null) return null;
        Object v = m.get(clave);
        if (v instanceof Timestamp) return ((Timestamp) v).toDate();
        if (v instanceof Date) return (Date) v;
        if (v instanceof Number) return new Date(((Number) v).longValue());
        return null;
    }

    public static GeoPoint punto(Map<String, Object> m, String clave) {
        if (m == null) return null;
        Object v = m.get(clave);
        return v instanceof GeoPoint ? (GeoPoint) v : null;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> mapa(Map<String, Object> m, String clave) {
        if (m == null) return Collections.emptyMap();
        Object v = m.get(clave);
        return v instanceof Map ? (Map<String, Object>) v : Collections.<String, Object>emptyMap();
    }

    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> listaMapas(Map<String, Object> m, String clave) {
        List<Map<String, Object>> salida = new ArrayList<>();
        if (m == null) return salida;
        Object v = m.get(clave);
        if (v instanceof List) {
            for (Object o : (List<Object>) v) {
                if (o instanceof Map) salida.add((Map<String, Object>) o);
            }
        }
        return salida;
    }

    @SuppressWarnings("unchecked")
    public static List<String> listaTextos(Map<String, Object> m, String clave) {
        List<String> salida = new ArrayList<>();
        if (m == null) return salida;
        Object v = m.get(clave);
        if (v instanceof List) {
            for (Object o : (List<Object>) v) {
                if (o != null && !String.valueOf(o).trim().isEmpty()) salida.add(String.valueOf(o));
            }
        }
        return salida;
    }
}
