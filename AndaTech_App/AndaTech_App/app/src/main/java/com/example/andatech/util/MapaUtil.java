package com.example.andatech.util;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;

import com.example.andatech.R;
import com.example.andatech.modelo.Andador;

import org.osmdroid.config.Configuration;
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase;
import org.osmdroid.tileprovider.tilesource.TileSourcePolicy;
import org.osmdroid.tileprovider.tilesource.XYTileSource;
import org.osmdroid.util.BoundingBox;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.CustomZoomButtonsController;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.CopyrightOverlay;
import org.osmdroid.views.overlay.Polygon;
import org.osmdroid.views.overlay.TilesOverlay;

import java.io.File;
import java.util.List;

/**
 * MAPAS con OpenStreetMap (osmdroid): no necesita clave de API, así que el mapa funciona en
 * cualquier móvil sin configurar nada en Google Cloud.
 */
public final class MapaUtil {
    /** Centro por defecto: Campus de Gandia (UPV). */
    public static final GeoPoint GANDIA = new GeoPoint(38.99677, -0.16610);

    private MapaUtil() { }

    /**
     * Mapa estándar de OpenStreetMap. No se usa TileSourceFactory.MAPNIK porque ese pide las teselas
     * con el User-Agent "normalizado" de osmdroid (nombre del paquete + versión, aquí
     * "com.example.andatech/3"), que los servidores de OpenStreetMap bloquean. Esta fuente, con las
     * mismas reglas (2 descargas a la vez, sin descargas masivas ni anticipadas), usa el User-Agent
     * propio de la app (agenteMapas). Al tener otro nombre, tampoco reutiliza teselas bloqueadas.
     */
    public static final OnlineTileSourceBase MAPA_OSM = new XYTileSource("AndaTechOSM",
            0, 19, 256, ".png", new String[]{"https://tile.openstreetmap.org/"}, "© OpenStreetMap contributors",
            new TileSourcePolicy(2, TileSourcePolicy.FLAG_NO_BULK | TileSourcePolicy.FLAG_NO_PREVENTIVE
                    | TileSourcePolicy.FLAG_USER_AGENT_MEANINGFUL));

    /** Se llama una vez en Application.onCreate. */
    public static void configurar(Context c) {
        Context app = c.getApplicationContext();
        Configuration.getInstance().load(app, app.getSharedPreferences("osmdroid", Context.MODE_PRIVATE));
        // Política de uso de los servidores de OpenStreetMap: cada app tiene que identificarse con su
        // propio User-Agent (nombre/versión). Los genéricos, como un paquete "com.example…" o el
        // "osmdroid" por defecto, reciben teselas de «Access blocked». Ver MAPA_OSM.
        Configuration.getInstance().setUserAgentValue(agenteMapas(app));
        // La política pide guardar cada tesela al menos 7 días: así casi no se repiten descargas
        Configuration.getInstance().setExpirationExtendedDuration(7L * 24 * 60 * 60 * 1000);
        File base = new File(app.getCacheDir(), "osmdroid");
        borrar(new File(base, "teselas"));   // caché anterior: podía tener guardadas teselas bloqueadas
        Configuration.getInstance().setOsmdroidBasePath(base);
        Configuration.getInstance().setOsmdroidTileCache(new File(base, "teselas_v2"));
    }

    /**
     * "AndaTech/3.0 (Android 15; …; +https://andatech-7c91c.firebaseapp.com)": nombre, versión y web del
     * proyecto, como pide la política de teselas de OpenStreetMap (sin "com.example" ni "osmdroid").
     */
    static String agenteMapas(Context app) {
        String version = "3.0";
        try {
            String v = app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionName;
            if (v != null && !v.trim().isEmpty()) version = v.trim().split("\\s+")[0];
        } catch (Exception ignorada) {
            // se queda la versión por defecto
        }
        return "AndaTech/" + version + " (Android " + android.os.Build.VERSION.RELEASE
                + "; proyecto universitario UPV Campus de Gandia; +https://andatech-7c91c.firebaseapp.com)";
    }

