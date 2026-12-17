package com.example.andatech.datos;

import com.example.andatech.modelo.TipoEvento;
import com.google.firebase.Timestamp;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestoreException;
import com.google.firebase.firestore.ListenerRegistration;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Contador EN TIEMPO REAL de avisos sin leer de todos mis andadores (insignia del banner).
 * Usa la consulta de grupo where(cuidadores contiene uid) + where(leido == false), que necesita
 * un índice compuesto; si el índice aún no existe, escucha sin el filtro "leido" y cuenta en el móvil.
 * Los avisos de obstáculo no se cuentan. Además mantiene {@link #andadoresConAlerta}: los andadores
 * con una caída o SOS SIN LEER de las últimas 24 h (el anillo rojo de su historia).
 */
public class ContadorNoLeidos {
    public interface Receptor {
        void alCambiar(int noLeidos);
    }

    /** Ids de andadores con caída/SOS reciente sin leer. Se actualiza solo con cada cambio. */
    public static volatile Set<String> andadoresConAlerta = Collections.emptySet();

    private ListenerRegistration registro;

    public ContadorNoLeidos iniciar(Receptor r) {
        detener();
        registro = Repositorio.noLeidos().addSnapshotListener((snap, e) -> {
            if (snap != null) {
                r.alCambiar(contar(snap.getDocuments()));
            } else if (e != null && e.getCode() == FirebaseFirestoreException.Code.FAILED_PRECONDITION) {
                detener();
                registro = Repositorio.db().collectionGroup(Coleccion.EVENTOS)
                        .whereArrayContains(Coleccion.CUIDADORES, Repositorio.uid())
                        .limit(400)
                        .addSnapshotListener((s2, e2) -> {
                            if (s2 == null) return;
                            r.alCambiar(contar(s2.getDocuments()));
                        });
            }
        });
        return this;
    }

    /** Cuenta los no leídos visibles y recalcula los andadores con alerta pendiente. */
    private static int contar(Iterable<DocumentSnapshot> docs) {
        int n = 0;
        Set<String> alertas = new HashSet<>();
        long limite = System.currentTimeMillis() - 24 * 3600 * 1000L;
        for (DocumentSnapshot d : docs) {
            if (Boolean.TRUE.equals(d.getBoolean(Coleccion.LEIDO))) continue;
            String tipo = d.getString(Coleccion.TIPO);
            if (TipoEvento.oculto(tipo)) continue;
            n++;
            Timestamp f = d.getTimestamp(Coleccion.FECHA);
            if (TipoEvento.esCritico(tipo) && f != null && f.toDate().getTime() >= limite
                    && d.getReference().getParent().getParent() != null) {
                alertas.add(d.getReference().getParent().getParent().getId());
            }
        }
        andadoresConAlerta = alertas;
        return n;
    }

    public void detener() {
        if (registro != null) registro.remove();
        registro = null;
    }
}