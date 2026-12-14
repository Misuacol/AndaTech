package com.example.andatech;

import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.util.Patterns;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.SystemBarStyle;
import androidx.appcompat.app.AppCompatActivity;

import com.example.andatech.util.Insets;
import com.example.andatech.util.SesionFacebook;
import com.facebook.CallbackManager;
import com.facebook.FacebookCallback;
import com.facebook.FacebookException;
import com.facebook.login.LoginManager;
import com.facebook.login.LoginResult;
import com.firebase.ui.auth.AuthUI;
import com.firebase.ui.auth.ErrorCodes;
import com.firebase.ui.auth.IdpResponse;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.firebase.auth.AuthCredential;
import com.google.firebase.auth.FacebookAuthProvider;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseAuthUserCollisionException;
import com.google.firebase.auth.FirebaseUser;

import java.util.Arrays;
import java.util.List;

/**
 * AUTENTIFICACIÓN con interfaz de usuario PERSONALIZADA:
 *  - Correo y contraseña (con verificación del correo y recuperación de contraseña).
 *  - Google (FirebaseUI).
 *  - Facebook (SDK de Facebook: el token se cambia por una credencial de Firebase).
 */
public class LoginActivity extends AppCompatActivity {
    private static final int RC_SIGN_IN = 123;
    private LinearProgressIndicator progreso;
    private CallbackManager callbackFacebook;

