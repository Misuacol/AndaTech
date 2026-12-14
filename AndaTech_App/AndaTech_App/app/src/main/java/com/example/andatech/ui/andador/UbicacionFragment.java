package com.example.andatech.ui.andador;

import android.Manifest;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.location.Location;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import com.bumptech.glide.Glide;
import com.bumptech.glide.request.target.CustomTarget;
import com.bumptech.glide.request.transition.Transition;
import com.example.andatech.R;
import com.example.andatech.datos.Repositorio;
import com.example.andatech.modelo.Andador;
import com.example.andatech.modelo.Lectura;
import com.example.andatech.util.Formato;
import com.example.andatech.util.Intenciones;
import com.example.andatech.util.MapaUtil;
import com.example.andatech.util.Tema;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.slider.Slider;
import com.google.android.material.snackbar.Snackbar;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;

import org.osmdroid.events.MapEventsReceiver;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.MapEventsOverlay;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.Polygon;
import org.osmdroid.views.overlay.Polyline;
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider;
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pestaña UBICACIÓN: posición del andador (la que envían los sensores a través de la Raspberry
 * Pi), ZONA SEGURA editable (geofencing), recorrido de 24 h y posición del cuidador con permiso
 * de localización pedido en tiempo de ejecución.
 */
public class UbicacionFragment extends Fragment {
    private AndadorViewModel vm;
    private Andador andador;
    private MapView mapa;
    private Marker marcador;
    private Polygon circuloZona;
    private Polyline recorrido;
    private MyLocationNewOverlay miUbicacion;
    private Double zonaLat, zonaLon;
    private boolean zonaEditada = false;
    private boolean pintandoZona = false;
    private boolean encuadrado = false;
    private boolean subirUbicacionMovil = false;
    private String fotoCargada = null;

