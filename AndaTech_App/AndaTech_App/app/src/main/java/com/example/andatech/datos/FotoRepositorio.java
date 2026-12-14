package com.example.andatech.datos;

import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;
import android.util.Log;

import com.example.andatech.util.ImagenUtil;
import com.google.firebase.storage.FirebaseStorage;
import com.google.firebase.storage.StorageMetadata;
import com.google.firebase.storage.StorageReference;

/**
 * Subida de fotos a FIREBASE STORAGE (foto del cuidador, de la persona mayor y adjuntos).
 * La foto se reduce a 1024 px y se comprime en JPEG antes de subirla.
 * Si el proyecto aún no tiene Storage activado, se guarda una miniatura en Base64 dentro del
 * propio documento, para que la app funcione igual (Glide carga ambos formatos).
 */
public final class FotoRepositorio {
    private static final String TAG = "FotoRepositorio";

    public interface Resultado {
        void listo(String url, boolean enStorage);

        void error(Exception e);
    }

    private FotoRepositorio() { }

    public static void subir(Context c, Uri imagen, String ruta, Resultado r) {
        try {
            subir(ImagenUtil.leer(c, imagen, 1024), ruta, r);
        } catch (Exception e) {
            r.error(e);
        }
    }

    public static void subir(Bitmap imagen, String ruta, Resultado r) {
        byte[] jpeg = ImagenUtil.jpeg(imagen, 82);
        StorageReference ref = FirebaseStorage.getInstance().getReference(ruta);
        StorageMetadata meta = new StorageMetadata.Builder().setContentType("image/jpeg").build();
        ref.putBytes(jpeg, meta)
                .continueWithTask(t -> {
                    if (!t.isSuccessful() && t.getException() != null) throw t.getException();
                    return ref.getDownloadUrl();
                })
                .addOnSuccessListener(uri -> r.listo(uri.toString(), true))
                .addOnFailureListener(e -> {
                    Log.w(TAG, "Storage no disponible, se guarda miniatura en Firestore: " + e.getMessage());
                    byte[] mini = ImagenUtil.jpeg(ImagenUtil.escalar(imagen, 320), 70);
                    r.listo(ImagenUtil.dataUrl(mini), false);
                });
    }

    /** Documento adjunto (PDF o imagen) del historial médico. Necesita Storage. */
    public static void subirDocumento(Context c, Uri archivo, String ruta, String tipoMime, Resultado r) {
        StorageReference ref = FirebaseStorage.getInstance().getReference(ruta);
        StorageMetadata meta = new StorageMetadata.Builder().setContentType(tipoMime).build();
        ref.putFile(archivo, meta)
                .continueWithTask(t -> {
                    if (!t.isSuccessful() && t.getException() != null) throw t.getException();
                    return ref.getDownloadUrl();
                })
                .addOnSuccessListener(uri -> r.listo(uri.toString(), true))
                .addOnFailureListener(r::error);
    }
}
