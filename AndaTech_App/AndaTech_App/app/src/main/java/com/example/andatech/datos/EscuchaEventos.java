package com.example.andatech.datos;

import android.util.Log;

import com.example.andatech.modelo.Evento;
import com.example.andatech.modelo.TipoEvento;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestoreException;
import com.google.firebase.firestore.ListenerRegistration;
import com.google.firebase.firestore.Query;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Escucha EN TIEMPO REAL una ConsultaEventos (addSnapshotListener): la lista de la pantalla
 * se actualiza sola cuando la Raspberry Pi escribe un aviso nuevo o alguien lo marca leído.
 * Si Firestore responde FAILED_PRECONDITION (falta un índice compuesto) pasa automáticamente
 * a una consulta más sencilla y filtra en el móvil, para que la app nunca se quede vacía.
 */
public class EscuchaEventos {
    private static final String TAG = "EscuchaEventos";

    public interface Receptor {
        void alRecibir(List<Evento> eventos, boolean filtradoEnMovil);

        void alFallar(FirebaseFirestoreException e);
    }

    private final ConsultaEventos consulta;
    private final Receptor receptor;
    private ListenerRegistration registro;
    private int nivel = 0;   // 0 completa · 1 simple · 2 mínima
    private boolean detenida = false;

    public EscuchaEventos(ConsultaEventos consulta, Receptor receptor) {
        this.consulta = consulta;
        this.receptor = receptor;
    }

    public EscuchaEventos iniciar() {
        detenida = false;
        escuchar();
        return this;
    }

    public void detener() {
        detenida = true;
        if (registro != null) registro.remove();
        registro = null;
    }

    private void escuchar() {
        if (registro != null) registro.remove();
        Query q = nivel == 0 ? consulta.construir() : nivel == 1 ? consulta.construirSimple() : consulta.construirMinima();
        registro = q.addSnapshotListener((snap, error) -> {
            if (detenida) return;
            if (error != null) {
                if (error.getCode() == FirebaseFirestoreException.Code.FAILED_PRECONDITION && nivel < 2) {
                    // El mensaje incluye el enlace para crear el índice en la consola de Firebase
                    Log.w(TAG, "Falta un índice compuesto (nivel " + nivel + "): " + error.getMessage());
                    nivel++;
                    escuchar();
                } else {
                    receptor.alFallar(error);
                }
                return;
            }
            if (snap == null) return;
            List<Evento> lista = new ArrayList<>();
            for (DocumentSnapshot d : snap.getDocuments()) {
                Evento e = Evento.desdeDocumento(d);
                if (TipoEvento.oculto(e.tipo)) continue;
                if (nivel == 0 || consulta.cumple(e)) lista.add(e);
            }
            if (nivel > 0) {
                Collections.sort(lista, (a, b) -> consulta.ascendente
                        ? Long.compare(a.fechaMs(), b.fechaMs()) : Long.compare(b.fechaMs(), a.fechaMs()));
                if (lista.size() > consulta.limite) lista = new ArrayList<>(lista.subList(0, consulta.limite));
            }
            receptor.alRecibir(lista, nivel > 0);
        });
    }
}