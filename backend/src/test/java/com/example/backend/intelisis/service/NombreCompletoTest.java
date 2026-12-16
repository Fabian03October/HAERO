package com.example.backend.intelisis.service;

import com.example.backend.farmacia.service.LectorNotaQuimioAcceso;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Claves con ficha en Intelisis: el genérico solo ("METOTREXATO SODICO") se completa con su forma, concentración y
 * presentación, para saber cuántas piezas trae la caja.
 */
class NombreCompletoTest {

    @Test
    void elGenericoSeCompletaConLoQueTraeLaCaja() {
        assertThat(ServicioSincronizacionIntelisis.nombreCompleto("METOTREXATO SODICO", "Tableta", "2.5 mg", "Envase con 50 tabletas."))
                .isEqualTo("METOTREXATO SODICO · Tableta 2.5 mg · Envase con 50 tabletas.");
        assertThat(ServicioSincronizacionIntelisis.nombreCompleto("POTASIO, CLORURO DE", "Solución inyectable", "1.49 g/10 ml",
                "Envase con 50 ampolletas con 10 ml."))
                .isEqualTo("POTASIO, CLORURO DE · Solución inyectable 1.49 g/10 ml · Envase con 50 ampolletas con 10 ml.");
    }

    @Test
    void loQueFaltaNoSeAgregaYLoRepetidoTampoco() {
        assertThat(ServicioSincronizacionIntelisis.nombreCompleto("SEVOFLURANO", null, null, "Envase con 250 ml de líquido."))
                .isEqualTo("SEVOFLURANO · Envase con 250 ml de líquido.");
        assertThat(ServicioSincronizacionIntelisis.nombreCompleto("ATROPINA", null, null, null)).isEqualTo("ATROPINA");
        assertThat(ServicioSincronizacionIntelisis.nombreCompleto("ITRACONAZOL 100 mg envase con 15 capsulas", null, null, "envase con 15 capsulas"))
                .isEqualTo("ITRACONAZOL 100 mg envase con 15 capsulas");
    }

    @Test
    void quimioterapiaSigueReconociendoElFarmaco() {
        // Lo que Quimioterapia usa para leer las notas: las primeras palabras del nombre.
        assertThat(LectorNotaQuimioAcceso.palabrasFarmaco(
                ServicioSincronizacionIntelisis.nombreCompleto("METOTREXATO SODICO", "Tableta", "2.5 mg", "Envase con 50 tabletas.")))
                .containsExactly("METOTREXATO");
        assertThat(LectorNotaQuimioAcceso.palabrasFarmaco(
                ServicioSincronizacionIntelisis.nombreCompleto("POTASIO, CLORURO DE", "Solución inyectable", "1.49 g/10 ml", "Envase con 50 ampolletas.")))
                .containsExactly("POTASIO");
        assertThat(LectorNotaQuimioAcceso.palabrasFarmaco(
                ServicioSincronizacionIntelisis.nombreCompleto("ACIDO FOLINICO (FOLINATO CALCICO)", "Solución inyectable", "50 mg/4 ml", "Envase con un frasco ámpula.")))
                .containsExactly("ACIDO", "FOLINICO");
    }
}
