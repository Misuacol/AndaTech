package com.example.andatech.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Firma de los mensajes MQTT que la app publica en el broker público de la nube.
 *
 * <p>El broker (broker.hivemq.com) no tiene usuarios: cualquiera podría publicar en
 * {@code andatech/{id}/cmd}. Por eso cada orden o aviso de prueba lleva una firma
 * HMAC-SHA256 calculada con el <b>código de vinculación</b> del andador, que solo conocen sus
 * cuidadores (está en Firestore, protegido por las reglas) y la Raspberry Pi. La pasarela
 * comprueba la firma, que el mensaje no tenga más de 5 minutos y que el número único
 * ({@code n}) no se haya usado antes; si algo falla, lo descarta.</p>
 *
 * <p>Texto firmado: {@code tema|t|n|campo1|campo2} (igual que {@code firma_mqtt} en la pasarela).</p>
 *
 * <p>En sentido contrario, la Raspberry firma lo que publica en la nube (estado, alerta, ack)
 * añadiendo al final {@code ,"firma":"…"}: HMAC de {@code tema|texto sin la firma} con el mismo
 * código. La app solo se fía de esos mensajes si la firma es válida ({@link #verificarTexto}).</p>
 */
public final class FirmaMqtt {

    private static final SecureRandom AZAR = new SecureRandom();
    private static final Pattern FIRMA_FINAL = Pattern.compile(",\"firma\":\"([0-9a-f]{64})\"\\}$");
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private FirmaMqtt() {
    }

    /** Número único de 16 caracteres hexadecimales (evita que se reenvíe un mensaje capturado). */
    public static String nonce() {
        byte[] b = new byte[8];
        AZAR.nextBytes(b);
        return hex(b);
    }

    /** HMAC-SHA256 en hexadecimal de "tema|t|n|campos…" con la clave indicada. */
    public static String firmar(String clave, String tema, long t, String n, String... campos) {
        StringBuilder base = new StringBuilder(tema).append('|').append(t).append('|').append(n);
        for (String c : campos) base.append('|').append(c == null ? "" : c);
        return hmacHex(clave, base.toString());
    }

    /**
     * Comprueba un mensaje publicado por la Raspberry Pi: si termina en {@code ,"firma":"…"}} y la
     * firma es la de {@code tema|texto sin la firma}, devuelve ese texto (JSON sin la firma);
     * si no (mensaje falso, alterado o sin firmar) devuelve {@code null}.
     */
    public static String verificarTexto(String clave, String tema, String texto) {
        if (clave == null || clave.isEmpty() || tema == null || texto == null) return null;
        String t = texto.trim();
        Matcher m = FIRMA_FINAL.matcher(t);
        if (!m.find()) return null;
        String cuerpo = t.substring(0, m.start()) + "}";
        byte[] esperada = hmacHex(clave, tema + "|" + cuerpo).getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(esperada, m.group(1).getBytes(StandardCharsets.UTF_8)) ? cuerpo : null;
    }

    private static String hmacHex(String clave, String base) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(clave.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return hex(mac.doFinal(base.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA256 no disponible", e);
        }
    }

    private static String hex(byte[] b) {
        char[] r = new char[b.length * 2];
        for (int i = 0; i < b.length; i++) {
            r[i * 2] = HEX[(b[i] >> 4) & 0xF];
            r[i * 2 + 1] = HEX[b[i] & 0xF];
        }
        return new String(r);
    }
}
