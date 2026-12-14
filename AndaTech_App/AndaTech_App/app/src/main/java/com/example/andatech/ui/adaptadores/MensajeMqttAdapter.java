package com.example.andatech.ui.adaptadores;

import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.example.andatech.R;
import com.example.andatech.mqtt.MensajeMqtt;
import com.example.andatech.util.Formato;

/** RecyclerView de la consola MQTT: un color e icono por dirección del mensaje. */
public class MensajeMqttAdapter extends ListAdapter<MensajeMqtt, MensajeMqttAdapter.Fila> {

    private static final DiffUtil.ItemCallback<MensajeMqtt> DIFF = new DiffUtil.ItemCallback<MensajeMqtt>() {
        @Override
        public boolean areItemsTheSame(@NonNull MensajeMqtt a, @NonNull MensajeMqtt b) {
            return a == b;
        }

        @Override
        public boolean areContentsTheSame(@NonNull MensajeMqtt a, @NonNull MensajeMqtt b) {
            return a == b;
        }
    };

    public MensajeMqttAdapter() {
        super(DIFF);
    }

    @NonNull
    @Override
    public Fila onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Fila(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_mensaje_mqtt, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Fila h, int position) {
        MensajeMqtt m = getItem(position);
        int icono, fondo, color;
        switch (m.direccion) {
            case MensajeMqtt.SALIENTE:
                icono = R.drawable.ic_enviar; fondo = R.color.info_fondo; color = R.color.info_acento; break;
            case MensajeMqtt.SISTEMA:
                icono = R.drawable.ic_info; fondo = R.color.moderada_fondo; color = R.color.moderada_acento; break;
            default:
                icono = R.drawable.ic_descargar; fondo = R.color.ok_fondo; color = R.color.ok_acento;
        }
        h.icono.setImageResource(icono);
        h.icono.setImageTintList(ColorStateList.valueOf(ContextCompat.getColor(h.itemView.getContext(), color)));
        ViewCompat.setBackgroundTintList(h.icono, ColorStateList.valueOf(ContextCompat.getColor(h.itemView.getContext(), fondo)));
        h.topic.setText(m.retenido ? m.topic + "  (retenido)" : m.topic);
        h.hora.setText(Formato.hora(m.fecha));
        h.contenido.setText(m.contenido);
    }

    static class Fila extends RecyclerView.ViewHolder {
        final ImageView icono;
        final TextView topic, hora, contenido;

        Fila(View v) {
            super(v);
            icono = v.findViewById(R.id.iconoMensaje);
            topic = v.findViewById(R.id.topicMensaje);
            hora = v.findViewById(R.id.horaMensaje);
            contenido = v.findViewById(R.id.contenidoMensaje);
        }
    }
}
