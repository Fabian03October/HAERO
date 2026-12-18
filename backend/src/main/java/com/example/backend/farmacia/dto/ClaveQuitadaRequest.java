package com.example.backend.farmacia.dto;

import lombok.Getter;
import lombok.Setter;

/** Ventanilla: clave de la receta que se quitó a propósito, con el motivo (no se vuelve a proponer). */
@Getter
@Setter
public class ClaveQuitadaRequest {
    private String clave;
    private String motivo;
}
