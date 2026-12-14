package com.example.andatech.ui.andador;

import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.andatech.AndadorFormActivity;
import com.example.andatech.R;
import com.example.andatech.datos.FotoRepositorio;
import com.example.andatech.datos.Repositorio;
import com.example.andatech.modelo.Andador;
import com.example.andatech.modelo.RegistroMedico;
import com.example.andatech.ui.adaptadores.RegistroMedicoAdapter;
import com.example.andatech.util.FilaDato;
import com.example.andatech.util.Formato;
import com.example.andatech.util.Intenciones;
import com.example.andatech.util.Texto;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.datepicker.MaterialDatePicker;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.textfield.MaterialAutoCompleteTextView;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.ListenerRegistration;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;

/**
 * Pestaña FICHA MÉDICA. Muestra las listas guardadas en el documento de la persona (alergias,
 * enfermedades, medicación) y el HISTORIAL MÉDICO (subcolección) filtrable por tipo con una
 * consulta where("tipo") + orderBy("fecha") en tiempo real.
 */
public class FichaMedicaFragment extends Fragment {
    private AndadorViewModel vm;
    private RegistroMedicoAdapter adaptador;
    private ListenerRegistration registro;
    private String tipoFiltro = null;   // null = todos

    // Diálogo de alta en curso
    private Uri adjunto;
    private String adjuntoNombre = "";
    private Date fechaRegistro = new Date();
    private MaterialButton btnAdjuntoDialogo;

