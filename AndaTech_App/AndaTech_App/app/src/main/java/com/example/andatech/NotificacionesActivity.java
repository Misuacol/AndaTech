package com.example.andatech;

import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.util.Pair;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.andatech.datos.ConsultaEventos;
import com.example.andatech.datos.EscuchaEventos;
import com.example.andatech.datos.Repositorio;
import com.example.andatech.modelo.Andador;
import com.example.andatech.modelo.Evento;
import com.example.andatech.modelo.Gravedad;
import com.example.andatech.modelo.TipoEvento;
import com.example.andatech.ui.adaptadores.DeslizarLeido;
import com.example.andatech.ui.adaptadores.EventoAdapter;
import com.example.andatech.ui.dialogos.EventoHoja;
import com.example.andatech.util.Formato;
import com.example.andatech.util.GravedadUi;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.datepicker.MaterialDatePicker;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.MaterialAutoCompleteTextView;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestoreException;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

/**
 * TODAS LAS NOTIFICACIONES de los andadores del cuidador (collectionGroup "eventos").
 * La consulta es CONFIGURABLE desde la app (andador, tipo, gravedad, no leídos, rango de fechas
 * y orden) y se escucha en TIEMPO REAL. Los filtros se conservan al girar la pantalla.
 */
public class NotificacionesActivity extends BaseActivity {
    public static final String EXTRA_SOLO_NO_LEIDOS = "soloNoLeidos";
    private static final String ESTADO_CONSULTA = "consulta";

    private ConsultaEventos consulta = ConsultaEventos.todas();
    private EscuchaEventos escucha;
    private EventoAdapter adaptador;
    private List<Evento> actuales = new ArrayList<>();
    private final Map<String, String> nombresAndadores = new LinkedHashMap<>();
    private boolean pintandoChips = false;

    @Override
    protected void onCreate(@Nullable Bundle estado) {
        super.onCreate(estado);
        setContentView(R.layout.pagina_notificaciones);
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        configurarToolbar(toolbar, findViewById(R.id.appBar), true);

        if (estado != null) consulta = ConsultaEventos.desdeBundle(estado.getBundle(ESTADO_CONSULTA));
        else consulta.soloNoLeidos = getIntent().getBooleanExtra(EXTRA_SOLO_NO_LEIDOS, false);

        adaptador = new EventoAdapter(true, true, e -> EventoHoja.mostrar(getSupportFragmentManager(), e));
        RecyclerView lista = findViewById(R.id.listaNotificaciones);
        lista.setLayoutManager(new LinearLayoutManager(this));
        lista.setAdapter(adaptador);
        DeslizarLeido.conectar(lista, adaptador);

        findViewById(R.id.chipFiltros).setOnClickListener(v -> abrirFiltros());
        ((Chip) findViewById(R.id.chipRapidoNoLeidos)).setOnCheckedChangeListener((b, marcado) -> {
            if (pintandoChips) return;
            consulta.soloNoLeidos = marcado;
            aplicar();
        });
        ((Chip) findViewById(R.id.chipRapidoCaidas)).setOnCheckedChangeListener((b, marcado) -> {
            if (pintandoChips) return;
            consulta.tipo = marcado ? TipoEvento.CAIDA : null;
            aplicar();
        });
        ((Chip) findViewById(R.id.chipRapidoGraves)).setOnCheckedChangeListener((b, marcado) -> {
            if (pintandoChips) return;
            consulta.gravedad = marcado ? Gravedad.GRAVE : null;
            aplicar();
        });
        ((Chip) findViewById(R.id.chipRapidoSemana)).setOnCheckedChangeListener((b, marcado) -> {
            if (pintandoChips) return;
            consulta.desde = marcado ? Formato.haceDias(7) : null;
            consulta.hasta = null;
            aplicar();
        });
        findViewById(R.id.btnMarcarTodas).setOnClickListener(v -> {
            List<Evento> sinLeer = new ArrayList<>();
            for (Evento e : actuales) if (!e.leido) sinLeer.add(e);
            if (sinLeer.isEmpty()) {
                aviso(R.string.no_hay_sin_leer);
                return;
            }
            Repositorio.marcarTodosLeidos(sinLeer).addOnSuccessListener(this, x ->
                    aviso(getString(R.string.marcados_leidos_x, sinLeer.size())));
        });

        // Nombres de mis andadores para el filtro y la descripción de la consulta
        Repositorio.misAndadoresSinOrden().get().addOnSuccessListener(this, snap -> {
            nombresAndadores.clear();
            for (DocumentSnapshot d : snap.getDocuments()) {
                Andador a = Andador.desdeDocumento(d);
                nombresAndadores.put(a.id, a.nombreVisible());
            }
            pintarDescripcion(false);
        });
        pintarChips();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBundle(ESTADO_CONSULTA, consulta.aBundle());
    }

