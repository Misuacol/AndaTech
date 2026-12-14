package com.example.andatech.datos;

import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestoreException;
import com.google.firebase.firestore.ListenerRegistration;

/**
 * Contador EN TIEMPO REAL de avisos sin leer de todos mis andadores (insignia del banner).
 * Usa la consulta de grupo where(cuidadores contiene uid) + where(leido == false), que necesita
 * un índice compuesto; si el índice aún no existe, escucha sin el filtro "leido" y cuenta en el móvil.
 */
public class ContadorNoLeidos {
    public interface Receptor {
        void alCambiar(int noLeidos);
    }

    private ListenerRegistration registro;

    public ContadorNoLeidos iniciar(Receptor r) {
        detener();
        registro = Repositorio.noLeidos().addSnapshotListener((snap, e) -> {
            if (snap != null) {
                r.alCambiar(snap.size());
            } else if (e != null && e.getCode() == FirebaseFirestoreException.Code.FAILED_PRECONDITION) {
                detener();
                registro = Repositorio.db().collectionGroup(Coleccion.EVENTOS)
                        .whereArrayContains(Coleccion.CUIDADORES, Repositorio.uid())
                        .limit(400)
                        .addSnapshotListener((s2, e2) -> {
                            if (s2 == null) return;
                            int n = 0;
                            for (DocumentSnapshot d : s2.getDocuments()) {
                                if (!Boolean.TRUE.equals(d.getBoolean(Coleccion.LEIDO))) n++;
                            }
                            r.alCambiar(n);
                        });
            }
        });
        return this;
    }

    public void detener() {
        if (registro != null) registro.remove();
        registro = null;
    }
}
