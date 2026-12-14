package com.example.andatech.ui.andador;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.andatech.R;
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
import com.example.andatech.util.Texto;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.textfield.TextInputEditText;
import com.google.firebase.firestore.FirebaseFirestoreException;

import java.util.ArrayList;
import java.util.List;

/**
 * Pestaña AVISOS de un andador. Cada chip construye una CONSULTA de Firestore distinta sobre la
 * subcolección andadores/{id}/eventos (where tipo / gravedad / leido + orderBy fecha) que se
 * escucha en tiempo real.
 */
public class AvisosFragment extends Fragment {
    private static final String ESTADO_CHIP = "chip";

    private AndadorViewModel vm;
    private Andador andador;
    private EventoAdapter adaptador;
    private EscuchaEventos escucha;
    private List<Evento> actuales = new ArrayList<>();
    private int chip = R.id.chipTodosAvisos;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragmento_avisos, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View v, @Nullable Bundle estado) {
        vm = new ViewModelProvider(requireActivity()).get(AndadorViewModel.class);
        if (estado != null) chip = estado.getInt(ESTADO_CHIP, chip);

        adaptador = new EventoAdapter(true, false, e -> EventoHoja.mostrar(getParentFragmentManager(), e));
        RecyclerView lista = v.findViewById(R.id.listaAvisosAndador);
        lista.setLayoutManager(new LinearLayoutManager(requireContext()));
        lista.setAdapter(adaptador);
        DeslizarLeido.conectar(lista, adaptador);

        ChipGroup chips = v.findViewById(R.id.chipsAvisos);
        chips.check(chip);
        chips.setOnCheckedStateChangeListener((grupo, ids) -> {
            if (ids.isEmpty()) return;
            chip = ids.get(0);
            escuchar();
        });

        v.findViewById(R.id.btnLeidosAvisos).setOnClickListener(b -> {
            List<Evento> sinLeer = new ArrayList<>();
            for (Evento e : actuales) if (!e.leido) sinLeer.add(e);
            if (sinLeer.isEmpty()) return;
            Repositorio.marcarTodosLeidos(sinLeer);
            Snackbar.make(v, getString(R.string.marcados_leidos_x, sinLeer.size()), Snackbar.LENGTH_SHORT).show();
        });
        v.findViewById(R.id.btnNotaAvisos).setOnClickListener(b -> pedirNota());
        vm.andador().observe(getViewLifecycleOwner(), a -> andador = a);
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(ESTADO_CHIP, chip);
    }

    @Override
    public void onStart() {
        super.onStart();
        escuchar();
    }

    @Override
    public void onStop() {
        if (escucha != null) escucha.detener();
        escucha = null;
        super.onStop();
    }

    /** Traduce el chip seleccionado a una consulta y empieza a escucharla. */
    private void escuchar() {
        if (escucha != null) escucha.detener();
        ConsultaEventos c = ConsultaEventos.deAndador(vm.id());
        if (chip == R.id.chipNoLeidosAvisos) c.soloNoLeidos = true;
        else if (chip == R.id.chipCaidasAvisos) c.tipo = TipoEvento.CAIDA;
        else if (chip == R.id.chipLevesAvisos) {
            c.tipo = TipoEvento.CAIDA;
            c.gravedad = Gravedad.LEVE;
        } else if (chip == R.id.chipModeradasAvisos) {
            c.tipo = TipoEvento.CAIDA;
            c.gravedad = Gravedad.MODERADA;
        } else if (chip == R.id.chipGravesAvisos) c.gravedad = Gravedad.GRAVE;
        else if (chip == R.id.chipSosAvisos) c.tipo = TipoEvento.SOS;

        View v = getView();
        if (v == null) return;
        v.findViewById(R.id.cargandoAvisos).setVisibility(View.VISIBLE);
        final String descripcion = c.describir(requireContext(), null);
        escucha = new EscuchaEventos(c, new EscuchaEventos.Receptor() {
            @Override
            public void alRecibir(List<Evento> eventos, boolean filtradoEnMovil) {
                View raiz = getView();
                if (raiz == null) return;
                actuales = eventos;
                adaptador.mostrar(requireContext(), eventos);
                raiz.findViewById(R.id.cargandoAvisos).setVisibility(View.GONE);
                raiz.findViewById(R.id.vacioAvisos).setVisibility(eventos.isEmpty() ? View.VISIBLE : View.GONE);
                int sinLeer = 0;
                for (Evento e : eventos) if (!e.leido) sinLeer++;
                ((TextView) raiz.findViewById(R.id.resumenAvisos)).setText(getResources().getQuantityString(
                        R.plurals.avisos_resumen, eventos.size(), eventos.size(), sinLeer) + "\n" + descripcion);
            }

            @Override
            public void alFallar(FirebaseFirestoreException e) {
                View raiz = getView();
                if (raiz == null) return;
                raiz.findViewById(R.id.cargandoAvisos).setVisibility(View.GONE);
                ((TextView) raiz.findViewById(R.id.resumenAvisos)).setText(R.string.error_generico);
            }
        }).iniciar();
    }

    private void pedirNota() {
        if (andador == null) return;
        View vista = LayoutInflater.from(requireContext()).inflate(R.layout.dialogo_texto, null);
        TextInputEditText texto = vista.findViewById(R.id.textoDialogo);
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.anadir_nota)
                .setMessage(R.string.anadir_nota_texto)
                .setView(vista)
                .setPositiveButton(R.string.guardar, (d, w) -> {
                    String t = Texto.limpio(texto.getText());
                    if (!t.isEmpty()) Repositorio.anadirNota(andador, t);
                })
                .setNegativeButton(R.string.cancelar, null)
                .show();
    }
}
