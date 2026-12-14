package com.example.andatech.ui.dialogos;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.fragment.app.FragmentManager;

import com.bumptech.glide.Glide;
import com.example.andatech.AndadorDetalleActivity;
import com.example.andatech.R;
import com.example.andatech.datos.Repositorio;
import com.example.andatech.modelo.Andador;
import com.example.andatech.modelo.Contacto;
import com.example.andatech.modelo.Evento;
import com.example.andatech.util.Avatar;
import com.example.andatech.util.FilaDato;
import com.example.andatech.util.Formato;
import com.example.andatech.util.GravedadUi;
import com.example.andatech.util.Intenciones;
import com.google.android.material.bottomsheet.BottomSheetDialogFragment;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.ListenerRegistration;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Hoja inferior con el DETALLE DE UN AVISO. Escucha el documento del evento en tiempo real
 * (si otro cuidador lo marca como atendido, se ve al instante) y lo marca como leído al abrirlo.
 */
public class EventoHoja extends BottomSheetDialogFragment {
    private static final String ARG_RUTA = "ruta";
    /** Último estado conocido de cada evento: se pinta al instante mientras llega el documento. */
    private static final Map<String, Evento> CACHE = new HashMap<>();

    private String ruta;
    private Evento evento;
    private Andador andador;
    private boolean marcadoLeido = false;
    private ListenerRegistration registro;

    public static void mostrar(FragmentManager fm, Evento e) {
        if (e == null || e.referencia == null || fm.isStateSaved()) return;
        if (fm.findFragmentByTag("evento") != null) return;   // evita abrir dos hojas
        CACHE.put(e.referencia.getPath(), e);
        EventoHoja hoja = new EventoHoja();
        Bundle b = new Bundle();
        b.putString(ARG_RUTA, e.referencia.getPath());
        hoja.setArguments(b);
        hoja.show(fm, "evento");
    }

    @Override
    public int getTheme() {
        return R.style.ThemeOverlay_AndaTech_BottomSheet;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.hoja_evento, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View v, @Nullable Bundle savedInstanceState) {
        ruta = requireArguments().getString(ARG_RUTA, "");
        Evento enCache = CACHE.get(ruta);
        if (enCache != null) pintar(enCache);

        v.findViewById(R.id.btnAtendidoHoja).setOnClickListener(b -> {
            if (evento == null) return;
            Repositorio.marcarAtendido(evento);
        });
        v.findViewById(R.id.btnNoLeidoHoja).setOnClickListener(b -> {
            if (evento == null) return;
            Repositorio.marcarLeido(evento, false);
            dismiss();
        });
        v.findViewById(R.id.btnCompartirHoja).setOnClickListener(b -> compartir());
        v.findViewById(R.id.btnLlamarHoja).setOnClickListener(b -> {
            Contacto c = andador == null ? null : andador.persona.contactoPrincipal();
            if (c != null && !c.telefono.isEmpty()) Intenciones.llamar(requireContext(), c.telefono);
        });
        v.findViewById(R.id.tarjetaPersonaHoja).setOnClickListener(b -> {
            if (evento == null || evento.andadorId.isEmpty()) return;
            startActivity(new Intent(requireContext(), AndadorDetalleActivity.class)
                    .putExtra(AndadorDetalleActivity.EXTRA_ID, evento.andadorId)
                    .putExtra(AndadorDetalleActivity.EXTRA_PESTANA, AndadorDetalleActivity.PESTANA_AVISOS));
            dismiss();
        });
        v.findViewById(R.id.btnMapaHoja).setOnClickListener(b -> {
            double[] p = posicion();
            if (p != null) Intenciones.verEnMapa(requireContext(), p[0], p[1], evento.titulo);
        });
        v.findViewById(R.id.btnLlegarHoja).setOnClickListener(b -> {
            double[] p = posicion();
            if (p != null) Intenciones.comoLlegar(requireContext(), p[0], p[1]);
        });
    }

    @Override
    public void onStart() {
        super.onStart();
        // Documento del evento en TIEMPO REAL
        registro = FirebaseFirestore.getInstance().document(ruta).addSnapshotListener((snap, error) -> {
            if (snap == null || !snap.exists() || getView() == null) return;
            Evento e = Evento.desdeDocumento(snap);
            CACHE.put(ruta, e);
            pintar(e);
            if (!e.leido && !marcadoLeido) {
                marcadoLeido = true;
                Repositorio.marcarLeido(e, true);
            }
        });
    }

