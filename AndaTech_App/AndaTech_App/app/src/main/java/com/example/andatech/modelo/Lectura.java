package com.example.andatech.modelo;

import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.GeoPoint;

import java.util.Date;
import java.util.Map;

/** Muestra histórica de sensores y posición: SUBCOLECCIÓN andadores/{id}/lecturas. Sirve para
 *  dibujar el recorrido en el mapa. */
public class Lectura {
    public Date fecha;
    public Double lat, lon, temperatura, humedad;
    public Integer bateria;

    public static Lectura desdeDocumento(DocumentSnapshot d) {
        Lectura l = new Lectura();
        Map<String, Object> m = d.getData();
        if (m == null) return l;
        l.fecha = Leer.fecha(m, "fecha");
        GeoPoint g = Leer.punto(m, "ubicacion");
        if (g != null) {
            l.lat = g.getLatitude();
            l.lon = g.getLongitude();
        }
        l.temperatura = Leer.doble(m, "temperatura");
        l.humedad = Leer.doble(m, "humedad");
        l.bateria = Leer.enteroONulo(m, "bateria");
        return l;
    }
}
