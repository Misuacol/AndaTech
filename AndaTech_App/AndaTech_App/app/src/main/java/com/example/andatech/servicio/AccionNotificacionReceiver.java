package com.example.andatech.servicio;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import androidx.core.app.NotificationManagerCompat;

import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;

import java.util.HashMap;
import java.util.Map;

/** RECEPTOR DE ANUNCIOS de la acción "Atendido" de la notificación: marca el aviso en
 *  Firestore sin abrir la app. */
public class AccionNotificacionReceiver extends BroadcastReceiver {
    public static final String ACCION_ATENDIDO = "com.example.andatech.ATENDIDO";
    public static final String EXTRA_RUTA = "ruta";
    public static final String EXTRA_ID_NOTIF = "idNotif";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!ACCION_ATENDIDO.equals(intent.getAction())) return;
        String ruta = intent.getStringExtra(EXTRA_RUTA);
        int id = intent.getIntExtra(EXTRA_ID_NOTIF, 0);
        NotificationManagerCompat.from(context).cancel(id);
        if (ruta == null || FirebaseAuth.getInstance().getCurrentUser() == null) return;
        final PendingResult pendiente = goAsync();
        Map<String, Object> cambios = new HashMap<>();
        cambios.put("atendido", true);
        cambios.put("leido", true);
        cambios.put("atendidoPor", com.example.andatech.datos.Repositorio.nombreVisible());
        cambios.put("atendidoPorUid", FirebaseAuth.getInstance().getCurrentUser().getUid());
        cambios.put("atendidoEn", FieldValue.serverTimestamp());
        FirebaseFirestore.getInstance().document(ruta).update(cambios)
                .addOnCompleteListener(t -> pendiente.finish());
    }
}
