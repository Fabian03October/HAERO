package com.example.backend.farmacia.dto;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class PartidaDevueltaRequest {
    private Long partidaId;
    private Integer piezas;
    private boolean danado;
    // ESCANEO (el código de la caja traía el lote) o MANUAL (se revisó el lote impreso en la caja).
    private String verificacion;
}
