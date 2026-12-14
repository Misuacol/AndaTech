package com.example.andatech;

import android.graphics.Color;
import android.os.Bundle;
import android.util.Patterns;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.SystemBarStyle;
import androidx.appcompat.app.AppCompatActivity;

import com.example.andatech.util.Insets;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.textfield.MaterialAutoCompleteTextView;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.auth.UserProfileChangeRequest;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.SetOptions;

import java.util.HashMap;
import java.util.Map;

/**
 * Registro de un CUIDADOR nuevo con correo y contraseña. Además de la cuenta de Firebase Auth
 * crea su perfil en Firestore (usuarios/{uid}) con teléfono, rol y preferencias por defecto,
 * y envía el correo de verificación.
 */
public class RegistroActivity extends AppCompatActivity {
    private EditText nombre, correo, contrasena, telefono;
    private MaterialAutoCompleteTextView parentesco;
    private LinearProgressIndicator progreso;
    private Button btnCrear;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this, SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT));
        super.onCreate(savedInstanceState);
        setContentView(R.layout.pagina_registro);
        Insets.todo(findViewById(R.id.raizRegistro));
        nombre = findViewById(R.id.registroNombre);
        correo = findViewById(R.id.registroCorreo);
        contrasena = findViewById(R.id.registroContrasena);
        telefono = findViewById(R.id.registroTelefono);
        parentesco = findViewById(R.id.registroParentesco);
        progreso = findViewById(R.id.progresoRegistro);
        btnCrear = findViewById(R.id.registroBtnCrear);
        parentesco.setSimpleItems(getResources().getStringArray(R.array.parentescos));
        btnCrear.setOnClickListener(v -> crearCuenta());
        findViewById(R.id.registroIrLogin).setOnClickListener(v -> finish());
    }

    private void crearCuenta() {
        String nombreUsuario = nombre.getText().toString().trim();
        String email = correo.getText().toString().trim();
        String password = contrasena.getText().toString();
        if (nombreUsuario.isEmpty() || email.isEmpty() || password.isEmpty()) {
            Toast.makeText(this, R.string.rellena_campos, Toast.LENGTH_SHORT).show();
            return;
        }
        if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            Toast.makeText(this, R.string.correo_no_valido, Toast.LENGTH_SHORT).show();
            return;
        }
        if (password.length() < 6) {
            Toast.makeText(this, R.string.contrasena_corta, Toast.LENGTH_SHORT).show();
            return;
        }
        btnCrear.setEnabled(false);
        progreso.setVisibility(View.VISIBLE);
        FirebaseAuth.getInstance().createUserWithEmailAndPassword(email, password)
                .addOnCompleteListener(this, task -> {
                    if (!task.isSuccessful()) {
                        btnCrear.setEnabled(true);
                        progreso.setVisibility(View.GONE);
                        Toast.makeText(this, getString(R.string.no_se_pudo_crear,
                                task.getException() == null ? "" : task.getException().getMessage()), Toast.LENGTH_LONG).show();
                        return;
                    }
                    FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
                    if (u == null) return;
                    UserProfileChangeRequest perfil = new UserProfileChangeRequest.Builder().setDisplayName(nombreUsuario).build();
                    u.updateProfile(perfil)
                            .continueWithTask(a -> crearPerfilFirestore(u.getUid(), nombreUsuario, email))
                            .addOnCompleteListener(a -> u.sendEmailVerification().addOnCompleteListener(envio -> {
                            Toast.makeText(this, envio.isSuccessful() ? getString(R.string.cuenta_creada)
                                    : getString(R.string.cuenta_creada_sin_correo), Toast.LENGTH_LONG).show();
                            FirebaseAuth.getInstance().signOut();
                            finish();
                        }));
                });
    }

    /** Documento usuarios/{uid} con los datos y METADATOS del cuidador. */
    private com.google.android.gms.tasks.Task<Void> crearPerfilFirestore(String uid, String nombreUsuario, String email) {
        Map<String, Object> prefs = new HashMap<>();
        prefs.put("notifCaidas", true);
        prefs.put("notifSos", true);
        prefs.put("notifTemperatura", true);
        prefs.put("notifBateria", true);
        prefs.put("notifZona", true);
        prefs.put("notifObstaculos", false);
        Map<String, Object> datos = new HashMap<>();
        datos.put("nombre", nombreUsuario);
        datos.put("correo", email);
        datos.put("telefono", telefono.getText().toString().trim());
        datos.put("parentesco", parentesco.getText().toString().trim());
        datos.put("rol", "cuidador");
        datos.put("preferencias", prefs);
        datos.put("fechaRegistro", FieldValue.serverTimestamp());
        datos.put("plataforma", "android");
        return FirebaseFirestore.getInstance().collection("usuarios").document(uid).set(datos, SetOptions.merge());
    }
}
