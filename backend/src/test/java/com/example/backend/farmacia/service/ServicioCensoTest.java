package com.example.backend.farmacia.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Sin Intelisis, el nombre guardado ("Nombre(s) Paterno Materno") se parte en apellidos y nombres. */
class ServicioCensoTest {

    @Test
    void partirNombre() {
        assertThat(ServicioCenso.partirNombre("JUAN ESTEBAN HERNANDEZ XX")).containsExactly("HERNANDEZ", "XX", "JUAN ESTEBAN");
        assertThat(ServicioCenso.partirNombre("DAIRA LUIS")).containsExactly("LUIS", null, "DAIRA");
        assertThat(ServicioCenso.partirNombre(null)).containsExactly(null, null, null);
    }

    @Test
    void elMismoExpedienteDeDosPersonasSeEligePorElNombre() {
        var rosa = new Object[]{"HERNANDEZ", "PORRAS", "ROSA", null};
        var monica = new Object[]{"SANTIAGO", "AMBROSIO", "MONICA DORA", null};
        assertThat(ServicioCenso.elegir(java.util.List.of(rosa, monica), "MONICA DORA SANTIAGO AMBROSIO")).isSameAs(monica);
        assertThat(ServicioCenso.elegir(java.util.List.of(rosa, monica), "OTRA PERSONA")).isNull();
    }
}
