package com.example.backend.farmacia.dto;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.List;

@Getter
@AllArgsConstructor
public class ClaveRecetaResponse {
    private String clave;
    private String medicamento;
    private Integer piezasPorCaja;
    private int indicada;
    private int entregada;
    private int pendiente;
    private boolean noDispensada;
    private String motivo;
    // Cada vez que no se le entregó (o se le entregó a medias), con motivo, quién y cuándo.
    private List<FaltanteResponse> historialFaltantes;
}
