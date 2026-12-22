package com.example.backend.farmacia.service;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

class ServicioFolioEstanteTest {

    @Test
    void ordenDeEstantes_A1EsElPrimeroYA10VaDespuesDeA2() {
        TreeSet<String> estantes = new TreeSet<>(ServicioFolioEstante.ORDEN_ESTANTE);
        estantes.addAll(List.of("B1", "A10", "A2", "A1", "Red fria", "C 3"));
        assertThat(estantes).containsExactly("A1", "A2", "A10", "B1", "C 3", "Red fria");
        TreeSet<String> almacen = new TreeSet<>(ServicioFolioEstante.ORDEN_ESTANTE);
        almacen.addAll(List.of("R1-A", "24-B", "2-A", "1-B", "1-A", "R10-A", "R2-A"));
        assertThat(almacen).containsExactly("R1-A", "R2-A", "R10-A", "1-A", "1-B", "2-A", "24-B");
        TreeSet<String> farmacia = new TreeSet<>(ServicioFolioEstante.ORDEN_ESTANTE);
        farmacia.addAll(List.of("6-F", "B1", "A3 / A9", "A3", "A1"));
        assertThat(farmacia.first()).isEqualTo("A1");
        assertThat(farmacia).containsExactly("A1", "A3", "A3 / A9", "B1", "6-F");
        assertThat(ServicioFolioEstante.folio(1)).isEqualTo("INV-001");
    }
}
