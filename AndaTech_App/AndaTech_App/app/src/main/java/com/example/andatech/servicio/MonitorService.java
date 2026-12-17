package com.example.andatech.servicio;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;

import com.example.andatech.R;
import com.example.andatech.datos.Coleccion;
import com.example.andatech.datos.Repositorio;
import com.example.andatech.modelo.Andador;
import com.example.andatech.modelo.Contacto;
import com.example.andatech.modelo.Evento;
import com.example.andatech.modelo.TipoEvento;
import com.example.andatech.modelo.Usuario;
import com.example.andatech.util.Ajustes;
import com.example.andatech.util.Formato;
import com.google.firebase.Timestamp;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.firestore.DocumentChange;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestoreException;
import com.google.firebase.firestore.ListenerRegistration;
import com.google.firebase.firestore.Query;

import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * SERVICIO EN PRIMER PLANO de vigilancia. Mantiene abierta una escucha de Firestore sobre los
 * avisos nuevos de todos los andadores del cuidador y lanza una NOTIFICACIÓN en cuanto la
 * Raspberry Pi registra una caída o un SOS, aunque la app esté cerrada.
 * Registra además un RECEPTOR DE ANUNCIOS de batería del móvil.
 */
public class MonitorService extends Service {
    private static final String TAG = "MonitorService";
    public static final String ACCION_PARAR = "com.example.andatech.PARAR_VIGILANCIA";

    private final Map<String, Andador> andadores = new HashMap<>();
    private final Set<String> notificados = new HashSet<>();
    private ListenerRegistration escuchaEventos, escuchaAndadores, escuchaUsuario;
    private Usuario usuario;
    private BateriaReceiver receptorBateria;
    private Date inicio;
    private boolean consultaSencilla = false;
    private int avisosNotificados = 0;

    public static void iniciar(Context c) {
        ContextCompat.startForegroundService(c, new Intent(c, MonitorService.class));
    }

    public static void parar(Context c) {
        c.stopService(new Intent(c, MonitorService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        receptorBateria = new BateriaReceiver();
        IntentFilter filtro = new IntentFilter();
        filtro.addAction(Intent.ACTION_BATTERY_LOW);
        filtro.addAction(Intent.ACTION_BATTERY_OKAY);
        filtro.addAction(Intent.ACTION_POWER_CONNECTED);
        ContextCompat.registerReceiver(this, receptorBateria, filtro, ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACCION_PARAR.equals(intent.getAction())) {
            Ajustes.guardar(this, Ajustes.VIGILANCIA, false);
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
        int tipo = Build.VERSION.SDK_INT >= 34 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE : 0;
        try {
            ServiceCompat.startForeground(this, NotificacionesHelper.ID_SERVICIO,
                    NotificacionesHelper.servicio(this, getString(R.string.vigilando_andadores, 0)).build(), tipo);
        } catch (Exception e) {
            Log.w(TAG, "No se puede iniciar en primer plano: " + e.getMessage());
            stopSelf();
            return START_NOT_STICKY;
        }
        if (FirebaseAuth.getInstance().getCurrentUser() == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (escuchaEventos == null) empezarEscuchas();
        return START_STICKY;
    }

    private void empezarEscuchas() {
        inicio = new Date(System.currentTimeMillis() - 60 * 1000L);
        escuchaUsuario = Repositorio.usuario().addSnapshotListener((d, e) -> {
            if (d != null && d.exists()) usuario = Usuario.desdeDocumento(d);
        });
        escuchaAndadores = Repositorio.misAndadoresSinOrden().addSnapshotListener((snap, e) -> {
            if (snap == null) return;
            andadores.clear();
            for (DocumentSnapshot d : snap.getDocuments()) andadores.put(d.getId(), Andador.desdeDocumento(d));
            actualizarNotificacionServicio();
        });
        escucharEventos();
    }

    private void escucharEventos() {
        if (escuchaEventos != null) escuchaEventos.remove();
        Query q = Repositorio.db().collectionGroup(Coleccion.EVENTOS)
                .whereArrayContains(Coleccion.CUIDADORES, Repositorio.uid());
        if (!consultaSencilla) {
            q = q.whereGreaterThan(Coleccion.FECHA, new Timestamp(inicio))
                    .orderBy(Coleccion.FECHA, Query.Direction.ASCENDING);
        } else {
            q = q.orderBy(Coleccion.FECHA, Query.Direction.DESCENDING).limit(20);
        }
        escuchaEventos = q.addSnapshotListener((snap, error) -> {
            if (error != null) {
                if (error.getCode() == FirebaseFirestoreException.Code.FAILED_PRECONDITION && !consultaSencilla) {
                    Log.w(TAG, "Índice pendiente, se usa la consulta sencilla: " + error.getMessage());
                    consultaSencilla = true;
                    escucharEventos();
                }
                return;
            }
            if (snap == null || snap.getMetadata().hasPendingWrites()) return;
            for (DocumentChange cambio : snap.getDocumentChanges()) {
                if (cambio.getType() != DocumentChange.Type.ADDED) continue;
                Evento e = Evento.desdeDocumento(cambio.getDocument());
                if (e.fecha == null || e.fecha.before(inicio) || e.leido) continue;
                String clave = e.andadorId + "/" + e.id;
                if (!notificados.add(clave)) continue;
                if (!quiereAviso(e)) continue;
                Andador a = andadores.get(e.andadorId);
                Contacto contacto = a == null ? null : a.persona.contactoPrincipal();
                NotificacionesHelper.mostrar(this, e, contacto == null ? null : contacto.telefono);
                avisosNotificados++;
                actualizarNotificacionServicio();
            }
        });
    }

    /** Respeta las preferencias de notificación guardadas en el perfil (usuarios/{uid}.preferencias). */
    private boolean quiereAviso(Evento e) {
        if (TipoEvento.oculto(e.tipo)) return false;
        if (usuario == null) return true;
        switch (e.tipo) {
            case "CAIDA": return usuario.preferencia("notifCaidas", true);
            case "SOS": return usuario.preferencia("notifSos", true);
            case "TEMPERATURA": return usuario.preferencia("notifTemperatura", true);
            case "BATERIA": return usuario.preferencia("notifBateria", true);
            case "ZONA": return usuario.preferencia("notifZona", true);
            case "OBSTACULO": return false;
            case "NOTA": return false;
            default: return usuario.preferencia("notifOtros", true);
        }
    }

    private void actualizarNotificacionServicio() {
        String texto = getString(R.string.vigilando_andadores, andadores.size());
        if (avisosNotificados > 0) texto += " · " + getString(R.string.ultimo_aviso_a, Formato.hora(new Date()));
        try {
            NotificationManagerCompat.from(this).notify(NotificacionesHelper.ID_SERVICIO,
                    NotificacionesHelper.servicio(this, texto).build());
        } catch (SecurityException ignorada) {
            // sin permiso de notificaciones
        }
    }

    @Override
    public void onDestroy() {
        if (escuchaEventos != null) escuchaEventos.remove();
        if (escuchaAndadores != null) escuchaAndadores.remove();
        if (escuchaUsuario != null) escuchaUsuario.remove();
        try {
            unregisterReceiver(receptorBateria);
        } catch (IllegalArgumentException ignorada) {
            // ya estaba desregistrado
        }
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}