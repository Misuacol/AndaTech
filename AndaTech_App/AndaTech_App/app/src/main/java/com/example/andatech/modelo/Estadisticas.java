package com.example.andatech.modelo;

import java.util.Date;
import java.util.Map;

/** Contadores acumulados del andador (mapa "estadisticas"), incrementados con
 *  FieldValue.increment() por la Raspberry Pi. */
public class Estadisticas {
    public long caidas, caidasLeves, caidasModeradas, caidasGraves, sos, obstaculos, segundosAndando;
    public Date ultimaCaida;

    public static Estadisticas desdeMapa(Map<String, Object> m) {
        Estadisticas e = new Estadisticas();
        e.caidas = Leer.entero(m, "caidas", 0);
        e.caidasLeves = Leer.entero(m, "caidasLeves", 0);
        e.caidasModeradas = Leer.entero(m, "caidasModeradas", 0);
        e.caidasGraves = Leer.entero(m, "caidasGraves", 0);
        e.sos = Leer.entero(m, "sos", 0);
        e.obstaculos = Leer.entero(m, "obstaculos", 0);
        e.segundosAndando = Leer.entero(m, "segundosAndando", 0);
        e.ultimaCaida = Leer.fecha(m, "ultimaCaida");
        return e;
    }
}
