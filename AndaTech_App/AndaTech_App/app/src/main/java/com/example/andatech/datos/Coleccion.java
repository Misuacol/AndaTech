package com.example.andatech.datos;

/**
 * Estructura de la base de datos NoSQL (Cloud Firestore).
 * <pre>
 * usuarios/{uid}                         COLECCIÓN RAÍZ · perfil + metadatos + lista "andadores"
 *    └─ accesos/{autoId}                 SUBCOLECCIÓN · historial de inicios de sesión
 * andadores/{andadorId}                  COLECCIÓN RAÍZ · persona, estado, ubicación, "cuidadores"
 *    ├─ eventos/{autoId}                 SUBCOLECCIÓN · avisos (caídas, SOS, temperatura...)
 *    ├─ diario/{aaaa-mm-dd}              SUBCOLECCIÓN · estadísticas por día
 *    ├─ lecturas/{autoId}                SUBCOLECCIÓN · histórico de sensores y posición
 *    └─ historialMedico/{autoId}         SUBCOLECCIÓN · registro médico de la persona
 * </pre>
 */
public final class Coleccion {
    public static final String USUARIOS = "usuarios";
    public static final String ACCESOS = "accesos";
    public static final String ANDADORES = "andadores";
    public static final String EVENTOS = "eventos";
    public static final String DIARIO = "diario";
    public static final String LECTURAS = "lecturas";
    public static final String HISTORIAL_MEDICO = "historialMedico";

    // Campos usados en consultas
    public static final String CUIDADORES = "cuidadores";
    public static final String FECHA = "fecha";
    public static final String TIPO = "tipo";
    public static final String GRAVEDAD = "gravedad";
    public static final String LEIDO = "leido";
    public static final String ANDADOR_ID = "andadorId";
    public static final String NOMBRE_BUSQUEDA = "persona.nombreBusqueda";

    private Coleccion() { }
}