    @Override
    protected void onStart() {
        super.onStart();
        escuchar();
    }

    @Override
    protected void onStop() {
        if (escucha != null) escucha.detener();
        escucha = null;
        super.onStop();
    }

    private void aplicar() {
        pintarChips();
        escuchar();
    }

    private void escuchar() {
        if (escucha != null) escucha.detener();
        findViewById(R.id.cargandoNotificaciones).setVisibility(View.VISIBLE);
        pintarDescripcion(false);
        escucha = new EscuchaEventos(consulta, new EscuchaEventos.Receptor() {
            @Override
            public void alRecibir(List<Evento> eventos, boolean filtradoEnMovil) {
                actuales = eventos;
                adaptador.mostrar(NotificacionesActivity.this, eventos);
                findViewById(R.id.cargandoNotificaciones).setVisibility(View.GONE);
                View vacio = findViewById(R.id.vacioNotificaciones);
                vacio.setVisibility(eventos.isEmpty() ? View.VISIBLE : View.GONE);
                ((TextView) vacio.findViewById(R.id.textoVacio)).setText(consulta.tieneFiltros()
                        ? R.string.sin_avisos_filtros : R.string.sin_avisos_texto);
                pintarCuentas(eventos);
                pintarDescripcion(filtradoEnMovil);
            }

            @Override
            public void alFallar(FirebaseFirestoreException e) {
                findViewById(R.id.cargandoNotificaciones).setVisibility(View.GONE);
                aviso(explicarError(e));
            }
        }).iniciar();
    }

    private void pintarCuentas(List<Evento> eventos) {
        int leves = 0, moderadas = 0, graves = 0, info = 0, sinLeer = 0;
        for (Evento e : eventos) {
            switch (Gravedad.normalizar(e.gravedad)) {
                case Gravedad.LEVE: leves++; break;
                case Gravedad.MODERADA: moderadas++; break;
                case Gravedad.GRAVE: graves++; break;
                default: info++;
            }
            if (!e.leido) sinLeer++;
        }
        ((TextView) findViewById(R.id.cuentaLeves)).setText(getString(R.string.cuenta_x, getString(R.string.gravedad_leve), leves));
        ((TextView) findViewById(R.id.cuentaModeradas)).setText(getString(R.string.cuenta_x, getString(R.string.gravedad_moderada), moderadas));
        ((TextView) findViewById(R.id.cuentaGraves)).setText(getString(R.string.cuenta_x, getString(R.string.gravedad_grave), graves));
        ((TextView) findViewById(R.id.cuentaInfo)).setText(getString(R.string.cuenta_x, getString(R.string.gravedad_info), info));
        ((TextView) findViewById(R.id.contadorTotal)).setText(getResources().getQuantityString(R.plurals.avisos_resumen,
                eventos.size(), eventos.size(), sinLeer));
    }

    private void pintarDescripcion(boolean filtradoEnMovil) {
        String nombre = consulta.andadorId == null ? null : nombresAndadores.get(consulta.andadorId);
        String orden = getString(consulta.ascendente ? R.string.mas_antiguos : R.string.mas_recientes);
        String texto = getString(R.string.consulta_x, consulta.describir(this, nombre), orden);
        ((TextView) findViewById(R.id.descripcionConsulta)).setText(texto);
    }

