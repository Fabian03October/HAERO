package com.example.backend.farmacia.controller;

import com.example.backend.farmacia.dto.EntregaPacienteResponse;
import com.example.backend.farmacia.dto.TrazabilidadResponse;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** A Almacén no le llega ningún dato de paciente, ni en las entregas ni en los consumos de Intelisis. */
class TrazabilidadSinPacientesTest {

    @Test
    void ocultaPacientesEnEntregasYConsumos() {
        var e = new EntregaPacienteResponse(null, "Consumo 1", "PACIENTE DE PRUEBA", "123", "010", "L1", 3, "Alguien", "Intelisis");
        TrazabilidadResponse r = new TrazabilidadResponse("LOTE", "L1", List.of(), List.of(e), null);
        r.setConsumosIntelisis(List.of(e));
        TrazabilidadResponse oculto = TrazabilidadController.sinPacientes(r);
        for (var lista : List.of(oculto.getEntregas(), oculto.getConsumosIntelisis())) {
            assertThat(lista).singleElement().satisfies(x -> {
                assertThat(x.getPaciente()).isEqualTo("Paciente (solo Farmacia)");
                assertThat(x.getExpediente()).isNull();
                assertThat(x.getPiezas()).isEqualTo(3);
            });
        }
    }
}
