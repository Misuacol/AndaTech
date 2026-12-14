package com.example.andatech.ui.adaptadores;

import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.view.ViewCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.example.andatech.R;
import com.example.andatech.modelo.Contacto;
import com.example.andatech.util.Avatar;
import com.example.andatech.util.Intenciones;
import com.example.andatech.util.Texto;

import java.util.ArrayList;
import java.util.List;

/** RecyclerView de CONTACTOS DE EMERGENCIA con botones de llamada y SMS (intenciones implícitas). */
public class ContactoAdapter extends RecyclerView.Adapter<ContactoAdapter.Fila> {
    private final List<Contacto> contactos = new ArrayList<>();
    private String nombrePersona = "";

    public void mostrar(List<Contacto> nuevos, String nombrePersona) {
        this.nombrePersona = nombrePersona;
        contactos.clear();
        contactos.addAll(nuevos);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public Fila onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Fila(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_contacto, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Fila h, int position) {
        Contacto c = contactos.get(position);
        h.iniciales.setText(Texto.iniciales(c.nombre));
        ViewCompat.setBackgroundTintList(h.iniciales, ColorStateList.valueOf(Avatar.colorPara(c.nombre)));
        h.nombre.setText(c.nombre.isEmpty() ? c.telefono : c.nombre);
        h.nombre.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, c.principal ? R.drawable.ic_contacto_emergencia : 0, 0);
        String detalle = c.relacion.isEmpty() ? c.telefono : c.relacion + " · " + c.telefono;
        if (c.principal) detalle = h.itemView.getContext().getString(R.string.contacto_principal) + " · " + detalle;
        h.detalle.setText(detalle);
        h.llamar.setOnClickListener(v -> Intenciones.llamar(v.getContext(), c.telefono));
        h.sms.setOnClickListener(v -> Intenciones.sms(v.getContext(), c.telefono,
                v.getContext().getString(R.string.sms_predefinido, Texto.primerNombre(c.nombre), nombrePersona)));
    }

    @Override
    public int getItemCount() {
        return contactos.size();
    }

    static class Fila extends RecyclerView.ViewHolder {
        final TextView iniciales, nombre, detalle;
        final View llamar, sms;

        Fila(View v) {
            super(v);
            iniciales = v.findViewById(R.id.inicialesContacto);
            nombre = v.findViewById(R.id.nombreContacto);
            detalle = v.findViewById(R.id.detalleContacto);
            llamar = v.findViewById(R.id.btnLlamarContacto);
            sms = v.findViewById(R.id.btnSmsContacto);
        }
    }
}
