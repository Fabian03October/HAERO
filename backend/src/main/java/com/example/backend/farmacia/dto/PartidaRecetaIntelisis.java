package com.example.backend.farmacia.dto;

import lombok.AllArgsConstructor;
import lombok.Getter;

/** Clave indicada en la receta de Intelisis (vsa_RecetaD). */
@Getter
@AllArgsConstructor
public class PartidaRecetaIntelisis {
    // Clave del catálogo de SICOMED; null si el médico escribió el fármaco sin clave.
    private String clave;
    private String medicamento;
    private Integer piezasPorCaja;
    private int cantidad;
    private boolean enCatalogo;
    // La clave que escribió el médico; si no es igual a "clave", Farmacia la cambió ("Cambiar clave").
    private String claveIndicada;
    // Indicación del médico ("TOMAR 1 TAB CADA 24 HORAS") y piezas que alcanzan para 2 meses; null si no se entiende.
    private String indicacion;
    private Integer piezasDosMeses;
}
