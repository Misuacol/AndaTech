package com.example.andatech.modelo;

import java.util.Date;
import java.util.Map;

/** Últimos valores de los sensores del andador (mapa "estado" del documento). Lo actualiza la
 *  Raspberry Pi cada vez que recibe telemetría por MQTT. */
public class EstadoAndador {
    /** Si no llegan datos en este tiempo, se considera que el andador está desconectado. */
    public static final long MAX_SIN_DATOS_MS = 3 * 60 * 1000L;

    public Double temperatura;
    public Double humedad;
    public Integer bateria;
    public Boolean luz;
    public Double lux;
    public Boolean noche;          // fotodiodo del andador: true = es de noche
    public Double distancia;
    public Double inclinacion;
    public Boolean andando;
    public Date ultimaConexion;

    public static EstadoAndador desdeMapa(Map<String, Object> m) {
        EstadoAndador e = new EstadoAndador();
        e.temperatura = Leer.doble(m, "temperatura");
        e.humedad = Leer.doble(m, "humedad");
        e.bateria = Leer.enteroONulo(m, "bateria");
        e.luz = Leer.booleano(m, "luz");
        e.lux = Leer.doble(m, "lux");
        e.noche = Leer.booleano(m, "noche");
        e.distancia = Leer.doble(m, "distancia");
        e.inclinacion = Leer.doble(m, "inclinacion");
        e.andando = Leer.booleano(m, "andando");
        e.ultimaConexion = Leer.fecha(m, "ultimaConexion");
        return e;
    }

    public boolean enLinea() {
        return ultimaConexion != null && System.currentTimeMillis() - ultimaConexion.getTime() < MAX_SIN_DATOS_MS;
    }

    public boolean bateriaBaja() {
        return bateria != null && bateria <= 20;
    }
}