    @Override
    public void onStop() {
        if (registro != null) registro.remove();
        registro = null;
        super.onStop();
    }

    /** Lat/lon del evento o, si no tiene, la última del andador. */
    @Nullable
    private double[] posicion() {
        if (evento != null && evento.lat != null && evento.lon != null) return new double[]{evento.lat, evento.lon};
        if (andador != null && andador.tieneUbicacion()) return new double[]{andador.lat, andador.lon};
        return null;
    }

    private void pintar(Evento e) {
        View v = getView();
        if (v == null) return;
        boolean primeraVez = evento == null || !evento.andadorId.equals(e.andadorId);
        evento = e;
        int fondo = GravedadUi.fondo(requireContext(), e.gravedad);
        int texto = GravedadUi.texto(requireContext(), e.gravedad);
        int acento = GravedadUi.acento(requireContext(), e.gravedad);

        ImageView icono = v.findViewById(R.id.iconoHoja);
        icono.setImageResource(GravedadUi.iconoTipo(e.tipo));
        ViewCompat.setBackgroundTintList(icono, ColorStateList.valueOf(fondo));
        icono.setImageTintList(ColorStateList.valueOf(acento));

        ((TextView) v.findViewById(R.id.tituloHoja)).setText(e.titulo.isEmpty() ? getString(GravedadUi.nombreTipo(e.tipo)) : e.titulo);
        ((TextView) v.findViewById(R.id.fechaHoja)).setText(e.fecha == null ? getString(R.string.sin_fecha)
                : Formato.fechaHora(e.fecha) + " · " + Formato.relativo(e.fecha));

        Chip gravedad = v.findViewById(R.id.chipGravedadHoja);
        gravedad.setText(GravedadUi.etiqueta(e.gravedad));
        gravedad.setChipBackgroundColor(ColorStateList.valueOf(fondo));
        gravedad.setTextColor(texto);
        Chip tipo = v.findViewById(R.id.chipTipoHoja);
        tipo.setText(GravedadUi.nombreTipo(e.tipo));
        tipo.setChipIconResource(GravedadUi.iconoTipo(e.tipo));
        tipo.setChipIconVisible(true);
        Chip estado = v.findViewById(R.id.chipEstadoHoja);
        estado.setText(e.atendido ? R.string.atendido : R.string.pendiente);

        TextView desc = v.findViewById(R.id.descripcionHoja);
        desc.setText(e.descripcion);
        desc.setVisibility(e.descripcion.isEmpty() ? View.GONE : View.VISIBLE);

        // Persona / andador
        ((TextView) v.findViewById(R.id.nombrePersonaHoja)).setText(e.personaNombre.isEmpty() ? e.andadorNombre : e.personaNombre);
        ((TextView) v.findViewById(R.id.andadorHoja)).setText(getString(R.string.andador_x, e.andadorNombre.isEmpty() ? e.andadorId : e.andadorNombre));
        if (primeraVez) cargarAndador();

        // Foto de la caída (cámara del CoreS3, subida por la Raspberry Pi)
        View tarjetaFoto = v.findViewById(R.id.tarjetaFotoHoja);
        if (!e.fotoUrl.isEmpty()) {
            tarjetaFoto.setVisibility(View.VISIBLE);
            Glide.with(this).load(e.fotoUrl).into((ImageView) v.findViewById(R.id.fotoHoja));
        } else {
            tarjetaFoto.setVisibility(View.GONE);
        }

        // Datos del sensor (mapa "datos" del documento)
        LinearLayout datos = v.findViewById(R.id.contenedorDatosHoja);
        datos.removeAllViews();
        for (Map.Entry<String, Object> d : e.datos.entrySet()) {
            if (d.getValue() == null || d.getValue() instanceof Map) continue;
            FilaDato.anadir(datos, 0, etiquetaDato(d.getKey()), valorDato(d.getKey(), d.getValue()));
        }
        v.findViewById(R.id.tituloDatosHoja).setVisibility(datos.getChildCount() == 0 ? View.GONE : View.VISIBLE);

        // Ubicación
        double[] p = posicion();
        TextView ubic = v.findViewById(R.id.ubicacionHoja);
        ubic.setText(p == null ? getString(R.string.sin_ubicacion_aun)
                : String.format(Locale.US, "%.5f, %.5f", p[0], p[1]));
        v.findViewById(R.id.btnMapaHoja).setEnabled(p != null);
        v.findViewById(R.id.btnLlegarHoja).setEnabled(p != null);

        // Atendido
        TextView atendidoPor = v.findViewById(R.id.atendidoPorHoja);
        atendidoPor.setVisibility(e.atendido ? View.VISIBLE : View.GONE);
        atendidoPor.setText(getString(R.string.atendido_por, e.atendidoPor.isEmpty() ? "—" : e.atendidoPor));
        MaterialButton btnAtendido = v.findViewById(R.id.btnAtendidoHoja);
        btnAtendido.setVisibility(e.atendido ? View.GONE : View.VISIBLE);
        btnAtendido.setBackgroundTintList(ColorStateList.valueOf(acento));
    }

