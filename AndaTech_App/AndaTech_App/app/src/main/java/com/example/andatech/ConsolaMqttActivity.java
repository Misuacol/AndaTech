package com.example.andatech;

import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.andatech.datos.Repositorio;
import com.example.andatech.modelo.Andador;
import com.example.andatech.modelo.Gravedad;
import com.example.andatech.modelo.TipoEvento;
import com.example.andatech.mqtt.MensajeMqtt;
import com.example.andatech.mqtt.MqttGestor;
import com.example.andatech.ui.adaptadores.MensajeMqttAdapter;
import com.example.andatech.util.Ajustes;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.textfield.MaterialAutoCompleteTextView;
import com.google.firebase.firestore.DocumentSnapshot;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * CONSOLA MQTT: hace visible el papel de MQTT en el sistema.
 *   App ⇄ broker ⇄ Raspberry Pi (pasarela) ⇄ UDP ⇄ ESP32 / M5Stack
 * Muestra la conexión, si la pasarela está en línea (mensaje retenido + última voluntad),
 * la latencia de ida y vuelta (ping/pong), los mensajes en directo y permite enviar órdenes
 * o publicar un evento de prueba que la Raspberry Pi guarda en Firestore.
 */
public class ConsolaMqttActivity extends BaseActivity {
    private MqttGestor mqtt;
    private final MensajeMqttAdapter adaptador = new MensajeMqttAdapter();
    private final List<String> idsAndadores = new ArrayList<>();
    private String andadorElegido;
    private int filtroDireccion = -1;
    private List<MensajeMqtt> ultimos = new ArrayList<>();

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.pagina_mqtt);
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        configurarToolbar(toolbar, findViewById(R.id.appBar), true);
        mqtt = MqttGestor.get(this);

        RecyclerView lista = findViewById(R.id.listaMensajes);
        lista.setLayoutManager(new LinearLayoutManager(this));
        lista.setAdapter(adaptador);

        findViewById(R.id.btnReconectarMqtt).setOnClickListener(v -> mqtt.reconectar());
        findViewById(R.id.btnPingMqtt).setOnClickListener(v -> {
            if (!mqtt.ping()) aviso(R.string.mqtt_no_conectado);
        });
        findViewById(R.id.btnLimpiarMqtt).setOnClickListener(v -> mqtt.limpiar());
        findViewById(R.id.btnSonarConsola).setOnClickListener(v -> orden("SONAR"));
        findViewById(R.id.btnLuzOnConsola).setOnClickListener(v -> orden("LUZ_ON"));
        findViewById(R.id.btnLuzOffConsola).setOnClickListener(v -> orden("LUZ_OFF"));
        findViewById(R.id.btnPublicarPrueba).setOnClickListener(v -> publicarPrueba());
        ((ChipGroup) findViewById(R.id.chipsDireccion)).setOnCheckedStateChangeListener((g, ids) -> {
            int id = ids.isEmpty() ? R.id.dirTodos : ids.get(0);
            filtroDireccion = id == R.id.dirEntrantes ? MensajeMqtt.ENTRANTE : id == R.id.dirSalientes ? MensajeMqtt.SALIENTE : -1;
            pintarMensajes();
        });

        ((TextView) findViewById(R.id.brokerConsola)).setText(getString(R.string.broker_prefijo,
                Ajustes.broker(this), Ajustes.prefijo(this)));

        // Andadores del cuidador para elegir a quién se envían las órdenes
        Repositorio.misAndadoresSinOrden().get().addOnSuccessListener(this, snap -> {
            List<String> nombres = new ArrayList<>();
            idsAndadores.clear();
            for (DocumentSnapshot d : snap.getDocuments()) {
                Andador a = Andador.desdeDocumento(d);
                mqtt.recordarClave(a);   // su código de vinculación firma las órdenes (ver FirmaMqtt)
                idsAndadores.add(a.id);
                nombres.add(a.nombreVisible() + "  (" + a.id + ")");
            }
            MaterialAutoCompleteTextView campo = findViewById(R.id.andadorConsola);
            campo.setSimpleItems(nombres.toArray(new String[0]));
            if (!nombres.isEmpty()) {
                campo.setText(nombres.get(0), false);
                andadorElegido = idsAndadores.get(0);
            }
            campo.setOnItemClickListener((p, v, pos, id) -> andadorElegido = idsAndadores.get(pos));
        });

        // ---- Observadores (LiveData del gestor MQTT, ligados al ciclo de vida)
        mqtt.estado().observe(this, estado -> {
            TextView t = findViewById(R.id.pastillaConexionMqtt);
            boolean ok = estado == MqttGestor.Estado.CONECTADO;
            t.setText(ok ? R.string.conectado : estado == MqttGestor.Estado.CONECTANDO ? R.string.mqtt_conectando
                    : estado == MqttGestor.Estado.ERROR ? R.string.mqtt_error : R.string.desconectado);
            t.setCompoundDrawablesRelativeWithIntrinsicBounds(ok ? R.drawable.fondo_punto_ok
                    : estado == MqttGestor.Estado.ERROR ? R.drawable.fondo_punto_alerta : R.drawable.fondo_punto_gris, 0, 0, 0);
        });
        mqtt.detalleError().observe(this, error -> {
            if (error != null && !error.isEmpty() && mqtt.estado().getValue() == MqttGestor.Estado.ERROR) aviso(getString(R.string.mqtt_error_x, error));
        });
        mqtt.pasarelaEnLinea().observe(this, enLinea -> ((TextView) findViewById(R.id.pastillaPasarela)).setText(
                enLinea == null ? R.string.pasarela_desconocida : enLinea ? R.string.pasarela_en_linea : R.string.pasarela_fuera_linea));
        mqtt.latenciaMs().observe(this, ms -> ((TextView) findViewById(R.id.pastillaLatencia)).setText(
                ms == null ? getString(R.string.latencia_sin_medir) : getString(R.string.latencia_x, ms)));
        mqtt.mensajes().observe(this, mensajes -> {
            ultimos = mensajes;
            pintarMensajes();
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        mqtt.retener();
    }

    @Override
    protected void onStop() {
        mqtt.soltar();
        super.onStop();
    }

    private void pintarMensajes() {
        List<MensajeMqtt> visibles = new ArrayList<>();
        for (MensajeMqtt m : ultimos) if (filtroDireccion < 0 || m.direccion == filtroDireccion) visibles.add(m);
        adaptador.submitList(visibles);
        findViewById(R.id.sinMensajes).setVisibility(visibles.isEmpty() ? View.VISIBLE : View.GONE);
        ((TextView) findViewById(R.id.tituloMensajes)).setText(getString(R.string.mensajes_directo_x, visibles.size()));
    }

    private boolean comprobarAndador() {
        if (andadorElegido == null) {
            aviso(R.string.elige_andador);
            return false;
        }
        return true;
    }

    private void orden(String cmd) {
        if (!comprobarAndador()) return;
        if (!mqtt.enviarOrden(andadorElegido, cmd, Repositorio.uid())) aviso(R.string.mqtt_no_conectado);
    }

    /** Publica un evento como si lo enviara el andador: la Raspberry Pi lo guarda en Firestore
     *  y la app recibe la notificación (circuito completo de la demo). */
    private void publicarPrueba() {
        if (!comprobarAndador()) return;
        int id = ((ChipGroup) findViewById(R.id.chipsGravedadPrueba)).getCheckedChipId();
        try {
            JSONObject j = new JSONObject();
            if (id == R.id.pruebaSos) {
                j.put("tipo", TipoEvento.SOS);
                j.put("gravedad", Gravedad.GRAVE);
            } else {
                j.put("tipo", TipoEvento.CAIDA);
                String g = id == R.id.pruebaGrave ? Gravedad.GRAVE : id == R.id.pruebaModerada ? Gravedad.MODERADA : Gravedad.LEVE;
                j.put("gravedad", g);
                j.put("picoG", Gravedad.GRAVE.equals(g) ? 4.6 : Gravedad.MODERADA.equals(g) ? 3.1 : 1.7);
                j.put("inclinacion", 72);
            }
            j.put("origen", "app-prueba");
            j.put("prueba", true);
            boolean ok = mqtt.publicarEvento(andadorElegido, j);   // firmado con el código del andador
            aviso(ok ? R.string.prueba_publicada : R.string.mqtt_no_conectado);
        } catch (Exception e) {
            aviso(explicarError(e));
        }
    }
}
