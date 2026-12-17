package com.example.andatech.datos;

import android.os.Build;

import androidx.annotation.Nullable;

import com.example.andatech.modelo.Andador;
import com.example.andatech.modelo.Evento;
import com.example.andatech.modelo.RegistroMedico;
import com.example.andatech.modelo.TipoEvento;
import com.example.andatech.util.QrUtil;
import com.example.andatech.util.Texto;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.Timestamp;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.AggregateQuery;
import com.google.firebase.firestore.CollectionReference;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestoreException;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.Query;
import com.google.firebase.firestore.SetOptions;
import com.google.firebase.firestore.WriteBatch;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Acceso a Cloud Firestore: lecturas, escrituras (lotes y transacciones) y CONSULTAS.
 * Todas las consultas filtran por el usuario actual (array-contains "cuidadores") para que
 * las reglas de seguridad puedan comprobarlas.
 */
public final class Repositorio {
    private Repositorio() { }

    public static FirebaseFirestore db() {
        return FirebaseFirestore.getInstance();
    }

    @Nullable
    public static String uid() {
        FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
        return u == null ? null : u.getUid();
    }

    // ---------------------------------------------------------------- usuarios

    /** Nombre del cuidador con sesión iniciada (o su correo) para firmar acciones. */
    public static String nombreVisible() {
        com.google.firebase.auth.FirebaseUser u = com.google.firebase.auth.FirebaseAuth.getInstance().getCurrentUser();
        if (u == null) return "";
        if (u.getDisplayName() != null && !u.getDisplayName().isEmpty()) return u.getDisplayName();
        return u.getEmail() == null ? "" : u.getEmail();
    }

    public static DocumentReference usuario() {
        return db().collection(Coleccion.USUARIOS).document(uid());
    }

    /** Crea o actualiza el perfil con los datos de Firebase Auth y apunta el acceso
     *  (metadatos: fecha, dispositivo, versión, método de inicio de sesión). */
    public static Task<Void> registrarAcceso(String metodo, String versionApp) {
        FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
        if (u == null) return Tasks.forResult(null);
        Map<String, Object> datos = new HashMap<>();
        datos.put("correo", u.getEmail() == null ? "" : u.getEmail());
        if (u.getDisplayName() != null && !u.getDisplayName().isEmpty()) datos.put("nombre", u.getDisplayName());
        if (u.getPhotoUrl() != null) datos.put("fotoProveedor", u.getPhotoUrl().toString());
        datos.put("ultimoAcceso", FieldValue.serverTimestamp());
        datos.put("numeroAccesos", FieldValue.increment(1));
        datos.put("dispositivo", Build.MANUFACTURER + " " + Build.MODEL);
        datos.put("android", Build.VERSION.RELEASE);
        datos.put("versionApp", versionApp);
        datos.put("metodoAcceso", metodo);
        if (u.getMetadata() != null) {
            datos.put("fechaRegistro", new Timestamp(new Date(u.getMetadata().getCreationTimestamp())));
        }
        Map<String, Object> acceso = new HashMap<>();
        acceso.put("fecha", FieldValue.serverTimestamp());
        acceso.put("metodo", metodo);
        acceso.put("dispositivo", Build.MANUFACTURER + " " + Build.MODEL);
        acceso.put("versionApp", versionApp);
        WriteBatch lote = db().batch();
        lote.set(usuario(), datos, SetOptions.merge());
        lote.set(usuario().collection(Coleccion.ACCESOS).document(), acceso);
        return lote.commit();
    }

    public static Task<Void> guardarPerfil(Map<String, Object> campos) {
        campos.put("actualizado", FieldValue.serverTimestamp());
        return usuario().set(campos, SetOptions.merge());
    }

    public static Query ultimosAccesos(int n) {
        return usuario().collection(Coleccion.ACCESOS).orderBy(Coleccion.FECHA, Query.Direction.DESCENDING).limit(n);
    }

    // ---------------------------------------------------------------- andadores

