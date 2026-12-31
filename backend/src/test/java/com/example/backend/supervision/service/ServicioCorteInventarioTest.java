package com.example.backend.supervision.service;

import com.example.backend.farmacia.service.ServicioHojasCarrito;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SpringBootTest
@Transactional
class ServicioCorteInventarioTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;

    @Test
    void elCierreEsEl31ALas8() {
        LocalDateTime de2026 = LocalDateTime.of(2026, 12, 31, 20, 0);
        assertThat(ServicioCorteInventario.ultimoCierre(de2026.minusSeconds(1))).isEqualTo(de2026.minusYears(1));
        assertThat(ServicioCorteInventario.ultimoCierre(de2026)).isEqualTo(de2026);
        assertThat(ServicioCorteInventario.ultimoCierre(LocalDateTime.of(2027, 1, 2, 9, 0))).isEqualTo(de2026);
    }

    @Test
    void loDeLas8EnAdelanteNoEntra_yLoGuardadoYaNoCambia() {
        var lote = jdbc.queryForList("SELECT TOP 1 id, medicamento_clave AS clave, numero_lote AS lote FROM farmacia_lote WHERE piezas > 5 ORDER BY id DESC");
        Assumptions.assumeTrue(!lote.isEmpty(), "La base local no tiene existencias");
        String clave = (String) lote.get(0).get("clave");
        var hojas = mock(ServicioHojasCarrito.class);
        var servicio = new ServicioCorteInventario(jdbc, new ServicioAuditoria(jdbc, null, hojas), json);
        LocalDateTime cierre = LocalDateTime.now().withNano(0).minusMinutes(5);

        assertThatThrownBy(() -> servicio.guardar(cierre, null)).isInstanceOf(ResponseStatusException.class).hasMessageContaining("Intelisis");
        when(hojas.precios(anyList())).thenReturn(Map.of(clave + "-1", new BigDecimal("5.25")));

        long antes = piezas(servicio.detalle(servicio.guardar(cierre, null).id()), lote.get(0));
        mover(lote.get(0).get("id"), cierre.minusSeconds(1));
        mover(lote.get(0).get("id"), cierre);
        mover(lote.get(0).get("id"), cierre.plusMinutes(1));
        var primero = servicio.cortes().get(0);
        var segundo = servicio.guardar(cierre, null);
        assertThat(piezas(servicio.detalle(segundo.id()), lote.get(0))).isEqualTo(antes - 1);
        assertThat(piezas(servicio.detalle(primero.id()), lote.get(0))).isEqualTo(antes);
        assertThat(servicio.detalle(primero.id()).costos()).anyMatch(c -> c.clave().equals(clave) && c.pieza().compareTo(new BigDecimal("5.25")) == 0);
        assertThat(primero.guardadoPor()).isNull();
    }

    private void mover(Object lote, LocalDateTime fecha) {
        jdbc.update("INSERT INTO farmacia_movimiento (farmacia_lote_id, tipo, piezas, fecha, usuario_id) SELECT ?, 'BAJA', -1, ?, MIN(id) FROM usuario", lote, Timestamp.valueOf(fecha));
        jdbc.update("UPDATE farmacia_lote SET piezas = piezas - 1 WHERE id = ?", lote);
    }

    private static long piezas(ServicioCorteInventario.Detalle d, Map<String, Object> lote) {
        return d.lotes().stream().filter(l -> l.clave().equals(lote.get("clave")) && l.lote().equals(lote.get("lote"))).mapToLong(ServicioAuditoria.LoteInventario::piezasFarmacia).sum();
    }
}
