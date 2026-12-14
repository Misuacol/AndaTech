package com.example.andatech.modelo;

import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;

import java.util.Date;
import java.util.HashMap;
import java.util.Map;

/** Entrada del historial médico: SUBCOLECCIÓN andadores/{id}/historialMedico/{registroId}. */
public class RegistroMedico {
    public static final String[] TIPOS = {"CONSULTA", "INFORME", "MEDICACION", "ANALITICA", "ALERGIA", "VACUNA", "OTRO"};

    public String id = "";
    public String titulo = "";
    public String tipo = "CONSULTA";
    public Date fecha;
    public String descripcion = "";
    public String profesional = "";
    public String adjuntoUrl = "";
    public String adjuntoNombre = "";
    public String creadoPor = "";

    public static RegistroMedico desdeDocumento(DocumentSnapshot d) {
        RegistroMedico r = new RegistroMedico();
        r.id = d.getId();
        Map<String, Object> m = d.getData();
        if (m == null) return r;
        r.titulo = Leer.texto(m, "titulo", "");
        r.tipo = Leer.texto(m, "tipo", "OTRO");
        r.fecha = Leer.fecha(m, "fecha");
        r.descripcion = Leer.texto(m, "descripcion", "");
        r.profesional = Leer.texto(m, "profesional", "");
        r.adjuntoUrl = Leer.texto(m, "adjuntoUrl", "");
        r.adjuntoNombre = Leer.texto(m, "adjuntoNombre", "");
        r.creadoPor = Leer.texto(m, "creadoPor", "");
        return r;
    }

    public Map<String, Object> aMapa(String uid) {
        Map<String, Object> m = new HashMap<>();
        m.put("titulo", titulo);
        m.put("tipo", tipo);
        m.put("fecha", fecha == null ? new Date() : fecha);
        m.put("descripcion", descripcion);
        m.put("profesional", profesional);
        m.put("adjuntoUrl", adjuntoUrl);
        m.put("adjuntoNombre", adjuntoNombre);
        m.put("creadoPor", uid);
        m.put("creadoEn", FieldValue.serverTimestamp());
        return m;
    }
}
