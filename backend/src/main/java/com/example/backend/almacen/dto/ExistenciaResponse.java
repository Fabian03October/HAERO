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
    // Red fría (V82): si este renglón está en red fría, y cuántas cajas en red fría hay de cuántas, en este estante
    // y en todo el lote (para pintar el termómetro: cajasRedFriaLote / cajasLote).
    private boolean redFria;
    private int cajasRedFriaUbicacion;
    private int cajasUbicacion;
    private int cajasRedFriaLote;
    private int cajasLote;
}
