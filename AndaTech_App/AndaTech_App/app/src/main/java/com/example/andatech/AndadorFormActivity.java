package com.example.andatech;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;

import com.bumptech.glide.Glide;
import com.example.andatech.datos.FotoRepositorio;
import com.example.andatech.datos.Repositorio;
import com.example.andatech.modelo.Andador;
import com.example.andatech.modelo.Contacto;
import com.example.andatech.modelo.Persona;
import com.example.andatech.util.Avatar;
import com.example.andatech.util.ImagenUtil;
import com.example.andatech.util.QrUtil;
import com.example.andatech.util.Texto;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.MaterialAutoCompleteTextView;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.google.firebase.firestore.FirebaseFirestoreException;
import com.journeyapps.barcodescanner.ScanContract;
import com.journeyapps.barcodescanner.ScanOptions;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Alta y edición de un andador y de la persona mayor que lo usa.
 *  - Un andador SOLO se añade escaneando su CÓDIGO QR con la cámara (ZXing): el QR trae el ID y
 *    el código de vinculación, que no se pueden escribir a mano (evita andadores inventados).
 *  - Foto de la persona con la CÁMARA (permiso CAMERA en tiempo de ejecución) o la GALERÍA.
 *  - Contactos de emergencia editables o importados de la AGENDA (intención ACTION_PICK).
 *  - Datos clínicos guardados como listas dentro del documento.
 */
public class AndadorFormActivity extends BaseActivity {
    public static final String EXTRA_ID = "andadorId";
    public static final String EXTRA_SECCION_MEDICA = "seccionMedica";
    private static final String ESTADO_FOTO = "fotoUri";
    private static final String ESTADO_QUITAR = "quitarFoto";
    private static final String ESTADO_CONTACTOS = "contactos";
    private static final String ESTADO_CARGADO = "cargado";

    private String idEdicion;
    private Andador original;
    private Uri fotoUri;           // foto nueva elegida (galería o cámara)
    private Uri fotoCamara;        // fichero temporal para la cámara
    private boolean escaneoPendiente;   // el permiso de cámara se pidió para escanear el QR (no para la foto)
    private boolean quitarFoto = false;
    private boolean cargado = false;

    private TextInputEditText idAndador, codigo, nombrePersona, edad, alergias, enfermedades, medicacion, notas, nombreAndador;
    private MaterialAutoCompleteTextView dependencia, grupo, modelo;
    private ChipGroup chipsSexo;
    private LinearLayout contenedorContactos;

    // ---- Lanzadores de resultados (intenciones) y PERMISOS en tiempo de ejecución
    private final ActivityResultLauncher<ScanOptions> escanear = registerForActivityResult(new ScanContract(), r -> {
        if (r.getContents() == null) return;   // cancelado: el usuario puede volver a intentarlo
        ponerQr(QrUtil.interpretar(r.getContents()));
    });

    private final ActivityResultLauncher<PickVisualMediaRequest> galeria = registerForActivityResult(
            new ActivityResultContracts.PickVisualMedia(), uri -> {
                if (uri != null) ponerFoto(uri);
            });

    private final ActivityResultLauncher<Uri> camara = registerForActivityResult(
            new ActivityResultContracts.TakePicture(), ok -> {
                if (Boolean.TRUE.equals(ok) && fotoCamara != null) ponerFoto(fotoCamara);
            });

