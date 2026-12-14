package com.example.andatech.ui.adaptadores;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.view.ViewCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.example.andatech.R;
import com.example.andatech.modelo.Evento;
import com.example.andatech.util.Formato;
import com.example.andatech.util.GravedadUi;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * RecyclerView de AVISOS (notificaciones). Usa ListAdapter + DiffUtil para animar solo los
 * cambios que llegan de Firestore y DOS TIPOS DE FILA: cabecera de día ("Hoy", "Ayer"...) y
 * tarjeta de aviso. Cada tarjeta lleva el color, el icono y la etiqueta de su gravedad.
 */
public class EventoAdapter extends ListAdapter<EventoAdapter.Fila, RecyclerView.ViewHolder> {
    private static final int TIPO_CABECERA = 0;
    private static final int TIPO_EVENTO = 1;

    public interface Escucha {
        void alPulsar(Evento e);
    }

    /** Fila de la lista: o es una cabecera de día o es un aviso. */
    public static class Fila {
        final String cabecera;
        final Evento evento;

        Fila(String cabecera, Evento evento) {
            this.cabecera = cabecera;
            this.evento = evento;
        }

        String clave() {
            return cabecera != null ? "C:" + cabecera : "E:" + evento.andadorId + "/" + evento.id;
        }
    }

    private static final DiffUtil.ItemCallback<Fila> DIFF = new DiffUtil.ItemCallback<Fila>() {
        @Override
        public boolean areItemsTheSame(@NonNull Fila a, @NonNull Fila b) {
            return a.clave().equals(b.clave());
        }

        @Override
        public boolean areContentsTheSame(@NonNull Fila a, @NonNull Fila b) {
            if (a.cabecera != null) return a.cabecera.equals(b.cabecera);
            Evento x = a.evento, y = b.evento;
            return x.leido == y.leido && x.atendido == y.atendido && Objects.equals(x.titulo, y.titulo)
                    && Objects.equals(x.gravedad, y.gravedad) && x.fechaMs() == y.fechaMs()
                    && Objects.equals(x.fotoUrl, y.fotoUrl);
        }
    };

    private final boolean agruparPorDia;
    private final boolean mostrarPersona;
    private final Escucha escucha;

    public EventoAdapter(boolean agruparPorDia, boolean mostrarPersona, Escucha escucha) {
        super(DIFF);
        this.agruparPorDia = agruparPorDia;
        this.mostrarPersona = mostrarPersona;
        this.escucha = escucha;
    }

    /** Recibe la lista de Firestore y la convierte en filas (con cabeceras si procede). */
    public void mostrar(Context c, List<Evento> eventos) {
        List<Fila> filas = new ArrayList<>();
        String ultimo = null;
        for (Evento e : eventos) {
            if (agruparPorDia) {
                String cab = Formato.cabeceraDia(c, e.fecha);
                if (!cab.equals(ultimo)) {
                    filas.add(new Fila(cab, null));
                    ultimo = cab;
                }
            }
            filas.add(new Fila(null, e));
        }
        submitList(filas);
    }

    /** Aviso de la posición indicada (null si es una cabecera). Lo usa el deslizamiento. */
    public Evento eventoEn(int posicion) {
        if (posicion < 0 || posicion >= getItemCount()) return null;
        return getItem(posicion).evento;
    }

    @Override
    public int getItemViewType(int position) {
        return getItem(position).cabecera != null ? TIPO_CABECERA : TIPO_EVENTO;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inf = LayoutInflater.from(parent.getContext());
        if (viewType == TIPO_CABECERA) {
            return new Cabecera(inf.inflate(R.layout.item_cabecera_fecha, parent, false));
        }
        return new Tarjeta(inf.inflate(R.layout.item_evento, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        Fila f = getItem(position);
        if (holder instanceof Cabecera) {
            ((Cabecera) holder).texto.setText(f.cabecera);
        } else {
            ((Tarjeta) holder).pintar(f.evento);
        }
    }

    static class Cabecera extends RecyclerView.ViewHolder {
        final TextView texto;

        Cabecera(View v) {
            super(v);
            texto = v.findViewById(R.id.textoCabecera);
        }
    }

    class Tarjeta extends RecyclerView.ViewHolder {
        final View franja, puntoNoLeido;
        final ImageView icono;
        final TextView titulo, descripcion, hora, chipGravedad, persona, atendido;

        Tarjeta(View v) {
            super(v);
            franja = v.findViewById(R.id.franjaGravedad);
            puntoNoLeido = v.findViewById(R.id.puntoNoLeido);
            icono = v.findViewById(R.id.iconoEvento);
            titulo = v.findViewById(R.id.tituloEvento);
            descripcion = v.findViewById(R.id.descripcionEvento);
            hora = v.findViewById(R.id.horaEvento);
            chipGravedad = v.findViewById(R.id.chipGravedad);
            persona = v.findViewById(R.id.personaEvento);
            atendido = v.findViewById(R.id.atendidoEvento);
            v.setOnClickListener(x -> {
                int p = getBindingAdapterPosition();
                Evento e = eventoEn(p);
                if (e != null && escucha != null) escucha.alPulsar(e);
            });
        }

        void pintar(Evento e) {
            Context c = itemView.getContext();
            int fondo = GravedadUi.fondo(c, e.gravedad);
            int acento = GravedadUi.acento(c, e.gravedad);
            int texto = GravedadUi.texto(c, e.gravedad);
            ViewCompat.setBackgroundTintList(franja, ColorStateList.valueOf(acento));
            ViewCompat.setBackgroundTintList(icono, ColorStateList.valueOf(fondo));
            icono.setImageResource(GravedadUi.iconoTipo(e.tipo));
            icono.setImageTintList(ColorStateList.valueOf(acento));
            titulo.setText(e.titulo.isEmpty() ? c.getString(GravedadUi.nombreTipo(e.tipo)) : e.titulo);
            titulo.setTypeface(null, e.leido ? Typeface.NORMAL : Typeface.BOLD);
            descripcion.setText(e.descripcion);
            descripcion.setVisibility(e.descripcion.isEmpty() ? View.GONE : View.VISIBLE);
            hora.setText(Formato.hora(e.fecha));
            chipGravedad.setText(c.getString(GravedadUi.etiqueta(e.gravedad)));
            chipGravedad.setTextColor(texto);
            ViewCompat.setBackgroundTintList(chipGravedad, ColorStateList.valueOf(fondo));
            persona.setText(mostrarPersona ? e.quien() : c.getString(GravedadUi.nombreTipo(e.tipo)));
            puntoNoLeido.setVisibility(e.leido ? View.GONE : View.VISIBLE);
            atendido.setVisibility(e.atendido ? View.VISIBLE : View.GONE);
            itemView.setContentDescription(c.getString(GravedadUi.nombreTipo(e.tipo)) + ", "
                    + c.getString(GravedadUi.etiqueta(e.gravedad)) + ", " + e.titulo + ", " + Formato.relativo(e.fecha));
        }
    }
}
