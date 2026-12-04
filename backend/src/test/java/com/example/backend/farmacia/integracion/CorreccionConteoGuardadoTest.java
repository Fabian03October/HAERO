package com.example.backend.farmacia.integracion;

import com.example.backend.farmacia.service.ServicioCorreccionLotes;
import com.example.backend.farmacia.service.ServicioReporteInventario;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Contaron 110, se bajaron 30 (quedan 80) y eran 150: el renglón queda en 150 y el lote en 120. Se deshace al terminar. */
@SpringBootTest
@Transactional
class CorreccionConteoGuardadoTest {

    @Autowired private ServicioCorreccionLotes correcciones;
    @Autowired private JdbcTemplate haero;
    @Autowired private EntityManager em;
    @Autowired private ServicioReporteInventario reporte;

    @Test
    void soloSeSumaLaDiferenciaYSeRespetanLasBajas() {
        Map<String, Object> lote = haero.queryForMap("SELECT TOP 1 id, medicamento_clave, numero_lote, caducidad FROM farmacia_lote ORDER BY id");
        long loteId = ((Number) lote.get("id")).longValue();
        Long usuarioId = haero.queryForObject("SELECT TOP 1 id FROM usuario ORDER BY id", Long.class);
        String usuario = haero.queryForObject("SELECT TOP 1 nombre_usuario FROM usuario ORDER BY id", String.class);
        haero.update("UPDATE farmacia_lote SET piezas = 80 WHERE id = ?", loteId);
        haero.update("""
                INSERT INTO conteo_inicial_renglon (area, codigo, medicamento_clave, lote, caducidad, ubicacion, cantidad, registrado_por, registrado_en, guardado_en)
                VALUES ('FARMACIA', 'PRUEBA', ?, ?, ?, 'T-PRUEBA', 110, ?, SYSDATETIME(), SYSDATETIME())
                """, lote.get("medicamento_clave"), lote.get("numero_lote"), lote.get("caducidad"), usuarioId);
        Long renglon = haero.queryForObject("SELECT MAX(id) FROM conteo_inicial_renglon WHERE codigo = 'PRUEBA'", Long.class);
        em.clear();

        correcciones.corregirConteoGuardado(renglon, 150, "Se contó mal", usuario);
        em.flush();

        assertThat(haero.queryForObject("SELECT piezas FROM farmacia_lote WHERE id = ?", Integer.class, loteId)).isEqualTo(120);
        assertThat(haero.queryForObject("SELECT cantidad FROM conteo_inicial_renglon WHERE id = ?", Integer.class, renglon)).isEqualTo(150);
        // El reporte de inventario sale con la corrección, no con lo que se contó primero.
        assertThat(reporte.reporte("FARMACIA").renglones()).anySatisfy(r -> {
            assertThat(r.estante()).isEqualTo("T-PRUEBA");
            assertThat(r.cantidad()).isEqualTo(150);
            assertThat(r.fuente()).isNotBlank();
        });
    }
}