    public static CollectionReference andadores() {
        return db().collection(Coleccion.ANDADORES);
    }

    public static DocumentReference andador(String id) {
        return andadores().document(id);
    }

    /** Andadores del cuidador ordenados por el nombre de la persona (índice compuesto). */
    public static Query misAndadores() {
        return andadores().whereArrayContains(Coleccion.CUIDADORES, uid())
                .orderBy(Coleccion.NOMBRE_BUSQUEDA, Query.Direction.ASCENDING);
    }

    /** Misma consulta sin orden (no necesita índice): se usa si el índice aún no existe. */
    public static Query misAndadoresSinOrden() {
        return andadores().whereArrayContains(Coleccion.CUIDADORES, uid());
    }

    /** BÚSQUEDA POR PREFIJO en Firestore: nombreBusqueda >= "car" y <= "car". */
    public static Query buscarPorNombre(String texto) {
        String t = Texto.normalizar(texto);
        return andadores().whereArrayContains(Coleccion.CUIDADORES, uid())
                .whereGreaterThanOrEqualTo(Coleccion.NOMBRE_BUSQUEDA, t)
                .whereLessThanOrEqualTo(Coleccion.NOMBRE_BUSQUEDA, t + "")
                .orderBy(Coleccion.NOMBRE_BUSQUEDA, Query.Direction.ASCENDING);
    }

    /**
     * Da de alta un andador nuevo en un LOTE atómico:
     *  1) andadores/{id} con cuidadores=[uid] y un código de vinculación
     *  2) usuarios/{uid}.andadores += id
     */
    public static Task<Void> crearAndador(Andador a) {
        String uid = uid();
        Map<String, Object> datos = a.datosEditables();
        datos.put("propietario", uid);
        datos.put("cuidadores", Arrays.asList(uid));
        datos.put("codigoVinculacion", a.codigoVinculacion == null || a.codigoVinculacion.isEmpty()
                ? QrUtil.nuevoCodigo() : a.codigoVinculacion);
        datos.put("fechaAlta", FieldValue.serverTimestamp());
        Map<String, Object> stats = new HashMap<>();
        stats.put("caidas", 0);
        stats.put("segundosAndando", 0);
        datos.put("estadisticas", stats);
        WriteBatch lote = db().batch();
        lote.set(andador(a.id), datos, SetOptions.merge());
        lote.set(usuario(), mapa("andadores", FieldValue.arrayUnion(a.id)), SetOptions.merge());
        return lote.commit();
    }

    /** Otro cuidador se une con el QR compartido. La regla compara "codigoUsado" con el código
     *  guardado y solo deja añadir el propio uid a la lista. */
    public static Task<Void> unirseConCodigo(String andadorId, String codigo) {
        Map<String, Object> cambios = new HashMap<>();
        cambios.put("cuidadores", FieldValue.arrayUnion(uid()));
        // "código:uid" → la regla exige conocer el código y es distinto para cada cuidador
        cambios.put("codigoUsado", codigo + ":" + uid());
        return andador(andadorId).update(cambios)
                .continueWithTask(t -> {
                    if (!t.isSuccessful()) return t;
                    return usuario().set(mapa("andadores", FieldValue.arrayUnion(andadorId)), SetOptions.merge());
                });
    }

    public static final String VINCULO_CREADO = "creado";
    public static final String VINCULO_UNIDO = "unido";
    public static final String VINCULO_RECLAMADO = "reclamado";
    public static final String VINCULO_YA_ERA = "ya_era";

