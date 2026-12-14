package com.example.andatech.servicio;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import com.example.andatech.AndadorDetalleActivity;
import com.example.andatech.MainActivity;
import com.example.andatech.NotificacionesActivity;
import com.example.andatech.R;
import com.example.andatech.modelo.Evento;
import com.example.andatech.modelo.Gravedad;
import com.example.andatech.modelo.TipoEvento;
import com.example.andatech.util.GravedadUi;

/**
 * NOTIFICACIONES del sistema. Tres canales con distinta importancia:
 *  - Alertas urgentes (caídas graves y SOS): sonido, vibración y luz roja.
 *  - Avisos (resto de caídas, temperatura, batería, zona...).
 *  - Servicio de vigilancia (notificación fija del servicio en primer plano, silenciosa).
 */
public final class NotificacionesHelper {
    public static final String CANAL_URGENTE = "alertas_urgentes";
    public static final String CANAL_AVISOS = "avisos";
    public static final String CANAL_SERVICIO = "servicio_vigilancia";
    public static final String GRUPO = "com.example.andatech.AVISOS";
    public static final int ID_SERVICIO = 1001;

    private NotificacionesHelper() { }

    public static void crearCanales(Context c) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel urgente = new NotificationChannel(CANAL_URGENTE,
                c.getString(R.string.canal_urgente), NotificationManager.IMPORTANCE_HIGH);
        urgente.setDescription(c.getString(R.string.canal_urgente_desc));
        urgente.enableVibration(true);
        urgente.setVibrationPattern(new long[]{0, 600, 250, 600, 250, 900});
        urgente.enableLights(true);
        urgente.setLightColor(Color.RED);
        NotificationChannel avisos = new NotificationChannel(CANAL_AVISOS,
                c.getString(R.string.canal_avisos), NotificationManager.IMPORTANCE_DEFAULT);
        avisos.setDescription(c.getString(R.string.canal_avisos_desc));
        NotificationChannel servicio = new NotificationChannel(CANAL_SERVICIO,
                c.getString(R.string.canal_servicio), NotificationManager.IMPORTANCE_LOW);
        servicio.setDescription(c.getString(R.string.canal_servicio_desc));
        servicio.setShowBadge(false);
        nm.createNotificationChannel(urgente);
        nm.createNotificationChannel(avisos);
        nm.createNotificationChannel(servicio);
    }

    public static boolean permitidas(Context c) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        return NotificationManagerCompat.from(c).areNotificationsEnabled();
    }

    /** Notificación de un aviso nuevo con acciones "Ver", "Llamar" y "Atendido". */
    public static void mostrar(Context c, Evento e, String telefonoContacto) {
        if (!permitidas(c)) return;
        boolean urgente = TipoEvento.SOS.equals(e.tipo)
                || (TipoEvento.CAIDA.equals(e.tipo) && Gravedad.GRAVE.equals(Gravedad.normalizar(e.gravedad)));
        String canal = urgente ? CANAL_URGENTE : CANAL_AVISOS;
        int idNotif = (e.andadorId + "/" + e.id).hashCode();

        Intent ver = new Intent(c, AndadorDetalleActivity.class)
                .putExtra(AndadorDetalleActivity.EXTRA_ID, e.andadorId)
                .putExtra(AndadorDetalleActivity.EXTRA_PESTANA, AndadorDetalleActivity.PESTANA_AVISOS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent piVer = PendingIntent.getActivity(c, idNotif, ver,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        String titulo = c.getString(GravedadUi.nombreTipo(e.tipo)) + " · " + e.quien();
        String texto = e.titulo + (e.descripcion.isEmpty() ? "" : ". " + e.descripcion);
        NotificationCompat.Builder b = new NotificationCompat.Builder(c, canal)
                .setSmallIcon(GravedadUi.iconoTipo(e.tipo))
                .setColor(GravedadUi.acento(c, e.gravedad))
                .setContentTitle(titulo)
                .setContentText(e.titulo)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(texto))
                .setSubText(c.getString(GravedadUi.etiqueta(e.gravedad)))
                .setCategory(urgente ? NotificationCompat.CATEGORY_ALARM : NotificationCompat.CATEGORY_STATUS)
                .setPriority(urgente ? NotificationCompat.PRIORITY_MAX : NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .setGroup(GRUPO)
                .setContentIntent(piVer)
                .addAction(R.drawable.ic_ver, c.getString(R.string.ver), piVer);
        if (e.fecha != null) b.setWhen(e.fecha.getTime()).setShowWhen(true);

        if (telefonoContacto != null && !telefonoContacto.isEmpty()) {
            Intent llamar = new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(telefonoContacto)));
            PendingIntent piLlamar = PendingIntent.getActivity(c, idNotif + 1, llamar, PendingIntent.FLAG_IMMUTABLE);
            b.addAction(R.drawable.ic_llamar, c.getString(R.string.llamar), piLlamar);
        }
        if (e.referencia != null) {
            Intent atendido = new Intent(c, AccionNotificacionReceiver.class)
                    .setAction(AccionNotificacionReceiver.ACCION_ATENDIDO)
                    .putExtra(AccionNotificacionReceiver.EXTRA_RUTA, e.referencia.getPath())
                    .putExtra(AccionNotificacionReceiver.EXTRA_ID_NOTIF, idNotif);
            PendingIntent piAtendido = PendingIntent.getBroadcast(c, idNotif + 2, atendido,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            b.addAction(R.drawable.ic_ok, c.getString(R.string.marcar_atendido), piAtendido);
        }
        try {
            NotificationManagerCompat.from(c).notify(idNotif, b.build());
            resumenGrupo(c);
        } catch (SecurityException ignorada) {
            // El usuario retiró el permiso mientras tanto
        }
    }

    private static void resumenGrupo(Context c) throws SecurityException {
        Intent abrir = new Intent(c, NotificacionesActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(c, 7, abrir, PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder b = new NotificationCompat.Builder(c, CANAL_AVISOS)
                .setSmallIcon(R.drawable.ic_notificaciones)
                .setColor(ContextCompat.getColor(c, R.color.azul_marca))
                .setContentTitle(c.getString(R.string.app_name))
                .setContentText(c.getString(R.string.tienes_avisos_nuevos))
                .setGroup(GRUPO)
                .setGroupSummary(true)
                .setAutoCancel(true)
                .setContentIntent(pi);
        NotificationManagerCompat.from(c).notify(9, b.build());
    }

    /** Notificación fija del servicio de vigilancia (obligatoria en un servicio en primer plano). */
    public static NotificationCompat.Builder servicio(Context c, String texto) {
        Intent abrir = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(c, 3, abrir, PendingIntent.FLAG_IMMUTABLE);
        Intent parar = new Intent(c, MonitorService.class).setAction(MonitorService.ACCION_PARAR);
        PendingIntent piParar = PendingIntent.getService(c, 4, parar, PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(c, CANAL_SERVICIO)
                .setSmallIcon(R.drawable.ic_pulso)
                .setColor(ContextCompat.getColor(c, R.color.azul_marca))
                .setContentTitle(c.getString(R.string.vigilancia_activa))
                .setContentText(texto)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setContentIntent(pi)
                .addAction(R.drawable.ic_notif_off, c.getString(R.string.detener), piParar);
    }

    /** Aviso puntual del propio móvil (por ejemplo batería del móvil baja). */
    public static void avisoSistema(Context c, int id, String titulo, String texto) {
        if (!permitidas(c)) return;
        NotificationCompat.Builder b = new NotificationCompat.Builder(c, CANAL_AVISOS)
                .setSmallIcon(R.drawable.ic_aviso)
                .setColor(ContextCompat.getColor(c, R.color.estado_aviso))
                .setContentTitle(titulo)
                .setContentText(texto)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(texto))
                .setAutoCancel(true);
        try {
            NotificationManagerCompat.from(c).notify(id, b.build());
        } catch (SecurityException ignorada) {
            // sin permiso
        }
    }
}