    /**
     * Si el correo de Facebook ya tenía cuenta (correo/contraseña o Google), Firebase no deja crear otra:
     * se guarda la credencial de Facebook y se une a esa cuenta cuando el usuario entra con ella.
     */
    private static AuthCredential facebookPendiente;
    private static String correoFacebookPendiente;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this, SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT));
        super.onCreate(savedInstanceState);
        setContentView(R.layout.pagina_login);
        Insets.todo(findViewById(R.id.raizLogin));

        Button btnIniciarSesion = findViewById(R.id.loginBtnIniciarSesion);
        Button btnGoogle = findViewById(R.id.loginBtnIniciarSesionGoogle);
        Button btnFacebook = findViewById(R.id.loginBtnIniciarSesionFacebook);
        EditText correo = findViewById(R.id.loginCorreo);
        EditText contrasena = findViewById(R.id.loginContrasena);
        TextView irRegistro = findViewById(R.id.loginIrRegistro);
        TextView olvidasteContrasena = findViewById(R.id.loginOlvidasteContrasena);
        progreso = findViewById(R.id.progresoLogin);

        olvidasteContrasena.setOnClickListener(v -> recuperarContrasena(correo.getText().toString().trim()));
        btnIniciarSesion.setOnClickListener(v -> iniciarSesionCorreo(correo.getText().toString().trim(), contrasena.getText().toString()));
        btnGoogle.setOnClickListener(v -> login());
        prepararFacebook(btnFacebook);
        irRegistro.setOnClickListener(v -> startActivity(new Intent(this, RegistroActivity.class)));

        FirebaseUser usuario = FirebaseAuth.getInstance().getCurrentUser();
        if (usuario != null && !SplashActivity.requiereVerificar(usuario)) entrar("sesion_guardada");
    }

    @Override
    protected void onDestroy() {
        if (callbackFacebook != null) LoginManager.getInstance().unregisterCallback(callbackFacebook);
        super.onDestroy();
    }

    private void cargando(boolean si) {
        progreso.setVisibility(si ? View.VISIBLE : View.GONE);
    }

    // ------------------------------------------------------------------ Facebook

    /** Botón "Continuar con Facebook": pide los permisos public_profile y email. */
    private void prepararFacebook(Button boton) {
        if (!SesionFacebook.disponible(this)) {      // sin SDK de Facebook: se oculta el botón, no se cierra la app
            boton.setVisibility(View.GONE);
            return;
        }
        callbackFacebook = CallbackManager.Factory.create();
        LoginManager.getInstance().registerCallback(callbackFacebook, new FacebookCallback<LoginResult>() {
            @Override
            public void onSuccess(LoginResult resultado) {
                entrarConFacebook(resultado.getAccessToken().getToken());
            }

            @Override
            public void onCancel() {
                cargando(false);
                Toast.makeText(LoginActivity.this, R.string.cancelado, Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onError(FacebookException error) {
                cargando(false);
                Toast.makeText(LoginActivity.this, getString(R.string.error_facebook,
                        error.getLocalizedMessage() == null ? "" : error.getLocalizedMessage()), Toast.LENGTH_LONG).show();
            }
        });
        boton.setOnClickListener(v -> {
            cargando(true);
            LoginManager.getInstance().logIn(this, callbackFacebook, Arrays.asList("public_profile", "email"));
        });
    }

    /** El token de Facebook se cambia por una credencial de Firebase Authentication. */
    private void entrarConFacebook(String tokenFacebook) {
        AuthCredential credencial = FacebookAuthProvider.getCredential(tokenFacebook);
        FirebaseAuth.getInstance().signInWithCredential(credencial).addOnCompleteListener(this, tarea -> {
            cargando(false);
            if (tarea.isSuccessful()) {
                entrar("facebook");
                return;
            }
            SesionFacebook.cerrarSesion(this);
            Exception e = tarea.getException();
            if (e instanceof FirebaseAuthUserCollisionException) {
                FirebaseAuthUserCollisionException choque = (FirebaseAuthUserCollisionException) e;
                facebookPendiente = choque.getUpdatedCredential() != null ? choque.getUpdatedCredential() : credencial;
                correoFacebookPendiente = choque.getEmail();
                new MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.facebook_cuenta_existente_titulo)
                        .setMessage(getString(R.string.facebook_cuenta_existente,
                                choque.getEmail() == null ? "" : choque.getEmail()))
                        .setPositiveButton(R.string.aceptar, null)
                        .show();
            } else {
                Toast.makeText(this, getString(R.string.error_facebook,
                        e == null || e.getLocalizedMessage() == null ? "" : e.getLocalizedMessage()), Toast.LENGTH_LONG).show();
            }
        });
    }

    /** Une la cuenta de Facebook pendiente si el usuario acaba de entrar con el mismo correo. */
    private void unirFacebookPendiente() {
        FirebaseUser usuario = FirebaseAuth.getInstance().getCurrentUser();
        if (facebookPendiente == null || usuario == null) return;
        AuthCredential credencial = facebookPendiente;
        String correo = correoFacebookPendiente;
        facebookPendiente = null;
        correoFacebookPendiente = null;
        if (correo != null && usuario.getEmail() != null && !correo.equalsIgnoreCase(usuario.getEmail())) return;
        android.content.Context app = getApplicationContext();
        usuario.linkWithCredential(credencial).addOnCompleteListener(t -> Toast.makeText(app,
                t.isSuccessful() ? R.string.facebook_vinculado : R.string.facebook_no_vinculado, Toast.LENGTH_LONG).show());
    }

    private void recuperarContrasena(String correoPrellenado) {
        final EditText inputCorreo = new EditText(this);
        inputCorreo.setHint("ejemplo@correo.com");
        inputCorreo.setPadding(60, 40, 60, 40);
        if (!correoPrellenado.isEmpty()) inputCorreo.setText(correoPrellenado);
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.recuperar_contrasena)
                .setMessage(R.string.recuperar_contrasena_texto)
                .setView(inputCorreo)
                .setPositiveButton(R.string.enviar, (dialog, which) -> {
                    String email = inputCorreo.getText().toString().trim();
                    if (email.isEmpty() || !Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
                        Toast.makeText(this, R.string.correo_no_valido, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    FirebaseAuth.getInstance().sendPasswordResetEmail(email).addOnCompleteListener(task ->
                            Toast.makeText(this, task.isSuccessful() ? R.string.correo_recuperacion_enviado
                                    : R.string.correo_recuperacion_error, Toast.LENGTH_LONG).show());
                })
                .setNegativeButton(R.string.cancelar, null)
                .show();
    }

    /** Inicio de sesión con Google mediante FirebaseUI (como en el Sprint 2). */
    private void login() {
        FirebaseUser usuario = FirebaseAuth.getInstance().getCurrentUser();
        if (usuario != null) {
            if (!SplashActivity.requiereVerificar(usuario)) {
                entrar("google");
            } else {
                usuario.sendEmailVerification();
                Toast.makeText(this, R.string.verifica_correo, Toast.LENGTH_LONG).show();
                FirebaseAuth.getInstance().signOut();
            }
        } else {
            List<AuthUI.IdpConfig> providers = Arrays.asList(new AuthUI.IdpConfig.GoogleBuilder().build());
            startActivityForResult(AuthUI.getInstance().createSignInIntentBuilder()
                    .setAvailableProviders(providers).build(), RC_SIGN_IN);
        }
    }

    private void iniciarSesionCorreo(String correo, String contrasena) {
        if (correo.isEmpty() || contrasena.isEmpty()) {
            Toast.makeText(this, R.string.introduce_correo_contrasena, Toast.LENGTH_SHORT).show();
            return;
        }
        cargando(true);
        FirebaseAuth.getInstance().signInWithEmailAndPassword(correo, contrasena)
                .addOnCompleteListener(this, task -> {
                    cargando(false);
                    if (task.isSuccessful()) {
                        FirebaseUser usuario = FirebaseAuth.getInstance().getCurrentUser();
                        if (usuario != null && usuario.isEmailVerified()) {
                            entrar("correo");
                        } else if (usuario != null) {
                            usuario.sendEmailVerification();
                            Toast.makeText(this, R.string.verifica_correo, Toast.LENGTH_LONG).show();
                            FirebaseAuth.getInstance().signOut();
                        }
                    } else {
                        Toast.makeText(this, R.string.credenciales_incorrectas, Toast.LENGTH_LONG).show();
                    }
                });
    }

    /** INTENCIÓN EXPLÍCITA a la pantalla principal limpiando la pila de actividades. */
    private void entrar(String metodo) {
        if (!"facebook".equals(metodo) && !"sesion_guardada".equals(metodo)) unirFacebookPendiente();
        Intent i = new Intent(this, MainActivity.class);
        i.putExtra(MainActivity.EXTRA_METODO_ACCESO, metodo);
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(i);
        finish();
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != RC_SIGN_IN) return;
        if (resultCode == RESULT_OK) {
            login();
            return;
        }
        String s;
        IdpResponse response = IdpResponse.fromResultIntent(data);
        if (response == null || response.getError() == null) s = getString(R.string.cancelado);
        else switch (response.getError().getErrorCode()) {
            case ErrorCodes.NO_NETWORK:
                s = getString(R.string.sin_conexion);
                break;
            case ErrorCodes.PROVIDER_ERROR:
                s = getString(R.string.error_proveedor);
                break;
            case ErrorCodes.DEVELOPER_ERROR:
                s = getString(R.string.error_desarrollador);
                break;
            default:
                s = getString(R.string.error_autentificacion);
        }
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
