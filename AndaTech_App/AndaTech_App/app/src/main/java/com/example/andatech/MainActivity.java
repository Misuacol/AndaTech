package com.example.andatech;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.MenuItem;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.ActionBarDrawerToggle;
import androidx.core.content.ContextCompat;
import androidx.core.view.GravityCompat;
import androidx.core.widget.NestedScrollView;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.request.target.CustomTarget;
import com.bumptech.glide.request.transition.Transition;
import com.example.andatech.datos.ConsultaEventos;
import com.example.andatech.datos.ContadorNoLeidos;
import com.example.andatech.datos.EscuchaEventos;
import com.example.andatech.datos.Repositorio;
import com.example.andatech.modelo.Andador;
import com.example.andatech.modelo.Evento;
import com.example.andatech.modelo.Usuario;
import com.example.andatech.mqtt.MqttGestor;
import com.example.andatech.servicio.MonitorService;
import com.example.andatech.ui.adaptadores.AndadorHistoriaAdapter;
import com.example.andatech.ui.adaptadores.EventoAdapter;
import com.example.andatech.ui.dialogos.EventoHoja;
import com.example.andatech.util.Ajustes;
import com.example.andatech.util.Avatar;
import com.example.andatech.util.Formato;
import com.example.andatech.util.MapaUtil;
import com.example.andatech.util.Tema;
import com.example.andatech.util.Texto;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.navigation.NavigationView;
import com.google.android.material.snackbar.Snackbar;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestoreException;
import com.google.firebase.firestore.ListenerRegistration;

import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.Polygon;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * PANTALLA PRINCIPAL del cuidador.
 *  - Banner superior: logo (inicio), notificaciones con contador, Acerca de y perfil.
 *  - Menú hamburguesa (DrawerLayout + NavigationView) con interruptor de modo noche.
 *  - Buscador por nombre de la persona (consulta por prefijo en Firestore).
 *  - Lista horizontal de andadores tipo "historias" con foto y botón "+".
 *  - Mapa (OpenStreetMap) con la ubicación que envían los sensores de cada andador.
 *  - Últimos avisos en tiempo real y tarjeta de MQTT en directo.
 *  - Botón flotante para añadir andador.
 */
public class MainActivity extends BaseActivity {
    public static final String EXTRA_METODO_ACCESO = "metodoAcceso";

    private DrawerLayout drawer;
    private NestedScrollView scroll;
    private MapView mapa;
    private TextView textoSaludo, textoEstado, textoResultados, textoSinUbicacion, textoSinAvisos;
    private View tarjetaSinAndadores;
    private ExtendedFloatingActionButton fab;
    private AndadorHistoriaAdapter adaptadorHistorias;
    private EventoAdapter adaptadorAvisos;

    private final List<Andador> andadores = new ArrayList<>();
    private String textoBusqueda = "";
    private List<String> idsBusquedaServidor = null;
    private ListenerRegistration escuchaAndadores, escuchaUsuario;
    private boolean mqttRetenido = false;
    private EscuchaEventos escuchaAvisos;
    private ContadorNoLeidos escuchaContador;
    private boolean ordenSinIndice = false;
    private boolean mapaEncuadrado = false;
    private final Handler manejador = new Handler(Looper.getMainLooper());
    private Runnable busquedaPendiente;

