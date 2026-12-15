package com.example.andatech;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.util.Patterns;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.DrawableRes;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.andatech.datos.ContadorNoLeidos;
import com.example.andatech.datos.FotoRepositorio;
import com.example.andatech.datos.Repositorio;
import com.example.andatech.modelo.Usuario;
import com.example.andatech.servicio.MonitorService;
import com.example.andatech.ui.adaptadores.AccesoAdapter;
import com.example.andatech.util.Avatar;
import com.example.andatech.util.FilaDato;
import com.example.andatech.util.Formato;
import com.example.andatech.util.ImagenUtil;
import com.example.andatech.util.Texto;
import com.firebase.ui.auth.AuthUI;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.MaterialAutoCompleteTextView;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.google.firebase.auth.AuthCredential;
import com.google.firebase.auth.EmailAuthProvider;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.auth.UserInfo;
import com.google.firebase.auth.UserProfileChangeRequest;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.ListenerRegistration;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * PERFIL del cuidador con sesión iniciada. Los datos vienen de Firebase Auth y del documento
 * usuarios/{uid} (en TIEMPO REAL). Se pueden cambiar TODOS: foto, nombre, teléfono,
 * parentesco, centro, correo y contraseña; y las preferencias de notificación.
 */
public class PerfilActivity extends BaseActivity {
    private static final String[] PREFERENCIAS = {"notifCaidas", "notifSos", "notifTemperatura",
            "notifBateria", "notifZona", "notifObstaculos", "notifOtros"};
    private static final int[] ICONOS_PREFERENCIAS = {R.drawable.ic_caida, R.drawable.ic_sos, R.drawable.ic_temperatura,
            R.drawable.ic_bateria_baja, R.drawable.ic_zona, R.drawable.ic_obstaculo, R.drawable.ic_notificaciones};
    private static final int[] TEXTOS_PREFERENCIAS = {R.string.pref_caidas, R.string.pref_sos, R.string.pref_temperatura,
            R.string.pref_bateria, R.string.pref_zona, R.string.pref_obstaculos, R.string.pref_otros};

    private Usuario usuario;
    private ListenerRegistration escuchaUsuario, escuchaAccesos;
    private ContadorNoLeidos contador;
    private final AccesoAdapter accesos = new AccesoAdapter();
    private Uri fotoCamara;