    private final ActivityResultLauncher<String[]> pedirUbicacion = registerForActivityResult(
            new ActivityResultContracts.RequestMultiplePermissions(), r -> {
                if (tienePermiso()) activarMiUbicacion();
                else if (getView() != null) Snackbar.make(getView(), R.string.permiso_ubicacion_denegado, Snackbar.LENGTH_LONG).show();
            });

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragmento_ubicacion, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View v, @Nullable Bundle estado) {
        vm = new ViewModelProvider(requireActivity()).get(AndadorViewModel.class);
        mapa = v.findViewById(R.id.mapaAndador);
        MapaUtil.preparar(mapa, Tema.esNoche(requireContext()));

        // Zona segura: círculo semitransparente
        circuloZona = new Polygon(mapa);
        circuloZona.getFillPaint().setColor(ContextCompat.getColor(requireContext(), R.color.zona_relleno));
        circuloZona.getOutlinePaint().setColor(ContextCompat.getColor(requireContext(), R.color.primario));
        circuloZona.getOutlinePaint().setStrokeWidth(MapaUtil.dp(getResources(), 2));
        circuloZona.setInfoWindow(null);
        // Recorrido de las últimas 24 h
        recorrido = new Polyline(mapa);
        recorrido.getOutlinePaint().setColor(ContextCompat.getColor(requireContext(), R.color.acento));
        recorrido.getOutlinePaint().setStrokeWidth(MapaUtil.dp(getResources(), 4));
        recorrido.setInfoWindow(null);
        // Marcador del andador
        marcador = new Marker(mapa);
        marcador.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
        marcador.setInfoWindow(null);
        // Pulsación larga en el mapa → nuevo centro de la zona segura
        MapEventsOverlay eventos = new MapEventsOverlay(new MapEventsReceiver() {
            @Override
            public boolean singleTapConfirmedHelper(GeoPoint p) {
                return false;
            }

            @Override
            public boolean longPressHelper(GeoPoint p) {
                zonaLat = p.getLatitude();
                zonaLon = p.getLongitude();
                zonaEditada = true;
                pintarZona();
                Snackbar.make(v, R.string.centro_zona_movido, Snackbar.LENGTH_SHORT).show();
                return true;
            }
        });
        mapa.getOverlays().add(eventos);
        mapa.getOverlays().add(circuloZona);
        mapa.getOverlays().add(recorrido);
        mapa.getOverlays().add(marcador);

        v.findViewById(R.id.btnCentrarAndador).setOnClickListener(b -> centrar(true));
        v.findViewById(R.id.btnMiUbicacion).setOnClickListener(b -> {
            if (tienePermiso()) activarMiUbicacion();
            else pedirUbicacion.launch(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION});
        });
        v.findViewById(R.id.btnComoLlegar).setOnClickListener(b -> {
            if (andador != null && andador.tieneUbicacion()) Intenciones.comoLlegar(requireContext(), andador.lat, andador.lon);
        });
        v.findViewById(R.id.btnAbrirMapas).setOnClickListener(b -> {
            if (andador != null && andador.tieneUbicacion())
                Intenciones.verEnMapa(requireContext(), andador.lat, andador.lon, andador.nombreVisible());
        });
        v.findViewById(R.id.btnUbicacionMovil).setOnClickListener(b -> {
            subirUbicacionMovil = true;
            if (tienePermiso()) activarMiUbicacion();
            else pedirUbicacion.launch(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION});
        });

        Slider radio = v.findViewById(R.id.sliderRadioZona);
        radio.addOnChangeListener((s, valor, delUsuario) -> {
            ((TextView) v.findViewById(R.id.textoRadioZona)).setText(getString(R.string.radio_x, Formato.metros(valor)));
            if (delUsuario) {
                zonaEditada = true;
                pintarZona();
            }
        });
        MaterialSwitch activa = v.findViewById(R.id.switchZona);
        activa.setOnCheckedChangeListener((b, marcado) -> {
            if (pintandoZona) return;   // cambio hecho por código al recibir el documento
            zonaEditada = true;
            // Si se activa sin centro, se coloca la zona alrededor de la posición actual del andador
            if (marcado && (zonaLat == null || zonaLon == null) && andador != null && andador.tieneUbicacion()) {
                zonaLat = andador.lat;
                zonaLon = andador.lon;
            }
            pintarZona();
        });
        v.findViewById(R.id.btnCentroEnAndador).setOnClickListener(b -> {
            if (andador == null || !andador.tieneUbicacion()) return;
            zonaLat = andador.lat;
            zonaLon = andador.lon;
            zonaEditada = true;
            pintarZona();
        });
        v.findViewById(R.id.btnGuardarZona).setOnClickListener(b -> guardarZona());
        ((MaterialSwitch) v.findViewById(R.id.switchRecorrido)).setOnCheckedChangeListener((b, marcado) -> {
            recorrido.setEnabled(marcado);
            mapa.invalidate();
        });

        vm.andador().observe(getViewLifecycleOwner(), this::pintar);
        cargarRecorrido();
    }

    // ---- CICLO DE VIDA del mapa (osmdroid necesita onResume/onPause)
    @Override
    public void onResume() {
        super.onResume();
        mapa.onResume();
        if (miUbicacion != null) miUbicacion.enableMyLocation();
    }

    @Override
    public void onPause() {
        if (miUbicacion != null) miUbicacion.disableMyLocation();
        mapa.onPause();
        super.onPause();
    }

    @Override
    public void onDestroyView() {
        mapa.onDetach();
        super.onDestroyView();
    }

    private boolean tienePermiso() {
        return ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void activarMiUbicacion() {
        if (miUbicacion == null) {
            miUbicacion = new MyLocationNewOverlay(new GpsMyLocationProvider(requireContext()), mapa);
            mapa.getOverlays().add(miUbicacion);
        }
        miUbicacion.enableMyLocation();
        miUbicacion.runOnFirstFix(() -> {
            if (getActivity() == null) return;
            requireActivity().runOnUiThread(() -> {
                GeoPoint yo = miUbicacion.getMyLocation();
                if (yo == null || getView() == null) return;
                mapa.getController().animateTo(yo);
                pintarDistancia();
                if (subirUbicacionMovil) {
                    subirUbicacionMovil = false;
                    subirUbicacion(miUbicacion.getLastFix());
                }
            });
        });
        mapa.invalidate();
    }

    /** El cuidador está junto al andador: actualiza su ubicación con el GPS del móvil. */
    private void subirUbicacion(@Nullable Location l) {
        if (l == null || getView() == null) return;
        Map<String, Object> cambios = new HashMap<>();
        cambios.put("ubicacion", new com.google.firebase.firestore.GeoPoint(l.getLatitude(), l.getLongitude()));
        cambios.put("ubicacionFuente", "movil");
        cambios.put("ubicacionFecha", FieldValue.serverTimestamp());
        Repositorio.actualizarAndador(vm.id(), cambios)
                .addOnSuccessListener(x -> {
                    if (getView() != null) Snackbar.make(getView(), R.string.ubicacion_actualizada, Snackbar.LENGTH_SHORT).show();
                });
    }

    private void pintar(Andador a) {
        andador = a;
        View v = getView();
        if (v == null) return;
        if (!zonaEditada) {
            zonaLat = a.zonaLat;
            zonaLon = a.zonaLon;
            pintandoZona = true;
            ((MaterialSwitch) v.findViewById(R.id.switchZona)).setChecked(a.zonaActiva);
            pintandoZona = false;
            Slider radio = v.findViewById(R.id.sliderRadioZona);
            float r = (float) Math.max(radio.getValueFrom(), Math.min(radio.getValueTo(), Math.round(a.zonaRadio / 50.0) * 50.0));
            radio.setValue(r);
            ((TextView) v.findViewById(R.id.textoRadioZona)).setText(getString(R.string.radio_x, Formato.metros(r)));
        }
        if (a.tieneUbicacion()) {
            marcador.setPosition(new GeoPoint(a.lat, a.lon));
            marcador.setEnabled(true);
            if (fotoCargada == null || !fotoCargada.equals(a.persona.fotoUrl)) cargarFoto(a);
            else marcador.setIcon(MapaUtil.marcador(requireContext(), a, ultimaFoto));
            String fuente = fuenteTexto(a.ubicacionFuente);
            ((TextView) v.findViewById(R.id.fuenteUbicacion)).setText(a.ubicacionFecha == null ? fuente
                    : getString(R.string.fuente_hace, fuente, Formato.relativo(a.ubicacionFecha)));
            ((TextView) v.findViewById(R.id.coordenadasUbicacion)).setText(String.format(Locale.US, "%.5f, %.5f", a.lat, a.lon));
        } else {
            marcador.setEnabled(false);
            ((TextView) v.findViewById(R.id.fuenteUbicacion)).setText(R.string.sin_ubicacion_aun);
            ((TextView) v.findViewById(R.id.coordenadasUbicacion)).setText("");
        }
        v.findViewById(R.id.btnComoLlegar).setEnabled(a.tieneUbicacion());
        v.findViewById(R.id.btnAbrirMapas).setEnabled(a.tieneUbicacion());
        pintarZona();
        pintarDistancia();
        if (!encuadrado) {
            encuadrado = true;
            centrar(false);
        }
        mapa.invalidate();
    }

    private Bitmap ultimaFoto = null;

    private void cargarFoto(Andador a) {
        fotoCargada = a.persona.fotoUrl;
        marcador.setIcon(MapaUtil.marcador(requireContext(), a, null));
        if (a.persona.fotoUrl.isEmpty()) return;
        Glide.with(this).asBitmap().load(a.persona.fotoUrl).circleCrop().into(new CustomTarget<Bitmap>(160, 160) {
            @Override
            public void onResourceReady(@NonNull Bitmap foto, @Nullable Transition<? super Bitmap> t) {
                if (getView() == null || andador == null) return;
                ultimaFoto = foto;
                marcador.setIcon(MapaUtil.marcador(requireContext(), andador, foto));
                mapa.invalidate();
            }

            @Override
            public void onLoadCleared(@Nullable Drawable d) { }
        });
    }

    private String fuenteTexto(String fuente) {
        if (fuente == null) fuente = "";
        switch (fuente) {
            case "gps": return getString(R.string.fuente_gps);
            case "movil": return getString(R.string.fuente_movil);
            case "config": return getString(R.string.fuente_config);
            case "demo": return getString(R.string.fuente_demo);
            default: return getString(R.string.fuente_sensores);
        }
    }

    /** Dibuja el círculo de la zona segura e indica si el andador está dentro o fuera. */
    private void pintarZona() {
        View v = getView();
        if (v == null) return;
        boolean activa = ((MaterialSwitch) v.findViewById(R.id.switchZona)).isChecked();
        float radio = ((Slider) v.findViewById(R.id.sliderRadioZona)).getValue();
        TextView estado = v.findViewById(R.id.estadoZonaUbicacion);
        TextView centro = v.findViewById(R.id.centroZona);
        if (zonaLat == null || zonaLon == null) {
            circuloZona.setEnabled(false);
            centro.setText(R.string.zona_sin_centro);
            pintarEstado(estado, R.string.zona_no_configurada, R.color.info_fondo, R.color.info_texto);
            mapa.invalidate();
            return;
        }
        circuloZona.setPoints(Polygon.pointsAsCircle(new GeoPoint(zonaLat, zonaLon), radio));
        circuloZona.setEnabled(activa);
        centro.setText(getString(R.string.centro_zona_x, String.format(Locale.US, "%.5f, %.5f", zonaLat, zonaLon)));
        if (!activa) {
            pintarEstado(estado, R.string.zona_desactivada, R.color.info_fondo, R.color.info_texto);
        } else if (andador != null && andador.tieneUbicacion()) {
            double d = MapaUtil.distanciaMetros(zonaLat, zonaLon, andador.lat, andador.lon);
            if (d <= radio) pintarEstado(estado, getString(R.string.dentro_zona, Formato.metros(d)), R.color.ok_fondo, R.color.ok_texto);
            else pintarEstado(estado, getString(R.string.fuera_zona, Formato.metros(d - radio)), R.color.grave_fondo, R.color.grave_texto);
        } else {
            pintarEstado(estado, R.string.zona_activa, R.color.ok_fondo, R.color.ok_texto);
        }
        mapa.invalidate();
    }

    private void pintarEstado(TextView t, int texto, int fondo, int color) {
        pintarEstado(t, getString(texto), fondo, color);
    }

    private void pintarEstado(TextView t, String texto, int fondo, int color) {
        t.setText(texto);
        androidx.core.view.ViewCompat.setBackgroundTintList(t, android.content.res.ColorStateList.valueOf(ContextCompat.getColor(requireContext(), fondo)));
        t.setTextColor(ContextCompat.getColor(requireContext(), color));
        androidx.core.widget.TextViewCompat.setCompoundDrawableTintList(t,
                android.content.res.ColorStateList.valueOf(ContextCompat.getColor(requireContext(), color)));
    }

    private void pintarDistancia() {
        View v = getView();
        if (v == null || miUbicacion == null || andador == null || !andador.tieneUbicacion()) return;
        GeoPoint yo = miUbicacion.getMyLocation();
        if (yo == null) return;
        TextView t = v.findViewById(R.id.distanciaUbicacion);
        t.setVisibility(View.VISIBLE);
        t.setText(getString(R.string.estas_a, Formato.metros(MapaUtil.distanciaMetros(yo.getLatitude(), yo.getLongitude(), andador.lat, andador.lon))));
    }

    private void centrar(boolean animado) {
        List<GeoPoint> puntos = new ArrayList<>();
        if (andador != null && andador.tieneUbicacion()) puntos.add(new GeoPoint(andador.lat, andador.lon));
        if (puntos.isEmpty()) {
            if (animado && getView() != null) Snackbar.make(getView(), R.string.sin_ubicacion_aun, Snackbar.LENGTH_SHORT).show();
            return;
        }
        if (animado) mapa.getController().animateTo(puntos.get(0), 17.0, 600L);
        else MapaUtil.encuadrar(mapa, puntos);
    }

    private void guardarZona() {
        View v = getView();
        if (v == null) return;
        if (zonaLat == null || zonaLon == null) {
            Snackbar.make(v, R.string.zona_sin_centro, Snackbar.LENGTH_LONG).show();
            return;
        }
        boolean activa = ((MaterialSwitch) v.findViewById(R.id.switchZona)).isChecked();
        double radio = ((Slider) v.findViewById(R.id.sliderRadioZona)).getValue();
        Repositorio.guardarZonaSegura(vm.id(), zonaLat, zonaLon, radio, activa)
                .addOnSuccessListener(x -> {
                    zonaEditada = false;
                    if (getView() != null) Snackbar.make(getView(), R.string.zona_guardada, Snackbar.LENGTH_SHORT).show();
                })
                .addOnFailureListener(e -> {
                    if (getView() != null) Snackbar.make(getView(), R.string.error_generico, Snackbar.LENGTH_LONG).show();
                });
    }

    /** Recorrido: lecturas de las últimas 24 h con coordenadas (subcolección "lecturas"). */
    private void cargarRecorrido() {
        Date desde = new Date(System.currentTimeMillis() - 24L * 3600 * 1000);
        Repositorio.lecturas(vm.id(), desde, 500).get().addOnSuccessListener(snap -> {
            View v = getView();
            if (v == null) return;
            List<GeoPoint> puntos = new ArrayList<>();
            double total = 0;
            for (DocumentSnapshot d : snap.getDocuments()) {
                Lectura l = Lectura.desdeDocumento(d);
                if (l.lat == null || l.lon == null) continue;
                GeoPoint p = new GeoPoint(l.lat, l.lon);
                if (!puntos.isEmpty()) {
                    GeoPoint u = puntos.get(puntos.size() - 1);
                    total += MapaUtil.distanciaMetros(u.getLatitude(), u.getLongitude(), p.getLatitude(), p.getLongitude());
                }
                puntos.add(p);
            }
            recorrido.setPoints(puntos);
            ((TextView) v.findViewById(R.id.textoRecorrido)).setText(puntos.size() < 2 ? getString(R.string.sin_recorrido)
                    : getString(R.string.recorrido_texto, puntos.size(), Formato.metros(total)));
            mapa.invalidate();
        });
    }

    @SuppressWarnings("unused")
    private static int transparente(int color, int alfa) {
        return Color.argb(alfa, Color.red(color), Color.green(color), Color.blue(color));
    }
}
