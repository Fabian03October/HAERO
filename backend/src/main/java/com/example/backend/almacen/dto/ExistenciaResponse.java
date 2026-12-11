package com.example.backend.almacen.dto;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.LocalDate;

@Getter
@AllArgsConstructor
public class ExistenciaResponse {
    private Long existenciaId;
    private String clave;
    private String nombreGenerico;
    private Long loteId;
    private String numeroLote;
    private LocalDate caducidad;
    private String ubicacion;
    private Integer cajas;
    private boolean fefo;
    private String proveedor;
    // De qué registro de Intelisis salió el lote y cuándo entró a SICOMED.
    private String movimientoIntelisis;
    private LocalDate fechaIngreso;
    // CCC/SCC: lo confirmado al recibir o, si no, lo que dice el lote (null si no se sabe).
    private String cartaCanje;
    private String fondo;
}