    /**
     * Alta de un andador a partir de su ID y su código (leídos del QR del andador):
     *  1. Se lee el documento. Las reglas dejan leer un documento que NO existe, así que si no
     *     existe → se CREA con ese ID y ese código.
     *  2. Si existe y ya soy cuidador → no hay nada que hacer.
     *  3. Si existe y no soy cuidador (PERMISSION_DENIED) → me UNO con el código. Si el
     *     andador no tenía propietario (lo creó la Raspberry Pi) lo RECLAMO con mis datos.
     */
    public static Task<String> vincular(Andador a, String codigo) {
        return andador(a.id).get().continueWithTask(lectura -> {
            if (lectura.isSuccessful()) {
                DocumentSnapshot d = lectura.getResult();
                if (d == null || !d.exists()) {
                    a.codigoVinculacion = codigo;
                    return crearAndador(a).continueWith(t -> {
                        if (!t.isSuccessful()) throw t.getException();
                        return VINCULO_CREADO;
                    });
                }
                return completarSiNoTieneDueno(a, d, VINCULO_YA_ERA);
            }
            Exception e = lectura.getException();
            boolean denegado = e instanceof FirebaseFirestoreException
                    && ((FirebaseFirestoreException) e).getCode() == FirebaseFirestoreException.Code.PERMISSION_DENIED;
            if (!denegado) return Tasks.forException(e);
            return unirseConCodigo(a.id, codigo)
                    .continueWithTask(t -> {
                        if (!t.isSuccessful()) throw t.getException();
                        return andador(a.id).get();
                    })
                    .continueWithTask(t -> {
                        if (!t.isSuccessful()) throw t.getException();
                        DocumentSnapshot d = t.getResult();
                        // Los avisos antiguos pasan a incluir al nuevo cuidador (consulta de grupo)
                        Andador actual = Andador.desdeDocumento(d);
                        sincronizarCuidadoresEventos(actual);
                        return completarSiNoTieneDueno(a, d, VINCULO_UNIDO);
                    });
        });
    }

    private static Task<String> completarSiNoTieneDueno(Andador a, DocumentSnapshot d, String resultado) {
        String propietario = d.getString("propietario");
        if (propietario != null && !propietario.isEmpty()) return Tasks.forResult(resultado);
        Map<String, Object> datos = a.datosEditables();
        datos.put("propietario", uid());
        datos.put("fechaAlta", FieldValue.serverTimestamp());
        return andador(a.id).update(datos).continueWith(t -> {
            if (!t.isSuccessful()) throw t.getException();
            return VINCULO_RECLAMADO;
        });
    }

    public static Task<Void> actualizarAndador(String id, Map<String, Object> cambios) {
        cambios.put("actualizado", FieldValue.serverTimestamp());
        return andador(id).update(cambios);
    }

    public static Task<Void> regenerarCodigo(String id) {
        return andador(id).update("codigoVinculacion", QrUtil.nuevoCodigo());
    }

    /** Deja de seguir el andador (otro cuidador sigue teniéndolo). */
    public static Task<Void> desvincular(String id) {
        final String yo = uid();
        // 1) Se quita el cuidador de los avisos ya guardados (mientras aún tiene permiso)
        return andador(id).get().continueWithTask(t -> {
            if (!t.isSuccessful() || t.getResult() == null || !t.getResult().exists()) return Tasks.forResult(null);
            Andador a = Andador.desdeDocumento(t.getResult());
            a.cuidadores.remove(yo);
            return sincronizarCuidadoresEventos(a);
        }).continueWithTask(t -> {
            // 2) Se quita del andador y de su perfil en un lote atómico
            WriteBatch lote = db().batch();
            lote.update(andador(id), "cuidadores", FieldValue.arrayRemove(yo));
            lote.set(usuario(), mapa("andadores", FieldValue.arrayRemove(id)), SetOptions.merge());
            return lote.commit();
        });
    }

    /** Borra el andador y sus SUBCOLECCIONES (Firestore no las borra en cascada). */
    public static Task<Void> eliminarAndador(String id) {
        DocumentReference ref = andador(id);
        List<Task<Void>> borrados = new ArrayList<>();
        for (String sub : new String[]{Coleccion.EVENTOS, Coleccion.DIARIO, Coleccion.LECTURAS, Coleccion.HISTORIAL_MEDICO}) {
            borrados.add(borrarColeccion(ref.collection(sub)));
        }
        return Tasks.whenAll(borrados).continueWithTask(t -> {
            WriteBatch lote = db().batch();
            lote.delete(ref);
            lote.set(usuario(), mapa("andadores", FieldValue.arrayRemove(id)), SetOptions.merge());
            return lote.commit();
        });
    }

