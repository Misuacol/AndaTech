package com.example.andatech.util;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** Reduce y comprime las fotos antes de subirlas (ahorra datos y almacenamiento). */
public final class ImagenUtil {
    private ImagenUtil() { }

    public static Bitmap leer(Context c, Uri uri, int maxLado) throws IOException {
        BitmapFactory.Options op = new BitmapFactory.Options();
        op.inJustDecodeBounds = true;
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            BitmapFactory.decodeStream(in, null, op);
        }
        int muestra = 1;
        while (op.outWidth / (muestra * 2) >= maxLado && op.outHeight / (muestra * 2) >= maxLado) muestra *= 2;
        BitmapFactory.Options op2 = new BitmapFactory.Options();
        op2.inSampleSize = muestra;
        Bitmap b;
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            b = BitmapFactory.decodeStream(in, null, op2);
        }
        if (b == null) throw new IOException("No se pudo leer la imagen");
        int giro = 0;
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            if (in != null) {
                ExifInterface exif = new ExifInterface(in);
                int o = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
                if (o == ExifInterface.ORIENTATION_ROTATE_90) giro = 90;
                else if (o == ExifInterface.ORIENTATION_ROTATE_180) giro = 180;
                else if (o == ExifInterface.ORIENTATION_ROTATE_270) giro = 270;
            }
        } catch (Exception ignorada) {
            // Sin datos EXIF: se deja como está
        }
        if (giro != 0) {
            Matrix m = new Matrix();
            m.postRotate(giro);
            b = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
        }
        return escalar(b, maxLado);
    }

    public static Bitmap escalar(Bitmap b, int maxLado) {
        int w = b.getWidth(), h = b.getHeight();
        if (Math.max(w, h) <= maxLado) return b;
        float f = maxLado / (float) Math.max(w, h);
        return Bitmap.createScaledBitmap(b, Math.round(w * f), Math.round(h * f), true);
    }

    public static byte[] jpeg(Bitmap b, int calidad) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, calidad, out);
        return out.toByteArray();
    }

    /** "data:image/jpeg;base64,..." (Glide sabe cargar este formato). */
    public static String dataUrl(byte[] jpeg) {
        return "data:image/jpeg;base64," + Base64.encodeToString(jpeg, Base64.NO_WRAP);
    }
}
