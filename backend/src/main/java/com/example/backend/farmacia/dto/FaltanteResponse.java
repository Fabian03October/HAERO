package com.example.backend.farmacia.dto;

import java.time.LocalDateTime;

/** Renglón del historial de lo que no se le entregó al paciente de una clave (no se borra). */
public record FaltanteResponse(LocalDateTime fecha, String tipo, int piezas, String motivo, String usuario) {
}
