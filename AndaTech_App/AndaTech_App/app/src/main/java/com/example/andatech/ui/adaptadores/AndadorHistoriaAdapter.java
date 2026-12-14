package com.example.andatech.ui.adaptadores;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.view.ViewCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.example.andatech.R;
import com.example.andatech.modelo.Andador;
import com.example.andatech.util.Avatar;
import com.example.andatech.util.Formato;
import com.example.andatech.util.GravedadUi;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * RecyclerView HORIZONTAL tipo "historias de Instagram": el primer elemento es el botón "+"
 * para añadir un andador y después un círculo por andador con la FOTO de la persona, su
 * nombre, el nombre del andador, el TIEMPO QUE HA ANDADO HOY con ese andador y un anillo del
 * color de su estado.
 */
public class AndadorHistoriaAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
    private static final int TIPO_ANADIR = 0;
    private static final int TIPO_ANDADOR = 1;

    public interface Escucha {
        void alPulsarAndador(Andador a);

        void alPulsarAnadir();
    }

    private final List<Andador> lista = new ArrayList<>();
    private final Escucha escucha;

    public AndadorHistoriaAdapter(Escucha escucha) {
        this.escucha = escucha;
    }

    public void mostrar(List<Andador> nuevos) {
        lista.clear();
        lista.addAll(nuevos);
        notifyDataSetChanged();
    }

    @Override
    public int getItemCount() {
        return lista.size() + 1;
    }

    @Override
    public int getItemViewType(int position) {
        return position == 0 ? TIPO_ANADIR : TIPO_ANDADOR;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inf = LayoutInflater.from(parent.getContext());
        if (viewType == TIPO_ANADIR) {
            View v = inf.inflate(R.layout.item_historia_anadir, parent, false);
            v.setOnClickListener(x -> escucha.alPulsarAnadir());
            return new RecyclerView.ViewHolder(v) { };
        }
        return new Historia(inf.inflate(R.layout.item_historia_andador, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        if (holder instanceof Historia) ((Historia) holder).pintar(lista.get(position - 1));
    }

    class Historia extends RecyclerView.ViewHolder {
        final View anillo, puntoEstado;
        final ImageView foto;
        final TextView iniciales, persona, andador, tiempo;

        Historia(View v) {
            super(v);
            anillo = v.findViewById(R.id.anilloHistoria);
            puntoEstado = v.findViewById(R.id.puntoEstado);
            foto = v.findViewById(R.id.fotoHistoria);
            iniciales = v.findViewById(R.id.inicialesHistoria);
            persona = v.findViewById(R.id.personaHistoria);
            andador = v.findViewById(R.id.andadorHistoria);
            tiempo = v.findViewById(R.id.tiempoHistoria);
            v.setOnClickListener(x -> {
                int p = getBindingAdapterPosition();
                if (p > 0) escucha.alPulsarAndador(lista.get(p - 1));
            });
        }

        void pintar(Andador a) {
            Context c = itemView.getContext();
            String nombre = a.persona.nombre.isEmpty() ? a.nombreVisible() : a.persona.nombre;
            Avatar.mostrar(foto, iniciales, a.persona.fotoUrl, nombre);
            int color = GravedadUi.colorEstadoAndador(c, a);
            ViewCompat.setBackgroundTintList(anillo, ColorStateList.valueOf(color));
            ViewCompat.setBackgroundTintList(puntoEstado, ColorStateList.valueOf(color));
            persona.setText(nombre);
            andador.setText(a.nombreVisible());
            String andadoHoy = Formato.duracion(a.segundosHoy(Formato.claveDia(new Date())));
            tiempo.setText(andadoHoy);
            tiempo.setContentDescription(c.getString(R.string.andado_hoy_x, andadoHoy));
            itemView.setContentDescription(c.getString(R.string.historia_descripcion, nombre, a.nombreVisible(),
                    c.getString(a.estado.enLinea() ? R.string.conectado : R.string.desconectado))
                    + ", " + c.getString(R.string.andado_hoy_x, andadoHoy));
        }
    }
}
