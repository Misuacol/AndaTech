package com.example.andatech.util;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;

/**
 * SENSOR del móvil: el sensor de luz ambiente (TYPE_LIGHT) cambia la app a modo noche cuando
 * hay poca luz y a modo día cuando vuelve la luz. Solo actúa si el tema está en "Automático".
 * Es un observador del CICLO DE VIDA: se registra en onResume y se libera en onPause para no
 * gastar batería.
 * Usa histéresis (dos umbrales) y exige 3 s seguidos para no parpadear con sombras.
 */
public class SensorLuzTema implements SensorEventListener, DefaultLifecycleObserver {
    private static final String TAG = "SensorLuzTema";
    public static final float LUX_NOCHE = 12f;
    public static final float LUX_DIA = 60f;
    private static final long CONFIRMACION_MS = 3000;

    private final Context contexto;
    private final SensorManager gestor;
    private final Sensor sensor;
    private long desde = 0;
    private Boolean candidato = null;
    private float ultimoLux = -1;

    public SensorLuzTema(Context c) {
        contexto = c.getApplicationContext();
        gestor = (SensorManager) contexto.getSystemService(Context.SENSOR_SERVICE);
        sensor = gestor == null ? null : gestor.getDefaultSensor(Sensor.TYPE_LIGHT);
    }

    public boolean disponible() {
        return sensor != null;
    }

    public float ultimoLux() {
        return ultimoLux;
    }

    @Override
    public void onResume(@NonNull LifecycleOwner owner) {
        if (sensor != null && Tema.AUTO.equals(Tema.modo(contexto))) {
            gestor.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL);
            Log.d(TAG, "Sensor de luz registrado");
        }
    }

    @Override
    public void onPause(@NonNull LifecycleOwner owner) {
        if (gestor != null) gestor.unregisterListener(this);
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        float lux = event.values[0];
        ultimoLux = lux;
        Boolean quiereNoche = null;
        if (lux <= LUX_NOCHE) quiereNoche = true;
        else if (lux >= LUX_DIA) quiereNoche = false;
        if (quiereNoche == null) {           // zona intermedia: se mantiene el modo actual
            candidato = null;
            return;
        }
        boolean noche = Tema.esNoche(contexto);
        if (quiereNoche == noche) {
            candidato = null;
            return;
        }
        long ahora = SystemClock.elapsedRealtime();
        if (candidato == null || candidato != quiereNoche) {
            candidato = quiereNoche;
            desde = ahora;
        } else if (ahora - desde >= CONFIRMACION_MS) {
            Log.d(TAG, "Luz " + lux + " lx -> modo " + (quiereNoche ? "noche" : "día"));
            Ajustes.guardar(contexto, Ajustes.TEMA_AUTO_ULTIMO_NOCHE, quiereNoche);
            candidato = null;
            AppCompatDelegate.setDefaultNightMode(quiereNoche
                    ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO);
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) { }
}
