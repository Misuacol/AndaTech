package com.example.andatech.modelo;

import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.GeoPoint;

import java.util.Collections;
import java.util.Date;
import java.util.Map;

/**
 * Aviso / notificación: documento de la SUBCOLECCIÓN andadores/{id}/eventos/{eventoId}.
 * Copia "cuidadores" del andador para poder hacer consultas de GRUPO DE COLECCIONES
 * (collectionGroup("eventos").whereArrayContains("cuidadores", uid)) protegidas por reglas.
 */
public class Evento {
    public String id = "";
    public DocumentReference referencia;
    public String andadorId = "";
    public String andadorNombre = "";
    public String personaNombre = "";
    public String tipo = TipoEvento.INFO;
    public String gravedad = Gravedad.INFO;
    public String titulo = "";
    public String descripcion = "";
    public Date fecha;
    public boolean leido;
    public boolean atendido;
    public String atendidoPor = "";
    public Map<String, Object> datos = Collections.emptyMap();
    public Double lat, lon;
    public String fotoUrl = "";
    public String origen = "";

    public static Evento desdeDocumento(DocumentSnapshot d) {
        Evento e = new Evento();
        e.id = d.getId();
        e.referencia = d.getReference();
        Map<String, Object> m = d.getData();
        if (m == null) return e;
        e.andadorId = Leer.texto(m, "andadorId", "");
        if (e.andadorId.isEmpty() && d.getReference().getParent().getParent() != null) {
            e.andadorId = d.getReference().getParent().getParent().getId();
        }
        e.andadorNombre = Leer.texto(m, "andadorNombre", "");
        e.personaNombre = Leer.texto(m, "personaNombre", "");
        e.tipo = Leer.texto(m, "tipo", TipoEvento.INFO);
        e.gravedad = Gravedad.normalizar(Leer.texto(m, "gravedad", Gravedad.INFO));
        e.titulo = Leer.texto(m, "titulo", "");
        e.descripcion = Leer.texto(m, "descripcion", "");
        e.fecha = Leer.fecha(m, "fecha");
        e.leido = Leer.booleano(m, "leido", false);
        e.atendido = Leer.booleano(m, "atendido", false);
        e.atendidoPor = Leer.texto(m, "atendidoPor", "");
        e.datos = Leer.mapa(m, "datos");
        GeoPoint g = Leer.punto(m, "ubicacion");
        if (g != null) {
            e.lat = g.getLatitude();
            e.lon = g.getLongitude();
        }
        e.fotoUrl = Leer.texto(m, "fotoUrl", "");
        e.origen = Leer.texto(m, "origen", "");
        return e;
    }

    public boolean esCaida() {
        return TipoEvento.CAIDA.equals(tipo);
    }

    public long fechaMs() {
        return fecha == null ? 0 : fecha.getTime();
    }

    public String quien() {
        if (personaNombre != null && !personaNombre.isEmpty()) return personaNombre;
        return andadorNombre == null || andadorNombre.isEmpty() ? andadorId : andadorNombre;
    }
}
