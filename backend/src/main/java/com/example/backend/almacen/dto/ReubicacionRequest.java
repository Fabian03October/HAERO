package com.example.backend.almacen.dto;

import lombok.Getter;
import lombok.Setter;

/** HU37: mover cajas de un lote de una ubicación a otra. */
@Getter
@Setter
public class ReubicacionRequest {
    private Long existenciaId;
    private Integer cajas;
    private String ubicacionDestino;
    // Opcional (V82): si las cajas pasan a red fría (true) o a temperatura ambiente (false). Sin mandarlo, se llevan
    // la marca que tenían. Con él, el destino puede ser el mismo estante (solo cambia la marca).
    private Boolean redFriaDestino;
    // Opcional: por qué se mueven o se cambia su red fría.
    private String motivo;
}
