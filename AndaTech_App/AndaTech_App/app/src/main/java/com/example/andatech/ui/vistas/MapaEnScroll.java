package com.example.andatech.ui.vistas;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;

import org.osmdroid.views.MapView;

/** Mapa que se puede mover con el dedo aunque esté dentro de una pantalla con scroll. */
public class MapaEnScroll extends MapView {
    public MapaEnScroll(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        int accion = ev.getActionMasked();
        if (accion == MotionEvent.ACTION_DOWN || accion == MotionEvent.ACTION_MOVE) {
            getParent().requestDisallowInterceptTouchEvent(true);
        } else if (accion == MotionEvent.ACTION_UP || accion == MotionEvent.ACTION_CANCEL) {
            getParent().requestDisallowInterceptTouchEvent(false);
        }
        return super.dispatchTouchEvent(ev);
    }
}
