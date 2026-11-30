package com.example.backend.farmacia.service;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class ServicioQuimioterapiaLaboratorioTest {

    private final Map<String, List<String>> labs = Map.of("A", List.of("ACCORD"), "B", List.of("ACCORD", "PISA"), "C", List.of("PISA"), "D", List.of("KARIZOO"));

    @Test
    void combinaSiCompartenLaboratorioOSiNoSeSabe() {
        assertFalse(ServicioQuimioterapia.sinLaboratorioComun(List.of("A", "B"), labs));
        assertFalse(ServicioQuimioterapia.sinLaboratorioComun(List.of("A", "X"), labs));   // X sin laboratorio registrado
        assertFalse(ServicioQuimioterapia.sinLaboratorioComun(List.of("X", "Y"), labs));
    }

    @Test
    void bloqueaSiAmbosConocidosYDistintos() {
        assertTrue(ServicioQuimioterapia.sinLaboratorioComun(List.of("A", "D"), labs));
        assertTrue(ServicioQuimioterapia.sinLaboratorioComun(List.of("A", "B", "C"), labs)); // A y C no comparten
    }
}
