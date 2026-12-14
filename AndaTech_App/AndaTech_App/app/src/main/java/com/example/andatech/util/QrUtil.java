package com.example.andatech.util;

import android.graphics.Bitmap;
import android.net.Uri;

import com.google.zxing.BarcodeFormat;
import com.journeyapps.barcodescanner.BarcodeEncoder;

/**
 * Códigos QR de los andadores.
 *  Formato: andatech://andador/{andadorId}?codigo={codigoVinculacion}
 *  - Pegatina del andador nuevo: solo lleva el id (andatech://andador/andador1).
 *  - QR para compartir con otro cuidador: lleva además el código de vinculación.
 */
public final class QrUtil {
    public static final String ESQUEMA = "andatech";

    private QrUtil() { }

    public static class ContenidoQr {
        public final String andadorId;
        public final String codigo;

        ContenidoQr(String andadorId, String codigo) {
            this.andadorId = andadorId;
            this.codigo = codigo;
        }
    }

    public static String contenido(String andadorId, String codigo) {
        Uri.Builder b = new Uri.Builder().scheme(ESQUEMA).authority("andador").appendPath(andadorId);
        if (codigo != null && !codigo.isEmpty()) b.appendQueryParameter("codigo", codigo);
        return b.build().toString();
    }

    /** Devuelve null si el texto leído no es un QR de AndaTech ni un id válido. */
    public static ContenidoQr interpretar(String texto) {
        if (texto == null) return null;
        String t = texto.trim();
        if (t.toLowerCase().startsWith(ESQUEMA + "://")) {
            Uri u = Uri.parse(t);
            String id = u.getLastPathSegment();
            if (id == null || !esIdValido(id)) return null;
            return new ContenidoQr(id, u.getQueryParameter("codigo"));
        }
        if (t.toUpperCase().startsWith("ANDATECH-")) t = t.substring(9);
        return esIdValido(t) ? new ContenidoQr(t, null) : null;
    }

    /** Ids admitidos: letras, números, guion y guion bajo (3-40), como "andador1". */
    public static boolean esIdValido(String id) {
        return id != null && id.matches("[A-Za-z0-9_-]{3,40}");
    }

    public static Bitmap generar(String contenido, int lado) {
        try {
            return new BarcodeEncoder().encodeBitmap(contenido, BarcodeFormat.QR_CODE, lado, lado);
        } catch (Exception e) {
            return null;
        }
    }

    /** Código de vinculación aleatorio de 6 caracteres sin letras confusas (O/0, I/1). */
    public static String nuevoCodigo() {
        String abc = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        java.security.SecureRandom r = new java.security.SecureRandom();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 6; i++) sb.append(abc.charAt(r.nextInt(abc.length())));
        return sb.toString();
    }
}
