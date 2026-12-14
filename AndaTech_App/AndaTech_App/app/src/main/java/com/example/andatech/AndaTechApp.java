package com.example.andatech;

import android.app.Application;
import android.util.Log;

import com.example.andatech.servicio.NotificacionesHelper;
import com.example.andatech.util.MapaUtil;
import com.example.andatech.util.RedMonitor;
import com.example.andatech.util.Tema;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.FirebaseFirestoreSettings;
import com.google.firebase.firestore.PersistentCacheSettings;

/**
 * Clase Application: se ejecuta una vez al arrancar el proceso.
 *  - Aplica el tema guardado (día / noche / automático).
 *  - Crea los canales de notificación.
 *  - Configura osmdroid (mapas) y el monitor de conectividad.
 *  - Activa la caché persistente de Firestore (la app funciona sin conexión).
 * (El receptor de batería lo registra el servicio de vigilancia, MonitorService.)
 */
public class AndaTechApp extends Application {
    private static final String TAG = "AndaTechApp";

    @Override
    public void onCreate() {
        super.onCreate();
        Tema.aplicar(this);
        NotificacionesHelper.crearCanales(this);
        MapaUtil.configurar(this);
        RedMonitor.iniciar(this);
        try {
            FirebaseFirestoreSettings ajustes = new FirebaseFirestoreSettings.Builder()
                    .setLocalCacheSettings(PersistentCacheSettings.newBuilder().build())
                    .build();
            FirebaseFirestore.getInstance().setFirestoreSettings(ajustes);
        } catch (IllegalStateException e) {
            Log.w(TAG, "Firestore ya estaba iniciado: " + e.getMessage());
        }
    }
}
