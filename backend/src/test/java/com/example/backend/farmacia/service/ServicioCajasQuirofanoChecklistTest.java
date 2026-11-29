package com.example.backend.farmacia.service;

import com.example.backend.farmacia.dto.CajasQuirofanoDtos.DevueltoRequest;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Checklist de devolución de una caja de quirófano: qué NO regresó de cada lote (de ahí salen lo usado y el extravío). */
class ServicioCajasQuirofanoChecklistTest {

    private static final String PARACETAMOL = "010.000.5721.02";
    private static final String EFEDRINA = "010.000.0101.00";

    // La caja salió con paracetamol de dos lotes (2 del que caduca antes, 3 del otro) y 1 efedrina.
    private final List<ServicioCajasQuirofano.Pieza> piezas = List.of(
            new ServicioCajasQuirofano.Pieza(1, PARACETAMOL, "A", LocalDate.of(2027, 1, 31), 2),
            new ServicioCajasQuirofano.Pieza(2, PARACETAMOL, "B", LocalDate.of(2027, 6, 30), 3),
            new ServicioCajasQuirofano.Pieza(3, EFEDRINA, "E", LocalDate.of(2027, 3, 31), 1));

    private final Map<String, ServicioCajasQuirofano.Contenido> contenido = new LinkedHashMap<>(Map.of(
            PARACETAMOL, new ServicioCajasQuirofano.Contenido(PARACETAMOL, "Paracetamol", 5, false, null),
            EFEDRINA, new ServicioCajasQuirofano.Contenido(EFEDRINA, "Efedrina", 1, false, null)));

    @Test
    void porClave_loQueNoRegresoSaleDelLoteQueCaducaPrimero() {
        var noRegreso = ServicioCajasQuirofano.noRegresoPorLote(List.of(
                new DevueltoRequest(PARACETAMOL, null, 2), new DevueltoRequest(EFEDRINA, null, 1)), contenido, piezas);
        // No regresaron 3 de paracetamol: 2 del lote A (caduca antes) y 1 del B. La efedrina regresó.
        assertThat(noRegreso).containsEntry(1L, 2).containsEntry(2L, 1).containsEntry(3L, 0);
    }

    @Test
    void porLote_seRespetaElLoteQueRegreso() {
        var noRegreso = ServicioCajasQuirofano.noRegresoPorLote(List.of(
                new DevueltoRequest(PARACETAMOL, "A", 2), new DevueltoRequest(PARACETAMOL, "B", 0),
                new DevueltoRequest(EFEDRINA, null, 0)), contenido, piezas);
        // Regresó completo el lote A; del B no regresó nada; la efedrina no regresó.
        assertThat(noRegreso).containsEntry(1L, 0).containsEntry(2L, 3).containsEntry(3L, 1);
    }

    @Test
    void errores_delChecklist() {
        // Falta revisar un medicamento.
        assertThatThrownBy(() -> ServicioCajasQuirofano.noRegresoPorLote(List.of(new DevueltoRequest(PARACETAMOL, null, 5)), contenido, piezas))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Falta revisar");
        // Regresa más de lo que salió del lote.
        assertThatThrownBy(() -> ServicioCajasQuirofano.noRegresoPorLote(List.of(new DevueltoRequest(PARACETAMOL, "A", 3),
                new DevueltoRequest(PARACETAMOL, "B", 0), new DevueltoRequest(EFEDRINA, null, 1)), contenido, piezas))
                .hasMessageContaining("regresan 3 piezas y salieron 2");
        // Por lote y completa a la vez.
        assertThatThrownBy(() -> ServicioCajasQuirofano.noRegresoPorLote(List.of(new DevueltoRequest(PARACETAMOL, "A", 2),
                new DevueltoRequest(PARACETAMOL, null, 1), new DevueltoRequest(EFEDRINA, null, 1)), contenido, piezas))
                .hasMessageContaining("por lote o completa");
        // Un lote con el que no salió la caja.
        assertThatThrownBy(() -> ServicioCajasQuirofano.noRegresoPorLote(List.of(new DevueltoRequest(PARACETAMOL, "Z", 1),
                new DevueltoRequest(EFEDRINA, null, 1)), contenido, piezas))
                .hasMessageContaining("no salió con el lote Z");
    }
}