    /** Selector de documentos del sistema (intención implícita OPEN_DOCUMENT). */
    private final ActivityResultLauncher<String[]> elegirDocumento = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri == null) return;
                adjunto = uri;
                adjuntoNombre = nombreArchivo(uri);
                if (btnAdjuntoDialogo != null) btnAdjuntoDialogo.setText(adjuntoNombre);
            });

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragmento_ficha, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View v, @Nullable Bundle estado) {
        vm = new ViewModelProvider(requireActivity()).get(AndadorViewModel.class);
        if (estado != null) tipoFiltro = estado.getString("tipo");

        adaptador = new RegistroMedicoAdapter(new RegistroMedicoAdapter.Escucha() {
            @Override
            public void abrirAdjunto(RegistroMedico r) {
                if (r.adjuntoUrl.startsWith("data:")) mostrarImagen(r);
                else Intenciones.web(requireContext(), r.adjuntoUrl);
            }

            @Override
            public void borrar(RegistroMedico r) {
                new MaterialAlertDialogBuilder(requireContext())
                        .setTitle(R.string.borrar_registro)
                        .setMessage(getString(R.string.borrar_registro_texto, r.titulo))
                        .setPositiveButton(R.string.eliminar, (d, w) -> Repositorio.borrarRegistroMedico(vm.id(), r.id))
                        .setNegativeButton(R.string.cancelar, null)
                        .show();
            }
        });
        RecyclerView lista = v.findViewById(R.id.listaHistorial);
        lista.setLayoutManager(new LinearLayoutManager(requireContext()));
        lista.setAdapter(adaptador);

        // Chips de filtro por tipo (consulta configurable)
        ChipGroup chips = v.findViewById(R.id.chipsTipoRegistro);
        String[] nombres = getResources().getStringArray(R.array.tipos_registro);
        Chip todos = nuevoChip(chips, getString(R.string.filtro_todos), View.generateViewId());
        todos.setTag(null);
        for (int i = 0; i < RegistroMedico.TIPOS.length; i++) {
            Chip c = nuevoChip(chips, nombres[i], View.generateViewId());
            c.setTag(RegistroMedico.TIPOS[i]);
            if (RegistroMedico.TIPOS[i].equals(tipoFiltro)) c.setChecked(true);
        }
        if (tipoFiltro == null) todos.setChecked(true);
        chips.setOnCheckedStateChangeListener((g, ids) -> {
            if (ids.isEmpty()) return;
            Chip c = g.findViewById(ids.get(0));
            tipoFiltro = c == null ? null : (String) c.getTag();
            escuchar();
        });

        v.findViewById(R.id.btnEditarFicha).setOnClickListener(b -> startActivity(new Intent(requireContext(), AndadorFormActivity.class)
                .putExtra(AndadorFormActivity.EXTRA_ID, vm.id())
                .putExtra(AndadorFormActivity.EXTRA_SECCION_MEDICA, true)));
        v.findViewById(R.id.btnAnadirRegistro).setOnClickListener(b -> dialogoNuevo());
        vm.andador().observe(getViewLifecycleOwner(), this::pintar);
    }

    private Chip nuevoChip(ChipGroup grupo, String texto, int id) {
        Chip c = (Chip) LayoutInflater.from(requireContext()).inflate(R.layout.chip_filtro, grupo, false);
        c.setId(id);
        c.setText(texto);
        grupo.addView(c);
        return c;
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString("tipo", tipoFiltro);
    }

    @Override
    public void onStart() {
        super.onStart();
        escuchar();
    }

    @Override
    public void onStop() {
        if (registro != null) registro.remove();
        registro = null;
        super.onStop();
    }

    private void escuchar() {
        if (registro != null) registro.remove();
        View v = getView();
        if (v == null) return;
        ((TextView) v.findViewById(R.id.consultaHistorial)).setText(tipoFiltro == null ? getString(R.string.consulta_historial_todos)
                : getString(R.string.consulta_historial_tipo, RegistroMedicoAdapter.nombreTipo(requireContext(), tipoFiltro)));
        registro = Repositorio.historialMedico(vm.id(), tipoFiltro).addSnapshotListener((snap, e) -> {
            View raiz = getView();
            if (raiz == null) return;
            if (snap == null) {
                // Si falta el índice compuesto (tipo + fecha) se filtra en el móvil
                if (e != null && tipoFiltro != null) escucharSinIndice();
                return;
            }
            List<RegistroMedico> lista = new ArrayList<>();
            for (DocumentSnapshot d : snap.getDocuments()) lista.add(RegistroMedico.desdeDocumento(d));
            mostrarLista(lista);
        });
    }

    private void escucharSinIndice() {
        final String tipo = tipoFiltro;
        registro = Repositorio.historialMedico(vm.id(), null).addSnapshotListener((snap, e) -> {
            if (snap == null || getView() == null) return;
            List<RegistroMedico> lista = new ArrayList<>();
            for (DocumentSnapshot d : snap.getDocuments()) {
                RegistroMedico r = RegistroMedico.desdeDocumento(d);
                if (tipo.equals(r.tipo)) lista.add(r);
            }
            mostrarLista(lista);
        });
    }

    private void mostrarLista(List<RegistroMedico> lista) {
        View v = getView();
        if (v == null) return;
        adaptador.mostrar(lista);
        View vacio = v.findViewById(R.id.vacioHistorial);
        vacio.setVisibility(lista.isEmpty() ? View.VISIBLE : View.GONE);
        ((TextView) vacio.findViewById(R.id.tituloVacio)).setText(R.string.sin_registros);
        ((TextView) vacio.findViewById(R.id.textoVacio)).setText(R.string.sin_registros_texto);
        ((android.widget.ImageView) vacio.findViewById(R.id.iconoVacio)).setImageResource(R.drawable.ic_informe);
    }

    private void pintar(Andador a) {
        View v = getView();
        if (v == null) return;
        LinearLayout datos = v.findViewById(R.id.datosFicha);
        datos.removeAllViews();
        String guion = getString(R.string.guion);
        FilaDato.anadir(datos, R.drawable.ic_calendario, getString(R.string.edad), a.persona.edad > 0 ? getString(R.string.edad_anios, a.persona.edad) : guion);
        FilaDato.anadir(datos, R.drawable.ic_persona, getString(R.string.sexo), a.persona.sexo.isEmpty() ? guion : a.persona.sexo);
        FilaDato.anadir(datos, R.drawable.ic_sangre, getString(R.string.grupo_sanguineo), a.persona.grupoSanguineo.isEmpty() ? guion : a.persona.grupoSanguineo);
        FilaDato.anadir(datos, R.drawable.ic_dependencia, getString(R.string.nivel_dependencia), a.persona.nivelDependencia.isEmpty() ? guion : a.persona.nivelDependencia);
        chips(v.findViewById(R.id.chipsAlergias), a.persona.alergias, R.color.grave_fondo, R.color.grave_texto);
        chips(v.findViewById(R.id.chipsEnfermedades), a.persona.enfermedades, R.color.moderada_fondo, R.color.moderada_texto);
        chips(v.findViewById(R.id.chipsMedicacion), a.persona.medicacion, R.color.info_fondo, R.color.info_texto);
        TextView notas = v.findViewById(R.id.notasFicha);
        notas.setText(a.persona.notasMedicas.isEmpty() ? getString(R.string.sin_notas_medicas) : a.persona.notasMedicas);
    }

    private void chips(ChipGroup grupo, List<String> valores, int fondo, int texto) {
        grupo.removeAllViews();
        List<String> lista = valores.isEmpty() ? Arrays.asList(getString(R.string.ninguna)) : valores;
        for (String s : lista) {
            Chip c = new Chip(requireContext());
            c.setText(s);
            c.setClickable(false);
            if (!valores.isEmpty()) {
                c.setChipBackgroundColorResource(fondo);
                c.setTextColor(androidx.core.content.ContextCompat.getColor(requireContext(), texto));
            }
            c.setChipStrokeWidth(0f);
            grupo.addView(c);
        }
    }

    // ------------------------------------------------------------------ alta de registros

    private void dialogoNuevo() {
        adjunto = null;
        adjuntoNombre = "";
        fechaRegistro = new Date();
        View vista = LayoutInflater.from(requireContext()).inflate(R.layout.dialogo_registro_medico, null);
        TextInputLayout campoTitulo = vista.findViewById(R.id.campoTituloRegistro);
        TextInputEditText titulo = vista.findViewById(R.id.textoTituloRegistro);
        MaterialAutoCompleteTextView tipo = vista.findViewById(R.id.tipoRegistro);
        String[] nombres = getResources().getStringArray(R.array.tipos_registro);
        tipo.setSimpleItems(nombres);
        tipo.setText(nombres[0], false);
        TextInputEditText fecha = vista.findViewById(R.id.fechaRegistro);
        fecha.setText(Formato.fecha(fechaRegistro));
        fecha.setOnClickListener(b -> {
            MaterialDatePicker<Long> selector = MaterialDatePicker.Builder.datePicker()
                    .setTitleText(R.string.fecha)
                    .setSelection(fechaRegistro.getTime())
                    .build();
            selector.addOnPositiveButtonClickListener(ms -> {
                fechaRegistro = new Date(ms);
                fecha.setText(Formato.fecha(fechaRegistro));
            });
            selector.show(getParentFragmentManager(), "fecha");
        });
        TextInputEditText profesional = vista.findViewById(R.id.profesionalRegistro);
        TextInputEditText descripcion = vista.findViewById(R.id.descripcionRegistroCampo);
        btnAdjuntoDialogo = vista.findViewById(R.id.btnAdjuntarRegistro);
        btnAdjuntoDialogo.setOnClickListener(b -> elegirDocumento.launch(new String[]{"application/pdf", "image/*"}));

        androidx.appcompat.app.AlertDialog dialogo = new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.nuevo_registro)
                .setView(vista)
                .setPositiveButton(R.string.guardar, null)
                .setNegativeButton(R.string.cancelar, null)
                .create();
        dialogo.setOnShowListener(d -> dialogo.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener(b -> {
            String t = Texto.limpio(titulo.getText());
            if (t.isEmpty()) {
                campoTitulo.setError(getString(R.string.campo_obligatorio));
                return;
            }
            RegistroMedico r = new RegistroMedico();
            r.titulo = t;
            int i = Arrays.asList(nombres).indexOf(tipo.getText().toString());
            r.tipo = RegistroMedico.TIPOS[Math.max(0, i)];
            r.fecha = fechaRegistro;
            r.profesional = Texto.limpio(profesional.getText());
            r.descripcion = Texto.limpio(descripcion.getText());
            guardar(r);
            dialogo.dismiss();
        }));
        dialogo.show();
    }

    private void guardar(RegistroMedico r) {
        View v = getView();
        if (adjunto == null) {
            Repositorio.anadirRegistroMedico(vm.id(), r);
            return;
        }
        if (v != null) Snackbar.make(v, R.string.subiendo_adjunto, Snackbar.LENGTH_SHORT).show();
        String ruta = "andadores/" + vm.id() + "/historial/" + System.currentTimeMillis() + "_" + adjuntoNombre.replaceAll("[^A-Za-z0-9._-]", "_");
        String mime = requireContext().getContentResolver().getType(adjunto);
        if (mime == null) mime = "application/octet-stream";
        final String nombre = adjuntoNombre;
        FotoRepositorio.Resultado resultado = new FotoRepositorio.Resultado() {
            @Override
            public void listo(String url, boolean enStorage) {
                r.adjuntoUrl = url;
                r.adjuntoNombre = nombre;
                Repositorio.anadirRegistroMedico(vm.id(), r);
            }

            @Override
            public void error(Exception e) {
                // Sin Storage: se guarda el registro sin el adjunto y se avisa
                Repositorio.anadirRegistroMedico(vm.id(), r);
                if (getView() != null) Snackbar.make(getView(), R.string.adjunto_no_subido, Snackbar.LENGTH_LONG).show();
            }
        };
        if (mime.startsWith("image/")) FotoRepositorio.subir(requireContext(), adjunto, ruta, resultado);
        else FotoRepositorio.subirDocumento(requireContext(), adjunto, ruta, mime, resultado);
    }

    private String nombreArchivo(Uri uri) {
        try (Cursor c = requireContext().getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignorada) {
            // se usa el nombre por defecto
        }
        return "documento";
    }

    /** Adjuntos guardados como miniatura (data URL) cuando no hay Storage. */
    private void mostrarImagen(RegistroMedico r) {
        android.widget.ImageView img = new android.widget.ImageView(requireContext());
        img.setAdjustViewBounds(true);
        com.bumptech.glide.Glide.with(this).load(r.adjuntoUrl).into(img);
        new MaterialAlertDialogBuilder(requireContext()).setTitle(r.adjuntoNombre).setView(img)
                .setPositiveButton(R.string.cerrar, null).show();
    }
}
