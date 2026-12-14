package com.example.andatech;

import android.content.Intent;
import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.splashscreen.SplashScreen;

import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.auth.UserInfo;

/**
 * SPLASH SCREEN (API SplashScreen de AndroidX, compatible desde Android 7): muestra el símbolo
 * de AndaTech sobre azul noche mientras se comprueba la sesión y decide la primera pantalla.
 */
public class SplashActivity extends AppCompatActivity {
    private boolean decidido = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        SplashScreen splash = SplashScreen.installSplashScreen(this);
        super.onCreate(savedInstanceState);
        splash.setKeepOnScreenCondition(() -> !decidido);
        FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
        Intent siguiente;
        if (u == null || requiereVerificar(u)) {
            siguiente = new Intent(this, LoginActivity.class);
        } else {
            siguiente = new Intent(this, MainActivity.class);
            // Si se abrió desde una notificación, se pasa el destino
            if (getIntent() != null && getIntent().getExtras() != null) siguiente.putExtras(getIntent().getExtras());
        }
        decidido = true;
        startActivity(siguiente);
        finish();
    }

    /** Las cuentas de correo deben verificar el email; las de Google ya vienen verificadas. */
    static boolean requiereVerificar(FirebaseUser u) {
        boolean esCorreo = false;
        for (UserInfo p : u.getProviderData()) if ("password".equals(p.getProviderId())) esCorreo = true;
        boolean otroProveedor = false;
        for (UserInfo p : u.getProviderData()) {
            String id = p.getProviderId();
            if ("google.com".equals(id)) otroProveedor = true;
        }
        return esCorreo && !otroProveedor && !u.isEmailVerified();
    }
}
