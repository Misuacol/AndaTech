package com.example.andatech.ui.adaptadores;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.example.andatech.R;
import com.example.andatech.modelo.RegistroMedico;
import com.example.andatech.util.Formato;
import com.google.android.material.chip.Chip;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** RecyclerView del HISTORIAL MÉDICO (subcolección andadores/{id}/historialMedico). */
public class RegistroMedicoAdapter extends RecyclerView.Adapter<RegistroMedicoAdapter.Fila> {
    public interface Escucha {
        void abrirAdjunto(RegistroMedico r);

        void borrar(RegistroMedico r);
    }

    private final List<RegistroMedico> registros = new ArrayList<>();
    private final Escucha escucha;

    public RegistroMedicoAdapter(Escucha escucha) {
        this.escucha = escucha;
    }

    public void mostrar(List<RegistroMedico> nuevos) {
        registros.clear();
        registros.addAll(nuevos);
        notifyDataSetChanged();
    }

    @DrawableRes
    public static int icono(String tipo) {
        switch (tipo == null ? "" : tipo) {
            case "CONSULTA": return R.drawable.ic_medico;
            case "INFORME": return R.drawable.ic_informe;
            case "MEDICACION": return R.drawable.ic_medicacion;
            case "ANALITICA": return R.drawable.ic_analitica;
            case "ALERGIA": return R.drawable.ic_alergia;
            case "VACUNA": return R.drawable.ic_pulso;
            default: return R.drawable.ic_nota;
        }
    }

    /** Nombre del tipo en el idioma de la app (mismo orden que RegistroMedico.TIPOS). */
    public static String nombreTipo(android.content.Context c, String tipo) {
        String[] nombres = c.getResources().getStringArray(R.array.tipos_registro);
        int i = Arrays.asList(RegistroMedico.TIPOS).indexOf(tipo);
        return i >= 0 && i < nombres.length ? nombres[i] : tipo;
    }

    @NonNull
    @Override
    public Fila onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Fila(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_registro_medico, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Fila h, int position) {
        RegistroMedico r = registros.get(position);
        h.icono.setImageResource(icono(r.tipo));
        h.titulo.setText(r.titulo);
        String meta = nombreTipo(h.itemView.getContext(), r.tipo) + " · " + (r.fecha == null ? "" : Formato.fecha(r.fecha));
        if (!r.profesional.isEmpty()) meta += " · " + r.profesional;
        h.meta.setText(meta);
        h.descripcion.setText(r.descripcion);
        h.descripcion.setVisibility(r.descripcion.isEmpty() ? View.GONE : View.VISIBLE);
        h.adjunto.setVisibility(r.adjuntoUrl.isEmpty() ? View.GONE : View.VISIBLE);
        h.adjunto.setText(r.adjuntoNombre.isEmpty() ? h.itemView.getContext().getString(R.string.ver_adjunto) : r.adjuntoNombre);
        h.adjunto.setOnClickListener(v -> escucha.abrirAdjunto(r));
        h.itemView.setOnLongClickListener(v -> {
            escucha.borrar(r);
            return true;
        });
    }

    @Override
    public int getItemCount() {
        return registros.size();
    }

    static class Fila extends RecyclerView.ViewHolder {
        final ImageView icono;
        final TextView titulo, meta, descripcion;
        final Chip adjunto;

        Fila(View v) {
            super(v);
            icono = v.findViewById(R.id.iconoRegistro);
            titulo = v.findViewById(R.id.tituloRegistro);
            meta = v.findViewById(R.id.metaRegistro);
            descripcion = v.findViewById(R.id.descripcionRegistro);
            adjunto = v.findViewById(R.id.adjuntoRegistro);
        }
    }
}
