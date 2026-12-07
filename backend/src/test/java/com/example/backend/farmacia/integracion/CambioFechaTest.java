package com.example.backend.farmacia.integracion;

import com.example.backend.farmacia.service.ServicioCambioFecha;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Cambiar la fecha de un surtido contra la base real (se deshace al terminar). */
@SpringBootTest
@Transactional
class CambioFechaTest {

    @Autowired private ServicioCambioFecha cambios;
    @Autowired private JdbcTemplate haero;

    @Test
    void cambiaElDiaConservaLaHoraYDejaBitacora() {
        String usuario = haero.queryForObject("SELECT TOP 1 nombre_usuario FROM usuario ORDER BY id", String.class);
        Long usuarioId = haero.queryForObject("SELECT TOP 1 id FROM usuario ORDER BY id", Long.class);
        haero.update("INSERT INTO farmacia_receta (folio, paciente_nombre, estado, fecha, usuario_id) VALUES ('PRUEBA-FECHA', 'PACIENTE PRUEBA', 'SURTIDA', SYSDATETIME(), ?)", usuarioId);
        Long receta = haero.queryForObject("SELECT id FROM farmacia_receta WHERE folio = 'PRUEBA-FECHA'", Long.class);
        haero.update("INSERT INTO farmacia_entrega (receta_id, fecha, usuario_id, folio_anual, folio_anio, folio_turno) VALUES (?, DATEADD(MINUTE, 615, CAST(CAST(GETDATE() AS DATE) AS DATETIME2)), ?, 999999, YEAR(GETDATE()), 'M')", receta, usuarioId);
        Long entrega = haero.queryForObject("SELECT MAX(id) FROM farmacia_entrega WHERE receta_id = ?", Long.class, receta);
        LocalDate ayer = LocalDate.now().minusDays(1);

        assertThat(cambios.cambiar(List.of(entrega), ayer, "Se surtió ayer", usuario)).isEqualTo(1);
        assertThat(haero.queryForObject("SELECT CONVERT(varchar, fecha, 120) FROM farmacia_entrega WHERE id = ?", String.class, entrega))
                .isEqualTo(ayer + " 10:15:00");
        assertThat(haero.queryForObject("SELECT COUNT(*) FROM farmacia_cambio_fecha WHERE entrega_id = ?", Integer.class, entrega)).isEqualTo(1);
        // Queda en la serie de su turno y año (los folios se recorren por fecha; ver FoliosAnualesTest).
        assertThat(haero.queryForObject("SELECT folio_turno FROM farmacia_entrega WHERE id = ?", String.class, entrega)).isEqualTo("M");
        assertThat(haero.queryForObject("SELECT folio_anio FROM farmacia_entrega WHERE id = ?", Integer.class, entrega)).isEqualTo(ayer.getYear());
        assertThatThrownBy(() -> cambios.cambiar(List.of(entrega), LocalDate.now().plusDays(1), "x", usuario)).isInstanceOf(ResponseStatusException.class);
    }
}
