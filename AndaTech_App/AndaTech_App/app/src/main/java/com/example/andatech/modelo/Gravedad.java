package com.example.andatech.modelo;

/**
 * Niveles de gravedad de un aviso. El M5Stack CoreS3 clasifica la caída por el pico de
 * aceleración: LEVE (&lt; 2 g), MODERADA (2-4 g) y FUERTE (&ge; 4 g). En la app FUERTE se muestra
 * como GRAVE. Cada nivel tiene su familia de color (amarillo, naranja, rojo) en GravedadUi.
 */
public final class Gravedad {
    public static final String LEVE = "LEVE";
    public static final String MODERADA = "MODERADA";
    public static final String GRAVE = "GRAVE";
    public static final String INFO = "INFO";

    private Gravedad() { }

    public static String normalizar(String g) {
        if (g == null) return INFO;
        String s = g.trim().toUpperCase();
        if (s.equals("FUERTE") || s.equals("ALTA") || s.equals("GRAVE") || s.equals("CRITICA")) return GRAVE;
        if (s.equals("MODERADA") || s.equals("MEDIA")) return MODERADA;
        if (s.equals("LEVE") || s.equals("BAJA") || s.equals("SUAVE")) return LEVE;
        return INFO;
    }

    /** Clasificación por el pico de aceleración (mismos umbrales que el firmware). */
    public static String porPico(double picoG) {
        if (picoG >= 4.0) return GRAVE;
        if (picoG >= 2.0) return MODERADA;
        return LEVE;
    }

    public static int peso(String g) {
        switch (normalizar(g)) {
            case GRAVE: return 3;
            case MODERADA: return 2;
            case LEVE: return 1;
            default: return 0;
        }
    }
}
