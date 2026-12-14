package com.example.andatech.modelo;

import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.GeoPoint;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Documento de la COLECCIÓN RAÍZ "andadores/{andadorId}".
 * El id coincide con el que usa el hardware en MQTT (andatech/{andadorId}/...), por eso el QR
 * del andador lleva ese id. Estructura:
 * <pre>
 *  nombre, modelo, codigoVinculacion, propietario, fechaAlta
 *  cuidadores: [uid, uid...]            ← LISTA en el documento (consultas array-contains y reglas)
 *  persona: {nombre, nombreBusqueda, edad, sexo, nivelDependencia, fotoUrl,
 *            contactos:[{...}], alergias:[...], enfermedades:[...], medicacion:[...], ...}
 *  estado: {temperatura, humedad, bateria, luz, distancia, inclinacion, ultimaConexion}
 *  ubicacion: GeoPoint, ubicacionFuente, ubicacionFecha
 *  zonaSegura: {lat, lon, radio, activa}
 *  estadisticas: {caidas, caidasLeves, caidasModeradas, caidasGraves, sos, segundosAndando...}
 *  ultimoEvento: {tipo, gravedad, titulo, fecha}
 *  hoy: {dia, segundosAndando, caidas}
 *  SUBCOLECCIONES: eventos, diario, lecturas, historialMedico
 * </pre>
 */
public class Andador {
    public String id = "";
    public String nombre = "";
    public String modelo = "";
    public String codigoVinculacion = "";
    public String propietario = "";
    public List<String> cuidadores = new ArrayList<>();
    public Date fechaAlta;
    public Persona persona = new Persona();
    public EstadoAndador estado = new EstadoAndador();
    public Double lat, lon;
    public String ubicacionFuente = "";
    public Date ubicacionFecha;
    public boolean zonaActiva;
    public Double zonaLat, zonaLon;
    public double zonaRadio = 300;
    public Estadisticas estadisticas = new Estadisticas();
    /** Resumen del día actual (mapa "hoy" que mantiene la Raspberry Pi). */
    public String hoyDia = "";
    public long hoySegundosAndando, hoyCaidas;
    public String ultimoTipo = "", ultimoGravedad = "", ultimoTitulo = "";
    public Date ultimoFecha;
    /** Documento creado por la Raspberry Pi y todavía sin cuidadores: se puede reclamar. */
    public boolean sinDueno;

    public static Andador desdeDocumento(DocumentSnapshot d) {
        Andador a = new Andador();
        a.id = d.getId();
        Map<String, Object> m = d.getData();
        if (m == null) return a;
        a.nombre = Leer.texto(m, "nombre", "");
        a.modelo = Leer.texto(m, "modelo", "");
        a.codigoVinculacion = Leer.texto(m, "codigoVinculacion", "");
        a.propietario = Leer.texto(m, "propietario", "");
        a.cuidadores = Leer.listaTextos(m, "cuidadores");
        a.sinDueno = a.cuidadores.isEmpty();
        a.fechaAlta = Leer.fecha(m, "fechaAlta");
        a.persona = Persona.desdeMapa(Leer.mapa(m, "persona"));
        a.estado = EstadoAndador.desdeMapa(Leer.mapa(m, "estado"));
        GeoPoint g = Leer.punto(m, "ubicacion");
        if (g != null) {
            a.lat = g.getLatitude();
            a.lon = g.getLongitude();
        }
        a.ubicacionFuente = Leer.texto(m, "ubicacionFuente", "");
        a.ubicacionFecha = Leer.fecha(m, "ubicacionFecha");
        Map<String, Object> zona = Leer.mapa(m, "zonaSegura");
        a.zonaActiva = Leer.booleano(zona, "activa", false);
        a.zonaLat = Leer.doble(zona, "lat");
        a.zonaLon = Leer.doble(zona, "lon");
        Double radio = Leer.doble(zona, "radio");
        if (radio != null) a.zonaRadio = radio;
        a.estadisticas = Estadisticas.desdeMapa(Leer.mapa(m, "estadisticas"));
        Map<String, Object> hoy = Leer.mapa(m, "hoy");
        a.hoyDia = Leer.texto(hoy, "dia", "");
        a.hoySegundosAndando = Leer.entero(hoy, "segundosAndando", 0);
        a.hoyCaidas = Leer.entero(hoy, "caidas", 0);
        Map<String, Object> ultimo = Leer.mapa(m, "ultimoEvento");
        a.ultimoTipo = Leer.texto(ultimo, "tipo", "");
        a.ultimoGravedad = Leer.texto(ultimo, "gravedad", "");
        a.ultimoTitulo = Leer.texto(ultimo, "titulo", "");
        a.ultimoFecha = Leer.fecha(ultimo, "fecha");
        return a;
    }

    /** Campos que escribe la app al crear o editar (nunca toca estado ni estadísticas, que son de la Raspberry). */
    public Map<String, Object> datosEditables() {
        Map<String, Object> m = new HashMap<>();
        m.put("nombre", nombre);
        m.put("modelo", modelo);
        m.put("persona", persona.aMapa());
        m.put("actualizado", FieldValue.serverTimestamp());
        return m;
    }

    /** Segundos andados hoy (0 si el resumen es de otro día). */
    public long segundosHoy(String claveHoy) {
        return claveHoy.equals(hoyDia) ? hoySegundosAndando : 0;
    }

    public long caidasHoy(String claveHoy) {
        return claveHoy.equals(hoyDia) ? hoyCaidas : 0;
    }

    public boolean tieneUbicacion() {
        return lat != null && lon != null && !(lat == 0 && lon == 0);
    }

    public String nombreVisible() {
        return nombre == null || nombre.isEmpty() ? id : nombre;
    }

    /** Caída o SOS en las últimas 24 h: el anillo de la historia se pinta de rojo. */
    public boolean alertaReciente() {
        if (ultimoFecha == null) return false;
        boolean critico = "CAIDA".equals(ultimoTipo) || "SOS".equals(ultimoTipo);
        return critico && System.currentTimeMillis() - ultimoFecha.getTime() < 24 * 3600 * 1000L;
    }
}
