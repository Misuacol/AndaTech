package com.example.andatech.ui.vistas;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import androidx.core.content.ContextCompat;

import com.example.andatech.R;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Gráfico de barras propio (Canvas): barras simples (minutos andados por día) o apiladas
 * (caídas leves / moderadas / graves por día). Se anima al recibir datos y respeta los
 * colores del modo día / noche.
 */
public class GraficoBarrasView extends View {
    private final Paint pBarra = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pRejilla = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pTexto = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private List<String> etiquetas = new ArrayList<>();
    private List<float[]> valores = new ArrayList<>();
    private int[] colores = new int[0];
    private String unidad = "";
    private float progreso = 1f;
    private final float densidad;

    public GraficoBarrasView(Context context, AttributeSet attrs) {
        super(context, attrs);
        densidad = getResources().getDisplayMetrics().density;
        pRejilla.setColor(ContextCompat.getColor(context, R.color.grafico_rejilla));
        pRejilla.setStrokeWidth(densidad);
        pTexto.setColor(ContextCompat.getColor(context, R.color.grafico_texto));
        pTexto.setTextSize(10.5f * getResources().getDisplayMetrics().scaledDensity);
        pTexto.setTextAlign(Paint.Align.CENTER);
        colores = new int[]{ContextCompat.getColor(context, R.color.grafico_barra)};
    }

    /**
     * @param etiquetas texto bajo cada barra
     * @param valores   por barra, un array con los tramos apilados (un solo valor si es simple)
     * @param colores   color de cada tramo
     */
    public void setDatos(List<String> etiquetas, List<float[]> valores, int[] colores, String unidad) {
        this.etiquetas = etiquetas;
        this.valores = valores;
        if (colores != null && colores.length > 0) this.colores = colores;
        this.unidad = unidad == null ? "" : unidad;
        setContentDescription(describir());
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(650);
        a.setInterpolator(new DecelerateInterpolator());
        a.addUpdateListener(an -> {
            progreso = (float) an.getAnimatedValue();
            invalidate();
        });
        a.start();
    }

    private String describir() {
        float total = 0;
        for (float[] v : valores) for (float x : v) total += x;
        return String.format(Locale.getDefault(), "Gráfico de %d días, total %.0f %s", valores.size(), total, unidad);
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        int n = valores.size();
        float izq = getPaddingLeft() + 28 * densidad;
        float der = getWidth() - getPaddingRight();
        float arriba = getPaddingTop() + 8 * densidad;
        float abajo = getHeight() - getPaddingBottom() - 20 * densidad;
        if (n == 0 || der <= izq || abajo <= arriba) {
            c.drawText(getContext().getString(R.string.sin_datos), getWidth() / 2f, getHeight() / 2f, pTexto);
            return;
        }
        float max = 0;
        for (float[] v : valores) {
            float s = 0;
            for (float x : v) s += x;
            max = Math.max(max, s);
        }
        if (max <= 0) max = 1;
        float escala = (float) Math.ceil(max / 4f) * 4f;
        if (escala <= 0) escala = 1;
        // Rejilla con 4 líneas y su valor
        pTexto.setTextAlign(Paint.Align.RIGHT);
        for (int i = 0; i <= 4; i++) {
            float y = abajo - (abajo - arriba) * i / 4f;
            c.drawLine(izq, y, der, y, pRejilla);
            c.drawText(formato(escala * i / 4f), izq - 4 * densidad, y + 4 * densidad, pTexto);
        }
        pTexto.setTextAlign(Paint.Align.CENTER);
        float hueco = (der - izq) / n;
        float ancho = Math.min(hueco * 0.62f, 26 * densidad);
        int salto = n > 14 ? (int) Math.ceil(n / 7f) : 1;
        for (int i = 0; i < n; i++) {
            float cx = izq + hueco * i + hueco / 2f;
            float base = abajo;
            float[] tramos = valores.get(i);
            for (int t = 0; t < tramos.length; t++) {
                float alto = (abajo - arriba) * (tramos[t] / escala) * progreso;
                if (alto <= 0) continue;
                pBarra.setColor(colores[Math.min(t, colores.length - 1)]);
                rect.set(cx - ancho / 2f, base - alto, cx + ancho / 2f, base);
                float radio = Math.min(6 * densidad, ancho / 2f);
                c.drawRoundRect(rect, radio, radio, pBarra);
                base -= alto;
            }
            if (i % salto == 0 && i < etiquetas.size()) {
                c.drawText(etiquetas.get(i), cx, getHeight() - getPaddingBottom() - 4 * densidad, pTexto);
            }
        }
    }

    private static String formato(float v) {
        return v == Math.round(v) ? String.valueOf(Math.round(v)) : String.format(Locale.getDefault(), "%.1f", v);
    }
}
