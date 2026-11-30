package com.example.backend.farmacia.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** El área de un surtido sale del folio de su receta (la hoja de baja y el historial la muestran). */
class ServicioHojasCarritoAreaTest {

    @Test
    void elAreaSaleDelPrefijoDeLaReceta() {
        assertThat(ServicioHojasCarrito.areaDeReceta("HOSP-20261130-77676")).isEqualTo("HOSPITALIZACION");
        assertThat(ServicioHojasCarrito.areaDeReceta("QUIM-123")).isEqualTo("QUIMIOTERAPIA");
        assertThat(ServicioHojasCarrito.areaDeReceta("QX-5")).isEqualTo("QUIROFANO");
        assertThat(ServicioHojasCarrito.areaDeReceta("R12345")).isEqualTo("VENTANILLA");
        assertThat(ServicioHojasCarrito.areaDeReceta(null)).isEqualTo("VENTANILLA");
    }
}
