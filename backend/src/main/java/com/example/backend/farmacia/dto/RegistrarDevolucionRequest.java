package com.example.backend.farmacia.dto;

import lombok.Getter;
import lombok.Setter;

import java.util.List;

@Getter
@Setter
public class RegistrarDevolucionRequest {
    private Long entregaId;
    private String motivo;
    // true = la receta se canceló (queda cerrada); false = error al despachar (lo devuelto vuelve a quedar pendiente).
    private boolean cancelarReceta;
    private List<PartidaDevueltaRequest> partidas;
}
