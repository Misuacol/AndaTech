package com.example.andatech.modelo;

/** Tipos de aviso que genera el sistema (Raspberry Pi) o el propio cuidador (NOTA). */
public final class TipoEvento {
    public static final String CAIDA = "CAIDA";
    public static final String SOS = "SOS";
    public static final String OBSTACULO = "OBSTACULO";
    public static final String TEMPERATURA = "TEMPERATURA";
    public static final String BATERIA = "BATERIA";
    public static final String ZONA = "ZONA";
    public static final String CONEXION = "CONEXION";
    public static final String INACTIVIDAD = "INACTIVIDAD";
    public static final String NOTA = "NOTA";
    public static final String INFO = "INFO";

    /** Orden de los filtros en la pantalla de notificaciones. */
    public static final String[] TODOS = {CAIDA, SOS, TEMPERATURA, BATERIA, ZONA, INACTIVIDAD, CONEXION, NOTA};

    private TipoEvento() { }

    /** Avisos que la app no muestra nunca (ni en listas, ni en contadores, ni como notificación). */
    public static boolean oculto(String tipo) {
        return OBSTACULO.equals(tipo);
    }

    public static boolean esCritico(String tipo) {
        return CAIDA.equals(tipo) || SOS.equals(tipo);
    }
}