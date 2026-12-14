package com.example.andatech.util;

import android.content.Context;
import android.text.format.DateUtils;

import com.example.andatech.R;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/** Formatos de fechas, duraciones y medidas en español. */
public final class Formato {
    private static final Locale ES = new Locale("es", "ES");

    private Formato() { }

    public static String hora(Date d) {
        return d == null ? "--:--" : new SimpleDateFormat("HH:mm", ES).format(d);
    }

    public static String fechaHora(Date d) {
        return d == null ? "—" : new SimpleDateFormat("d MMM yyyy · HH:mm", ES).format(d);
    }

    public static String fecha(Date d) {
        return d == null ? "—" : new SimpleDateFormat("d MMM yyyy", ES).format(d);
    }

    public static String diaCorto(Date d) {
        return d == null ? "" : new SimpleDateFormat("EEE d", ES).format(d);
    }

    public static String diaSemana(Date d) {
        return d == null ? "" : Texto.capitalizar(new SimpleDateFormat("EEEE d 'de' MMMM", ES).format(d));
    }

    /** Clave de documento de la subcolección diario: "2026-12-07". */
    public static String claveDia(Date d) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(d);
    }

    /** "hace 5 min", "ayer"... */
    public static String relativo(Date d) {
        if (d == null) return "—";
        return DateUtils.getRelativeTimeSpanString(d.getTime(), System.currentTimeMillis(),
                DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString();
    }

    /** Cabecera de grupo en la lista de avisos: Hoy, Ayer o la fecha. */
    public static String cabeceraDia(Context c, Date d) {
        if (d == null) return c.getString(R.string.sin_fecha);
        Calendar hoy = Calendar.getInstance();
        Calendar dia = Calendar.getInstance();
        dia.setTime(d);
        if (mismoDia(hoy, dia)) return c.getString(R.string.hoy);
        hoy.add(Calendar.DAY_OF_YEAR, -1);
        if (mismoDia(hoy, dia)) return c.getString(R.string.ayer);
        return diaSemana(d);
    }

    public static boolean mismoDia(Calendar a, Calendar b) {
        return a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR);
    }

    public static boolean mismoDia(Date a, Date b) {
        if (a == null || b == null) return false;
        Calendar ca = Calendar.getInstance();
        Calendar cb = Calendar.getInstance();
        ca.setTime(a);
        cb.setTime(b);
        return mismoDia(ca, cb);
    }

    /** 8100 s → "2 h 15 min" */
    public static String duracion(long segundos) {
        long min = segundos / 60;
        if (min < 1) return segundos > 0 ? segundos + " s" : "0 min";
        if (min < 60) return min + " min";
        long h = min / 60;
        long resto = min % 60;
        return resto == 0 ? h + " h" : h + " h " + resto + " min";
    }

    public static String decimal(Double v, int decimales) {
        if (v == null) return "--";
        return String.format(ES, "%." + decimales + "f", v);
    }

    public static String temperatura(Double v) {
        return v == null ? "-- °C" : decimal(v, 1) + " °C";
    }

    public static String porcentaje(Number v) {
        return v == null ? "-- %" : Math.round(v.doubleValue()) + " %";
    }

    public static String distancia(Double cm) {
        if (cm == null || cm < 0) return "Libre";
        if (cm >= 100) return decimal(cm / 100.0, 1) + " m";
        return Math.round(cm) + " cm";
    }

    public static String metros(double m) {
        if (m >= 1000) return decimal(m / 1000.0, 1) + " km";
        return Math.round(m) + " m";
    }

    public static Date inicioDia(Date d) {
        Calendar c = Calendar.getInstance();
        c.setTime(d);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTime();
    }

    public static Date haceDias(int dias) {
        Calendar c = Calendar.getInstance();
        c.setTime(inicioDia(new Date()));
        c.add(Calendar.DAY_OF_YEAR, -dias + 1);
        return c.getTime();
    }

    /** Saludo según la hora del día. */
    public static int saludo() {
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (h >= 6 && h < 14) return R.string.buenos_dias;
        if (h >= 14 && h < 21) return R.string.buenas_tardes;
        return R.string.buenas_noches;
    }
}
