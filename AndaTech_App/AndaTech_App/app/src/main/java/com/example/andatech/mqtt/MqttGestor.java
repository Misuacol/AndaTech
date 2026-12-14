package com.example.andatech.mqtt;

import android.content.Context;
import android.os.Build;
import android.util.Log;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.example.andatech.modelo.Andador;
import com.example.andatech.util.Ajustes;
import com.example.andatech.util.FirmaMqtt;

import org.eclipse.paho.client.mqttv3.IMqttActionListener;
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken;
import org.eclipse.paho.client.mqttv3.IMqttToken;
import org.eclipse.paho.client.mqttv3.MqttAsyncClient;
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Cliente MQTT de la app (Eclipse Paho). Se conecta al mismo broker al que la Raspberry Pi
 * reenvía los mensajes de los andadores y permite VER el tráfico MQTT en directo y ENVIAR
 * órdenes al andador.
 * <pre>
 *  Suscripciones   {prefijo}/+/telemetria   datos de sensores (solo se ven en la consola)
 *                  {prefijo}/+/evento       caídas, SOS... (antes de llegar a Firestore)
 *                  {prefijo}/+/estado       último estado (RETENIDO, firmado por la Raspberry Pi)
 *                  {prefijo}/+/ack          confirmación de órdenes (firmada por la Raspberry Pi)
 *                  {prefijo}/+/alerta       aviso ya guardado en Firestore por la Raspberry Pi
 *                  {prefijo}/pasarela/estado  presencia de la Raspberry (retenido + último deseo)
 *                  {prefijo}/pong           respuesta al ping (latencia)
 *  Publicaciones   {prefijo}/{andadorId}/cmd  {"cmd":"SONAR"|"LUZ_ON"|"LUZ_OFF"|"CAIDA_OK"|"RECORDATORIO",
 *                                             "t":…, "n":…, "firma":…}
 *                  {prefijo}/{andadorId}/evento  aviso de PRUEBA de la consola (firmado)
 *                  {prefijo}/ping           {"id":..., "t":...}
 * </pre>
 * Seguridad: el broker es público, así que las órdenes se firman con el código de vinculación del
 * andador y la app solo se fía del estado y de las confirmaciones que firma la Raspberry Pi
 * con ese mismo código ({@link com.example.andatech.util.FirmaMqtt}).
 */
public final class MqttGestor {
    private static final String TAG = "MqttGestor";
    private static final int MAX_MENSAJES = 300;
    private static MqttGestor instancia;

    public enum Estado { DESCONECTADO, CONECTANDO, CONECTADO, ERROR }

    private final Context app;
    private MqttAsyncClient cliente;
    private String prefijo = Ajustes.PREFIJO_POR_DEFECTO;
    private final MutableLiveData<Estado> estado = new MutableLiveData<>(Estado.DESCONECTADO);
    private final MutableLiveData<String> detalleError = new MutableLiveData<>("");
    private final MutableLiveData<List<MensajeMqtt>> mensajes = new MutableLiveData<>(new ArrayList<>());
    private final MutableLiveData<Boolean> pasarelaEnLinea = new MutableLiveData<>(null);
    private final MutableLiveData<Long> latenciaMs = new MutableLiveData<>(null);
    private final MutableLiveData<Map<String, JSONObject>> telemetria = new MutableLiveData<>(new HashMap<>());
    private final List<MensajeMqtt> historial = new ArrayList<>();
    private final Map<String, JSONObject> ultimaTelemetria = new HashMap<>();
    private final Map<String, Long> pingsPendientes = new HashMap<>();
    /** Código de vinculación de cada andador del usuario: clave con la que se firman sus órdenes. */
    private final Map<String, String> claves = new ConcurrentHashMap<>();
    /** Estados retenidos que llegan antes de conocer el código del andador (se comprueban después). */
    private final Map<String, String[]> estadosPendientes = new ConcurrentHashMap<>();
    private int usuariosActivos = 0;

    private MqttGestor(Context c) {
        app = c.getApplicationContext();
    }

    public static synchronized MqttGestor get(Context c) {
        if (instancia == null) instancia = new MqttGestor(c);
        return instancia;
    }

