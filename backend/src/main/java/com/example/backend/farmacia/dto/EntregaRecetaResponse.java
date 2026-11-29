package com.example.backend.farmacia.dto;

import java.time.LocalDateTime;

/** Una partida (clave y lote) de una entrega de la receta, con lo devuelto y quién la entregó. */
public record EntregaRecetaResponse(LocalDateTime fecha, String folio, String clave, String lote,
                                    int piezas, int devueltas, String usuario) {
}
