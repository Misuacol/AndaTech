package com.example.andatech.util;

import android.content.Context;
import android.util.Log;

import com.example.andatech.R;
import com.facebook.FacebookSdk;
import com.facebook.login.LoginManager;

/**
 * Acceso seguro al SDK de Facebook.
 *
 * <p>El SDK se inicia solo al arrancar la app (con el App ID y el Client token del manifiesto). Si por
 * lo que sea no se hubiera iniciado, cualquier llamada a {@link LoginManager} cerraría la app, así que
 * aquí se intenta iniciar a mano y, si tampoco se puede, se desactiva el inicio con Facebook en vez de
 * fallar.</p>
 */
public final class SesionFacebook {
    private static final String TAG = "SesionFacebook";

    private SesionFacebook() {
    }

    /** true si se puede usar el inicio de sesión con Facebook. */
    public static boolean disponible(Context c) {
        try {
            if (!FacebookSdk.isInitialized()) {
                FacebookSdk.setApplicationId(c.getString(R.string.facebook_application_id));
                FacebookSdk.setClientToken(c.getString(R.string.facebook_client_token));
                FacebookSdk.sdkInitialize(c.getApplicationContext());
            }
            return FacebookSdk.isInitialized();
        } catch (Exception e) {
            Log.w(TAG, "SDK de Facebook no disponible", e);
            return false;
        }
    }

    /** Cierra también la sesión de Facebook (si la había) al cerrar la de la app. */
    public static void cerrarSesion(Context c) {
        try {
            if (disponible(c)) LoginManager.getInstance().logOut();
        } catch (Exception e) {
            Log.w(TAG, "No se pudo cerrar la sesión de Facebook", e);
        }
    }
}