    /** Sincroniza los chips rápidos con la consulta (sin disparar sus oyentes). */
    private void pintarChips() {
        pintandoChips = true;
        ((Chip) findViewById(R.id.chipRapidoNoLeidos)).setChecked(consulta.soloNoLeidos);
        ((Chip) findViewById(R.id.chipRapidoCaidas)).setChecked(TipoEvento.CAIDA.equals(consulta.tipo));
        ((Chip) findViewById(R.id.chipRapidoGraves)).setChecked(Gravedad.GRAVE.equals(consulta.gravedad));
        ((Chip) findViewById(R.id.chipRapidoSemana)).setChecked(consulta.desde != null && consulta.hasta == null
                && Math.abs(consulta.desde.getTime() - Formato.haceDias(7).getTime()) < 60_000);
        int n = 0;
        if (consulta.andadorId != null) n++;
        if (consulta.tipo != null) n++;
        if (consulta.gravedad != null) n++;
        if (consulta.soloNoLeidos) n++;
        if (consulta.desde != null || consulta.hasta != null) n++;
        if (consulta.ascendente) n++;
        ((Chip) findViewById(R.id.chipFiltros)).setText(n == 0 ? getString(R.string.filtros) : getString(R.string.filtros_x, n));
        pintandoChips = false;
    }

    // ------------------------------------------------------------------ hoja de filtros

