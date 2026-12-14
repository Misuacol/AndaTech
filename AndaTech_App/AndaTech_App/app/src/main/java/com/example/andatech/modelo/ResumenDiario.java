package com.example.andatech.modelo;

import com.google.firebase.firestore.DocumentSnapshot;

import java.util.Date;
import java.util.Map;

/** Estadística de un día: SUBCOLECCIÓN andadores/{id}/diario/{aaaa-mm-dd}. La Raspberry Pi
 *  la incrementa en tiempo real (tiempo andando, caídas por gravedad, SOS...). */
public class ResumenDiario {
    public String dia = "";
    public Date fecha;
    public long segundosAndando, caidas, caidasLeves, caidasModeradas, caidasGraves, sos, obstaculos;
    public Double tempMax, tempMin;

    public static ResumenDiario desdeDocumento(DocumentSnapshot d) {
        ResumenDiario r = new ResumenDiario();
        r.dia = d.getId();
        Map<String, Object> m = d.getData();
        if (m == null) return r;
        r.fecha = Leer.fecha(m, "fecha");
        r.segundosAndando = Leer.entero(m, "segundosAndando", 0);
        r.caidas = Leer.entero(m, "caidas", 0);
        r.caidasLeves = Leer.entero(m, "caidasLeves", 0);
        r.caidasModeradas = Leer.entero(m, "caidasModeradas", 0);
        r.caidasGraves = Leer.entero(m, "caidasGraves", 0);
        r.sos = Leer.entero(m, "sos", 0);
        r.obstaculos = Leer.entero(m, "obstaculos", 0);
        r.tempMax = Leer.doble(m, "tempMax");
        r.tempMin = Leer.doble(m, "tempMin");
        return r;
    }
}
