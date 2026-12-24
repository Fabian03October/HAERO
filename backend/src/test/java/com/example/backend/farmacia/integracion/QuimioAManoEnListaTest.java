package com.example.backend.farmacia.integracion;

import com.example.backend.farmacia.service.ServicioQuimioterapia;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Una quimioterapia capturada a mano (no está en la copia de Intelisis) sale en las listas sin tener que buscarla. Se deshace al terminar. */
@SpringBootTest
@Transactional
class QuimioAManoEnListaTest {

    private static final int FOLIO = 999999901;

    @Autowired private ServicioQuimioterapia quimio;
    @Autowired private JdbcTemplate haero;

    private boolean sale(String filtro, String buscar, LocalDate desde) {
        return quimio.solicitudes(filtro, buscar, desde, null, null).stream().anyMatch(s -> s.folio() == FOLIO);
    }

    @Test
    void saleEnYaSurtidasYNoEnPorSurtir() {
        List<Long> ids = haero.queryForList("SELECT TOP 1 id FROM quimio_preparacion ORDER BY id DESC", Long.class);
        assumeTrue(!ids.isEmpty(), "La base no tiene ninguna quimioterapia surtida");
        haero.update("UPDATE quimio_preparacion SET folio_solicitud = ?, sesion = 1, fecha = SYSDATETIME() WHERE id = ?", String.valueOf(FOLIO), ids.get(0));

        assertThat(sale("SURTIDAS", null, null)).isTrue();
        assertThat(sale("TODAS", null, null)).isTrue();
        assertThat(sale("POR_SURTIR", null, null)).isFalse();
        assertThat(sale("HOY", null, null)).isFalse();
        assertThat(sale("SURTIDAS", String.valueOf(FOLIO), null)).isTrue();
        assertThat(sale("SURTIDAS", null, LocalDate.now().plusDays(1))).isFalse();

        // El contador de "Con pendientes" coincide con lo que sale en esa lista.
        int antes = quimio.resumen().conPendientes();
        assertThat(sale("CON_PENDIENTES", null, null)).isFalse();
        haero.update("UPDATE quimio_renglon SET no_surtido = 1 WHERE preparacion_id = ?", ids.get(0));
        assertThat(quimio.resumen().conPendientes()).isEqualTo(antes + 1);
    }
}