    private final ActivityResultLauncher<String> permisoCamara = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), concedido -> {
                boolean paraEscanear = escaneoPendiente;
                escaneoPendiente = false;
                if (Boolean.TRUE.equals(concedido)) {
                    if (paraEscanear) abrirEscaner();
                    else abrirCamara();
                } else permisoDenegado();
            });

    private final ActivityResultLauncher<Intent> agenda = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), r -> {
                if (r.getResultCode() == RESULT_OK && r.getData() != null && r.getData().getData() != null)
                    importarContacto(r.getData().getData());
            });

    @Override
    protected void onCreate(@Nullable Bundle estado) {
        super.onCreate(estado);
        setContentView(R.layout.pagina_andador_form);
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        configurarToolbar(toolbar, findViewById(R.id.appBar), true);

        idAndador = findViewById(R.id.idAndador);
        codigo = findViewById(R.id.codigoVinculacion);
        nombrePersona = findViewById(R.id.nombrePersona);
        edad = findViewById(R.id.edadPersona);
        alergias = findViewById(R.id.alergiasPersona);
        enfermedades = findViewById(R.id.enfermedadesPersona);
        medicacion = findViewById(R.id.medicacionPersona);
        notas = findViewById(R.id.notasPersona);
        nombreAndador = findViewById(R.id.nombreAndador);
        dependencia = findViewById(R.id.dependenciaPersona);
        grupo = findViewById(R.id.grupoSanguineo);
        modelo = findViewById(R.id.modeloAndador);
        chipsSexo = findViewById(R.id.chipsSexo);
        contenedorContactos = findViewById(R.id.contenedorContactos);

        dependencia.setSimpleItems(R.array.niveles_dependencia);
        grupo.setSimpleItems(R.array.grupos_sanguineos);
        modelo.setSimpleItems(R.array.modelos_andador);

        // Abierta desde el QR con la cámara del sistema (andatech://andador/{id}?codigo=...)
        if (com.google.firebase.auth.FirebaseAuth.getInstance().getCurrentUser() == null) {
            startActivity(new Intent(this, LoginActivity.class));
            finish();
            return;
        }
        idEdicion = getIntent().getStringExtra(EXTRA_ID);
        boolean edicion = idEdicion != null;
        ((TextView) findViewById(R.id.tituloForm)).setText(edicion ? R.string.editar_andador : R.string.anadir_andador);
        ((TextView) findViewById(R.id.subtituloForm)).setText(edicion ? R.string.editar_andador_texto : R.string.anadir_andador_texto);
        findViewById(R.id.tarjetaQr).setVisibility(edicion ? View.GONE : View.VISIBLE);

        findViewById(R.id.btnEscanearQr).setOnClickListener(v -> lanzarEscaner());
        // El ID y el código solo se rellenan desde el QR: tocarlos abre el escáner
        idAndador.setOnClickListener(v -> lanzarEscaner());
        codigo.setOnClickListener(v -> lanzarEscaner());
        findViewById(R.id.btnGaleriaForm).setOnClickListener(v -> galeria.launch(new PickVisualMediaRequest.Builder()
                .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE).build()));
        findViewById(R.id.btnCamaraForm).setOnClickListener(v -> pedirCamara());
        findViewById(R.id.btnCambiarFoto).setOnClickListener(v -> elegirOrigenFoto());
        findViewById(R.id.btnQuitarFoto).setOnClickListener(v -> {
            fotoUri = null;
            quitarFoto = true;
            pintarFoto();
        });
        findViewById(R.id.btnAnadirContacto).setOnClickListener(v -> anadirFilaContacto(new Contacto()));
        findViewById(R.id.btnImportarContacto).setOnClickListener(v -> {
            try {
                agenda.launch(new Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI));
            } catch (Exception e) {
                aviso(R.string.sin_app_para_abrir);
            }
        });
        findViewById(R.id.btnGuardarForm).setOnClickListener(v -> guardar());
        nombrePersona.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(android.text.Editable s) {
                if (fotoUri == null && (original == null || original.persona.fotoUrl.isEmpty() || quitarFoto)) pintarFoto();
            }
        });

        // ---- Restaurar el estado tras girar la pantalla (CICLO DE VIDA)
        if (estado != null) {
            String f = estado.getString(ESTADO_FOTO);
            fotoUri = f == null ? null : Uri.parse(f);
            quitarFoto = estado.getBoolean(ESTADO_QUITAR);
            cargado = estado.getBoolean(ESTADO_CARGADO);
            ArrayList<String> filas = estado.getStringArrayList(ESTADO_CONTACTOS);
            if (filas != null) for (String fila : filas) anadirFilaContacto(desdeTexto(fila));
        }
        Uri enlace = getIntent().getData();
        if (!edicion && estado == null) {
            if (enlace != null) ponerQr(QrUtil.interpretar(enlace.toString()));   // QR leído con la cámara del sistema
            else idAndador.post(this::lanzarEscaner);                            // "+" → se abre directamente el escáner
        }
        if (edicion && !cargado) cargarAndador();
        else if (edicion) Repositorio.andador(idEdicion).get().addOnSuccessListener(this, d -> {
            if (d.exists()) original = Andador.desdeDocumento(d);
            pintarFoto();
        });
        else if (estado == null) anadirFilaContacto(new Contacto("", "", "", true));
        pintarFoto();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (fotoUri != null) outState.putString(ESTADO_FOTO, fotoUri.toString());
        outState.putBoolean(ESTADO_QUITAR, quitarFoto);
        outState.putBoolean(ESTADO_CARGADO, cargado);
        ArrayList<String> filas = new ArrayList<>();
        for (Contacto c : leerContactos(false)) filas.add(aTexto(c));
        outState.putStringArrayList(ESTADO_CONTACTOS, filas);
    }

    @Override
    protected boolean usarMenuPrincipal() {
        return false;   // formulario: solo flecha de volver para no perder lo escrito
    }

    // ------------------------------------------------------------------ QR

    private void lanzarEscaner() {
        if (idEdicion != null) return;
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            abrirEscaner();
        } else if (shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.permiso_camara)
                    .setMessage(R.string.permiso_camara_texto)
                    .setPositiveButton(R.string.permitir, (d, w) -> {
                        escaneoPendiente = true;
                        permisoCamara.launch(Manifest.permission.CAMERA);
                    })
                    .setNegativeButton(R.string.ahora_no, null)
                    .show();
        } else {
            escaneoPendiente = true;
            permisoCamara.launch(Manifest.permission.CAMERA);
        }
    }

    private void abrirEscaner() {
        escanear.launch(new ScanOptions()
                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setPrompt(getString(R.string.escanear_qr_prompt))
                .setBeepEnabled(true)
                .setOrientationLocked(false));
    }

    /** Rellena ID y código con lo leído en el QR (solo se aceptan QR de AndaTech con código). */
    private void ponerQr(@Nullable QrUtil.ContenidoQr qr) {
        TextView estadoVinculo = findViewById(R.id.estadoVinculo);
        if (qr == null) {
            aviso(R.string.qr_no_valido);
            return;
        }
        if (qr.codigo == null || !qr.codigo.trim().matches("[A-Za-z0-9]{4,12}")) {
            aviso(R.string.qr_sin_codigo);
            return;
        }
        idAndador.setText(qr.andadorId);
        codigo.setText(qr.codigo.trim().toUpperCase(java.util.Locale.ROOT));
        ((TextInputLayout) findViewById(R.id.campoIdAndador)).setError(null);
        ((TextInputLayout) findViewById(R.id.campoCodigo)).setError(null);
        estadoVinculo.setText(getString(R.string.qr_leido, qr.andadorId));
        estadoVinculo.setTextColor(ContextCompat.getColor(this, R.color.estado_ok));
        ((MaterialButton) findViewById(R.id.btnEscanearQr)).setText(R.string.escanear_otro_qr);
        if (Texto.vacio(nombreAndador.getText())) nombreAndador.setText(getString(R.string.andador_de_x, qr.andadorId));
        if (Texto.vacio(nombrePersona.getText())) nombrePersona.requestFocus();
    }

    // ------------------------------------------------------------------ carga (edición)

    private void cargarAndador() {
        mostrarProgreso(true);
        Repositorio.andador(idEdicion).get().addOnSuccessListener(this, d -> {
            mostrarProgreso(false);
            if (!d.exists()) {
                finish();
                return;
            }
            original = Andador.desdeDocumento(d);
            cargado = true;
            Persona p = original.persona;
            nombrePersona.setText(p.nombre);
            edad.setText(p.edad > 0 ? String.valueOf(p.edad) : "");
            if (Persona.SEXO_MUJER.equals(p.sexo)) chipsSexo.check(R.id.chipMujer);
            else if (Persona.SEXO_HOMBRE.equals(p.sexo)) chipsSexo.check(R.id.chipHombre);
            else if (!p.sexo.isEmpty()) chipsSexo.check(R.id.chipOtro);
            dependencia.setText(p.nivelDependencia, false);
            grupo.setText(p.grupoSanguineo, false);
            alergias.setText(Texto.unir(p.alergias));
            enfermedades.setText(Texto.unir(p.enfermedades));
            medicacion.setText(Texto.unir(p.medicacion));
            notas.setText(p.notasMedicas);
            nombreAndador.setText(original.nombre);
            modelo.setText(original.modelo, false);
            TextView info = findViewById(R.id.infoIdAndador);
            info.setVisibility(View.VISIBLE);
            info.setText(getString(R.string.id_y_codigo, original.id, original.codigoVinculacion));
            contenedorContactos.removeAllViews();
            for (Contacto c : p.contactos) anadirFilaContacto(c);
            pintarFoto();
            if (getIntent().getBooleanExtra(EXTRA_SECCION_MEDICA, false)) {
                View medica = findViewById(R.id.tarjetaMedica);
                medica.post(() -> ((androidx.core.widget.NestedScrollView) findViewById(R.id.scrollForm)).smoothScrollTo(0, medica.getTop()));
            }
        }).addOnFailureListener(this, e -> {
            mostrarProgreso(false);
            aviso(explicarError(e));
        });
    }

    // ------------------------------------------------------------------ foto

    private void elegirOrigenFoto() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.cambiar_foto)
                .setItems(new CharSequence[]{getString(R.string.camara), getString(R.string.galeria)}, (d, i) -> {
                    if (i == 0) pedirCamara();
                    else galeria.launch(new PickVisualMediaRequest.Builder()
                            .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE).build());
                })
                .show();
    }

    /** PERMISO de cámara: se explica primero si el usuario ya lo denegó una vez. */
    private void pedirCamara() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            abrirCamara();
        } else if (shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.permiso_camara)
                    .setMessage(R.string.permiso_camara_texto)
                    .setPositiveButton(R.string.permitir, (d, w) -> permisoCamara.launch(Manifest.permission.CAMERA))
                    .setNegativeButton(R.string.ahora_no, null)
                    .show();
        } else {
            permisoCamara.launch(Manifest.permission.CAMERA);
        }
    }

    private void abrirCamara() {
        try {
            File dir = new File(getCacheDir(), "fotos");
            if (!dir.exists() && !dir.mkdirs()) throw new IllegalStateException("cache");
            File f = new File(dir, "persona_" + System.currentTimeMillis() + ".jpg");
            fotoCamara = FileProvider.getUriForFile(this, getPackageName() + ".archivos", f);
            camara.launch(fotoCamara);
        } catch (Exception e) {
            aviso(R.string.sin_app_para_abrir);
        }
    }

    private void permisoDenegado() {
        com.google.android.material.snackbar.Snackbar.make(findViewById(R.id.raizForm), R.string.permiso_denegado_ajustes,
                        com.google.android.material.snackbar.Snackbar.LENGTH_LONG)
                .setAction(R.string.abrir_ajustes, v -> com.example.andatech.util.Intenciones.ajustesDeLaApp(this))
                .show();
    }

    private void ponerFoto(Uri uri) {
        fotoUri = uri;
        quitarFoto = false;
        pintarFoto();
    }

    private void pintarFoto() {
        android.widget.ImageView foto = findViewById(R.id.fotoForm);
        TextView iniciales = findViewById(R.id.inicialesForm);
        String nombre = Texto.limpio(nombrePersona.getText());
        if (fotoUri != null) {
            iniciales.setVisibility(View.INVISIBLE);
            foto.setVisibility(View.VISIBLE);
            Glide.with(this).load(fotoUri).circleCrop().into(foto);
        } else {
            String url = original == null || quitarFoto ? "" : original.persona.fotoUrl;
            Avatar.mostrar(foto, iniciales, url, nombre.isEmpty() ? "?" : nombre);
            if (url.isEmpty() && nombre.isEmpty()) iniciales.setText("+");
        }
        findViewById(R.id.btnQuitarFoto).setVisibility(fotoUri != null || (original != null && !original.persona.fotoUrl.isEmpty() && !quitarFoto)
                ? View.VISIBLE : View.GONE);
    }

    // ------------------------------------------------------------------ contactos

    private void anadirFilaContacto(Contacto c) {
        View fila = LayoutInflater.from(this).inflate(R.layout.item_contacto_form, contenedorContactos, false);
        ((TextInputEditText) fila.findViewById(R.id.nombreContactoForm)).setText(c.nombre);
        ((TextInputEditText) fila.findViewById(R.id.telefonoContactoForm)).setText(c.telefono);
        ((TextInputEditText) fila.findViewById(R.id.relacionContactoForm)).setText(c.relacion);
        MaterialCheckBox principal = fila.findViewById(R.id.principalContactoForm);
        principal.setSaveEnabled(false);
        principal.setChecked(c.principal);
        principal.setOnCheckedChangeListener((CompoundButton b, boolean marcado) -> {
            if (!marcado) return;
            // Solo puede haber un contacto principal
            for (int i = 0; i < contenedorContactos.getChildCount(); i++) {
                MaterialCheckBox otro = contenedorContactos.getChildAt(i).findViewById(R.id.principalContactoForm);
                if (otro != b) otro.setChecked(false);
            }
        });
        fila.findViewById(R.id.btnQuitarContactoForm).setOnClickListener(v -> contenedorContactos.removeView(fila));
        contenedorContactos.addView(fila);
    }

    private List<Contacto> leerContactos(boolean validar) {
        List<Contacto> lista = new ArrayList<>();
        boolean hayPrincipal = false;
        for (int i = 0; i < contenedorContactos.getChildCount(); i++) {
            View fila = contenedorContactos.getChildAt(i);
            String n = Texto.limpio(((TextInputEditText) fila.findViewById(R.id.nombreContactoForm)).getText());
            String t = Texto.limpio(((TextInputEditText) fila.findViewById(R.id.telefonoContactoForm)).getText());
            String r = Texto.limpio(((TextInputEditText) fila.findViewById(R.id.relacionContactoForm)).getText());
            boolean p = ((MaterialCheckBox) fila.findViewById(R.id.principalContactoForm)).isChecked();
            TextInputLayout campoTel = fila.findViewById(R.id.campoTelefonoContactoForm);
            campoTel.setError(null);
            if (validar) {
                if (n.isEmpty() && t.isEmpty()) continue;
                if (!t.matches("[+0-9 ()-]{6,20}")) {
                    campoTel.setError(getString(R.string.telefono_no_valido));
                    return null;
                }
            }
            hayPrincipal |= p;
            lista.add(new Contacto(n, t, r, p));
        }
        if (validar && !hayPrincipal && !lista.isEmpty()) lista.get(0).principal = true;
        return lista;
    }

    /** Lee nombre y número del contacto elegido (permiso temporal concedido por la agenda). */
    private void importarContacto(Uri uri) {
        String[] columnas = {ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER};
        try (Cursor c = getContentResolver().query(uri, columnas, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                Contacto nuevo = new Contacto(c.getString(0), c.getString(1), "", contenedorContactos.getChildCount() == 0);
                // Si la primera fila está vacía se reutiliza
                if (contenedorContactos.getChildCount() == 1 && leerContactos(false).get(0).telefono.isEmpty()) {
                    contenedorContactos.removeAllViews();
                    nuevo.principal = true;
                }
                anadirFilaContacto(nuevo);
            }
        } catch (Exception e) {
            aviso(R.string.no_se_pudo_leer_contacto);
        }
    }

    private static String aTexto(Contacto c) {
        return c.nombre.replace("|", " ") + "|" + c.telefono.replace("|", " ") + "|" + c.relacion.replace("|", " ") + "|" + c.principal;
    }

    private static Contacto desdeTexto(String s) {
        String[] p = s.split("\\|", -1);
        return new Contacto(p.length > 0 ? p[0] : "", p.length > 1 ? p[1] : "", p.length > 2 ? p[2] : "",
                p.length > 3 && Boolean.parseBoolean(p[3]));
    }

    // ------------------------------------------------------------------ guardar

    private void guardar() {
        TextInputLayout campoNombre = findViewById(R.id.campoNombrePersona);
        TextInputLayout campoAndador = findViewById(R.id.campoNombreAndador);
        TextInputLayout campoEdad = findViewById(R.id.campoEdad);
        TextInputLayout campoId = findViewById(R.id.campoIdAndador);
        TextInputLayout campoCodigo = findViewById(R.id.campoCodigo);
        campoNombre.setError(null);
        campoAndador.setError(null);
        campoEdad.setError(null);
        campoId.setError(null);
        campoCodigo.setError(null);

        String nombre = Texto.limpio(nombrePersona.getText());
        String nombreAnd = Texto.limpio(nombreAndador.getText());
        String id = Texto.limpio(idAndador.getText());
        String cod = Texto.limpio(codigo.getText()).toUpperCase(java.util.Locale.ROOT);
        boolean alta = idEdicion == null;

        // Alta: SOLO con un QR válido escaneado (ID + código)
        if (alta && (!QrUtil.esIdValido(id) || cod.isEmpty())) {
            campoId.setError(getString(R.string.qr_obligatorio));
            View tarjeta = findViewById(R.id.tarjetaQr);
            ((androidx.core.widget.NestedScrollView) findViewById(R.id.scrollForm)).smoothScrollTo(0, tarjeta.getTop());
            aviso(R.string.qr_obligatorio);
            return;
        }
        if (nombre.isEmpty()) {
            campoNombre.setError(getString(R.string.campo_obligatorio));
            campoNombre.requestFocus();
            return;
        }
        int anios = 0;
        String e = Texto.limpio(edad.getText());
        if (!e.isEmpty()) {
            anios = Integer.parseInt(e);
            if (anios < 40 || anios > 120) {
                campoEdad.setError(getString(R.string.edad_no_valida));
                return;
            }
        }
        if (nombreAnd.isEmpty()) nombreAnd = getString(R.string.andador_de_x, Texto.primerNombre(nombre));
        List<Contacto> contactos = leerContactos(true);
        if (contactos == null) return;

        Andador a = original != null ? original : new Andador();
        a.id = alta ? id : idEdicion;
        a.nombre = nombreAnd;
        a.modelo = Texto.limpio(modelo.getText());
        Persona p = a.persona;
        p.nombre = nombre;
        p.edad = anios;
        int sexo = chipsSexo.getCheckedChipId();
        p.sexo = sexo == R.id.chipMujer ? Persona.SEXO_MUJER : sexo == R.id.chipHombre ? Persona.SEXO_HOMBRE
                                                               : sexo == R.id.chipOtro ? Persona.SEXO_OTRO : "";
        p.nivelDependencia = Texto.limpio(dependencia.getText());
        p.grupoSanguineo = Texto.limpio(grupo.getText());
        p.alergias = Texto.lista(alergias.getText());
        p.enfermedades = Texto.lista(enfermedades.getText());
        p.medicacion = Texto.lista(medicacion.getText());
        p.notasMedicas = Texto.limpio(notas.getText());
        p.contactos = contactos;
        if (quitarFoto) p.fotoUrl = "";

        mostrarProgreso(true);
        com.google.android.gms.tasks.Task<String> tarea;
        if (idEdicion != null) {
            tarea = Repositorio.actualizarAndador(a.id, a.datosEditables()).continueWith(t -> {
                if (!t.isSuccessful()) throw t.getException();
                return "editado";
            });
        } else {
            // Si el andador aún no existe se crea con el ID y el código del QR; si existe, el código
            // del QR permite unirse como cuidador (lo comprueban las reglas de Firestore)
            tarea = Repositorio.vincular(a, cod);
        }
        final String idFinal = a.id;
        tarea.addOnSuccessListener(this, resultado -> {
            if (Repositorio.VINCULO_UNIDO.equals(resultado)) aviso(R.string.unido_como_cuidador);
            else if (Repositorio.VINCULO_RECLAMADO.equals(resultado)) aviso(R.string.andador_reclamado);
            // La foto se sube cuando el documento ya existe (las reglas de Storage lo comprueban)
            if (fotoUri != null && !Repositorio.VINCULO_UNIDO.equals(resultado)) subirFoto(idFinal);
            else terminar(idFinal);
        }).addOnFailureListener(this, ex -> {
            mostrarProgreso(false);
            if (ex instanceof FirebaseFirestoreException
                    && ((FirebaseFirestoreException) ex).getCode() == FirebaseFirestoreException.Code.PERMISSION_DENIED && alta) {
                campoCodigo.setError(getString(R.string.codigo_incorrecto));
                aviso(R.string.codigo_incorrecto);
            } else {
                aviso(explicarError(ex));
            }
        });
    }

    private void subirFoto(String id) {
        Bitmap bmp;
        try {
            bmp = ImagenUtil.leer(this, fotoUri, 1024);
        } catch (Exception e) {
            terminar(id);
            return;
        }
        FotoRepositorio.subir(bmp, "andadores/" + id + "/persona_" + System.currentTimeMillis() + ".jpg", new FotoRepositorio.Resultado() {
            @Override
            public void listo(String url, boolean enStorage) {
                Map<String, Object> cambio = new HashMap<>();
                cambio.put("persona.fotoUrl", url);
                cambio.put("fotoEnStorage", enStorage);
                Repositorio.actualizarAndador(id, cambio).addOnCompleteListener(AndadorFormActivity.this, t -> terminar(id));
            }

            @Override
            public void error(Exception e) {
                terminar(id);
            }
        });
    }

    private void terminar(String id) {
        mostrarProgreso(false);
        if (idEdicion == null) {
            startActivity(new Intent(this, AndadorDetalleActivity.class).putExtra(AndadorDetalleActivity.EXTRA_ID, id));
        }
        finish();
    }

    private void mostrarProgreso(boolean si) {
        findViewById(R.id.progresoForm).setVisibility(si ? View.VISIBLE : View.GONE);
        MaterialButton b = findViewById(R.id.btnGuardarForm);
        b.setEnabled(!si);
    }
}