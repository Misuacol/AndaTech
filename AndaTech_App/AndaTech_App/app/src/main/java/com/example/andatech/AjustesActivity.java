package com.example.andatech;

import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageView;
import android.widget.RadioGroup;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.example.andatech.servicio.MonitorService;
import com.example.andatech.util.Ajustes;
import com.example.andatech.util.Intenciones;
import com.example.andatech.util.SensorLuzTema;
import com.example.andatech.util.Tema;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.util.Locale;

/**
 * AJUSTES de la app:
 *  - Tema: automático con el SENSOR DE LUZ del móvil, claro, oscuro o el del sistema. Se
 *    muestra la lectura del sensor en directo (SensorEventListener registrado en onResume).
 *  - Vigilancia en segundo plano (SERVICIO en primer plano) y notificaciones.
 * La conexión con los andadores no se configura aquí: es automática (ver MqttGestor).
 */
public class AjustesActivity extends BaseActivity implements SensorEventListener {
    private SensorManager sensores;
    private Sensor luz;
    private MaterialSwitch vigilancia;
    private boolean ignorandoCambios = true;
    private float luxActual = -1f;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.pagina_ajustes);
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        configurarToolbar(toolbar, findViewById(R.id.appBar), true);
        sensores = (SensorManager) getSystemService(SENSOR_SERVICE);
        luz = sensores == null ? null : sensores.getDefaultSensor(Sensor.TYPE_LIGHT);

        // ---- Tema
        ignorandoCambios = true;
        int[] idsTema = {R.id.temaAuto, R.id.temaClaro, R.id.temaOscuro, R.id.temaSistema};
        for (int idRadio : idsTema) {
            findViewById(idRadio).setSaveEnabled(false);
        }

        RadioGroup grupo = findViewById(R.id.grupoTema);
        switch (Tema.modo(this)) {
            case Tema.AUTO: grupo.check(R.id.temaAuto); break;
            case Tema.CLARO: grupo.check(R.id.temaClaro); break;
            case Tema.OSCURO: grupo.check(R.id.temaOscuro); break;
            default: grupo.check(R.id.temaSistema);
        }
        findViewById(R.id.temaAuto).setEnabled(luz != null);

        grupo.setOnCheckedChangeListener((g, id) -> {
            if (ignorandoCambios || id == View.NO_ID) return;
            String modo = id == R.id.temaAuto ? Tema.AUTO
                    : id == R.id.temaClaro ? Tema.CLARO
                      : id == R.id.temaOscuro ? Tema.OSCURO
                        : Tema.SISTEMA;
            if (!modo.equals(Tema.modo(this))) {
                g.post(() -> {
                    Tema.cambiar(this, modo);
                    if (sensorLuzTema != null) {
                        boolean esAuto = Tema.AUTO.equals(modo);
                        sensorLuzTema.actualizarEstado(esAuto);
                        if (esAuto && luxActual >= 0) {
                            sensorLuzTema.procesarLux(luxActual);
                        }
                    }
                });
            }
        });

        // ---- Vigilancia en segundo plano (servicio en primer plano)
        vigilancia = prepararInterruptor(R.id.filaVigilancia, R.drawable.ic_alerta_activa, R.string.vigilancia_activar,
                Ajustes.booleano(this, Ajustes.VIGILANCIA, true));
        vigilancia.setOnCheckedChangeListener((b, m) -> {
            Ajustes.guardar(this, Ajustes.VIGILANCIA, m);
            if (m) MonitorService.iniciar(this);
            else MonitorService.parar(this);
        });
        findViewById(R.id.btnNotifSistema).setOnClickListener(v -> Intenciones.ajustesNotificaciones(this));
        ((TextView) findViewById(R.id.versionAjustes)).setText(getString(R.string.version_x, versionApp()));
        pintarLux(-1);
    }

    // ---- SENSOR DE LUZ: se registra solo mientras la pantalla está visible
    @Override
    protected void onResume() {
        super.onResume();
        if (luz != null) sensores.registerListener(this, luz, SensorManager.SENSOR_DELAY_NORMAL);
        vigilancia.setChecked(Ajustes.booleano(this, Ajustes.VIGILANCIA, true));
    }

    @Override
    protected void onPostResume() {
        super.onPostResume();
        ignorandoCambios = false;
    }

    @Override
    protected void onPause() {
        if (luz != null) sensores.unregisterListener(this);
        super.onPause();
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        luxActual = event.values[0];
        pintarLux(luxActual);
        if (sensorLuzTema != null) {
            sensorLuzTema.procesarLux(luxActual);
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) { }

    private void pintarLux(float lux) {
        TextView t = findViewById(R.id.luxAjustes);
        if (luz == null) {
            t.setText(R.string.sin_sensor_luz);
            return;
        }
        if (lux < 0) {
            t.setText(R.string.leyendo_sensor);
            return;
        }
        int modo = lux <= SensorLuzTema.LUX_NOCHE ? R.string.seria_noche : lux >= SensorLuzTema.LUX_DIA ? R.string.seria_dia : R.string.zona_histeresis;
        t.setText(String.format(Locale.getDefault(), "%s · %s", getString(R.string.luz_ambiente_x, Math.round(lux)), getString(modo)));
    }

    private MaterialSwitch prepararInterruptor(int idFila, int icono, int texto, boolean valor) {
        View fila = findViewById(idFila);
        ((ImageView) fila.findViewById(R.id.iconoInterruptor)).setImageResource(icono);
        ((TextView) fila.findViewById(R.id.textoInterruptor)).setText(texto);
        MaterialSwitch s = fila.findViewById(R.id.interruptor);
        s.setChecked(valor);
        fila.setOnClickListener(v -> s.toggle());
        return s;
    }
}