package com.example.andatech.util;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import com.example.andatech.R;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Locale;

/** INTENCIONES IMPLÍCITAS: llamar, SMS, correo, web, mapas, compartir y ajustes del sistema. */
public final class Intenciones {
    private Intenciones() { }

    public static void abrir(Context c, Intent i) {
        try {
            c.startActivity(i);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(c, R.string.sin_app_para_abrir, Toast.LENGTH_SHORT).show();
        }
    }

    /** Abre el marcador con el número (no necesita el permiso CALL_PHONE). */
    public static void llamar(Context c, String telefono) {
        abrir(c, new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(telefono))));
    }

    public static void sms(Context c, String telefono, String texto) {
        Intent i = new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(telefono)));
        i.putExtra("sms_body", texto);
        abrir(c, i);
    }

    public static void correo(Context c, String para, String asunto, String cuerpo) {
        Intent i = new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + para));
        i.putExtra(Intent.EXTRA_SUBJECT, asunto);
        i.putExtra(Intent.EXTRA_TEXT, cuerpo);
        abrir(c, i);
    }

    public static void web(Context c, String url) {
        abrir(c, new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
    }

    /** Muestra un punto en la app de mapas instalada (Google Maps, OsmAnd...). */
    public static void verEnMapa(Context c, double lat, double lon, String etiqueta) {
        String geo = String.format(Locale.ROOT, "geo:%f,%f?q=%f,%f(%s)", lat, lon, lat, lon, Uri.encode(etiqueta));
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(geo));
        if (i.resolveActivity(c.getPackageManager()) != null) {
            c.startActivity(i);
        } else {
            web(c, String.format(Locale.ROOT, "https://www.google.com/maps/search/?api=1&query=%f,%f", lat, lon));
        }
    }

    /** Navegación paso a paso hasta el andador. */
    public static void comoLlegar(Context c, double lat, double lon) {
        web(c, String.format(Locale.ROOT, "https://www.google.com/maps/dir/?api=1&destination=%f,%f&travelmode=walking", lat, lon));
    }

    public static void compartirTexto(Context c, String titulo, String texto) {
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_SUBJECT, titulo);
        i.putExtra(Intent.EXTRA_TEXT, texto);
        abrir(c, Intent.createChooser(i, titulo));
    }

    /** Comparte una imagen (por ejemplo el QR) a través de un FileProvider. */
    public static void compartirImagen(Context c, Bitmap imagen, String nombre, String texto) {
        try {
            File carpeta = new File(c.getCacheDir(), "compartir");
            if (!carpeta.exists() && !carpeta.mkdirs()) throw new IllegalStateException("cache");
            File f = new File(carpeta, nombre + ".png");
            try (FileOutputStream out = new FileOutputStream(f)) {
                imagen.compress(Bitmap.CompressFormat.PNG, 100, out);
            }
            Uri uri = FileProvider.getUriForFile(c, c.getPackageName() + ".archivos", f);
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("image/png");
            i.putExtra(Intent.EXTRA_STREAM, uri);
            i.putExtra(Intent.EXTRA_TEXT, texto);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            abrir(c, Intent.createChooser(i, nombre));
        } catch (Exception e) {
            compartirTexto(c, nombre, texto);
        }
    }

    public static void ajustesDeLaApp(Context c) {
        Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", c.getPackageName(), null));
        abrir(c, i);
    }

    public static void ajustesNotificaciones(Context c) {
        Intent i;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            i.putExtra(Settings.EXTRA_APP_PACKAGE, c.getPackageName());
        } else {
            i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", c.getPackageName(), null));
        }
        abrir(c, i);
    }
}
