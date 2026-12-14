package com.example.andatech;

import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.google.firebase.auth.AuthCredential;
import com.google.firebase.auth.EmailAuthProvider;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException;
import com.google.firebase.auth.FirebaseUser;

/**
 * Cambio de contraseña: se REAUTENTICA con la contraseña actual (Firebase lo exige para
 * operaciones sensibles) y después se actualiza. Indicador de fortaleza en tiempo real.
 */
public class CambiarContrasenaActivity extends BaseActivity {
    private TextInputEditText actual, nueva, confirmar;
    private TextInputLayout campoActual, campoNueva, campoConfirmar;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.pagina_cambiar_contrasena);
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        configurarToolbar(toolbar, findViewById(R.id.appBar), true);

        actual = findViewById(R.id.etPassActual);
        nueva = findViewById(R.id.etPassNueva);
        confirmar = findViewById(R.id.etPassConfirmar);
        campoActual = findViewById(R.id.campoPassActual);
        campoNueva = findViewById(R.id.campoPassNueva);
        campoConfirmar = findViewById(R.id.campoPassConfirmar);

        nueva.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                pintarFuerza(s.toString());
            }
        });
        pintarFuerza("");
        findViewById(R.id.btnGuardarPass).setOnClickListener(v -> guardar());
        findViewById(R.id.btnOlvideContrasena).setOnClickListener(v -> {
            FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
            if (u == null || u.getEmail() == null) return;
            FirebaseAuth.getInstance().sendPasswordResetEmail(u.getEmail()).addOnCompleteListener(this, t ->
                    aviso(t.isSuccessful() ? R.string.correo_recuperacion_enviado : R.string.correo_recuperacion_error));
        });
    }

    /** 0-4 puntos: longitud, mayúsculas, números y símbolos. */
    private void pintarFuerza(String c) {
        int p = 0;
        if (c.length() >= 8) p++;
        if (c.matches(".*[A-Z].*") && c.matches(".*[a-z].*")) p++;
        if (c.matches(".*[0-9].*")) p++;
        if (c.matches(".*[^A-Za-z0-9].*")) p++;
        if (c.length() < 6) p = Math.min(p, 1);
        LinearProgressIndicator barra = findViewById(R.id.fuerzaContrasena);
        barra.setProgressCompat(Math.max(p, c.isEmpty() ? 0 : 1), true);
        int color = p <= 1 ? R.color.grave_acento : p == 2 ? R.color.moderada_acento : R.color.leve_acento;
        barra.setIndicatorColor(ContextCompat.getColor(this, color));
        ((TextView) findViewById(R.id.textoFuerza)).setText(c.isEmpty() ? "" : getString(
                p <= 1 ? R.string.fuerza_debil : p == 2 ? R.string.fuerza_media : R.string.fuerza_fuerte));
    }

    private void guardar() {
        campoActual.setError(null);
        campoNueva.setError(null);
        campoConfirmar.setError(null);
        String a = actual.getText() == null ? "" : actual.getText().toString();
        String n = nueva.getText() == null ? "" : nueva.getText().toString();
        String c = confirmar.getText() == null ? "" : confirmar.getText().toString();
        if (a.isEmpty()) {
            campoActual.setError(getString(R.string.campo_obligatorio));
            return;
        }
        if (n.length() < 6) {
            campoNueva.setError(getString(R.string.contrasena_corta));
            return;
        }
        if (n.equals(a)) {
            campoNueva.setError(getString(R.string.contrasena_igual));
            return;
        }
        if (!n.equals(c)) {
            campoConfirmar.setError(getString(R.string.contrasenas_no_coinciden));
            return;
        }
        FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
        if (u == null || u.getEmail() == null) return;
        findViewById(R.id.progresoContrasena).setVisibility(android.view.View.VISIBLE);
        AuthCredential cred = EmailAuthProvider.getCredential(u.getEmail(), a);
        u.reauthenticate(cred)
                .continueWithTask(t -> {
                    if (!t.isSuccessful()) throw t.getException();
                    return u.updatePassword(n);
                })
                .addOnSuccessListener(this, v -> {
                    findViewById(R.id.progresoContrasena).setVisibility(android.view.View.GONE);
                    new MaterialAlertDialogBuilder(this)
                            .setIcon(R.drawable.ic_ok)
                            .setTitle(R.string.contrasena_cambiada)
                            .setMessage(R.string.contrasena_cambiada_texto)
                            .setPositiveButton(R.string.aceptar, (d, w) -> finish())
                            .setCancelable(false)
                            .show();
                })
                .addOnFailureListener(this, e -> {
                    findViewById(R.id.progresoContrasena).setVisibility(android.view.View.GONE);
                    if (e instanceof com.google.firebase.auth.FirebaseAuthWeakPasswordException) campoNueva.setError(getString(R.string.contrasena_debil));
                    else if (e instanceof FirebaseAuthInvalidCredentialsException) campoActual.setError(getString(R.string.contrasena_actual_incorrecta));
                    else aviso(explicarError(e));
                });
    }
}
