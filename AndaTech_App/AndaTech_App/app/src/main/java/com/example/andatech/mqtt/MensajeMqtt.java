package com.example.andatech.mqtt;

import java.util.Date;

/** Mensaje MQTT mostrado en la consola en directo. */
public class MensajeMqtt {
    public static final int ENTRANTE = 0;
    public static final int SALIENTE = 1;
    public static final int SISTEMA = 2;

    public final String topic;
    public final String contenido;
    public final Date fecha;
    public final int direccion;
    public final boolean retenido;

    public MensajeMqtt(String topic, String contenido, int direccion, boolean retenido) {
        this.topic = topic;
        this.contenido = contenido;
        this.fecha = new Date();
        this.direccion = direccion;
        this.retenido = retenido;
    }

    /** Último nivel del topic: telemetria, evento, cmd, estado, pong... */
    public String tipo() {
        if (topic == null) return "";
        int i = topic.lastIndexOf('/');
        return i >= 0 ? topic.substring(i + 1) : topic;
    }
}