    /** Borra una subcolección de 200 en 200 documentos. Cada borrado es una escritura
     *  independiente: así las reglas (que consultan el andador con get()) no superan el
     *  límite de accesos que tiene un lote. */
    private static Task<Void> borrarColeccion(CollectionReference col) {
        return col.limit(200).get().continueWithTask(t -> {
            if (!t.isSuccessful() || t.getResult() == null || t.getResult().isEmpty()) return Tasks.forResult(null);
            List<Task<Void>> borrados = new ArrayList<>();
            for (DocumentSnapshot d : t.getResult().getDocuments()) borrados.add(d.getReference().delete());
            boolean quedanMas = t.getResult().size() >= 200;
            return Tasks.whenAll(borrados).continueWithTask(t2 -> quedanMas ? borrarColeccion(col) : Tasks.<Void>forResult(null));
        });
    }

    /** Zona segura (geovalla). La Raspberry Pi genera un aviso ZONA si el andador sale de ella. */
    public static Task<Void> guardarZonaSegura(String id, double lat, double lon, double radio, boolean activa) {
        Map<String, Object> zona = new HashMap<>();
        zona.put("lat", lat);
        zona.put("lon", lon);
        zona.put("radio", radio);
        zona.put("activa", activa);
        return andador(id).update("zonaSegura", zona);
    }

    // ---------------------------------------------------------------- eventos (avisos)

    public static CollectionReference eventos(String andadorId) {
        return andador(andadorId).collection(Coleccion.EVENTOS);
    }

    /** Últimos avisos de TODOS mis andadores: consulta de GRUPO DE COLECCIONES. */
    public static Query ultimosEventos(int n) {
        return db().collectionGroup(Coleccion.EVENTOS)
                .whereArrayContains(Coleccion.CUIDADORES, uid())
                .orderBy(Coleccion.FECHA, Query.Direction.DESCENDING)
                .limit(n);
    }

    /** Avisos sin leer (para el contador del banner superior). */
    public static Query noLeidos() {
        return db().collectionGroup(Coleccion.EVENTOS)
                .whereArrayContains(Coleccion.CUIDADORES, uid())
                .whereEqualTo(Coleccion.LEIDO, false)
                .limit(300);
    }

    /** CONSULTA DE AGREGACIÓN: número de caídas de un andador (el servidor cuenta, no se
     *  descargan los documentos). */
    public static AggregateQuery contarCaidas(String andadorId, Date desde) {
        Query q = eventos(andadorId).whereEqualTo(Coleccion.TIPO, TipoEvento.CAIDA);
        if (desde != null) q = q.whereGreaterThanOrEqualTo(Coleccion.FECHA, new Timestamp(desde));
        return q.count();
    }

    public static Task<Void> marcarLeido(Evento e, boolean leido) {
        if (e.referencia == null) return Tasks.forResult(null);
        return e.referencia.update(Coleccion.LEIDO, leido);
    }

    public static Task<Void> marcarAtendido(Evento e) {
        if (e.referencia == null) return Tasks.forResult(null);
        Map<String, Object> cambios = new HashMap<>();
        cambios.put("atendido", true);
        cambios.put("leido", true);
        cambios.put("atendidoPor", nombreVisible());
        cambios.put("atendidoPorUid", uid());
        cambios.put("atendidoEn", FieldValue.serverTimestamp());
        return e.referencia.update(cambios);
    }

    /** Marca como leídos varios avisos en lotes de 450 escrituras. */
    public static Task<Void> marcarTodosLeidos(List<Evento> lista) {
        List<Task<Void>> tareas = new ArrayList<>();
        WriteBatch lote = db().batch();
        int n = 0;
        for (Evento e : lista) {
            if (e.leido || e.referencia == null) continue;
            lote.update(e.referencia, Coleccion.LEIDO, true);
            if (++n % 450 == 0) {
                tareas.add(lote.commit());
                lote = db().batch();
            }
        }
        tareas.add(lote.commit());
        return Tasks.whenAll(tareas);
    }

