package com.example.andatech;

import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.andatech.util.Avatar;
import com.example.andatech.util.FilaDato;
import com.example.andatech.util.Intenciones;
import com.example.andatech.util.Texto;
import com.google.android.material.appbar.MaterialToolbar;

/**
 * ACERCA DE: qué es AndaTech, funciones, cómo funciona, equipo y contacto.
 * Diagnóstico técnico (oculto para el usuario): pulsar 7 veces seguidas sobre la versión abre
 * la consola de conexión con los andadores (ConsolaMqttActivity), como el modo desarrollador de Android.
 */
public class AcercaDeActivity extends BaseActivity {
    private static final int PULSACIONES_DIAGNOSTICO = 7;
    private int pulsaciones;
    private long ultimaPulsacion;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.acerca_de);
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        configurarToolbar(toolbar, findViewById(R.id.appBar), true);

        TextView version = findViewById(R.id.versionAcerca);
        version.setText(getString(R.string.version_x, versionApp()));
        version.setOnClickListener(v -> {
            long ahora = System.currentTimeMillis();
            pulsaciones = ahora - ultimaPulsacion < 1500 ? pulsaciones + 1 : 1;
            ultimaPulsacion = ahora;
            if (pulsaciones >= PULSACIONES_DIAGNOSTICO) {
                pulsaciones = 0;
                startActivity(new android.content.Intent(this, ConsolaMqttActivity.class));
            }
        });

        // Funciones principales (icono + texto)
        LinearLayout funciones = findViewById(R.id.listaFunciones);
        int[] iconos = {R.drawable.ic_caida, R.drawable.ic_sos, R.drawable.ic_ubicacion, R.drawable.ic_zona,
                R.drawable.ic_estadisticas, R.drawable.ic_luz, R.drawable.ic_obstaculo, R.drawable.ic_camara,
                R.drawable.ic_notificaciones, R.drawable.ic_sonar};
        String[] textos = getResources().getStringArray(R.array.funciones_app);
        for (int i = 0; i < textos.length && i < iconos.length; i++) FilaDato.anadir(funciones, iconos[i], textos[i], "");

        // Arquitectura: del sensor a la app
        LinearLayout arquitectura = findViewById(R.id.listaArquitectura);
        int[] iconosArq = {R.drawable.ic_sensores, R.drawable.ic_nube_ok, R.drawable.ic_notificaciones, R.drawable.ic_inicio};
        String[] pasos = getResources().getStringArray(R.array.arquitectura_pasos);
        for (int i = 0; i < pasos.length && i < iconosArq.length; i++)
            FilaDato.anadir(arquitectura, iconosArq[i], (i + 1) + ". " + pasos[i], "");

        // Equipo (RecyclerView en cuadrícula de 2 columnas)
        RecyclerView equipo = findViewById(R.id.listaEquipo);
        equipo.setLayoutManager(new GridLayoutManager(this, 2));
        equipo.setAdapter(new EquipoAdapter(getResources().getStringArray(R.array.equipo)));

        // INTENCIONES implícitas
        findViewById(R.id.btnSugerencia).setOnClickListener(v -> Intenciones.correo(this,
                getString(R.string.sugerencia_correo),
                getString(R.string.sugerencia_asunto), getString(R.string.sugerencia_cuerpo, versionApp())));
        findViewById(R.id.btnCompartirApp).setOnClickListener(v -> Intenciones.compartirTexto(this,
                getString(R.string.compartir_app), getString(R.string.compartir_app_texto)));
        findViewById(R.id.btnLicencias).setOnClickListener(v -> Intenciones.web(this, "https://www.openstreetmap.org/copyright"));
    }

    /** Adaptador sencillo con los miembros del equipo (iniciales de color + nombre). */
    private static class EquipoAdapter extends RecyclerView.Adapter<EquipoAdapter.Fila> {
        private final String[] nombres;

        EquipoAdapter(String[] nombres) {
            this.nombres = nombres;
        }

        @NonNull
        @Override
        public Fila onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new Fila(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_miembro, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull Fila h, int position) {
            String n = nombres[position];
            h.iniciales.setText(Texto.iniciales(n));
            ViewCompat.setBackgroundTintList(h.iniciales, ColorStateList.valueOf(Avatar.colorPara(n)));
            h.nombre.setText(n);
        }

        @Override
        public int getItemCount() {
            return nombres.length;
        }

        static class Fila extends RecyclerView.ViewHolder {
            final TextView iniciales, nombre;

            Fila(View v) {
                super(v);
                iniciales = v.findViewById(R.id.inicialesMiembro);
                nombre = v.findViewById(R.id.nombreMiembro);
            }
        }
    }
}