    private void abrirFiltros() {
        BottomSheetDialog hoja = new BottomSheetDialog(this, R.style.ThemeOverlay_AndaTech_BottomSheet);
        hoja.setContentView(R.layout.hoja_filtros);
        final ConsultaEventos borrador = ConsultaEventos.desdeBundle(consulta.aBundle());

        // Andador
        MaterialAutoCompleteTextView andador = hoja.findViewById(R.id.filtroAndador);
        List<String> ids = new ArrayList<>();
        List<String> nombres = new ArrayList<>();
        ids.add(null);
        nombres.add(getString(R.string.todos_los_andadores));
        for (Map.Entry<String, String> e : nombresAndadores.entrySet()) {
            ids.add(e.getKey());
            nombres.add(e.getValue());
        }
        if (andador != null) {
            andador.setSimpleItems(nombres.toArray(new String[0]));
            andador.setText(nombres.get(Math.max(0, ids.indexOf(borrador.andadorId))), false);
            andador.setOnItemClickListener((p, v, pos, id) -> borrador.andadorId = ids.get(pos));
        }

        // Tipo
        ChipGroup tipos = hoja.findViewById(R.id.filtroTipo);
        if (tipos != null) {
            anadirChip(tipos, getString(R.string.filtro_todos), null, borrador.tipo == null);
            for (String t : TipoEvento.TODOS) anadirChip(tipos, getString(GravedadUi.nombreTipo(t)), t, t.equals(borrador.tipo));
            tipos.setOnCheckedStateChangeListener((g, sel) -> {
                if (sel.isEmpty()) return;
                Chip c = g.findViewById(sel.get(0));
                borrador.tipo = c == null ? null : (String) c.getTag();
            });
        }
        // Gravedad (con sus colores)
        ChipGroup gravedades = hoja.findViewById(R.id.filtroGravedad);
        if (gravedades != null) {
            anadirChip(gravedades, getString(R.string.filtro_todas), null, borrador.gravedad == null);
            for (String g : new String[]{Gravedad.LEVE, Gravedad.MODERADA, Gravedad.GRAVE, Gravedad.INFO}) {
                Chip c = anadirChip(gravedades, getString(GravedadUi.etiqueta(g)), g, g.equals(borrador.gravedad));
                c.setChipIconResource(R.drawable.fondo_punto_ok);
                c.setChipIconTint(android.content.res.ColorStateList.valueOf(GravedadUi.acento(this, g)));
                c.setChipIconVisible(true);
            }
            gravedades.setOnCheckedStateChangeListener((gr, sel) -> {
                if (sel.isEmpty()) return;
                Chip c = gr.findViewById(sel.get(0));
                borrador.gravedad = c == null ? null : (String) c.getTag();
            });
        }
        // No leídos
        MaterialSwitch noLeidos = hoja.findViewById(R.id.filtroNoLeidos);
        if (noLeidos != null) {
            noLeidos.setChecked(borrador.soloNoLeidos);
            noLeidos.setOnCheckedChangeListener((b, m) -> borrador.soloNoLeidos = m);
        }
        // Fechas
        MaterialButton fechas = hoja.findViewById(R.id.filtroFechas);
        Runnable pintarFechas = () -> {
            if (fechas == null) return;
            if (borrador.desde == null && borrador.hasta == null) fechas.setText(R.string.cualquier_fecha);
            else fechas.setText(getString(R.string.rango_fechas,
                    borrador.desde == null ? "…" : Formato.fecha(borrador.desde),
                    borrador.hasta == null ? "…" : Formato.fecha(borrador.hasta)));
        };
        pintarFechas.run();
        if (fechas != null) fechas.setOnClickListener(v -> {
            MaterialDatePicker.Builder<Pair<Long, Long>> b = MaterialDatePicker.Builder.dateRangePicker()
                    .setTitleText(R.string.elige_fechas);
            MaterialDatePicker<Pair<Long, Long>> selector = b.build();
            selector.addOnPositiveButtonClickListener(sel -> {
                if (sel == null || sel.first == null || sel.second == null) return;
                borrador.desde = diaLocal(sel.first, false);
                borrador.hasta = diaLocal(sel.second, true);
                pintarFechas.run();
            });
            selector.show(getSupportFragmentManager(), "rango");
        });
        View quitar = hoja.findViewById(R.id.filtroQuitarFechas);
        if (quitar != null) quitar.setOnClickListener(v -> {
            borrador.desde = null;
            borrador.hasta = null;
            pintarFechas.run();
        });
        // Orden
        MaterialButtonToggleGroup orden = hoja.findViewById(R.id.filtroOrden);
        if (orden != null) {
            orden.check(borrador.ascendente ? R.id.ordenAntiguos : R.id.ordenRecientes);
            orden.addOnButtonCheckedListener((g, id, marcado) -> {
                if (marcado) borrador.ascendente = id == R.id.ordenAntiguos;
            });
        }
        View limpiar = hoja.findViewById(R.id.filtroLimpiar);
        if (limpiar != null) limpiar.setOnClickListener(v -> {
            consulta = ConsultaEventos.todas();
            hoja.dismiss();
            aplicar();
        });
        View aplicar = hoja.findViewById(R.id.filtroAplicar);
        if (aplicar != null) aplicar.setOnClickListener(v -> {
            consulta = borrador;
            hoja.dismiss();
            aplicar();
        });
        hoja.show();
    }

    private Chip anadirChip(ChipGroup grupo, String texto, @Nullable String valor, boolean marcado) {
        Chip c = (Chip) getLayoutInflater().inflate(R.layout.chip_filtro, grupo, false);
        c.setId(View.generateViewId());
        c.setText(texto);
        c.setTag(valor);
        grupo.addView(c);
        c.setChecked(marcado);
        return c;
    }

    /** El selector de fechas devuelve medianoche UTC: se pasa al inicio / fin del día local. */
    private static Date diaLocal(long utcMs, boolean finDelDia) {
        Calendar utc = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        utc.setTimeInMillis(utcMs);
        Calendar local = Calendar.getInstance();
        local.clear();
        local.set(utc.get(Calendar.YEAR), utc.get(Calendar.MONTH), utc.get(Calendar.DAY_OF_MONTH), 0, 0, 0);
        if (finDelDia) {
            local.add(Calendar.DAY_OF_MONTH, 1);
            local.add(Calendar.MILLISECOND, -1);
        }
        return local.getTime();
    }
}
