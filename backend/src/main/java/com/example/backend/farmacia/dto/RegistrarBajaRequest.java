package com.example.backend.farmacia.dto;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class RegistrarBajaRequest {
    private Long loteId;
    private Integer piezas;
    // CADUCIDAD, DANO o EXTRAVIO.
    private String motivo;
    private String detalle;
    // Día en que pasó (vacío = hoy); puede ser de los últimos días si se capturó tarde.
    private java.time.LocalDate fecha;
}
