package com.example.andatech.util;

import java.text.Normalizer;
import java.util.Locale;

/** Utilidades de texto: normalización para búsquedas en Firestore e iniciales para avatares. */
public final class Texto {
    private Texto() { }

    /** "José Pérez" → "jose perez". Se guarda en persona.nombreBusqueda para poder hacer
     *  búsquedas por prefijo (>= y <=) sin distinguir mayúsculas ni tildes. */
    public static String normalizar(String s) {
        if (s == null) return "";
        String sinTildes = Normalizer.normalize(s.trim(), Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return sinTildes.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    public static String iniciales(String nombre) {
        if (nombre == null || nombre.trim().isEmpty()) return "?";
        String[] partes = nombre.trim().split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (String p : partes) {
            if (!p.isEmpty() && Character.isLetter(p.charAt(0))) sb.append(Character.toUpperCase(p.charAt(0)));
            if (sb.length() == 2) break;
        }
        return sb.length() == 0 ? "?" : sb.toString();
    }

    public static boolean vacio(CharSequence s) {
        return s == null || s.toString().trim().isEmpty();
    }

    public static String limpio(CharSequence s) {
        return s == null ? "" : s.toString().trim();
    }

    /** Primer nombre para saludos ("Ana María López" → "Ana"). */
    public static String primerNombre(String nombre) {
        if (vacio(nombre)) return "";
        return nombre.trim().split("\\s+")[0];
    }

    public static String capitalizar(String s) {
        if (vacio(s)) return "";
        String t = s.trim().toLowerCase(Locale.getDefault());
        return Character.toUpperCase(t.charAt(0)) + t.substring(1);
    }

    /** Une una lista con comas ("a, b, c"). */
    public static String unir(java.util.List<String> lista) {
        StringBuilder sb = new StringBuilder();
        for (String x : lista) {
            if (x == null || x.trim().isEmpty()) continue;
            if (sb.length() > 0) sb.append(", ");
            sb.append(x.trim());
        }
        return sb.toString();
    }

    /** Separa un texto por comas o saltos de línea en una lista limpia (sin vacíos). */
    public static java.util.List<String> lista(CharSequence texto) {
        java.util.List<String> r = new java.util.ArrayList<>();
        if (texto == null) return r;
        for (String p : texto.toString().split("[,;\\n]")) {
            String t = p.trim();
            if (!t.isEmpty()) r.add(t);
        }
        return r;
    }
}
