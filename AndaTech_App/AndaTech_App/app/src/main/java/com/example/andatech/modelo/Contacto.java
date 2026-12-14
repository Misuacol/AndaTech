package com.example.andatech.modelo;

import java.util.HashMap;
import java.util.Map;

/** Contacto de emergencia de la persona mayor. Se guarda como LISTA DE MAPAS dentro del
 *  documento del andador (campo persona.contactos). */
public class Contacto {
    public String nombre = "";
    public String telefono = "";
    public String relacion = "";
    public boolean principal = false;

    public Contacto() { }

    public Contacto(String nombre, String telefono, String relacion, boolean principal) {
        this.nombre = nombre;
        this.telefono = telefono;
        this.relacion = relacion;
        this.principal = principal;
    }

    public static Contacto desdeMapa(Map<String, Object> m) {
        Contacto c = new Contacto();
        c.nombre = Leer.texto(m, "nombre", "");
        c.telefono = Leer.texto(m, "telefono", "");
        c.relacion = Leer.texto(m, "relacion", "");
        c.principal = Leer.booleano(m, "principal", false);
        return c;
    }

    public Map<String, Object> aMapa() {
        Map<String, Object> m = new HashMap<>();
        m.put("nombre", nombre);
        m.put("telefono", telefono);
        m.put("relacion", relacion);
        m.put("principal", principal);
        return m;
    }
}
