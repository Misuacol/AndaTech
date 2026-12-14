package com.example.andatech;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;

import com.example.andatech.datos.Repositorio;
import com.example.andatech.modelo.Andador;
import com.example.andatech.modelo.Contacto;
import com.example.andatech.mqtt.MqttGestor;
import com.example.andatech.ui.andador.AndadorViewModel;
import com.example.andatech.ui.andador.AvisosFragment;
import com.example.andatech.ui.andador.EstadisticasFragment;
import com.example.andatech.ui.andador.FichaMedicaFragment;
import com.example.andatech.ui.andador.ResumenFragment;
import com.example.andatech.ui.andador.UbicacionFragment;
import com.example.andatech.util.Avatar;
import com.example.andatech.util.Formato;
import com.example.andatech.util.GravedadUi;
import com.example.andatech.util.Intenciones;
import com.example.andatech.util.QrUtil;
import com.example.andatech.util.Texto;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.badge.BadgeDrawable;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.tabs.TabLayoutMediator;
import com.google.android.material.textfield.TextInputEditText;
import com.google.firebase.firestore.ListenerRegistration;

/**
 * Página de un andador: cabecera con la persona, botones EDITAR / ELIMINAR / QR y cinco
 * PESTAÑAS (Resumen, Avisos, Estadísticas, Ubicación y Ficha médica).
 */
public class AndadorDetalleActivity extends BaseActivity {
    public static final String EXTRA_ID = "andadorId";
    public static final String EXTRA_PESTANA = "pestana";
    public static final int PESTANA_RESUMEN = 0;
    public static final int PESTANA_AVISOS = 1;
    public static final int PESTANA_ESTADISTICAS = 2;
    public static final int PESTANA_UBICACION = 3;
    public static final int PESTANA_FICHA = 4;

    private static final int[] TITULOS = {R.string.pestana_resumen, R.string.pestana_avisos,
            R.string.pestana_estadisticas, R.string.pestana_ubicacion, R.string.pestana_ficha};
    private static final int[] ICONOS = {R.drawable.ic_inicio, R.drawable.ic_notificaciones,
            R.drawable.ic_analitica, R.drawable.ic_mapa, R.drawable.ic_medico};

