package com.example.andatech.ui.andador;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.andatech.AndadorDetalleActivity;
import com.example.andatech.AndadorFormActivity;
import com.example.andatech.R;
import com.example.andatech.datos.Repositorio;
import com.example.andatech.modelo.Andador;
import com.example.andatech.mqtt.MensajeMqtt;
import com.example.andatech.mqtt.MqttGestor;
import com.example.andatech.ui.adaptadores.ContactoAdapter;
import com.example.andatech.util.FilaDato;
import com.example.andatech.util.Formato;
import com.example.andatech.util.GravedadUi;
import com.example.andatech.util.Intenciones;
import com.example.andatech.util.QrUtil;
import com.example.andatech.util.Texto;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import org.json.JSONObject;

import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * Pestaña RESUMEN. Los valores de los sensores llegan por dos caminos:
 *  - Firestore (documento del andador, escrito por la Raspberry Pi) → siempre disponible.
 *  - MQTT en directo (telemetría que publica la Raspberry Pi) → refresco instantáneo.
 * La etiqueta superior indica qué fuente se está mostrando.
 */
public class ResumenFragment extends Fragment {
    private static final long OBJETIVO_DIARIO_SEG = 30 * 60;
    private static final long FRESCURA_MQTT_MS = 30_000;

    private AndadorViewModel vm;
    private Andador andador;
    private final ContactoAdapter contactos = new ContactoAdapter();
    private long ultimaMqttMs = 0;
    private long ordenEnviadaMs = 0;
    private final Handler reloj = new Handler(Looper.getMainLooper());
    private final Runnable tic = new Runnable() {
        @Override
        public void run() {
            pintarFuente();
            if (andador != null) pintarConexion(andador);
            reloj.postDelayed(this, 10_000);
        }
    };

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragmento_resumen, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View v, @Nullable Bundle savedInstanceState) {
        vm = new ViewModelProvider(requireActivity()).get(AndadorViewModel.class);
        prepararSensor(v, R.id.sensorTemperatura, R.drawable.ic_temperatura, R.string.dato_temperatura);
        prepararSensor(v, R.id.sensorHumedad, R.drawable.ic_humedad, R.string.dato_humedad);
        prepararSensor(v, R.id.sensorBateria, R.drawable.ic_bateria, R.string.dato_bateria);
        prepararSensor(v, R.id.sensorLuz, R.drawable.ic_luz, R.string.sensor_luz);
        prepararSensor(v, R.id.sensorObstaculo, R.drawable.ic_obstaculo, R.string.sensor_obstaculo);
        prepararSensor(v, R.id.sensorInclinacion, R.drawable.ic_inclinacion, R.string.dato_inclinacion);

        RecyclerView lista = v.findViewById(R.id.listaContactos);
        lista.setLayoutManager(new LinearLayoutManager(requireContext()));
        lista.setAdapter(contactos);

        v.findViewById(R.id.btnGestionarContactos).setOnClickListener(b -> startActivity(
                new Intent(requireContext(), AndadorFormActivity.class).putExtra(AndadorFormActivity.EXTRA_ID, vm.id())));
        v.findViewById(R.id.tarjetaUltimoAviso).setOnClickListener(b -> {
            if (getActivity() instanceof AndadorDetalleActivity)
                ((AndadorDetalleActivity) getActivity()).irAPestana(AndadorDetalleActivity.PESTANA_AVISOS);
        });
        v.findViewById(R.id.btnSonarResumen).setOnClickListener(b -> orden("SONAR", null));
        v.findViewById(R.id.btnLuzResumen).setOnClickListener(b -> {
            boolean encendida = andador != null && Boolean.TRUE.equals(andador.estado.luz);
            orden(encendida ? "LUZ_OFF" : "LUZ_ON", null);
        });
        v.findViewById(R.id.btnRecordarResumen).setOnClickListener(b -> orden("RECORDATORIO", getString(R.string.recordatorio_por_defecto)));
        v.findViewById(R.id.btnCompartirCodigo).setOnClickListener(b -> {
            if (andador == null) return;
            Intenciones.compartirTexto(requireContext(), getString(R.string.compartir_qr),
                    getString(R.string.qr_compartir_texto, andador.nombreVisible(), andador.id, andador.codigoVinculacion)
                            + "\n" + QrUtil.contenido(andador.id, andador.codigoVinculacion));
        });
        v.findViewById(R.id.btnRegenerarCodigo).setOnClickListener(b -> Repositorio.regenerarCodigo(vm.id()));

        vm.andador().observe(getViewLifecycleOwner(), this::pintar);

        // ---- Datos en directo del andador y confirmación de las órdenes (por MQTT, sin mostrarlo)
        MqttGestor mqtt = MqttGestor.get(requireContext());
        mqtt.telemetria().observe(getViewLifecycleOwner(), this::pintarTelemetria);
        mqtt.mensajes().observe(getViewLifecycleOwner(), this::buscarAck);
    }

    @Override
    public void onResume() {
        super.onResume();
        reloj.post(tic);
    }

    @Override
    public void onPause() {
        reloj.removeCallbacks(tic);
        super.onPause();
    }

    private void prepararSensor(View raiz, int id, @DrawableRes int icono, @StringRes int nombre) {
        View s = raiz.findViewById(id);
        ((ImageView) s.findViewById(R.id.iconoSensor)).setImageResource(icono);
        ((TextView) s.findViewById(R.id.etiquetaSensor)).setText(nombre);
    }

    private void valorSensor(int id, String valor, boolean alerta) {
        View raiz = getView();
        if (raiz == null) return;
        View s = raiz.findViewById(id);
        TextView t = s.findViewById(R.id.valorSensor);
        t.setText(valor);
        t.setTextColor(ContextCompat.getColor(requireContext(), alerta ? R.color.grave_acento : R.color.texto_principal));
    }

    private void pintar(Andador a) {
        andador = a;
        if (getContext() != null) MqttGestor.get(getContext()).recordarClave(a);   // firma de las órdenes
        View v = getView();
        if (v == null) return;
        // Sensores (valores guardados en Firestore por la Raspberry Pi)
        if (System.currentTimeMillis() - ultimaMqttMs > FRESCURA_MQTT_MS) {
            pintarSensores(a.estado.temperatura, a.estado.humedad, a.estado.bateria == null ? null : a.estado.bateria.doubleValue(),
                    a.estado.luz, a.estado.lux, a.estado.noche, a.estado.distancia, a.estado.inclinacion, a.estado.andando);
        }
        pintarConexion(a);

        // Hoy
        String hoy = Formato.claveDia(new Date());
        long seg = a.segundosHoy(hoy);
        ((TextView) v.findViewById(R.id.tiempoHoyResumen)).setText(Formato.duracion(seg));
        ((TextView) v.findViewById(R.id.objetivoHoyResumen)).setText(getString(R.string.objetivo_diario, Formato.duracion(OBJETIVO_DIARIO_SEG)));
        LinearProgressIndicator progreso = v.findViewById(R.id.progresoHoyResumen);
        progreso.setProgressCompat((int) Math.min(100, seg * 100 / OBJETIVO_DIARIO_SEG), true);
        ((TextView) v.findViewById(R.id.caidasHoyResumen)).setText(getString(R.string.caidas_hoy_x, a.caidasHoy(hoy)));
        ((TextView) v.findViewById(R.id.totalCaidasResumen)).setText(getString(R.string.caidas_total_x, a.estadisticas.caidas));

        // Último aviso con el color de su gravedad
        View tarjeta = v.findViewById(R.id.tarjetaUltimoAviso);
        if (a.ultimoTitulo.isEmpty()) {
            tarjeta.setVisibility(View.GONE);
        } else {
            tarjeta.setVisibility(View.VISIBLE);
            v.findViewById(R.id.franjaUltimoAviso).setBackgroundColor(GravedadUi.acento(requireContext(), a.ultimoGravedad));
            ImageView icono = v.findViewById(R.id.iconoUltimoAviso);
            icono.setImageResource(GravedadUi.iconoTipo(a.ultimoTipo));
            icono.setImageTintList(ColorStateList.valueOf(GravedadUi.acento(requireContext(), a.ultimoGravedad)));
            ViewCompat.setBackgroundTintList(icono, ColorStateList.valueOf(GravedadUi.fondo(requireContext(), a.ultimoGravedad)));
            ((TextView) v.findViewById(R.id.tituloUltimoAviso)).setText(a.ultimoTitulo);
            ((TextView) v.findViewById(R.id.fechaUltimoAviso)).setText(getString(GravedadUi.etiqueta(a.ultimoGravedad))
                    + (a.ultimoFecha == null ? "" : " · " + Formato.relativo(a.ultimoFecha)));
        }

        // Persona
        LinearLayout datos = v.findViewById(R.id.datosPersonaResumen);
        datos.removeAllViews();
        String guion = getString(R.string.guion);
        FilaDato.anadir(datos, R.drawable.ic_persona_mayor, getString(R.string.nombre), a.persona.nombre.isEmpty() ? guion : a.persona.nombre);
        FilaDato.anadir(datos, R.drawable.ic_calendario, getString(R.string.edad), a.persona.edad > 0 ? getString(R.string.edad_anios, a.persona.edad) : guion);
        FilaDato.anadir(datos, a.persona.sexo.equals("Hombre") ? R.drawable.ic_hombre : R.drawable.ic_mujer, getString(R.string.sexo), a.persona.sexo.isEmpty() ? guion : a.persona.sexo);
        FilaDato.anadir(datos, R.drawable.ic_dependencia, getString(R.string.nivel_dependencia), a.persona.nivelDependencia.isEmpty() ? guion : a.persona.nivelDependencia);
        FilaDato.anadir(datos, R.drawable.ic_sangre, getString(R.string.grupo_sanguineo), a.persona.grupoSanguineo.isEmpty() ? guion : a.persona.grupoSanguineo);
        if (!a.persona.alergias.isEmpty())
            FilaDato.anadir(datos, R.drawable.ic_alergia, getString(R.string.alergias), Texto.unir(a.persona.alergias));

        // Contactos de emergencia
        contactos.mostrar(a.persona.contactos, Texto.primerNombre(a.persona.nombre));
        v.findViewById(R.id.sinContactos).setVisibility(a.persona.contactos.isEmpty() ? View.VISIBLE : View.GONE);

        // QR de vinculación
        Bitmap qr = QrUtil.generar(QrUtil.contenido(a.id, a.codigoVinculacion), 300);
        ((ImageView) v.findViewById(R.id.qrResumen)).setImageBitmap(qr);
        ((TextView) v.findViewById(R.id.codigoResumen)).setText(a.codigoVinculacion);
        ((TextView) v.findViewById(R.id.cuidadoresResumen)).setText(getResources().getQuantityString(
                R.plurals.cuidadores_vinculados, a.cuidadores.size(), a.cuidadores.size()));
        v.findViewById(R.id.btnRegenerarCodigo).setVisibility(Repositorio.uid().equals(a.propietario) ? View.VISIBLE : View.GONE);
    }

    private void pintarConexion(Andador a) {
        View v = getView();
        if (v == null) return;
        TextView t = v.findViewById(R.id.ultimaConexionResumen);
        if (a.estado.ultimaConexion == null) t.setText(R.string.sin_datos_andador);
        else t.setText(getString(a.estado.enLinea() ? R.string.datos_recibidos_hace : R.string.ultima_conexion_hace,
                Formato.relativo(a.estado.ultimaConexion)));
    }

    private void pintarSensores(Double temp, Double hum, Double bat, Boolean luz, Double lux, Boolean noche,
                                Double dist, Double incl, Boolean andando) {
        String guion = getString(R.string.guion);
        valorSensor(R.id.sensorTemperatura, temp == null ? guion : Formato.temperatura(temp), temp != null && (temp > 32 || temp < 12));
        valorSensor(R.id.sensorHumedad, hum == null ? guion : Formato.porcentaje(hum), false);
        valorSensor(R.id.sensorBateria, bat == null ? guion : Formato.porcentaje(bat), bat != null && bat <= 20);
        String textoLuz = luz == null ? guion : getString(luz ? R.string.encendida : R.string.apagada);
        if (lux != null) textoLuz += " · " + Math.round(lux) + " lx";
        if (noche != null) textoLuz += " · " + getString(noche ? R.string.de_noche : R.string.de_dia);
        valorSensor(R.id.sensorLuz, textoLuz, false);
        valorSensor(R.id.sensorObstaculo, dist == null ? guion : Formato.distancia(dist), dist != null && dist < 50);
        valorSensor(R.id.sensorInclinacion, incl == null ? guion : Math.round(incl) + "°", incl != null && incl > 55);
        View v = getView();
        if (v != null) {
            TextView mov = v.findViewById(R.id.movimientoResumen);
            mov.setText(andando == null ? getString(R.string.movimiento_desconocido)
                    : getString(andando ? R.string.andando_ahora : R.string.en_reposo));
        }
    }

    /** Telemetría en directo recibida por MQTT para ESTE andador. */
    private void pintarTelemetria(Map<String, JSONObject> mapa) {
        if (vm == null || mapa == null) return;
        JSONObject j = mapa.get(vm.id());
        if (j == null) return;
        long t = j.optLong("t", 0);
        if (t > 0 && System.currentTimeMillis() - t > FRESCURA_MQTT_MS) return;   // mensaje retenido antiguo
        ultimaMqttMs = System.currentTimeMillis();
        pintarSensores(num(j, "temperatura"), num(j, "humedad"), num(j, "bateria"),
                j.has("luz") ? j.optBoolean("luz") : null, num(j, "lux"),
                j.has("noche") ? j.optBoolean("noche") : null, num(j, "distancia"),
                num(j, "inclinacion"), j.has("andando") ? j.optBoolean("andando") : null);
        pintarFuente();
    }

    @Nullable
    private static Double num(JSONObject j, String clave) {
        if (!j.has(clave) || j.isNull(clave)) return null;
        double d = j.optDouble(clave, Double.NaN);
        return Double.isNaN(d) ? null : d;
    }

    private void pintarFuente() {
        View v = getView();
        if (v == null) return;
        TextView f = v.findViewById(R.id.fuenteDatosResumen);
        boolean directo = System.currentTimeMillis() - ultimaMqttMs < FRESCURA_MQTT_MS;
        f.setText(directo ? R.string.fuente_mqtt : R.string.fuente_firestore);
        int fondo = ContextCompat.getColor(requireContext(), directo ? R.color.ok_fondo : R.color.info_fondo);
        int texto = ContextCompat.getColor(requireContext(), directo ? R.color.ok_texto : R.color.info_texto);
        ViewCompat.setBackgroundTintList(f, ColorStateList.valueOf(fondo));
        f.setTextColor(texto);
        f.setCompoundDrawablesRelativeWithIntrinsicBounds(directo ? R.drawable.ic_pulso : R.drawable.ic_historial, 0, 0, 0);
        androidx.core.widget.TextViewCompat.setCompoundDrawableTintList(f, ColorStateList.valueOf(texto));
    }

    /**
     * Muestra la confirmación (/ack) que devuelve la Raspberry Pi tras una orden. Solo se cree la que
     * viene firmada por la Raspberry con el código del andador (en el broker público cualquiera
     * podría publicar un "ok" falso). Si la Raspberry rechazó la orden se muestra en rojo.
     */
    private void buscarAck(List<MensajeMqtt> mensajes) {
        View v = getView();
        if (v == null || mensajes == null || vm == null || getContext() == null) return;
        MqttGestor mqtt = MqttGestor.get(requireContext());
        for (MensajeMqtt m : mensajes) {
            if (m.direccion == MensajeMqtt.ENTRANTE && m.topic.endsWith("/" + vm.id() + "/ack")
                    && System.currentTimeMillis() - m.fecha.getTime() < 60_000
                    && m.fecha.getTime() >= ordenEnviadaMs - 1000) {
                JSONObject j = mqtt.verificado(vm.id(), m.topic, m.contenido);
                if (j == null) continue;   // sin firma válida de la Raspberry Pi: no se tiene en cuenta
                boolean aceptada = j.optBoolean("ok", true);
                if (!aceptada) android.util.Log.w("ResumenFragment", "Orden rechazada: " + j.optString("error"));
                TextView ack = v.findViewById(R.id.ackResumen);
                ack.setVisibility(View.VISIBLE);
                ack.setTextColor(ContextCompat.getColor(requireContext(), aceptada ? R.color.ok_texto : R.color.grave_texto));
                String hora = Formato.hora(m.fecha);
                ack.setText(getString(aceptada ? R.string.ack_recibido : R.string.ack_rechazado, hora));
                return;
            }
        }
    }

    private void orden(String cmd, @Nullable String texto) {
        ordenEnviadaMs = System.currentTimeMillis();
        boolean ok = MqttGestor.get(requireContext()).enviarOrden(vm.id(), cmd, Repositorio.uid(), texto);
        View v = getView();
        if (v == null) return;
        TextView ack = v.findViewById(R.id.ackResumen);
        ack.setVisibility(View.VISIBLE);
        ack.setTextColor(ContextCompat.getColor(requireContext(), ok ? R.color.texto_secundario : R.color.grave_texto));
        ack.setText(ok ? R.string.orden_enviada_x : R.string.mqtt_no_conectado);
    }
}
