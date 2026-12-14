package com.example.andatech.ui.andador;

import android.os.Bundle;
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
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import com.example.andatech.R;
import com.example.andatech.datos.Repositorio;
import com.example.andatech.modelo.Andador;
import com.example.andatech.modelo.ResumenDiario;
import com.example.andatech.ui.vistas.GraficoBarrasView;
import com.example.andatech.util.FilaDato;
import com.example.andatech.util.Formato;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.firebase.firestore.AggregateSource;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.ListenerRegistration;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pestaña ESTADÍSTICAS: tiempo andado y número de caídas (por gravedad) de los últimos 7 o 30
 * días. Lee la subcolección andadores/{id}/diario (un documento por día que actualiza la
 * Raspberry Pi) y comprueba el total con una CONSULTA DE AGREGACIÓN count() en el servidor.
 */
public class EstadisticasFragment extends Fragment {
    private static final String ESTADO_DIAS = "dias";

    private AndadorViewModel vm;
    private int dias = 7;
    private ListenerRegistration registro;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragmento_estadisticas, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View v, @Nullable Bundle estado) {
        vm = new ViewModelProvider(requireActivity()).get(AndadorViewModel.class);
        if (estado != null) dias = estado.getInt(ESTADO_DIAS, 7);
        prepararKpi(v, R.id.kpiTiempo, R.drawable.ic_temporizador, R.string.kpi_tiempo_total);
        prepararKpi(v, R.id.kpiMedia, R.drawable.ic_tendencia, R.string.kpi_media_diaria);
        prepararKpi(v, R.id.kpiCaidas, R.drawable.ic_caida, R.string.kpi_caidas);
        prepararKpi(v, R.id.kpiDiaActivo, R.drawable.ic_calendario, R.string.kpi_dia_activo);

        MaterialButtonToggleGroup periodo = v.findViewById(R.id.periodoEstadisticas);
        periodo.check(dias == 30 ? R.id.btn30Dias : R.id.btn7Dias);
        periodo.addOnButtonCheckedListener((g, id, marcado) -> {
            if (!marcado) return;
            dias = id == R.id.btn30Dias ? 30 : 7;
            cargar();
        });
        vm.andador().observe(getViewLifecycleOwner(), this::pintarHistorico);
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(ESTADO_DIAS, dias);
    }

    @Override
    public void onStart() {
        super.onStart();
        cargar();
    }

    @Override
    public void onStop() {
        if (registro != null) registro.remove();
        registro = null;
        super.onStop();
    }

    private void prepararKpi(View raiz, int id, @DrawableRes int icono, @StringRes int texto) {
        View k = raiz.findViewById(id);
        ((ImageView) k.findViewById(R.id.iconoKpi)).setImageResource(icono);
        ((TextView) k.findViewById(R.id.etiquetaKpi)).setText(texto);
    }

    private void kpi(int id, String valor, String etiqueta) {
        View raiz = getView();
        if (raiz == null) return;
        View k = raiz.findViewById(id);
        ((TextView) k.findViewById(R.id.valorKpi)).setText(valor);
        if (etiqueta != null) ((TextView) k.findViewById(R.id.etiquetaKpi)).setText(etiqueta);
    }

    private void cargar() {
        if (registro != null) registro.remove();
        final Date desde = Formato.haceDias(dias);
        // Lecturas EN TIEMPO REAL del resumen diario
        registro = Repositorio.diario(vm.id(), desde).addSnapshotListener((snap, e) -> {
            if (snap == null || getView() == null) return;
            List<ResumenDiario> lista = new ArrayList<>();
            for (DocumentSnapshot d : snap.getDocuments()) lista.add(ResumenDiario.desdeDocumento(d));
            pintar(lista, desde);
        });
        // Consulta de AGREGACIÓN en el servidor: nº de caídas del periodo sin descargar los documentos
        Repositorio.contarCaidas(vm.id(), desde).get(AggregateSource.SERVER)
                .addOnSuccessListener(r -> {
                    if (getView() == null) return;
                    ((TextView) getView().findViewById(R.id.textoAgregacion)).setText(
                            getString(R.string.agregacion_texto, r.getCount(), dias));
                })
                .addOnFailureListener(e -> contarEnMovil(desde));
    }

    /** Plan B si falta el índice compuesto (tipo + fecha): se leen las caídas y se cuentan aquí. */
    private void contarEnMovil(Date desde) {
        Repositorio.eventos(vm.id()).whereEqualTo("tipo", "CAIDA").get()
                .addOnSuccessListener(snap -> {
                    if (getView() == null) return;
                    int n = 0;
                    for (DocumentSnapshot d : snap.getDocuments()) {
                        Date f = d.getDate("fecha");
                        if (f != null && !f.before(desde)) n++;
                    }
                    ((TextView) getView().findViewById(R.id.textoAgregacion)).setText(
                            getString(R.string.agregacion_movil, n, dias));
                })
                .addOnFailureListener(e -> {
                    if (getView() == null) return;
                    ((TextView) getView().findViewById(R.id.textoAgregacion)).setText(
                            getString(R.string.agregacion_error, e.getLocalizedMessage()));
                });
    }

    /** Rellena los días sin documento con ceros y dibuja los dos gráficos. */
    private void pintar(List<ResumenDiario> lista, Date desde) {
        View v = getView();
        if (v == null) return;
        Map<String, ResumenDiario> porDia = new HashMap<>();
        for (ResumenDiario r : lista) porDia.put(r.dia, r);

        List<String> etiquetas = new ArrayList<>();
        List<float[]> minutos = new ArrayList<>();
        List<float[]> caidas = new ArrayList<>();
        long totalSeg = 0, totalCaidas = 0, maxSeg = -1;
        String diaMax = "";
        Calendar c = Calendar.getInstance();
        c.setTime(desde);
        for (int i = 0; i < dias; i++) {
            Date d = c.getTime();
            ResumenDiario r = porDia.get(Formato.claveDia(d));
            long seg = r == null ? 0 : r.segundosAndando;
            totalSeg += seg;
            float leves = r == null ? 0 : r.caidasLeves;
            float moderadas = r == null ? 0 : r.caidasModeradas;
            float graves = r == null ? 0 : r.caidasGraves;
            if (r != null && leves + moderadas + graves == 0 && r.caidas > 0) leves = r.caidas;
            totalCaidas += (long) (leves + moderadas + graves);
            if (seg > maxSeg) {
                maxSeg = seg;
                diaMax = Formato.diaSemana(d);
            }
            etiquetas.add(dias <= 7 ? Formato.diaCorto(d) : (i % 5 == 0 ? Formato.diaCorto(d) : ""));
            minutos.add(new float[]{seg / 60f});
            caidas.add(new float[]{leves, moderadas, graves});
            c.add(Calendar.DAY_OF_YEAR, 1);
        }

        ((GraficoBarrasView) v.findViewById(R.id.graficoTiempo)).setDatos(etiquetas, minutos,
                new int[]{ContextCompat.getColor(requireContext(), R.color.grafico_barra)}, "min");
        ((GraficoBarrasView) v.findViewById(R.id.graficoCaidas)).setDatos(etiquetas, caidas, new int[]{
                ContextCompat.getColor(requireContext(), R.color.leve_acento),
                ContextCompat.getColor(requireContext(), R.color.moderada_acento),
                ContextCompat.getColor(requireContext(), R.color.grave_acento)}, "caídas");

        kpi(R.id.kpiTiempo, Formato.duracion(totalSeg), getString(R.string.kpi_tiempo_x_dias, dias));
        kpi(R.id.kpiMedia, Formato.duracion(totalSeg / Math.max(1, dias)), null);
        kpi(R.id.kpiCaidas, String.valueOf(totalCaidas), getString(R.string.kpi_caidas_x_dias, dias));
        kpi(R.id.kpiDiaActivo, maxSeg <= 0 ? getString(R.string.guion) : com.example.andatech.util.Texto.capitalizar(diaMax),
                maxSeg <= 0 ? getString(R.string.kpi_dia_activo) : getString(R.string.kpi_dia_activo_x, Formato.duracion(maxSeg)));
    }

    /** Totales históricos del documento del andador (mapa "estadisticas"). */
    private void pintarHistorico(Andador a) {
        View v = getView();
        if (v == null) return;
        long leves = a.estadisticas.caidasLeves, moderadas = a.estadisticas.caidasModeradas, graves = a.estadisticas.caidasGraves;
        long total = leves + moderadas + graves;
        peso(v.findViewById(R.id.proporcionLeve), total == 0 ? 1 : leves);
        peso(v.findViewById(R.id.proporcionModerada), total == 0 ? 1 : moderadas);
        peso(v.findViewById(R.id.proporcionGrave), total == 0 ? 1 : graves);
        LinearLayout filas = v.findViewById(R.id.filasHistorico);
        filas.removeAllViews();
        FilaDato.anadir(filas, 0, getString(R.string.caidas_leves), porcentaje(leves, total));
        FilaDato.anadir(filas, 0, getString(R.string.caidas_moderadas), porcentaje(moderadas, total));
        FilaDato.anadir(filas, 0, getString(R.string.caidas_graves), porcentaje(graves, total));
        colorearPunto(filas.getChildAt(0), R.color.leve_acento);
        colorearPunto(filas.getChildAt(1), R.color.moderada_acento);
        colorearPunto(filas.getChildAt(2), R.color.grave_acento);
        FilaDato.anadir(filas, R.drawable.ic_sos, getString(R.string.pulsaciones_sos), String.valueOf(a.estadisticas.sos));
        FilaDato.anadir(filas, R.drawable.ic_obstaculo, getString(R.string.obstaculos_detectados), String.valueOf(a.estadisticas.obstaculos));
        FilaDato.anadir(filas, R.drawable.ic_temporizador, getString(R.string.tiempo_total_andado), Formato.duracion(a.estadisticas.segundosAndando));
        if (a.estadisticas.ultimaCaida != null)
            FilaDato.anadir(filas, R.drawable.ic_historial, getString(R.string.ultima_caida), Formato.fechaHora(a.estadisticas.ultimaCaida));
    }

    private void colorearPunto(View fila, int color) {
        if (fila == null) return;
        ImageView icono = fila.findViewById(R.id.iconoDato);
        icono.setImageResource(R.drawable.fondo_punto_ok);
        icono.setImageTintList(android.content.res.ColorStateList.valueOf(ContextCompat.getColor(requireContext(), color)));
        icono.setVisibility(View.VISIBLE);
    }

    private static void peso(View v, long valor) {
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) v.getLayoutParams();
        lp.weight = valor;
        v.setLayoutParams(lp);
        v.setVisibility(valor == 0 ? View.GONE : View.VISIBLE);
    }

    private static String porcentaje(long n, long total) {
        if (total == 0) return "0";
        return String.format(Locale.getDefault(), "%d  (%.0f %%)", n, n * 100.0 / total);
    }
}
