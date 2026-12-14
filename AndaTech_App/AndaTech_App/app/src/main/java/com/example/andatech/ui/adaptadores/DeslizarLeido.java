package com.example.andatech.ui.adaptadores;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.RecyclerView;

import com.example.andatech.R;
import com.example.andatech.datos.Repositorio;
import com.example.andatech.modelo.Evento;
import com.google.android.material.snackbar.Snackbar;

/**
 * Deslizar un aviso a izquierda o derecha lo marca como leído / no leído (con DESHACER).
 * Las cabeceras de día no se pueden deslizar.
 */
public class DeslizarLeido extends ItemTouchHelper.SimpleCallback {
    private final EventoAdapter adaptador;
    private final Paint pintura = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private DeslizarLeido(EventoAdapter adaptador) {
        super(0, ItemTouchHelper.LEFT | ItemTouchHelper.RIGHT);
        this.adaptador = adaptador;
    }

    public static void conectar(RecyclerView lista, EventoAdapter adaptador) {
        new ItemTouchHelper(new DeslizarLeido(adaptador)).attachToRecyclerView(lista);
    }

    @Override
    public int getSwipeDirs(@NonNull RecyclerView rv, @NonNull RecyclerView.ViewHolder vh) {
        return adaptador.eventoEn(vh.getBindingAdapterPosition()) == null ? 0 : super.getSwipeDirs(rv, vh);
    }

    @Override
    public boolean onMove(@NonNull RecyclerView rv, @NonNull RecyclerView.ViewHolder a, @NonNull RecyclerView.ViewHolder b) {
        return false;
    }

    @Override
    public void onSwiped(@NonNull RecyclerView.ViewHolder vh, int direction) {
        int pos = vh.getBindingAdapterPosition();
        Evento e = adaptador.eventoEn(pos);
        if (e == null) return;
        boolean nuevo = !e.leido;
        adaptador.notifyItemChanged(pos);   // vuelve a su sitio; el cambio llega por el listener
        Repositorio.marcarLeido(e, nuevo);
        Snackbar.make(vh.itemView, nuevo ? R.string.marcado_leido : R.string.marcado_no_leido, Snackbar.LENGTH_LONG)
                .setAction(R.string.deshacer, v -> Repositorio.marcarLeido(e, !nuevo))
                .show();
    }

    @Override
    public void onChildDraw(@NonNull Canvas c, @NonNull RecyclerView rv, @NonNull RecyclerView.ViewHolder vh,
                            float dX, float dY, int actionState, boolean activo) {
        if (actionState == ItemTouchHelper.ACTION_STATE_SWIPE && dX != 0) {
            View v = vh.itemView;
            pintura.setColor(ContextCompat.getColor(v.getContext(), R.color.ok_fondo));
            float radio = v.getResources().getDimension(R.dimen.radio_tarjeta);
            if (dX > 0) rect.set(v.getLeft(), v.getTop(), v.getLeft() + dX, v.getBottom());
            else rect.set(v.getRight() + dX, v.getTop(), v.getRight(), v.getBottom());
            c.drawRoundRect(rect, radio, radio, pintura);
            Drawable icono = ContextCompat.getDrawable(v.getContext(), R.drawable.ic_marcar_leido);
            if (icono != null) {
                icono.setTint(ContextCompat.getColor(v.getContext(), R.color.ok_acento));
                int lado = icono.getIntrinsicHeight();
                int top = v.getTop() + (v.getHeight() - lado) / 2;
                int margen = lado;
                if (dX > 0) icono.setBounds(v.getLeft() + margen, top, v.getLeft() + margen + lado, top + lado);
                else icono.setBounds(v.getRight() - margen - lado, top, v.getRight() - margen, top + lado);
                if (Math.abs(dX) > margen + lado) icono.draw(c);
            }
        }
        super.onChildDraw(c, rv, vh, dX, dY, actionState, activo);
    }
}