    private void cargarAndador() {
        if (evento == null || evento.andadorId.isEmpty()) return;
        Repositorio.andador(evento.andadorId).get().addOnSuccessListener(d -> {
            if (getView() == null || !d.exists()) return;
            andador = Andador.desdeDocumento(d);
            View v = getView();
            Avatar.mostrar(v.findViewById(R.id.fotoPersonaHoja), v.findViewById(R.id.inicialesPersonaHoja),
                    andador.persona.fotoUrl, andador.persona.nombre);
            Contacto c = andador.persona.contactoPrincipal();
            MaterialButton llamar = v.findViewById(R.id.btnLlamarHoja);
            llamar.setEnabled(c != null && !c.telefono.isEmpty());
            if (c != null) llamar.setText(getString(R.string.llamar_a, c.nombre.isEmpty() ? c.telefono : c.nombre));
            if (evento != null) pintar(evento);
        });
    }

    private String etiquetaDato(String clave) {
        switch (clave) {
            case "picoG": return getString(R.string.dato_pico);
            case "fuerzaN": return getString(R.string.dato_fuerza);
            case "inclinacion": return getString(R.string.dato_inclinacion);
            case "temperatura": return getString(R.string.dato_temperatura);
            case "humedad": return getString(R.string.dato_humedad);
            case "bateria": return getString(R.string.dato_bateria);
            case "distancia": return getString(R.string.dato_distancia);
            case "lux": return getString(R.string.dato_lux);
            case "distanciaZona": return getString(R.string.dato_distancia_zona);
            case "minutos": return getString(R.string.dato_minutos);
            case "dispositivo": return getString(R.string.dato_dispositivo);
            default: return clave;
        }
    }

    private String valorDato(String clave, Object valor) {
        String v = valor instanceof Double ? String.format(Locale.getDefault(), "%.2f", (Double) valor) : String.valueOf(valor);
        switch (clave) {
            case "picoG": return v + " g";
            case "fuerzaN": return v + " N";
            case "inclinacion": return v + "°";
            case "temperatura": return v + " °C";
            case "humedad":
            case "bateria": return v + " %";
            case "distancia": return v + " cm";
            case "lux": return v + " lx";
            case "distanciaZona": return v + " m";
            default: return v;
        }
    }

    private void compartir() {
        if (evento == null) return;
        StringBuilder sb = new StringBuilder();
        sb.append("AndaTech · ").append(getString(GravedadUi.etiqueta(evento.gravedad))).append('\n')
                .append(evento.titulo).append('\n');
        if (!evento.personaNombre.isEmpty()) sb.append(evento.personaNombre).append(" · ");
        sb.append(evento.fecha == null ? "" : Formato.fechaHora(evento.fecha)).append('\n');
        if (!evento.descripcion.isEmpty()) sb.append(evento.descripcion).append('\n');
        double[] p = posicion();
        if (p != null) sb.append(String.format(Locale.US, "https://www.openstreetmap.org/?mlat=%.6f&mlon=%.6f#map=18/%.6f/%.6f", p[0], p[1], p[0], p[1]));
        Intenciones.compartirTexto(requireContext(), getString(R.string.compartir), sb.toString());
    }
}
