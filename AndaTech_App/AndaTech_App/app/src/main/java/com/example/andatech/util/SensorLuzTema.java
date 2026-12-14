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
    public static final float LUX_NOCHE = 40f;
    public static final float LUX_DIA = 100f;
    private static final long CONFIRMACION_MS = 3000;

    private final Context contexto;
    private final SensorManager gestor;
    private final Sensor sensor;
    private long desde = 0;
    private Boolean candidato = null;
    private float ultimoLux = -1;
    private boolean registrado = false;
    private boolean primeraLecturaInmediata = false;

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

    /** Activa o desactiva la escucha según el modo actual. */
    public void actualizarEstado(boolean inmediato) {
        if (gestor == null || sensor == null) return;
        if (Tema.AUTO.equals(Tema.modo(contexto))) {
            primeraLecturaInmediata = inmediato;
            candidato = null;
            if (!registrado) {
                gestor.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL);
                registrado = true;
                Log.d(TAG, "Sensor de luz registrado");
            }
        } else if (registrado) {
            gestor.unregisterListener(this);
            registrado = false;
        }
    }

    @Override
    public void onResume(@NonNull LifecycleOwner owner) {
        actualizarEstado(true);
    }

    @Override
    public void onPause(@NonNull LifecycleOwner owner) {
        if (gestor != null && registrado) {
            gestor.unregisterListener(this);
            registrado = false;
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        procesarLux(event.values[0]);
    }

    /** Evalúa una lectura de lux y cambia el tema si corresponde. */
    public void procesarLux(float lux) {
        ultimoLux = lux;
        if (!Tema.AUTO.equals(Tema.modo(contexto))) return;

        Boolean quiereNoche = null;
        if (lux <= LUX_NOCHE) quiereNoche = true;
        else if (lux >= LUX_DIA) quiereNoche = false;

        if (quiereNoche == null) {           // zona intermedia: se mantiene el modo actual
            candidato = null;
            primeraLecturaInmediata = false;
            return;
        }

        int destino = quiereNoche ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO;
        if (AppCompatDelegate.getDefaultNightMode() == destino && quiereNoche == Tema.esNoche(contexto)) {
            candidato = null;
            primeraLecturaInmediata = false;
            return;
        }

        if (primeraLecturaInmediata) {
            primeraLecturaInmediata = false;
            aplicarCambioLuz(lux, quiereNoche);
            return;
        }

        long ahora = SystemClock.elapsedRealtime();
        if (candidato == null || candidato != quiereNoche) {
            candidato = quiereNoche;
            desde = ahora;
        } else if (ahora - desde >= CONFIRMACION_MS) {
            aplicarCambioLuz(lux, quiereNoche);
        }
    }

    private void aplicarCambioLuz(float lux, boolean quiereNoche) {
        Log.d(TAG, "Luz " + lux + " lx -> modo " + (quiereNoche ? "noche" : "día"));
        Ajustes.guardar(contexto, Ajustes.TEMA_AUTO_ULTIMO_NOCHE, quiereNoche);
        candidato = null;
        AppCompatDelegate.setDefaultNightMode(quiereNoche
                ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO);
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) { }
}