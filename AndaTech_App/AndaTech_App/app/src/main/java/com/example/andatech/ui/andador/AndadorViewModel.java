package com.example.andatech.ui.andador;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import com.example.andatech.datos.Repositorio;
import com.example.andatech.modelo.Andador;
import com.google.firebase.firestore.ListenerRegistration;

/**
 * ViewModel compartido por la actividad de detalle y sus pestañas. Mantiene un ÚNICO oyente en
 * tiempo real del documento andadores/{id}; sobrevive a los giros de pantalla (ciclo de vida)
 * y se libera en onCleared().
 */
public class AndadorViewModel extends ViewModel {
    private final MutableLiveData<Andador> andador = new MutableLiveData<>();
    private final MutableLiveData<Boolean> eliminado = new MutableLiveData<>(false);
    private ListenerRegistration registro;
    private String id = "";

    public void iniciar(String id) {
        if (id.equals(this.id) && registro != null) return;
        this.id = id;
        detener();
        registro = Repositorio.andador(id).addSnapshotListener((doc, error) -> {
            if (doc == null) return;
            if (doc.exists()) andador.setValue(Andador.desdeDocumento(doc));
            else eliminado.setValue(true);
        });
    }

    public String id() {
        return id;
    }

    public LiveData<Andador> andador() {
        return andador;
    }

    public LiveData<Boolean> eliminado() {
        return eliminado;
    }

    private void detener() {
        if (registro != null) registro.remove();
        registro = null;
    }

    @Override
    protected void onCleared() {
        detener();
        super.onCleared();
    }
}