    public LiveData<Estado> estado() { return estado; }
    public LiveData<String> detalleError() { return detalleError; }
    public LiveData<List<MensajeMqtt>> mensajes() { return mensajes; }
    public LiveData<Boolean> pasarelaEnLinea() { return pasarelaEnLinea; }
    public LiveData<Long> latenciaMs() { return latenciaMs; }
    /** Última telemetría recibida por andador (clave = andadorId). */
    public LiveData<Map<String, JSONObject>> telemetria() { return telemetria; }
    public String prefijo() { return prefijo; }

    public boolean conectado() {
        return cliente != null && cliente.isConnected();
    }

    /** Cada pantalla que usa MQTT llama a retener() en onStart y soltar() en onStop
     *  (CICLO DE VIDA): la conexión solo está abierta mientras alguien la necesita. */
    public synchronized void retener() {
        usuariosActivos++;
        if (usuariosActivos == 1) conectar();
    }

    public synchronized void soltar() {
        usuariosActivos = Math.max(0, usuariosActivos - 1);
        if (usuariosActivos == 0) desconectar();
    }

    public synchronized void reconectar() {
        desconectar();
        conectar();
    }

    /**
     * Servidores que se prueban en orden. Si la red bloquea el puerto 1883 (habitual en redes de
     * universidades o empresas), se usa el mismo broker por el 8883 con conexión cifrada (TLS).
     */
    static String[] servidores(String broker) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^tcp://([^:/\\s]+):1883$").matcher(broker);
        return m.matches() ? new String[]{broker, "ssl://" + m.group(1) + ":8883"} : new String[]{broker};
    }

    private synchronized void conectar() {
        if (conectado() || Estado.CONECTANDO.equals(estado.getValue())) return;
        String broker = Ajustes.broker(app);
        prefijo = Ajustes.prefijo(app);
        try {
            String idCliente = "andatech-app-" + Build.MODEL.replaceAll("[^A-Za-z0-9]", "") + "-"
                    + UUID.randomUUID().toString().substring(0, 6);
            cliente = new MqttAsyncClient(broker, idCliente, new MemoryPersistence());
            cliente.setCallback(new MqttCallbackExtended() {
                @Override
                public void connectComplete(boolean reconexion, String servidor) {
                    estado.postValue(Estado.CONECTADO);
                    anotar(new MensajeMqtt(servidor, reconexion ? "Reconectado" : "Conectado", MensajeMqtt.SISTEMA, false));
                    suscribir();
                }

                @Override
                public void connectionLost(Throwable causa) {
                    estado.postValue(Estado.CONECTANDO);
                    anotar(new MensajeMqtt("", "Conexión perdida: " + (causa == null ? "" : causa.getMessage()),
                            MensajeMqtt.SISTEMA, false));
                }

                @Override
                public void messageArrived(String topic, MqttMessage message) {
                    recibir(topic, message);
                }

                @Override
                public void deliveryComplete(IMqttDeliveryToken token) { }
            });
            MqttConnectOptions op = new MqttConnectOptions();
            op.setAutomaticReconnect(true);
            op.setCleanSession(true);
            op.setConnectionTimeout(10);
            op.setKeepAliveInterval(30);
            op.setServerURIs(servidores(broker));
            String usuario = Ajustes.texto(app, Ajustes.MQTT_USUARIO, "");
            String clave = Ajustes.texto(app, Ajustes.MQTT_CLAVE, "");
            if (usuario != null && !usuario.isEmpty()) {
                op.setUserName(usuario);
                op.setPassword(clave == null ? new char[0] : clave.toCharArray());
            }
            estado.postValue(Estado.CONECTANDO);
            cliente.connect(op, null, new IMqttActionListener() {
                @Override
                public void onSuccess(IMqttToken token) {
                    estado.postValue(Estado.CONECTADO);
                }

                @Override
                public void onFailure(IMqttToken token, Throwable e) {
                    estado.postValue(Estado.ERROR);
                    detalleError.postValue(e == null ? "" : String.valueOf(e.getMessage()));
                    anotar(new MensajeMqtt(broker, "No se pudo conectar: " + (e == null ? "" : e.getMessage()),
                            MensajeMqtt.SISTEMA, false));
                }
            });
        } catch (Exception e) {
            Log.w(TAG, "Error MQTT: " + e.getMessage());
            estado.postValue(Estado.ERROR);
            detalleError.postValue(String.valueOf(e.getMessage()));
        }
    }

    private void suscribir() {
        try {
            String[] topics = {prefijo + "/+/telemetria", prefijo + "/+/evento", prefijo + "/+/estado",
                    prefijo + "/+/ack", prefijo + "/+/alerta", prefijo + "/pasarela/estado", prefijo + "/pong"};
            int[] qos = {0, 1, 1, 1, 1, 1, 0};
            cliente.subscribe(topics, qos);
        } catch (Exception e) {
            Log.w(TAG, "No se pudo suscribir: " + e.getMessage());
        }
    }

    private synchronized void desconectar() {
        final MqttAsyncClient c = cliente;
        cliente = null;
        estado.postValue(Estado.DESCONECTADO);
        if (c == null) return;
        try {
            if (c.isConnected()) {
                c.disconnect(null, new IMqttActionListener() {
                    @Override
                    public void onSuccess(IMqttToken token) {
                        cerrar(c);
                    }

                    @Override
                    public void onFailure(IMqttToken token, Throwable e) {
                        cerrar(c);
                    }
                });
            } else {
                cerrar(c);
            }
        } catch (Exception e) {
            Log.w(TAG, "Al desconectar: " + e.getMessage());
        }
    }

    private static void cerrar(MqttAsyncClient c) {
        try {
            c.close();
        } catch (Exception e) {
            Log.d(TAG, "Cliente ya cerrado: " + e.getMessage());
        }
    }

    private void recibir(String topic, MqttMessage message) {
        String texto = new String(message.getPayload(), StandardCharsets.UTF_8);
        anotar(new MensajeMqtt(topic, texto, MensajeMqtt.ENTRANTE, message.isRetained()));
        String[] partes = topic.split("/");
        try {
            if (topic.equals(prefijo + "/pasarela/estado")) {
                boolean online = texto.contains("online");
                pasarelaEnLinea.postValue(online);
            } else if (topic.equals(prefijo + "/pong")) {
                JSONObject j = new JSONObject(texto);
                Long enviado = pingsPendientes.remove(j.optString("id"));
                if (enviado != null) latenciaMs.postValue(System.currentTimeMillis() - enviado);
            } else if (partes.length == 3 && "estado".equals(partes[2])) {
                // Datos "en directo": solo los que firma la Raspberry Pi con el código del andador
                // (el broker es público y cualquiera podría publicar valores falsos).
                if (claves.containsKey(partes[1])) aceptarEstado(partes[1], topic, texto);
                else if (estadosPendientes.size() < 50) estadosPendientes.put(partes[1], new String[]{topic, texto});
            }
        } catch (Exception e) {
            Log.d(TAG, "Mensaje no JSON en " + topic);
        }
    }

    private void aceptarEstado(String andadorId, String topic, String texto) {
        JSONObject j = verificado(andadorId, topic, texto);
        if (j == null) {
            Log.w(TAG, "Estado sin firma válida en " + topic + ": no se muestra");
            return;
        }
        synchronized (ultimaTelemetria) {
            ultimaTelemetria.put(andadorId, j);
            telemetria.postValue(new HashMap<>(ultimaTelemetria));
        }
    }

    /**
     * JSON de un mensaje que la Raspberry Pi publicó para ese andador (estado, alerta, ack) si su firma
     * es válida; {@code null} si no lo es o si todavía no se conoce el código del andador.
     */
    @androidx.annotation.Nullable
    public JSONObject verificado(String andadorId, String topic, String texto) {
        String cuerpo = andadorId == null ? null : FirmaMqtt.verificarTexto(claves.get(andadorId), topic, texto);
        if (cuerpo == null) return null;
        try {
            return new JSONObject(cuerpo);
        } catch (Exception e) {
            return null;
        }
    }

    private void anotar(MensajeMqtt m) {
        synchronized (historial) {
            historial.add(0, m);
            while (historial.size() > MAX_MENSAJES) historial.remove(historial.size() - 1);
            mensajes.postValue(new ArrayList<>(historial));
        }
    }

    public void limpiar() {
        synchronized (historial) {
            historial.clear();
            mensajes.postValue(new ArrayList<>());
        }
    }

    /**
     * Guarda el código de vinculación de un andador del usuario (lo leen de Firestore las pantallas
     * que muestran andadores). La Raspberry Pi solo obedece órdenes firmadas con ese código.
     */
    public void recordarClave(@androidx.annotation.Nullable Andador a) {
        if (a == null || a.id == null || a.id.isEmpty() || a.codigoVinculacion == null
                || a.codigoVinculacion.isEmpty()) return;
        claves.put(a.id, a.codigoVinculacion);
        String[] pendiente = estadosPendientes.remove(a.id);
        if (pendiente != null) aceptarEstado(a.id, pendiente[0], pendiente[1]);
    }

    /** Envía una orden al andador. La Raspberry Pi la reenvía a los ESP32 por UDP y responde en /ack. */
    public boolean enviarOrden(String andadorId, String orden, String uid) {
        return enviarOrden(andadorId, orden, uid, null);
    }

    /**
     * Orden con texto (p. ej. RECORDATORIO con el mensaje que mostrará la pantalla del M5Stack).
     * Va firmada (HMAC-SHA256, ver {@link FirmaMqtt}): el broker de la nube es público y la
     * Raspberry Pi descarta cualquier orden sin una firma válida.
     */
    public boolean enviarOrden(String andadorId, String orden, String uid, @androidx.annotation.Nullable String texto) {
        String clave = andadorId == null ? null : claves.get(andadorId);
        if (clave == null) {
            Log.w(TAG, "Sin código de vinculación de " + andadorId + ": la orden no se puede firmar");
            return false;
        }
        try {
            String tema = prefijo + "/" + andadorId + "/cmd";
            long t = System.currentTimeMillis();
            String n = FirmaMqtt.nonce();
            JSONObject j = new JSONObject();
            j.put("cmd", orden);
            if (texto != null) j.put("texto", texto);
            j.put("origen", "app");
            j.put("uid", uid);
            j.put("t", t);
            j.put("n", n);
            j.put("firma", FirmaMqtt.firmar(clave, tema, t, n, orden, texto));
            return publicar(tema, j.toString(), 1);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Aviso de PRUEBA desde la consola MQTT (simula una caída o un SOS del andador). También va
     * firmado: si no, cualquiera conectado al broker público podría inventar caídas.
     * Se firman los campos "tipo" y "gravedad" (texto).
     */
    public boolean publicarEvento(String andadorId, JSONObject j) {
        String clave = andadorId == null ? null : claves.get(andadorId);
        if (clave == null) {
            Log.w(TAG, "Sin código de vinculación de " + andadorId + ": el aviso no se puede firmar");
            return false;
        }
        try {
            String tema = prefijo + "/" + andadorId + "/evento";
            long t = System.currentTimeMillis();
            String n = FirmaMqtt.nonce();
            j.put("t", t);
            j.put("n", n);
            j.put("firma", FirmaMqtt.firmar(clave, tema, t, n,
                    j.has("tipo") ? String.valueOf(j.get("tipo")) : null,
                    j.has("gravedad") ? String.valueOf(j.get("gravedad")) : null));
            return publicar(tema, j.toString(), 1);
        } catch (Exception e) {
            return false;
        }
    }

    /** Mide la latencia app → broker → Raspberry → broker → app. */
    public boolean ping() {
        try {
            String id = UUID.randomUUID().toString().substring(0, 8);
            pingsPendientes.put(id, System.currentTimeMillis());
            JSONObject j = new JSONObject();
            j.put("id", id);
            j.put("t", System.currentTimeMillis());
            return publicar(prefijo + "/ping", j.toString(), 0);
        } catch (Exception e) {
            return false;
        }
    }

    public boolean publicar(String topic, String contenido, int qos) {
        if (!conectado()) return false;
        try {
            MqttMessage m = new MqttMessage(contenido.getBytes(StandardCharsets.UTF_8));
            m.setQos(qos);
            cliente.publish(topic, m);
            anotar(new MensajeMqtt(topic, contenido, MensajeMqtt.SALIENTE, false));
            return true;
        } catch (Exception e) {
            Log.w(TAG, "No se pudo publicar: " + e.getMessage());
            return false;
        }
    }
}
