package com.example.andatech;

import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.util.Log;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.activity.SystemBarStyle;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;

import com.example.andatech.datos.ContadorNoLeidos;
import com.example.andatech.util.Insets;
import com.example.andatech.util.RedMonitor;
import com.example.andatech.util.SensorLuzTema;
import com.google.android.material.snackbar.Snackbar;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.firestore.FirebaseFirestoreException;

/**
 * Actividad base de todas las pantallas con sesión iniciada:
 *  - Pantalla completa (edge-to-edge) con el banner superior azul noche.
 *  - BARRA DE ACCIONES común: logo (vuelve al inicio), notificaciones con contador en tiempo
 *    real, "Acerca de" y perfil.
 *  - Modo noche automático con el SENSOR DE LUZ (observador del ciclo de vida).
 *  - Aviso de "Sin conexión" (ConnectivityManager).
 *  - Registro del CICLO DE VIDA en Logcat (etiqueta "CicloVida").
 */
public abstract class BaseActivity extends AppCompatActivity {
    protected static final String CICLO = "CicloVida";
    protected SensorLuzTema sensorLuzTema;
    private ContadorNoLeidos escuchaNoLeidos;
    private TextView contadorNotificaciones;
    private int noLeidos = 0;
    private Snackbar avisoSinRed;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        EdgeToEdge.enable(this, SystemBarStyle.dark(Color.TRANSPARENT),
                SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT));
        super.onCreate(savedInstanceState);
        sensorLuzTema = new SensorLuzTema(this);
        getLifecycle().addObserver(sensorLuzTema);
        Log.d(CICLO, getClass().getSimpleName() + " → onCreate" + (savedInstanceState != null ? " (recreada)" : ""));
    }

    /** Toolbar con logo. Si atras = true muestra la flecha de volver. */
    protected void configurarToolbar(Toolbar toolbar, View appBar, boolean atras) {
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayShowTitleEnabled(false);
            getSupportActionBar().setDisplayHomeAsUpEnabled(atras);
        }
        View logo = toolbar.findViewById(R.id.logo);
        if (logo != null) logo.setOnClickListener(v -> irAlInicio());
        if (appBar != null) Insets.arriba(appBar);
    }

    protected void irAlInicio() {
        if (this instanceof MainActivity) return;
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(i);
    }

    /** Las pantallas que no quieran los iconos del banner devuelven false. */
    protected boolean usarMenuPrincipal() {
        return true;
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        if (!usarMenuPrincipal()) return super.onCreateOptionsMenu(menu);
        getMenuInflater().inflate(R.menu.menu_principal, menu);
        MenuItem notif = menu.findItem(R.id.menu_notificaciones);
        View accion = notif.getActionView();
        if (accion != null) {
            contadorNotificaciones = accion.findViewById(R.id.contadorNotificaciones);
            accion.setOnClickListener(v -> onOptionsItemSelected(notif));
            pintarContador();
        }
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        int id = item.getItemId();
        if (id == android.R.id.home) {
            getOnBackPressedDispatcher().onBackPressed();
            return true;
        } else if (id == R.id.menu_notificaciones) {
            if (!(this instanceof NotificacionesActivity)) startActivity(new Intent(this, NotificacionesActivity.class));
            return true;
        } else if (id == R.id.menu_acerca_de) {
            if (!(this instanceof AcercaDeActivity)) startActivity(new Intent(this, AcercaDeActivity.class));
            return true;
        } else if (id == R.id.menu_perfil) {
            if (!(this instanceof PerfilActivity)) startActivity(new Intent(this, PerfilActivity.class));
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void pintarContador() {
        if (contadorNotificaciones == null) return;
        contadorNotificaciones.setVisibility(noLeidos > 0 ? View.VISIBLE : View.GONE);
        contadorNotificaciones.setText(noLeidos > 9 ? "9+" : String.valueOf(noLeidos));
    }

    // ------------------------------------------------------------------ ciclo de vida

    @Override
    protected void onStart() {
        super.onStart();
        Log.d(CICLO, getClass().getSimpleName() + " → onStart");
        if (usarMenuPrincipal() && FirebaseAuth.getInstance().getCurrentUser() != null) {
            // Contador de avisos sin leer EN TIEMPO REAL (se libera en onStop)
            escuchaNoLeidos = new ContadorNoLeidos().iniciar(n -> {
                noLeidos = n;
                pintarContador();
            });
        }
        RedMonitor.conectado().observe(this, conectado -> {
            if (Boolean.FALSE.equals(conectado)) {
                avisoSinRed = Snackbar.make(findViewById(android.R.id.content), R.string.sin_conexion, Snackbar.LENGTH_INDEFINITE);
                avisoSinRed.show();
            } else if (avisoSinRed != null) {
                avisoSinRed.dismiss();
                avisoSinRed = null;
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        Log.d(CICLO, getClass().getSimpleName() + " → onResume");
    }

    @Override
    protected void onPause() {
        Log.d(CICLO, getClass().getSimpleName() + " → onPause");
        super.onPause();
    }

    @Override
    protected void onStop() {
        Log.d(CICLO, getClass().getSimpleName() + " → onStop");
        if (escuchaNoLeidos != null) {
            escuchaNoLeidos.detener();
            escuchaNoLeidos = null;
        }
        RedMonitor.conectado().removeObservers(this);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        Log.d(CICLO, getClass().getSimpleName() + " → onDestroy");
        super.onDestroy();
    }

    // ------------------------------------------------------------------ utilidades

    protected void aviso(int texto) {
        Snackbar.make(findViewById(android.R.id.content), texto, Snackbar.LENGTH_LONG).show();
    }

    protected void aviso(String texto) {
        Snackbar.make(findViewById(android.R.id.content), texto, Snackbar.LENGTH_LONG).show();
    }

    /** Mensaje de error comprensible para el usuario. */
    protected String explicarError(Exception e) {
        if (e instanceof FirebaseFirestoreException) {
            FirebaseFirestoreException.Code c = ((FirebaseFirestoreException) e).getCode();
            if (c == FirebaseFirestoreException.Code.PERMISSION_DENIED) return getString(R.string.error_permiso);
            if (c == FirebaseFirestoreException.Code.UNAVAILABLE) return getString(R.string.sin_conexion);
            if (c == FirebaseFirestoreException.Code.NOT_FOUND) return getString(R.string.error_no_existe);
        }
        android.util.Log.w("AndaTech", "Error: " + (e == null ? "" : e.getMessage()), e);   // el detalle, solo en el registro
        return getString(R.string.error_generico);
    }

    protected String versionApp() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }
}