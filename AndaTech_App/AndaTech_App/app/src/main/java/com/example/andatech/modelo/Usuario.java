package com.example.andatech.modelo;

import com.google.firebase.firestore.DocumentSnapshot;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * Perfil del cuidador: COLECCIÓN RAÍZ usuarios/{uid}. Guarda los METADATOS del usuario
 * (rol, parentesco, preferencias, fechas, dispositivo) y la LISTA de andadores vinculados.
 * Cada inicio de sesión añade un documento a la SUBCOLECCIÓN usuarios/{uid}/accesos.
 */
public class Usuario {
    public String uid = "";
    public String nombre = "";
    public String correo = "";
    public String telefono = "";
    public String fotoUrl = "";
    /** Foto de Google / X (se usa si el usuario no ha subido una propia). */
    public String fotoProveedor = "";
    public String rol = "cuidador";
    public String parentesco = "";
    public String centro = "";
    public List<String> andadores = new ArrayList<>();
    public Map<String, Object> preferencias;
    public Date fechaRegistro, ultimoAcceso;
    public long numeroAccesos;
    public String dispositivo = "";

    public static Usuario desdeDocumento(DocumentSnapshot d) {
        Usuario u = new Usuario();
        u.uid = d.getId();
        Map<String, Object> m = d.getData();
        if (m == null) return u;
        u.nombre = Leer.texto(m, "nombre", "");
        u.correo = Leer.texto(m, "correo", "");
        u.telefono = Leer.texto(m, "telefono", "");
        u.fotoUrl = Leer.texto(m, "fotoUrl", "");
        u.fotoProveedor = Leer.texto(m, "fotoProveedor", "");
        u.rol = Leer.texto(m, "rol", "cuidador");
        u.parentesco = Leer.texto(m, "parentesco", "");
        u.centro = Leer.texto(m, "centro", "");
        u.andadores = Leer.listaTextos(m, "andadores");
        u.preferencias = Leer.mapa(m, "preferencias");
        u.fechaRegistro = Leer.fecha(m, "fechaRegistro");
        u.ultimoAcceso = Leer.fecha(m, "ultimoAcceso");
        u.numeroAccesos = Leer.entero(m, "numeroAccesos", 0);
        u.dispositivo = Leer.texto(m, "dispositivo", "");
        return u;
    }

    public boolean preferencia(String clave, boolean porDefecto) {
        return Leer.booleano(preferencias, clave, porDefecto);
    }

    /** Foto que se muestra: la subida por el usuario o, si no hay, la del proveedor. */
    public String fotoVisible() {
        return fotoUrl != null && !fotoUrl.isEmpty() ? fotoUrl : (fotoProveedor == null ? "" : fotoProveedor);
    }
}
