package com.example.andatech.modelo;

import com.example.andatech.util.Texto;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Persona mayor que usa el andador. Es un MAPA dentro del documento andadores/{id}
 *  (campo "persona") con listas internas: contactos, alergias, enfermedades y medicación. */
public class Persona {
    public static final String SEXO_MUJER = "Mujer";
    public static final String SEXO_HOMBRE = "Hombre";
    public static final String SEXO_OTRO = "Otro";

    public String nombre = "";
    public int edad = 0;
    public String sexo = "";
    /** Grado de dependencia (Ley 39/2006): Autónoma, Grado I, Grado II o Grado III. */
    public String nivelDependencia = "";
    public String fotoUrl = "";
    public String grupoSanguineo = "";
    public String notasMedicas = "";
    public List<Contacto> contactos = new ArrayList<>();
    public List<String> alergias = new ArrayList<>();
    public List<String> enfermedades = new ArrayList<>();
    public List<String> medicacion = new ArrayList<>();

    public static Persona desdeMapa(Map<String, Object> m) {
        Persona p = new Persona();
        p.nombre = Leer.texto(m, "nombre", "");
        p.edad = (int) Leer.entero(m, "edad", 0);
        p.sexo = Leer.texto(m, "sexo", "");
        p.nivelDependencia = Leer.texto(m, "nivelDependencia", "");
        p.fotoUrl = Leer.texto(m, "fotoUrl", "");
        p.grupoSanguineo = Leer.texto(m, "grupoSanguineo", "");
        p.notasMedicas = Leer.texto(m, "notasMedicas", "");
        for (Map<String, Object> c : Leer.listaMapas(m, "contactos")) p.contactos.add(Contacto.desdeMapa(c));
        p.alergias = Leer.listaTextos(m, "alergias");
        p.enfermedades = Leer.listaTextos(m, "enfermedades");
        p.medicacion = Leer.listaTextos(m, "medicacion");
        return p;
    }

    public Map<String, Object> aMapa() {
        Map<String, Object> m = new HashMap<>();
        m.put("nombre", nombre);
        m.put("nombreBusqueda", Texto.normalizar(nombre));
        m.put("edad", edad);
        m.put("sexo", sexo);
        m.put("nivelDependencia", nivelDependencia);
        m.put("fotoUrl", fotoUrl);
        m.put("grupoSanguineo", grupoSanguineo);
        m.put("notasMedicas", notasMedicas);
        List<Map<String, Object>> lista = new ArrayList<>();
        for (Contacto c : contactos) lista.add(c.aMapa());
        m.put("contactos", lista);
        m.put("alergias", alergias);
        m.put("enfermedades", enfermedades);
        m.put("medicacion", medicacion);
        return m;
    }

    /** Contacto marcado como principal o, si no hay, el primero de la lista. */
    public Contacto contactoPrincipal() {
        for (Contacto c : contactos) if (c.principal) return c;
        return contactos.isEmpty() ? null : contactos.get(0);
    }

    public String iniciales() {
        return Texto.iniciales(nombre);
    }
}