    private static void borrar(File f) {
        if (f == null || !f.exists()) return;
        File[] hijos = f.listFiles();
        if (hijos != null) for (File h : hijos) borrar(h);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    /**
     * Atribución obligatoria de OpenStreetMap ("© OpenStreetMap contributors") en una esquina del mapa.
     * Se puede llamar varias veces: no se duplica.
     */
    public static void atribucion(MapView mapa, boolean noche) {
        for (int i = mapa.getOverlays().size() - 1; i >= 0; i--) {
            if (mapa.getOverlays().get(i) instanceof CopyrightOverlay) mapa.getOverlays().remove(i);
        }
        CopyrightOverlay texto = new CopyrightOverlay(mapa.getContext());
        texto.setTextColor(noche ? Color.WHITE : Color.DKGRAY);
        texto.setTextSize(10);
        texto.setAlignRight(true);
        texto.setOffset(dp(mapa.getResources(), 6), dp(mapa.getResources(), 4));
        mapa.getOverlays().add(texto);
    }

    public static void preparar(MapView mapa, boolean noche) {
        mapa.setTileSource(MAPA_OSM);
        mapa.setMultiTouchControls(true);
        mapa.setTilesScaledToDpi(true);
        mapa.getZoomController().setVisibility(CustomZoomButtonsController.Visibility.NEVER);
        mapa.setMinZoomLevel(4.0);
        mapa.setMaxZoomLevel(19.0);
        mapa.setHorizontalMapRepetitionEnabled(false);
        mapa.setVerticalMapRepetitionEnabled(false);
        // En modo noche se invierten los colores de las teselas
        mapa.getOverlayManager().getTilesOverlay().setColorFilter(noche ? TilesOverlay.INVERT_COLORS : null);
        mapa.getController().setZoom(14.0);
        mapa.getController().setCenter(GANDIA);
    }

    public static GeoPoint punto(Andador a) {
        return a.tieneUbicacion() ? new GeoPoint(a.lat, a.lon) : null;
    }

    /** Encuadra todos los puntos con un margen. */
    public static void encuadrar(MapView mapa, List<GeoPoint> puntos) {
        if (puntos.isEmpty()) return;
        if (puntos.size() == 1) {
            mapa.getController().setZoom(16.0);
            mapa.getController().setCenter(puntos.get(0));
            return;
        }
        BoundingBox caja = BoundingBox.fromGeoPoints(puntos);
        mapa.post(() -> mapa.zoomToBoundingBox(caja.increaseByScale(1.4f), false, dp(mapa.getResources(), 48)));
    }

    /**
     * Marcador con forma de chincheta: círculo con la foto (o las iniciales) y un anillo del
     * color del estado del andador (verde, naranja, rojo o gris).
     */
    public static Drawable marcador(Context c, Andador a, Bitmap foto) {
        Resources r = c.getResources();
        int d = dp(r, 46);
        int punta = dp(r, 10);
        int anillo = dp(r, 4);
        Bitmap bmp = Bitmap.createBitmap(d, d + punta, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        int colorEstado = GravedadUi.colorEstadoAndador(c, a);
        // Punta
        p.setColor(colorEstado);
        Path tri = new Path();
        tri.moveTo(d / 2f - punta * 0.8f, d - punta / 2f);
        tri.lineTo(d / 2f + punta * 0.8f, d - punta / 2f);
        tri.lineTo(d / 2f, d + punta - 1);
        tri.close();
        cv.drawPath(tri, p);
        // Anillo
        cv.drawCircle(d / 2f, d / 2f, d / 2f, p);
        // Interior
        float radio = d / 2f - anillo;
        if (foto != null) {
            Bitmap redonda = recortarCirculo(foto, (int) (radio * 2));
            cv.drawBitmap(redonda, d / 2f - radio, d / 2f - radio, null);
        } else {
            p.setColor(Avatar.colorPara(a.persona.nombre));
            cv.drawCircle(d / 2f, d / 2f, radio, p);
            p.setColor(Color.WHITE);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(dp(r, 15));
            p.setTypeface(Typeface.DEFAULT_BOLD);
            Paint.FontMetrics fm = p.getFontMetrics();
            cv.drawText(Texto.iniciales(a.persona.nombre.isEmpty() ? a.nombre : a.persona.nombre),
                    d / 2f, d / 2f - (fm.ascent + fm.descent) / 2f, p);
        }
        return new BitmapDrawable(r, bmp);
    }

    private static Bitmap recortarCirculo(Bitmap origen, int lado) {
        Bitmap escalada = Bitmap.createScaledBitmap(origen, lado, lado, true);
        Bitmap salida = Bitmap.createBitmap(lado, lado, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(salida);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        c.drawOval(new RectF(0, 0, lado, lado), p);
        p.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_IN));
        c.drawBitmap(escalada, 0, 0, p);
        return salida;
    }

    public static int dp(Resources r, int dp) {
        return Math.round(dp * r.getDisplayMetrics().density);
    }

    /** true si el andador tiene una zona segura ACTIVA y su última posición está fuera de ella. */
    public static boolean fueraDeZona(Andador a) {
        if (!a.zonaActiva || a.zonaLat == null || a.zonaLon == null || !a.tieneUbicacion()) return false;
        return distanciaMetros(a.zonaLat, a.zonaLon, a.lat, a.lon) > a.zonaRadio;
    }

    /**
     * Círculo semitransparente con la zona segura de un andador (para el mapa general).
     * Devuelve null si el andador no tiene zona activa. Rojo si está fuera, azul si está dentro.
     */
    public static Polygon circuloZona(Context c, MapView mapa, Andador a) {
        if (!a.zonaActiva || a.zonaLat == null || a.zonaLon == null) return null;
        boolean fuera = fueraDeZona(a);
        Polygon circulo = new Polygon(mapa);
        circulo.setPoints(Polygon.pointsAsCircle(new GeoPoint(a.zonaLat, a.zonaLon), a.zonaRadio));
        circulo.getFillPaint().setColor(androidx.core.content.ContextCompat.getColor(c,
                fuera ? R.color.zona_relleno_fuera : R.color.zona_relleno));
        circulo.getOutlinePaint().setColor(androidx.core.content.ContextCompat.getColor(c,
                fuera ? R.color.estado_alerta : R.color.primario));
        circulo.getOutlinePaint().setStrokeWidth(dp(c.getResources(), 2));
        circulo.setInfoWindow(null);
        return circulo;
    }

    /** Distancia en metros entre dos puntos (fórmula del haversine). */
    public static double distanciaMetros(double lat1, double lon1, double lat2, double lon2) {
        double rad = Math.PI / 180;
        double dLat = (lat2 - lat1) * rad, dLon = (lon2 - lon1) * rad;
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(lat1 * rad) * Math.cos(lat2 * rad) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 6371000 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }
}
