package com.example.backend.farmacia.service;

import java.util.List;

/** Solo para pruebas de otros paquetes: abre LectorNotaQuimio.palabrasFarmaco, que es del paquete. */
public final class LectorNotaQuimioAcceso {

    private LectorNotaQuimioAcceso() {
    }

    public static List<String> palabrasFarmaco(String nombreGenerico) {
        return LectorNotaQuimio.palabrasFarmaco(nombreGenerico);
    }
}