    private AndadorViewModel vm;
    private Andador andador;
    private TabLayout pestanas;
    private ViewPager2 paginas;
    private ExtendedFloatingActionButton fab;
    private ListenerRegistration escuchaNoLeidos;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.pagina_andador);
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        configurarToolbar(toolbar, findViewById(R.id.appBar), true);

        String id = getIntent().getStringExtra(EXTRA_ID);
        if (id == null || id.isEmpty()) {
            finish();
            return;
        }
        vm = new ViewModelProvider(this).get(AndadorViewModel.class);
        vm.iniciar(id);

        pestanas = findViewById(R.id.pestanas);
        paginas = findViewById(R.id.paginas);
        paginas.setAdapter(new Paginas());
        paginas.setOffscreenPageLimit(1);
        new TabLayoutMediator(pestanas, paginas, (tab, pos) -> {
            tab.setText(TITULOS[pos]);
            tab.setIcon(ICONOS[pos]);
        }).attach();
        if (savedInstanceState == null) {
            int inicial = getIntent().getIntExtra(EXTRA_PESTANA, PESTANA_RESUMEN);
            paginas.setCurrentItem(inicial, false);
        }

        fab = findViewById(R.id.fabLlamar);
        fab.setOnClickListener(v -> llamarContacto());
        // El FAB se encoge al cambiar de pestaña para no tapar el contenido
        paginas.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                if (position == PESTANA_RESUMEN) fab.extend(); else fab.shrink();
            }
        });

        findViewById(R.id.btnEditarAndador).setOnClickListener(v -> editar());
        findViewById(R.id.btnEliminarAndador).setOnClickListener(v -> eliminar());
        findViewById(R.id.btnQrAndador).setOnClickListener(v -> mostrarQr());

        vm.andador().observe(this, this::pintar);
        vm.eliminado().observe(this, eliminado -> {
            if (Boolean.TRUE.equals(eliminado)) {
                aviso(R.string.andador_ya_no_existe);
                finish();
            }
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        MqttGestor.get(this).retener();
        // Insignia con los avisos sin leer de ESTE andador en la pestaña "Avisos"
        if (vm != null) {
            escuchaNoLeidos = Repositorio.eventos(vm.id()).whereEqualTo("leido", false).limit(99)
                    .addSnapshotListener((snap, e) -> {
                        if (snap == null) return;
                        TabLayout.Tab tab = pestanas.getTabAt(PESTANA_AVISOS);
                        if (tab == null) return;
                        if (snap.isEmpty()) {
                            tab.removeBadge();
                        } else {
                            BadgeDrawable badge = tab.getOrCreateBadge();
                            badge.setNumber(snap.size());
                            badge.setBackgroundColor(ContextCompat.getColor(this, R.color.estado_alerta));
                        }
                    });
        }
    }

    @Override
    protected void onStop() {
        if (escuchaNoLeidos != null) escuchaNoLeidos.remove();
        escuchaNoLeidos = null;
        MqttGestor.get(this).soltar();
        super.onStop();
    }

    /** Pinta la cabecera; se llama cada vez que cambia el documento en Firestore. */
    private void pintar(Andador a) {
        andador = a;
        MqttGestor.get(this).recordarClave(a);   // las órdenes se firman con su código de vinculación
        Avatar.mostrar(findViewById(R.id.fotoAndador), findViewById(R.id.inicialesAndador), a.persona.fotoUrl, a.nombreVisible());
        int color = GravedadUi.colorEstadoAndador(this, a);
        ViewCompat.setBackgroundTintList(findViewById(R.id.anilloAndador), ColorStateList.valueOf(color));
        View punto = findViewById(R.id.puntoEstadoAndador);
        punto.setBackgroundResource(a.estado.enLinea() ? R.drawable.fondo_punto_ok : R.drawable.fondo_punto_gris);

        ((TextView) findViewById(R.id.nombrePersonaAndador)).setText(a.nombreVisible());
        ((TextView) findViewById(R.id.datosPersonaAndador)).setText(datosPersona(a));
        ((TextView) findViewById(R.id.nombreAndadorDetalle)).setText(a.modelo.isEmpty() ? a.nombre : a.nombre + " · " + a.modelo);

        TextView conexion = findViewById(R.id.pastillaConexion);
        conexion.setText(a.estado.enLinea() ? getString(R.string.en_linea)
                : a.estado.ultimaConexion == null ? getString(R.string.sin_conexion_corto)
                : getString(R.string.visto_hace, Formato.relativo(a.estado.ultimaConexion)));
        conexion.setCompoundDrawablesRelativeWithIntrinsicBounds(
                a.estado.enLinea() ? R.drawable.fondo_punto_ok : R.drawable.fondo_punto_gris, 0, 0, 0);
        TextView bateria = findViewById(R.id.pastillaBateria);
        bateria.setVisibility(a.estado.bateria == null ? View.GONE : View.VISIBLE);
        bateria.setText(Formato.porcentaje(a.estado.bateria));
        String hoy = Formato.claveDia(new java.util.Date());
        ((TextView) findViewById(R.id.pastillaHoy)).setText(getString(R.string.hoy_resumen,
                Formato.duracion(a.segundosHoy(hoy)), a.caidasHoy(hoy)));

        boolean soyPropietario = Repositorio.uid().equals(a.propietario);
        MaterialButton eliminar = findViewById(R.id.btnEliminarAndador);
        eliminar.setText(soyPropietario || a.propietario.isEmpty() ? R.string.eliminar : R.string.desvincular);

        Contacto c = a.persona.contactoPrincipal();
        fab.setVisibility(c != null && !c.telefono.isEmpty() ? View.VISIBLE : View.GONE);
        if (c != null) fab.setText(getString(R.string.llamar_a, Texto.primerNombre(c.nombre.isEmpty() ? c.telefono : c.nombre)));
    }

    private String datosPersona(Andador a) {
        StringBuilder sb = new StringBuilder();
        if (a.persona.edad > 0) sb.append(getString(R.string.edad_anios, a.persona.edad));
        if (!a.persona.sexo.isEmpty()) sb.append(sb.length() > 0 ? " · " : "").append(a.persona.sexo);
        if (!a.persona.nivelDependencia.isEmpty()) sb.append(sb.length() > 0 ? " · " : "").append(a.persona.nivelDependencia);
        return sb.toString();
    }

    // ------------------------------------------------------------------ menú

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        super.onCreateOptionsMenu(menu);
        getMenuInflater().inflate(R.menu.menu_andador, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.accion_sonar) return orden("SONAR", R.string.orden_sonar_enviada);
        if (id == R.id.accion_luz_on) return orden("LUZ_ON", R.string.orden_luz_on_enviada);
        if (id == R.id.accion_luz_off) return orden("LUZ_OFF", R.string.orden_luz_off_enviada);
        if (id == R.id.accion_recordatorio) {
            pedirRecordatorio();
            return true;
        }
        if (id == R.id.accion_qr) {
            mostrarQr();
            return true;
        }
        if (id == R.id.accion_editar) {
            editar();
            return true;
        }
        if (id == R.id.accion_eliminar) {
            eliminar();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    /** Publica una orden MQTT en {prefijo}/{id}/cmd → la Raspberry Pi la reenvía al andador (UDP). */
    private boolean orden(String orden, int textoOk) {
        boolean enviada = MqttGestor.get(this).enviarOrden(vm.id(), orden, Repositorio.uid());
        aviso(enviada ? getString(textoOk) : getString(R.string.mqtt_no_conectado));
        return true;
    }

    private void pedirRecordatorio() {
        View vista = LayoutInflater.from(this).inflate(R.layout.dialogo_texto, null);
        TextInputEditText texto = vista.findViewById(R.id.textoDialogo);
        texto.setText(R.string.recordatorio_por_defecto);
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.enviar_recordatorio)
                .setMessage(R.string.recordatorio_explicacion)
                .setView(vista)
                .setPositiveButton(R.string.enviar, (d, w) -> {
                    String t = Texto.limpio(texto.getText());
                    if (t.isEmpty()) return;
                    boolean ok = MqttGestor.get(this).enviarOrden(vm.id(), "RECORDATORIO", Repositorio.uid(), t);
                    aviso(ok ? R.string.recordatorio_enviado : R.string.mqtt_no_conectado);
                })
                .setNegativeButton(R.string.cancelar, null)
                .show();
    }

    // ------------------------------------------------------------------ acciones

    private void editar() {
        startActivity(new Intent(this, AndadorFormActivity.class).putExtra(AndadorFormActivity.EXTRA_ID, vm.id()));
    }

    private void eliminar() {
        if (andador == null) return;
        boolean soyPropietario = Repositorio.uid().equals(andador.propietario) || andador.propietario.isEmpty();
        if (soyPropietario) {
            new MaterialAlertDialogBuilder(this)
                    .setIcon(R.drawable.ic_eliminar)
                    .setTitle(R.string.eliminar_andador)
                    .setMessage(getString(R.string.eliminar_andador_texto, andador.nombreVisible()))
                    .setPositiveButton(R.string.eliminar, (d, w) -> Repositorio.eliminarAndador(vm.id())
                            .addOnSuccessListener(this, x -> {
                                aviso(R.string.andador_eliminado);
                                finish();
                            })
                            .addOnFailureListener(this, e -> aviso(explicarError(e))))
                    .setNegativeButton(R.string.cancelar, null)
                    .show();
        } else {
            new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.desvincular)
                    .setMessage(getString(R.string.desvincular_texto, andador.nombreVisible()))
                    .setPositiveButton(R.string.desvincular, (d, w) -> Repositorio.desvincular(vm.id())
                            .addOnSuccessListener(this, x -> finish())
                            .addOnFailureListener(this, e -> aviso(explicarError(e))))
                    .setNegativeButton(R.string.cancelar, null)
                    .show();
        }
    }

    private void mostrarQr() {
        if (andador == null) return;
        String contenido = QrUtil.contenido(andador.id, andador.codigoVinculacion);
        View vista = LayoutInflater.from(this).inflate(R.layout.dialogo_qr, null);
        Bitmap qr = QrUtil.generar(contenido, 600);
        ((ImageView) vista.findViewById(R.id.imagenQr)).setImageBitmap(qr);
        ((TextView) vista.findViewById(R.id.textoCodigoQr)).setText(andador.codigoVinculacion);
        ((TextView) vista.findViewById(R.id.textoIdQr)).setText(getString(R.string.id_andador_x, andador.id));
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.compartir_qr)
                .setView(vista)
                .setPositiveButton(R.string.compartir, (d, w) -> {
                    if (qr != null) Intenciones.compartirImagen(this, qr, "qr_" + andador.id,
                            getString(R.string.qr_compartir_texto, andador.nombreVisible(), andador.id, andador.codigoVinculacion));
                })
                .setNegativeButton(R.string.cerrar, null)
                .show();
    }

    private void llamarContacto() {
        Contacto c = andador == null ? null : andador.persona.contactoPrincipal();
        if (c != null && !c.telefono.isEmpty()) Intenciones.llamar(this, c.telefono);
    }

    /** Las pestañas piden a esta actividad que cambie de página (p. ej. "ver avisos"). */
    public void irAPestana(int pestana) {
        paginas.setCurrentItem(pestana, true);
    }

    /** Adaptador del ViewPager2: un fragmento por pestaña. */
    private class Paginas extends FragmentStateAdapter {
        Paginas() {
            super(AndadorDetalleActivity.this);
        }

        @NonNull
        @Override
        public Fragment createFragment(int position) {
            switch (position) {
                case PESTANA_AVISOS: return new AvisosFragment();
                case PESTANA_ESTADISTICAS: return new EstadisticasFragment();
                case PESTANA_UBICACION: return new UbicacionFragment();
                case PESTANA_FICHA: return new FichaMedicaFragment();
                default: return new ResumenFragment();
            }
        }

        @Override
        public int getItemCount() {
            return TITULOS.length;
        }
    }
}
