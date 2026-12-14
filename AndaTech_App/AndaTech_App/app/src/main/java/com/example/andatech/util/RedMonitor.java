package com.example.andatech.util;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import androidx.annotation.NonNull;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

/** Vigila la conexión a Internet del móvil (ConnectivityManager.NetworkCallback) para mostrar
 *  un aviso "Sin conexión" en la app. */
public final class RedMonitor {
    private static final MutableLiveData<Boolean> conectado = new MutableLiveData<>(true);
    private static boolean iniciado = false;

    private RedMonitor() { }

    public static LiveData<Boolean> conectado() {
        return conectado;
    }

    public static synchronized void iniciar(Context c) {
        if (iniciado) return;
        ConnectivityManager cm = (ConnectivityManager) c.getApplicationContext().getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return;
        iniciado = true;
        Network activa = cm.getActiveNetwork();
        NetworkCapabilities cap = activa == null ? null : cm.getNetworkCapabilities(activa);
        conectado.postValue(cap != null && cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET));
        cm.registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(@NonNull Network network) {
                conectado.postValue(true);
            }

            @Override
            public void onLost(@NonNull Network network) {
                conectado.postValue(false);
            }
        });
    }
}
