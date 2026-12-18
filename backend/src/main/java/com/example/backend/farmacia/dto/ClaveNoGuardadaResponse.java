package com.example.backend.farmacia.dto;

/**
 * Clave que viene en la receta de Intelisis pero no quedó en la receta de SICOMED (se quitó en una entrega
 * anterior sin decir por qué). Ventanilla la propone y el despachador decide si se agrega.
 */
public record ClaveNoGuardadaResponse(String clave, String medicamento, Integer piezasPorCaja, int piezasIndicadas) {
}
