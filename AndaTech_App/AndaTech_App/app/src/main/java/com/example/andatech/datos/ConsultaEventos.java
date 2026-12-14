package com.example.andatech.datos;

import android.content.Context;
import android.os.Bundle;

import androidx.annotation.Nullable;

import com.example.andatech.R;
import com.example.andatech.modelo.Evento;
import com.example.andatech.modelo.Gravedad;
import com.example.andatech.util.Formato;
import com.example.andatech.util.GravedadUi;
import com.google.firebase.Timestamp;
import com.google.firebase.firestore.Query;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * CONSULTA CONFIGURABLE DESDE LA APP sobre los avisos. El usuario elige los filtros con chips
 * y la consulta de Firestore se construye a partir de ellos:
 * <pre>
 *  collectionGroup("eventos")                      (o la subcolección de un andador)
 *     .whereArrayContains("cuidadores", uid)      seguridad: solo mis andadores
 *     [.whereEqualTo("andadorId", id)]
 *     [.whereEqualTo("tipo", "CAIDA")]
 *     [.whereEqualTo("gravedad", "GRAVE")]
 *     [.whereEqualTo("leido", false)]
 *     [.whereGreaterThanOrEqualTo("fecha", desde)] [.whereLessThanOrEqualTo("fecha", hasta)]
 *     .orderBy("fecha", DESC|ASC).limit(n)
 * </pre>
 * Cada combinación necesita un ÍNDICE COMPUESTO (firebase/firestore.indexes.json). Si falta
 * alguno, EscuchaEventos repite la consulta sin esos filtros y los aplica en el móvil.
 */
public class ConsultaEventos {
    @Nullable public String andadorId;
    @Nullable public String tipo;
    @Nullable public String gravedad;
    public boolean soloNoLeidos;
    @Nullable public Date desde;
    @Nullable public Date hasta;
    public boolean ascendente;
    public int limite = 150;
    /** true: consulta la subcolección andadores/{andadorId}/eventos en lugar del grupo. */
    public boolean subcoleccion;

    public static ConsultaEventos todas() {
        return new ConsultaEventos();
    }

    public static ConsultaEventos deAndador(String andadorId) {
        ConsultaEventos c = new ConsultaEventos();
        c.andadorId = andadorId;
        c.subcoleccion = true;
        return c;
    }

    /** Consulta completa (todos los filtros en el servidor). */
    public Query construir() {
        Query q = base();
        if (tipo != null) q = q.whereEqualTo(Coleccion.TIPO, tipo);
        if (gravedad != null) q = q.whereEqualTo(Coleccion.GRAVEDAD, gravedad);
        if (soloNoLeidos) q = q.whereEqualTo(Coleccion.LEIDO, false);
        if (desde != null) q = q.whereGreaterThanOrEqualTo(Coleccion.FECHA, new Timestamp(desde));
        if (hasta != null) q = q.whereLessThanOrEqualTo(Coleccion.FECHA, new Timestamp(hasta));
        return q.orderBy(Coleccion.FECHA, ascendente ? Query.Direction.ASCENDING : Query.Direction.DESCENDING)
                .limit(limite);
    }

    /** Plan B: solo orden por fecha (un único índice). El resto se filtra en el móvil. */
    public Query construirSimple() {
        return base().orderBy(Coleccion.FECHA, Query.Direction.DESCENDING).limit(400);
    }

    /** Plan C: sin orden (no necesita ningún índice compuesto). */
    public Query construirMinima() {
        return base().limit(400);
    }

    private Query base() {
        if (subcoleccion && andadorId != null) {
            return Repositorio.eventos(andadorId);
        }
        Query q = Repositorio.db().collectionGroup(Coleccion.EVENTOS)
                .whereArrayContains(Coleccion.CUIDADORES, Repositorio.uid());
        if (andadorId != null) q = q.whereEqualTo(Coleccion.ANDADOR_ID, andadorId);
        return q;
    }

    /** Mismos filtros aplicados en el móvil (planes B y C). */
    public boolean cumple(Evento e) {
        if (andadorId != null && !andadorId.equals(e.andadorId)) return false;
        if (tipo != null && !tipo.equals(e.tipo)) return false;
        if (gravedad != null && !gravedad.equals(Gravedad.normalizar(e.gravedad))) return false;
        if (soloNoLeidos && e.leido) return false;
        if (desde != null && (e.fecha == null || e.fecha.before(desde))) return false;
        return hasta == null || (e.fecha != null && !e.fecha.after(hasta));
    }

    public boolean tieneFiltros() {
        return tipo != null || gravedad != null || soloNoLeidos || desde != null || hasta != null
                || (andadorId != null && !subcoleccion);
    }

    public void limpiar() {
        tipo = null;
        gravedad = null;
        soloNoLeidos = false;
        desde = null;
        hasta = null;
        ascendente = false;
        if (!subcoleccion) andadorId = null;
    }

    /** Resumen legible de los filtros activos, por ejemplo "Caídas · Grave · desde 1 dic". */
    public String describir(Context c, @Nullable String nombreAndador) {
        List<String> partes = new ArrayList<>();
        if (nombreAndador != null && !subcoleccion) partes.add(nombreAndador);
        if (tipo != null) partes.add(c.getString(GravedadUi.nombreTipo(tipo)));
        if (gravedad != null) partes.add(c.getString(GravedadUi.etiqueta(gravedad)));
        if (soloNoLeidos) partes.add(c.getString(R.string.filtro_no_leidos));
        if (desde != null) partes.add(c.getString(R.string.desde_fecha, Formato.fecha(desde)));
        if (hasta != null) partes.add(c.getString(R.string.hasta_fecha, Formato.fecha(hasta)));
        if (partes.isEmpty()) return c.getString(R.string.filtro_todos_los_avisos);
        StringBuilder sb = new StringBuilder();
        for (String p : partes) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(p);
        }
        return sb.toString();
    }

    // ---- CICLO DE VIDA: se guarda en onSaveInstanceState para no perder los filtros al girar

    public Bundle aBundle() {
        Bundle b = new Bundle();
        b.putString("andadorId", andadorId);
        b.putString("tipo", tipo);
        b.putString("gravedad", gravedad);
        b.putBoolean("soloNoLeidos", soloNoLeidos);
        b.putLong("desde", desde == null ? -1 : desde.getTime());
        b.putLong("hasta", hasta == null ? -1 : hasta.getTime());
        b.putBoolean("ascendente", ascendente);
        b.putBoolean("subcoleccion", subcoleccion);
        return b;
    }

    public static ConsultaEventos desdeBundle(@Nullable Bundle b) {
        ConsultaEventos c = new ConsultaEventos();
        if (b == null) return c;
        c.andadorId = b.getString("andadorId");
        c.tipo = b.getString("tipo");
        c.gravedad = b.getString("gravedad");
        c.soloNoLeidos = b.getBoolean("soloNoLeidos");
        long d = b.getLong("desde", -1);
        long h = b.getLong("hasta", -1);
        c.desde = d < 0 ? null : new Date(d);
        c.hasta = h < 0 ? null : new Date(h);
        c.ascendente = b.getBoolean("ascendente");
        c.subcoleccion = b.getBoolean("subcoleccion");
        return c;
    }
}
