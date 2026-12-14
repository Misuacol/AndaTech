package com.example.andatech.servicio;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import com.example.andatech.R;

/**
 * RECEPTOR DE ANUNCIOS de batería del MÓVIL del cuidador (se registra dinámicamente desde el
 * servicio de vigilancia, porque desde Android 8 no se puede declarar en el manifiesto).
 * Si el móvil se queda sin batería, el cuidador dejaría de recibir los avisos del andador.
 */
public class BateriaReceiver extends BroadcastReceiver {
    private static final int ID_AVISO = 2001;

    @Override
    public void onReceive(Context context, Intent intent) {
        String accion = intent.getAction();
        if (accion == null) return;
        switch (accion) {
            case Intent.ACTION_BATTERY_LOW:
                NotificacionesHelper.avisoSistema(context, ID_AVISO,
                        context.getString(R.string.bateria_movil_baja),
                        context.getString(R.string.bateria_movil_baja_texto));
                break;
            case Intent.ACTION_BATTERY_OKAY:
            case Intent.ACTION_POWER_CONNECTED:
                androidx.core.app.NotificationManagerCompat.from(context).cancel(ID_AVISO);
                break;
            default:
                break;
        }
        Log.d("BateriaReceiver", "Anuncio recibido: " + accion);
    }
}