    /** Nota manual del cuidador (por ejemplo "Ha dormido mal"). */
    public static Task<DocumentReference> anadirNota(Andador a, String texto) {
        Map<String, Object> e = new HashMap<>();
        e.put("tipo", TipoEvento.NOTA);
        e.put("gravedad", "INFO");
        e.put("titulo", "Nota del cuidador");
        e.put("descripcion", texto);
        e.put("fecha", FieldValue.serverTimestamp());
        e.put("leido", true);
        e.put("atendido", true);
        e.put("andadorId", a.id);
        e.put("andadorNombre", a.nombreVisible());
        e.put("personaNombre", a.persona.nombre);
        e.put("cuidadores", a.cuidadores);
        e.put("origen", "app");
        e.put("autor", uid());
        return eventos(a.id).add(e);
    }

    /** Tras unirse a un andador, copia la lista de cuidadores en sus avisos antiguos para
     *  que aparezcan también en la consulta de grupo de colecciones. */
    public static Task<Void> sincronizarCuidadoresEventos(Andador a) {
        // Actualizaciones independientes (no en lote): la regla de esta operación consulta el
        // documento del andador y un lote grande superaría el límite de accesos de las reglas.
        return eventos(a.id).orderBy(Coleccion.FECHA, Query.Direction.DESCENDING).limit(200).get()
                .continueWithTask(t -> {
                    if (!t.isSuccessful() || t.getResult() == null) return Tasks.forResult(null);
                    List<Task<Void>> cambios = new ArrayList<>();
                    for (DocumentSnapshot d : t.getResult().getDocuments()) {
                        cambios.add(d.getReference().update(Coleccion.CUIDADORES, a.cuidadores));
                    }
                    return Tasks.whenAll(cambios);
                });
    }

    // ---------------------------------------------------------------- estadísticas e historial

    /** Estadísticas diarias desde una fecha (consulta por rango). */
    public static Query diario(String andadorId, Date desde) {
        return andador(andadorId).collection(Coleccion.DIARIO)
                .whereGreaterThanOrEqualTo(Coleccion.FECHA, new Timestamp(desde))
                .orderBy(Coleccion.FECHA, Query.Direction.ASCENDING);
    }

    /** Recorrido: últimas lecturas con posición. */
    public static Query lecturas(String andadorId, Date desde, int limite) {
        return andador(andadorId).collection(Coleccion.LECTURAS)
                .whereGreaterThanOrEqualTo(Coleccion.FECHA, new Timestamp(desde))
                .orderBy(Coleccion.FECHA, Query.Direction.ASCENDING)
                .limit(limite);
    }

    public static CollectionReference historialMedico(String andadorId) {
        return andador(andadorId).collection(Coleccion.HISTORIAL_MEDICO);
    }

    /** Historial médico filtrable por tipo (consulta configurable con índice compuesto). */
    public static Query historialMedico(String andadorId, @Nullable String tipo) {
        Query q = historialMedico(andadorId);
        if (tipo != null) q = q.whereEqualTo(Coleccion.TIPO, tipo);
        return q.orderBy(Coleccion.FECHA, Query.Direction.DESCENDING);
    }

    public static Task<DocumentReference> anadirRegistroMedico(String andadorId, RegistroMedico r) {
        return historialMedico(andadorId).add(r.aMapa(uid()));
    }

    public static Task<Void> borrarRegistroMedico(String andadorId, String registroId) {
        return historialMedico(andadorId).document(registroId).delete();
    }

    // ---------------------------------------------------------------- utilidades

    public static Map<String, Object> mapa(String clave, Object valor) {
        Map<String, Object> m = new HashMap<>();
        m.put(clave, valor);
        return m;
    }
}