    /** PERMISO en tiempo de ejecución: notificaciones (Android 13+). */
    private final ActivityResultLauncher<String> pedirNotificaciones =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), concedido -> {
                if (Boolean.TRUE.equals(concedido)) arrancarVigilancia();
                else aviso(R.string.permiso_denegado_ajustes);
            });

    /** RECEPTOR DE ANUNCIOS dinámico: modo avión. */
    private final BroadcastReceiver receptorModoAvion = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent.getBooleanExtra("state", false)) {
                Snackbar.make(drawer, R.string.modo_avion_activado, Snackbar.LENGTH_LONG).setAnchorView(fab).show();
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        FirebaseUser usuario = FirebaseAuth.getInstance().getCurrentUser();
        if (usuario == null) {
            startActivity(new Intent(this, LoginActivity.class));
            finish();
            return;
        }
        setContentView(R.layout.pagina_inicio);
        drawer = findViewById(R.id.drawer);
        scroll = findViewById(R.id.scroll);
        fab = findViewById(R.id.fabAnadir);
        // Sube el botón justo lo necesario para que no lo tape la barra de navegación del móvil
        // (se queda abajo a la derecha). Para subirlo o bajarlo más, cambia MARGEN_EXTRA_DP.
        final int MARGEN_EXTRA_DP = 4;
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(fab, (vista, insets) -> {
            int nav = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()).bottom;
            android.view.ViewGroup.MarginLayoutParams lp = (android.view.ViewGroup.MarginLayoutParams) vista.getLayoutParams();
            lp.bottomMargin = nav + Math.round(MARGEN_EXTRA_DP * getResources().getDisplayMetrics().density);
            vista.setLayoutParams(lp);
            return insets;
        });
        configurarToolbar(findViewById(R.id.toolbar), findViewById(R.id.appBar), false);
        configurarMenuLateral(usuario);

        textoSaludo = findViewById(R.id.textoSaludo);
        textoEstado = findViewById(R.id.textoEstadoGeneral);
        textoResultados = findViewById(R.id.textoResultados);
        textoSinUbicacion = findViewById(R.id.textoSinUbicacion);
        textoSinAvisos = findViewById(R.id.textoSinAvisos);
        tarjetaSinAndadores = findViewById(R.id.tarjetaSinAndadores);
        ((TextView) findViewById(R.id.textoFechaHoy)).setText(Formato.diaSemana(new Date()));
        textoSaludo.setText(getString(Formato.saludo()));

        // Historias de andadores (RecyclerView horizontal con fotos)
        RecyclerView historias = findViewById(R.id.listaHistorias);
        historias.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false));
        adaptadorHistorias = new AndadorHistoriaAdapter(new AndadorHistoriaAdapter.Escucha() {
            @Override
            public void alPulsarAndador(Andador a) {
                abrirAndador(a.id);
            }

            @Override
            public void alPulsarAnadir() {
                startActivity(new Intent(MainActivity.this, AndadorFormActivity.class));
            }
        });
        historias.setAdapter(adaptadorHistorias);

        // Últimos avisos (RecyclerView vertical)
        RecyclerView avisos = findViewById(R.id.listaUltimosAvisos);
        avisos.setLayoutManager(new LinearLayoutManager(this));
        adaptadorAvisos = new EventoAdapter(false, true, e -> EventoHoja.mostrar(getSupportFragmentManager(), e));
        avisos.setAdapter(adaptadorAvisos);

        // Mapa
        mapa = findViewById(R.id.mapaInicio);
        MapaUtil.preparar(mapa, Tema.esNoche(this));
        MapaUtil.atribucion(mapa, Tema.esNoche(this));
        findViewById(R.id.btnCentrarMapa).setOnClickListener(v -> encuadrarMapa());

        configurarBuscador();
        fab.setOnClickListener(v -> startActivity(new Intent(this, AndadorFormActivity.class)));
        findViewById(R.id.btnAnadirVacio).setOnClickListener(v -> startActivity(new Intent(this, AndadorFormActivity.class)));
        findViewById(R.id.btnVerTodas).setOnClickListener(v -> startActivity(new Intent(this, NotificacionesActivity.class)));

        // El botón flotante se encoge al hacer scroll
        scroll.setOnScrollChangeListener((NestedScrollView.OnScrollChangeListener) (v, x, y, ox, oy) -> {
            if (y > oy + 12 && fab.isExtended()) fab.shrink();
            else if (y < oy - 12 && !fab.isExtended()) fab.extend();
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (drawer.isDrawerOpen(GravityCompat.START)) {
                    drawer.closeDrawer(GravityCompat.START);
                } else {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                }
            }
        });

        if (savedInstanceState == null) {
            String metodo = getIntent().getStringExtra(EXTRA_METODO_ACCESO);
            Repositorio.registrarAcceso(metodo == null ? "sesion_guardada" : metodo, versionApp());
            comprobarPermisoNotificaciones();
        }
    }

    // ------------------------------------------------------------------ menú lateral

    private void configurarMenuLateral(FirebaseUser usuario) {
        ActionBarDrawerToggle toggle = new ActionBarDrawerToggle(this, drawer, findViewById(R.id.toolbar),
                R.string.abrir_menu, R.string.cerrar_menu);
        drawer.addDrawerListener(toggle);
        toggle.syncState();
        toggle.getDrawerArrowDrawable().setColor(ContextCompat.getColor(this, R.color.sobre_barra_superior));
        NavigationView nav = findViewById(R.id.navegacion);
        View cabecera = nav.getHeaderView(0);
        String nombre = usuario.getDisplayName() == null ? "" : usuario.getDisplayName();
        ((TextView) cabecera.findViewById(R.id.nombreMenu)).setText(nombre.isEmpty() ? getString(R.string.perfil) : nombre);
        ((TextView) cabecera.findViewById(R.id.correoMenu)).setText(usuario.getEmail());
        Avatar.mostrar(cabecera.findViewById(R.id.fotoMenu), cabecera.findViewById(R.id.inicialesMenu),
                usuario.getPhotoUrl() == null ? null : usuario.getPhotoUrl().toString(), nombre);
        cabecera.setOnClickListener(v -> startActivity(new Intent(this, PerfilActivity.class)));
        MaterialSwitch interruptor = cabecera.findViewById(R.id.switchModoNoche);
        ImageView iconoModo = cabecera.findViewById(R.id.iconoModo);
        TextView textoModo = cabecera.findViewById(R.id.textoModo);
        boolean noche = Tema.esNoche(this);
        interruptor.setSaveEnabled(false);
        interruptor.setChecked(noche);
        iconoModo.setImageResource(noche ? R.drawable.ic_modo_noche : R.drawable.ic_modo_dia);
        textoModo.setText(noche ? R.string.modo_noche : R.string.modo_dia);
        interruptor.setOnCheckedChangeListener((b, activado) -> {
            textoModo.setText(activado ? R.string.modo_noche : R.string.modo_dia);
            iconoModo.setImageResource(activado ? R.drawable.ic_modo_noche : R.drawable.ic_modo_dia);
            if (b.isPressed() && activado != Tema.esNoche(this)) {
                Tema.cambiar(this, activado ? Tema.OSCURO : Tema.CLARO);
            }
        });
        nav.setNavigationItemSelectedListener(this::alElegirMenu);
    }

    private boolean alElegirMenu(@NonNull MenuItem item) {
        drawer.closeDrawer(GravityCompat.START);
        int id = item.getItemId();
        if (id == R.id.nav_notificaciones) startActivity(new Intent(this, NotificacionesActivity.class));
        else if (id == R.id.nav_mapa) scroll.smoothScrollTo(0, mapa.getTop() + ((View) mapa.getParent()).getTop() - 200);
        else if (id == R.id.nav_perfil) startActivity(new Intent(this, PerfilActivity.class));
        else if (id == R.id.nav_ajustes) startActivity(new Intent(this, AjustesActivity.class));
        else if (id == R.id.nav_acerca) startActivity(new Intent(this, AcercaDeActivity.class));
        else if (id == R.id.nav_salir) confirmarCerrarSesion();
        else scroll.smoothScrollTo(0, 0);
        return true;
    }

    private void confirmarCerrarSesion() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.cerrar_sesion)
                .setMessage(R.string.seguro_cerrar_sesion)
                .setPositiveButton(R.string.cerrar_sesion, (d, w) -> {
                    MonitorService.parar(this);
                    com.example.andatech.util.SesionFacebook.cerrarSesion(this);   // también la de Facebook
                    FirebaseAuth.getInstance().signOut();
                    Intent i = new Intent(this, LoginActivity.class);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                    startActivity(i);
                })
                .setNegativeButton(R.string.cancelar, null)
                .show();
    }

    // ------------------------------------------------------------------ buscador

    private void configurarBuscador() {
        TextView campo = findViewById(R.id.textoBuscar);
        campo.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) { }

            @Override
            public void afterTextChanged(Editable s) {
                textoBusqueda = Texto.normalizar(s.toString());
                idsBusquedaServidor = null;
                pintarAndadores();               // filtro inmediato en el móvil
                if (busquedaPendiente != null) manejador.removeCallbacks(busquedaPendiente);
                if (textoBusqueda.length() >= 2) {
                    busquedaPendiente = MainActivity.this::buscarEnFirestore;
                    manejador.postDelayed(busquedaPendiente, 350);
                }
            }
        });
    }

    /** CONSULTA a Firestore por prefijo del nombre (persona.nombreBusqueda). */
    private void buscarEnFirestore() {
        final String buscado = textoBusqueda;
        Repositorio.buscarPorNombre(buscado).get().addOnSuccessListener(this, snap -> {
            if (!buscado.equals(textoBusqueda)) return;
            List<String> ids = new ArrayList<>();
            for (DocumentSnapshot d : snap.getDocuments()) ids.add(d.getId());
            idsBusquedaServidor = ids;
            pintarAndadores();
        }).addOnFailureListener(this, e -> {
            // Si falta el índice compuesto se queda el filtrado local (mismo resultado)
        });
    }

    private boolean coincide(Andador a) {
        if (textoBusqueda.isEmpty()) return true;
        if (idsBusquedaServidor != null && idsBusquedaServidor.contains(a.id)) return true;
        return Texto.normalizar(a.persona.nombre).contains(textoBusqueda)
                || Texto.normalizar(a.nombre).contains(textoBusqueda);
    }

    // ------------------------------------------------------------------ ciclo de vida

    @Override
    protected void onStart() {
        super.onStart();
        escucharAndadores();
        escuchaUsuario = Repositorio.usuario().addSnapshotListener((d, e) -> {
            if (d == null || !d.exists()) return;
            Usuario u = Usuario.desdeDocumento(d);
            String nombre = Texto.primerNombre(u.nombre);
            textoSaludo.setText(nombre.isEmpty() ? getString(Formato.saludo())
                    : getString(R.string.saludo_nombre, getString(Formato.saludo()), nombre));
            // Cabecera del menú lateral con los datos (y la foto) del perfil en Firestore
            View cabecera = ((NavigationView) findViewById(R.id.navegacion)).getHeaderView(0);
            if (!u.nombre.isEmpty()) ((TextView) cabecera.findViewById(R.id.nombreMenu)).setText(u.nombre);
            if (!u.fotoVisible().isEmpty())
                Avatar.mostrar(cabecera.findViewById(R.id.fotoMenu), cabecera.findViewById(R.id.inicialesMenu), u.fotoVisible(), u.nombre);
        });
        ConsultaEventos ultimos = ConsultaEventos.todas();
        ultimos.limite = 15;   // margen: los avisos de obstáculo se descartan al leerlos
        // El cartel de estado se basa en el contador REAL de avisos sin leer (no en los 5 últimos)
        // y desaparece en cuanto se marcan como leídos.
        escuchaContador = new ContadorNoLeidos().iniciar(n -> {
            pintarEstadoGeneral(n);
            pintarAndadores();   // repinta los anillos: el rojo depende de lo que quede sin leer
        });
        escuchaAvisos = new EscuchaEventos(ultimos, new EscuchaEventos.Receptor() {
            @Override
            public void alRecibir(List<Evento> eventos, boolean filtradoEnMovil) {
                List<Evento> cinco = eventos.size() > 5 ? new ArrayList<>(eventos.subList(0, 5)) : eventos;
                adaptadorAvisos.mostrar(MainActivity.this, cinco);
                textoSinAvisos.setVisibility(cinco.isEmpty() ? View.VISIBLE : View.GONE);
            }

            @Override
            public void alFallar(FirebaseFirestoreException e) {
                aviso(explicarError(e));
            }
        }).iniciar();
        // Conexión en directo con los andadores (MQTT): abierta mientras la pantalla está visible, así
        // las órdenes y los datos en directo de la ficha de cada andador responden al momento
        MqttGestor.get(this).retener();
        mqttRetenido = true;
        ContextCompat.registerReceiver(this, receptorModoAvion, new IntentFilter(Intent.ACTION_AIRPLANE_MODE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    @Override
    protected void onResume() {
        super.onResume();
        mapa.onResume();
        ((NavigationView) findViewById(R.id.navegacion)).setCheckedItem(R.id.nav_inicio);
    }

    @Override
    protected void onPause() {
        mapa.onPause();
        super.onPause();
    }

    @Override
    protected void onStop() {
        if (escuchaAndadores != null) escuchaAndadores.remove();
        if (escuchaUsuario != null) escuchaUsuario.remove();
        if (escuchaAvisos != null) escuchaAvisos.detener();
        if (escuchaContador != null) escuchaContador.detener();
        escuchaContador = null;
        if (mqttRetenido) MqttGestor.get(this).soltar();
        mqttRetenido = false;
        try {
            unregisterReceiver(receptorModoAvion);
        } catch (IllegalArgumentException ignorada) {
            // no estaba registrado
        }
        super.onStop();
    }

    // ------------------------------------------------------------------ datos

    /** Escucha EN TIEMPO REAL los andadores del cuidador (ordenados por nombre). */
    private void escucharAndadores() {
        if (escuchaAndadores != null) escuchaAndadores.remove();
        escuchaAndadores = (ordenSinIndice ? Repositorio.misAndadoresSinOrden() : Repositorio.misAndadores())
                .addSnapshotListener((snap, e) -> {
                    if (e != null) {
                        if (e.getCode() == FirebaseFirestoreException.Code.FAILED_PRECONDITION && !ordenSinIndice) {
                            ordenSinIndice = true;     // falta el índice: se ordena en el móvil
                            escucharAndadores();
                        } else {
                            aviso(explicarError(e));
                        }
                        return;
                    }
                    if (snap == null) return;
                    andadores.clear();
                    for (DocumentSnapshot d : snap.getDocuments()) {
                        Andador a = Andador.desdeDocumento(d);
                        MqttGestor.get(this).recordarClave(a);   // clave para firmar sus órdenes MQTT
                        andadores.add(a);
                    }
                    if (ordenSinIndice) {
                        java.util.Collections.sort(andadores, (a, b) ->
                                Texto.normalizar(a.persona.nombre).compareTo(Texto.normalizar(b.persona.nombre)));
                    }
                    pintarAndadores();
                });
    }

    private void pintarAndadores() {
        List<Andador> visibles = new ArrayList<>();
        for (Andador a : andadores) if (coincide(a)) visibles.add(a);
        adaptadorHistorias.mostrar(visibles);
        tarjetaSinAndadores.setVisibility(andadores.isEmpty() ? View.VISIBLE : View.GONE);
        textoResultados.setText(textoBusqueda.isEmpty() ? String.valueOf(andadores.size())
                : getString(R.string.resultados_busqueda, visibles.size(), andadores.size()));
        if (!textoBusqueda.isEmpty() && visibles.isEmpty()) textoResultados.setText(R.string.sin_resultados);
        pintarMapa(visibles);
    }

    private void pintarEstadoGeneral(int sinLeer) {
        if (sinLeer > 0) {
            textoEstado.setText(getString(R.string.avisos_sin_leer_titulo, sinLeer));
            textoEstado.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_aviso, 0, 0, 0);
            textoEstado.getCompoundDrawablesRelative()[0].setTint(ContextCompat.getColor(this, R.color.leve_acento));
        } else {
            textoEstado.setText(R.string.todo_en_orden);
            textoEstado.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_ok, 0, 0, 0);
            textoEstado.getCompoundDrawablesRelative()[0].setTint(ContextCompat.getColor(this, R.color.estado_ok));
        }
    }

    // ------------------------------------------------------------------ mapa

    private void pintarMapa(List<Andador> lista) {
        mapa.getOverlays().clear();
        MapaUtil.atribucion(mapa, Tema.esNoche(this));
        List<GeoPoint> puntos = new ArrayList<>();
        // 1) Zonas seguras (debajo de los marcadores para no tapar sus pulsaciones)
        for (Andador a : lista) {
            Polygon zona = MapaUtil.circuloZona(this, mapa, a);
            if (zona != null) mapa.getOverlays().add(zona);
        }
        // 2) Un marcador por andador; al pulsarlo se abre SU mapa (pestaña Ubicación)
        for (Andador a : lista) {
            GeoPoint p = MapaUtil.punto(a);
            if (p == null) continue;
            puntos.add(p);
            Marker m = new Marker(mapa);
            m.setPosition(p);
            m.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
            m.setTitle(a.persona.nombre.isEmpty() ? a.nombreVisible() : a.persona.nombre);
            m.setIcon(MapaUtil.marcador(this, a, null));
            m.setOnMarkerClickListener((marker, mv) -> {
                abrirAndador(a.id, AndadorDetalleActivity.PESTANA_UBICACION);
                return true;
            });
            mapa.getOverlays().add(m);
            if (!a.persona.fotoUrl.isEmpty()) {
                // La foto se descarga aparte y se cambia el icono cuando llega
                Glide.with(this).asBitmap().load(a.persona.fotoUrl).circleCrop().into(new CustomTarget<android.graphics.Bitmap>(160, 160) {
                    @Override
                    public void onResourceReady(@NonNull android.graphics.Bitmap foto, Transition<? super android.graphics.Bitmap> t) {
                        m.setIcon(MapaUtil.marcador(MainActivity.this, a, foto));
                        mapa.invalidate();
                    }

                    @Override
                    public void onLoadCleared(android.graphics.drawable.Drawable d) { }
                });
            }
        }
        textoSinUbicacion.setVisibility(puntos.isEmpty() && !andadores.isEmpty() ? View.VISIBLE : View.GONE);
        if (!mapaEncuadrado && !puntos.isEmpty()) {
            MapaUtil.encuadrar(mapa, puntos);
            mapaEncuadrado = true;
        }
        mapa.invalidate();
    }

    private void encuadrarMapa() {
        List<GeoPoint> puntos = new ArrayList<>();
        for (Andador a : andadores) if (coincide(a) && MapaUtil.punto(a) != null) puntos.add(MapaUtil.punto(a));
        if (puntos.isEmpty()) aviso(R.string.sin_ubicacion_aun);
        else MapaUtil.encuadrar(mapa, puntos);
    }

    // ------------------------------------------------------------------ acciones

    private void abrirAndador(String id) {
        abrirAndador(id, AndadorDetalleActivity.PESTANA_RESUMEN);
    }

    private void abrirAndador(String id, int pestana) {
        startActivity(new Intent(this, AndadorDetalleActivity.class)
                .putExtra(AndadorDetalleActivity.EXTRA_ID, id)
                .putExtra(AndadorDetalleActivity.EXTRA_PESTANA, pestana));
    }

    private void comprobarPermisoNotificaciones() {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this,
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            if (shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
                new MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.notificaciones)
                        .setMessage(R.string.permiso_notificaciones_explicacion)
                        .setPositiveButton(R.string.permitir, (d, w) -> pedirNotificaciones.launch(Manifest.permission.POST_NOTIFICATIONS))
                        .setNegativeButton(R.string.ahora_no, null)
                        .show();
            } else {
                pedirNotificaciones.launch(Manifest.permission.POST_NOTIFICATIONS);
            }
        } else {
            arrancarVigilancia();
        }
    }

    private void arrancarVigilancia() {
        if (Ajustes.booleano(this, Ajustes.VIGILANCIA, true)) MonitorService.iniciar(this);
    }
}