    private final ActivityResultLauncher<PickVisualMediaRequest> galeria = registerForActivityResult(
            new ActivityResultContracts.PickVisualMedia(), uri -> {
                if (uri != null) subirFoto(uri);
            });
    private final ActivityResultLauncher<Uri> camara = registerForActivityResult(
            new ActivityResultContracts.TakePicture(), ok -> {
                if (Boolean.TRUE.equals(ok) && fotoCamara != null) subirFoto(fotoCamara);
            });
    private final ActivityResultLauncher<String> permisoCamara = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), concedido -> {
                if (Boolean.TRUE.equals(concedido)) abrirCamara();
                else aviso(R.string.permiso_denegado_ajustes);
            });

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.pagina_perfil);
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        configurarToolbar(toolbar, findViewById(R.id.appBar), true);

        prepararKpi(R.id.kpiAndadoresPerfil, R.drawable.ic_andar, R.string.mis_andadores);
        prepararKpi(R.id.kpiAvisosPerfil, R.drawable.ic_notificaciones, R.string.sin_leer);

        RecyclerView lista = findViewById(R.id.listaAccesos);
        lista.setLayoutManager(new LinearLayoutManager(this));
        lista.setAdapter(accesos);

        findViewById(R.id.btnCambiarFotoPerfil).setOnClickListener(v -> elegirFoto());
        findViewById(R.id.fotoPerfil).setOnClickListener(v -> elegirFoto());
        findViewById(R.id.btnEditarPerfil).setOnClickListener(v -> editarDatos());
        findViewById(R.id.btnCambiarContrasena).setOnClickListener(v -> startActivity(new Intent(this, CambiarContrasenaActivity.class)));
        findViewById(R.id.btnCambiarCorreo).setOnClickListener(v -> cambiarCorreo());
        findViewById(R.id.btnVerificarCorreo).setOnClickListener(v -> {
            FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
            if (u != null) u.sendEmailVerification().addOnCompleteListener(this, t ->
                    aviso(t.isSuccessful() ? R.string.verificacion_enviada : R.string.error_autentificacion));
        });
        findViewById(R.id.btnAjustesPerfil).setOnClickListener(v -> startActivity(new Intent(this, AjustesActivity.class)));
        findViewById(R.id.btnCerrarSesionPerfil).setOnClickListener(v -> cerrarSesion());
        prepararPreferencias();
        pintarAuth();
    }

    @Override
    protected void onStart() {
        super.onStart();
        // Documento del usuario en TIEMPO REAL
        escuchaUsuario = Repositorio.usuario().addSnapshotListener((d, e) -> {
            if (d == null || !d.exists()) return;
            usuario = Usuario.desdeDocumento(d);
            pintarUsuario();
        });
        escuchaAccesos = Repositorio.ultimosAccesos(15).addSnapshotListener((snap, e) -> {
            if (snap != null) {
                List<DocumentSnapshot> filtrados = new ArrayList<>();
                for (DocumentSnapshot doc : snap.getDocuments()) {
                    if (doc.getData() != null && doc.getData().containsValue("sesion_guardada")) continue;
                    filtrados.add(doc);
                    if (filtrados.size() == 5) break;
                }
                accesos.mostrar(filtrados);
            }
        });
        contador = new ContadorNoLeidos().iniciar(n -> kpi(R.id.kpiAvisosPerfil, String.valueOf(n)));
        Repositorio.misAndadoresSinOrden().get().addOnSuccessListener(this, snap ->
                kpi(R.id.kpiAndadoresPerfil, String.valueOf(snap.size())));
    }

    @Override
    protected void onStop() {
        if (escuchaUsuario != null) escuchaUsuario.remove();
        if (escuchaAccesos != null) escuchaAccesos.remove();
        if (contador != null) contador.detener();
        super.onStop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Al volver de verificar el correo en otra app se recarga el usuario de Auth
        FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
        if (u != null) u.reload().addOnCompleteListener(this, t -> pintarAuth());
    }

    private void prepararKpi(int id, @DrawableRes int icono, @StringRes int texto) {
        View k = findViewById(id);
        ((ImageView) k.findViewById(R.id.iconoKpi)).setImageResource(icono);
        ((TextView) k.findViewById(R.id.etiquetaKpi)).setText(texto);
    }

    private void kpi(int id, String valor) {
        ((TextView) findViewById(id).findViewById(R.id.valorKpi)).setText(valor);
    }

    // ------------------------------------------------------------------ pintar

    private void pintarAuth() {
        FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
        if (u == null) return;
        ((TextView) findViewById(R.id.correoPerfil)).setText(u.getEmail());
        String proveedor = proveedor(u);
        int textoProveedor = "google.com".equals(proveedor) ? R.string.metodo_google
                : "facebook.com".equals(proveedor) ? R.string.metodo_facebook : R.string.metodo_correo;
        ((TextView) findViewById(R.id.proveedorPerfil)).setText(textoProveedor);
        boolean conContrasena = "password".equals(proveedor);
        TextView verificado = findViewById(R.id.verificadoPerfil);
        verificado.setText(u.isEmailVerified() || !conContrasena ? R.string.correo_verificado : R.string.correo_sin_verificar);
        findViewById(R.id.btnCambiarContrasena).setVisibility(conContrasena ? View.VISIBLE : View.GONE);
        findViewById(R.id.btnCambiarCorreo).setVisibility(conContrasena ? View.VISIBLE : View.GONE);
        findViewById(R.id.btnVerificarCorreo).setVisibility(conContrasena && !u.isEmailVerified() ? View.VISIBLE : View.GONE);
        ((TextView) findViewById(R.id.textoSeguridad)).setText(conContrasena ? getString(R.string.seguridad_correo)
                : getString(R.string.seguridad_proveedor, getString(textoProveedor)));
        if (usuario == null) {
            String nombre = u.getDisplayName() == null ? "" : u.getDisplayName();
            ((TextView) findViewById(R.id.nombrePerfil)).setText(nombre);
            Avatar.mostrar(findViewById(R.id.fotoPerfil), findViewById(R.id.inicialesPerfil),
                    u.getPhotoUrl() == null ? "" : u.getPhotoUrl().toString(), nombre);
        }
    }

    /** Proveedor con el que se muestra la cuenta: Google, Facebook (sin contraseña) o correo. */
    private static String proveedor(FirebaseUser u) {
        boolean contrasena = false, facebook = false;
        for (UserInfo info : u.getProviderData()) {
            String p = info.getProviderId();
            if ("google.com".equals(p)) return p;
            if ("password".equals(p)) contrasena = true;
            if ("facebook.com".equals(p)) facebook = true;
        }
        return facebook && !contrasena ? "facebook.com" : "password";
    }

    private void pintarUsuario() {
        FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
        String nombre = !usuario.nombre.isEmpty() ? usuario.nombre : (u != null && u.getDisplayName() != null ? u.getDisplayName() : "");
        ((TextView) findViewById(R.id.nombrePerfil)).setText(nombre);
        String foto = usuario.fotoVisible();
        if (foto.isEmpty() && u != null && u.getPhotoUrl() != null) foto = u.getPhotoUrl().toString();
        Avatar.mostrar(findViewById(R.id.fotoPerfil), findViewById(R.id.inicialesPerfil), foto, nombre);
        ((TextView) findViewById(R.id.rolPerfil)).setText(usuario.parentesco.isEmpty() ? getString(R.string.cuidador)
                : getString(R.string.cuidador_x, usuario.parentesco));

        LinearLayout datos = findViewById(R.id.datosPerfil);
        datos.removeAllViews();
        String guion = getString(R.string.guion);
        FilaDato.anadir(datos, R.drawable.ic_persona, getString(R.string.nombre), nombre.isEmpty() ? guion : nombre);
        FilaDato.anadir(datos, R.drawable.ic_correo, getString(R.string.correo_electronico), u == null || u.getEmail() == null ? guion : u.getEmail());
        FilaDato.anadir(datos, R.drawable.ic_llamar, getString(R.string.telefono), usuario.telefono.isEmpty() ? guion : usuario.telefono);
        FilaDato.anadir(datos, R.drawable.ic_cuidadores, getString(R.string.parentesco), usuario.parentesco.isEmpty() ? guion : usuario.parentesco);
        FilaDato.anadir(datos, R.drawable.ic_inicio, getString(R.string.centro_residencia), usuario.centro.isEmpty() ? guion : usuario.centro);
        if (usuario.fechaRegistro != null)
            FilaDato.anadir(datos, R.drawable.ic_calendario, getString(R.string.miembro_desde), Formato.fecha(usuario.fechaRegistro));
        if (usuario.ultimoAcceso != null)
            FilaDato.anadir(datos, R.drawable.ic_reloj, getString(R.string.ultimo_acceso), Formato.fechaHora(usuario.ultimoAcceso));
        if (!usuario.dispositivo.isEmpty())
            FilaDato.anadir(datos, R.drawable.ic_sensores, getString(R.string.dispositivo), usuario.dispositivo);

        // Preferencias
        LinearLayout prefs = findViewById(R.id.preferenciasPerfil);
        for (int i = 0; i < PREFERENCIAS.length && i < prefs.getChildCount(); i++) {
            MaterialSwitch s = prefs.getChildAt(i).findViewById(R.id.interruptor);
            boolean valor = usuario.preferencia(PREFERENCIAS[i], !"notifObstaculos".equals(PREFERENCIAS[i]));
            if (s.isChecked() != valor) {
                s.setTag("pintando");
                s.setChecked(valor);
                s.setTag(null);
            }
        }
    }

    private void prepararPreferencias() {
        LinearLayout prefs = findViewById(R.id.preferenciasPerfil);
        for (int i = 0; i < PREFERENCIAS.length; i++) {
            View fila = LayoutInflater.from(this).inflate(R.layout.fila_interruptor, prefs, false);
            ((ImageView) fila.findViewById(R.id.iconoInterruptor)).setImageResource(ICONOS_PREFERENCIAS[i]);
            ((TextView) fila.findViewById(R.id.textoInterruptor)).setText(TEXTOS_PREFERENCIAS[i]);
            MaterialSwitch s = fila.findViewById(R.id.interruptor);
            s.setChecked(!"notifObstaculos".equals(PREFERENCIAS[i]));
            final String clave = PREFERENCIAS[i];
            s.setOnCheckedChangeListener((b, marcado) -> {
                if (b.getTag() != null) return;   // cambio hecho por código
                Map<String, Object> prefsMapa = new HashMap<>();
                prefsMapa.put(clave, marcado);
                Map<String, Object> campos = new HashMap<>();
                campos.put("preferencias", prefsMapa);
                Repositorio.guardarPerfil(campos);
            });
            fila.setOnClickListener(v -> s.toggle());
            prefs.addView(fila);
        }
    }

    // ------------------------------------------------------------------ foto

    private void elegirFoto() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.cambiar_foto)
                .setItems(new CharSequence[]{getString(R.string.camara), getString(R.string.galeria)}, (d, i) -> {
                    if (i == 0) {
                        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) abrirCamara();
                        else permisoCamara.launch(Manifest.permission.CAMERA);
                    } else {
                        galeria.launch(new PickVisualMediaRequest.Builder()
                                .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE).build());
                    }
                })
                .show();
    }

    private void abrirCamara() {
        try {
            File dir = new File(getCacheDir(), "fotos");
            if (!dir.exists() && !dir.mkdirs()) throw new IllegalStateException("cache");
            fotoCamara = FileProvider.getUriForFile(this, getPackageName() + ".archivos", new File(dir, "perfil.jpg"));
            camara.launch(fotoCamara);
        } catch (Exception e) {
            aviso(R.string.sin_app_para_abrir);
        }
    }

    /** Sube la foto a Storage (o miniatura en Firestore si no hay Storage) y actualiza Auth. */
    private void subirFoto(Uri uri) {
        Bitmap bmp;
        try {
            bmp = ImagenUtil.leer(this, uri, 800);
        } catch (Exception e) {
            aviso(explicarError(e));
            return;
        }
        findViewById(R.id.progresoPerfil).setVisibility(View.VISIBLE);
        FotoRepositorio.subir(bmp, "usuarios/" + Repositorio.uid() + "/perfil_" + System.currentTimeMillis() + ".jpg",
                new FotoRepositorio.Resultado() {
                    @Override
                    public void listo(String url, boolean enStorage) {
                        Map<String, Object> campos = new HashMap<>();
                        campos.put("fotoUrl", url);
                        Repositorio.guardarPerfil(campos);
                        FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
                        if (enStorage && u != null)
                            u.updateProfile(new UserProfileChangeRequest.Builder().setPhotoUri(Uri.parse(url)).build());
                        findViewById(R.id.progresoPerfil).setVisibility(View.GONE);
                        aviso(R.string.foto_actualizada);
                    }

                    @Override
                    public void error(Exception e) {
                        findViewById(R.id.progresoPerfil).setVisibility(View.GONE);
                        aviso(explicarError(e));
                    }
                });
    }

    // ------------------------------------------------------------------ editar datos

    private void editarDatos() {
        View vista = LayoutInflater.from(this).inflate(R.layout.dialogo_perfil, null);
        TextInputLayout campoNombre = vista.findViewById(R.id.campoNombrePerfil);
        TextInputEditText nombre = vista.findViewById(R.id.editNombrePerfil);
        TextInputEditText telefono = vista.findViewById(R.id.editTelefonoPerfil);
        MaterialAutoCompleteTextView parentesco = vista.findViewById(R.id.editParentescoPerfil);
        TextInputEditText centro = vista.findViewById(R.id.editCentroPerfil);
        parentesco.setSimpleItems(R.array.parentescos);
        if (usuario != null) {
            nombre.setText(usuario.nombre);
            telefono.setText(usuario.telefono);
            parentesco.setText(usuario.parentesco, false);
            centro.setText(usuario.centro);
        }
        androidx.appcompat.app.AlertDialog d = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.editar_datos)
                .setView(vista)
                .setPositiveButton(R.string.guardar, null)
                .setNegativeButton(R.string.cancelar, null)
                .create();
        d.setOnShowListener(x -> d.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener(b -> {
            String n = Texto.limpio(nombre.getText());
            if (n.isEmpty()) {
                campoNombre.setError(getString(R.string.campo_obligatorio));
                return;
            }
            Map<String, Object> campos = new HashMap<>();
            campos.put("nombre", n);
            campos.put("nombreBusqueda", Texto.normalizar(n));
            campos.put("telefono", Texto.limpio(telefono.getText()));
            campos.put("parentesco", Texto.limpio(parentesco.getText()));
            campos.put("centro", Texto.limpio(centro.getText()));
            Repositorio.guardarPerfil(campos)
                    .addOnSuccessListener(this, v -> aviso(R.string.datos_guardados))
                    .addOnFailureListener(this, e -> aviso(explicarError(e)));
            FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
            if (u != null) u.updateProfile(new UserProfileChangeRequest.Builder().setDisplayName(n).build());
            d.dismiss();
        }));
        d.show();
    }

    /** Cambio de correo: reautenticación + verifyBeforeUpdateEmail (se confirma en el correo nuevo). */
    private void cambiarCorreo() {
        FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
        if (u == null || u.getEmail() == null) return;
        View vista = LayoutInflater.from(this).inflate(R.layout.dialogo_correo, null);
        TextInputLayout campoCorreo = vista.findViewById(R.id.campoNuevoCorreo);
        TextInputLayout campoClave = vista.findViewById(R.id.campoContrasenaCorreo);
        TextInputEditText correo = vista.findViewById(R.id.editNuevoCorreo);
        TextInputEditText clave = vista.findViewById(R.id.editContrasenaCorreo);
        androidx.appcompat.app.AlertDialog d = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.cambiar_correo)
                .setMessage(R.string.cambiar_correo_texto)
                .setView(vista)
                .setPositiveButton(R.string.enviar, null)
                .setNegativeButton(R.string.cancelar, null)
                .create();
        d.setOnShowListener(x -> d.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener(b -> {
            String nuevo = Texto.limpio(correo.getText());
            String c = clave.getText() == null ? "" : clave.getText().toString();
            campoCorreo.setError(null);
            campoClave.setError(null);
            if (!Patterns.EMAIL_ADDRESS.matcher(nuevo).matches()) {
                campoCorreo.setError(getString(R.string.correo_no_valido));
                return;
            }
            if (c.isEmpty()) {
                campoClave.setError(getString(R.string.campo_obligatorio));
                return;
            }
            AuthCredential cred = EmailAuthProvider.getCredential(u.getEmail(), c);
            u.reauthenticate(cred)
                    .continueWithTask(t -> {
                        if (!t.isSuccessful()) throw t.getException();
                        return u.verifyBeforeUpdateEmail(nuevo);
                    })
                    .addOnSuccessListener(this, v -> {
                        d.dismiss();
                        new MaterialAlertDialogBuilder(this)
                                .setTitle(R.string.revisa_correo)
                                .setMessage(getString(R.string.correo_cambio_enviado, nuevo))
                                .setPositiveButton(R.string.aceptar, null)
                                .show();
                    })
                    .addOnFailureListener(this, e -> {
                        if (e instanceof FirebaseAuthRecentLoginRequiredException) aviso(R.string.vuelve_a_entrar);
                        else campoClave.setError(getString(R.string.credenciales_incorrectas));
                    });
        }));
        d.show();
    }

    private void cerrarSesion() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.cerrar_sesion)
                .setMessage(R.string.seguro_cerrar_sesion)
                .setPositiveButton(R.string.cerrar_sesion, (d, w) -> {
                    MonitorService.parar(this);
                    Intent i = new Intent(this, LoginActivity.class);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                    if (com.example.andatech.util.SesionFacebook.disponible(this)) {
                        // FirebaseUI cierra la sesión de Firebase, de Google y de Facebook
                        AuthUI.getInstance().signOut(this).addOnCompleteListener(t -> startActivity(i));
                    } else {
                        com.google.firebase.auth.FirebaseAuth.getInstance().signOut();
                        startActivity(i);
                    }
                })
                .setNegativeButton(R.string.cancelar, null)
                .show();
    }
}