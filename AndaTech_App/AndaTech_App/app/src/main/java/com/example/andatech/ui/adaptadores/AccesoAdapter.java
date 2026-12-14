package com.example.andatech.ui.adaptadores;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.example.andatech.R;
import com.example.andatech.util.Formato;
import com.google.firebase.firestore.DocumentSnapshot;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/** RecyclerView con los ÚLTIMOS ACCESOS a la cuenta (subcolección usuarios/{uid}/accesos). */
public class AccesoAdapter extends RecyclerView.Adapter<AccesoAdapter.Fila> {
    private final List<DocumentSnapshot> accesos = new ArrayList<>();

    public void mostrar(List<DocumentSnapshot> nuevos) {
        accesos.clear();
        accesos.addAll(nuevos);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public Fila onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Fila(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_acceso, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Fila h, int position) {
        DocumentSnapshot d = accesos.get(position);
        String metodo = d.getString("metodo");
        if (metodo == null) metodo = "";
        int icono, texto;
        switch (metodo) {
            case "google": icono = R.drawable.ic_web; texto = R.string.metodo_google; break;
            case "facebook": icono = R.drawable.ic_facebook; texto = R.string.metodo_facebook; break;
            case "correo": icono = R.drawable.ic_correo; texto = R.string.metodo_correo; break;
            default: icono = R.drawable.ic_candado; texto = R.string.metodo_sesion;
        }
        h.icono.setImageResource(icono);
        h.metodo.setText(texto);
        Date f = d.getDate("fecha");
        String dispositivo = d.getString("dispositivo");
        h.detalle.setText((f == null ? "" : Formato.fechaHora(f) + " · ") + (dispositivo == null ? "" : dispositivo));
    }

    @Override
    public int getItemCount() {
        return accesos.size();
    }

    static class Fila extends RecyclerView.ViewHolder {
        final ImageView icono;
        final TextView metodo, detalle;

        Fila(View v) {
            super(v);
            icono = v.findViewById(R.id.iconoAcceso);
            metodo = v.findViewById(R.id.metodoAcceso);
            detalle = v.findViewById(R.id.detalleAcceso);
        }
    }
}
