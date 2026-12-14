package com.example.andatech.servicio;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import com.example.andatech.util.Ajustes;
import com.google.firebase.auth.FirebaseAuth;

/** RECEPTOR DE ANUNCIOS del sistema: al encender el móvil (BOOT_COMPLETED) o actualizar la
 *  app vuelve a arrancar el servicio de vigilancia si el usuario lo tenía activado. */
public class ArranqueReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String accion = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(accion) && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(accion)) return;
        if (FirebaseAuth.getInstance().getCurrentUser() == null) return;
        if (!Ajustes.booleano(context, Ajustes.VIGILANCIA, true)) return;
        try {
            MonitorService.iniciar(context);
        } catch (Exception e) {
            Log.w("ArranqueReceiver", "No se pudo iniciar la vigilancia: " + e.getMessage());
        }
    }
}
