package com.example.backend.farmacia.integracion;

import com.example.backend.farmacia.service.ServicioCorreccionLotes;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Corregir lote, caducidad y piezas contra la base real: queda la bitácora y el AJUSTE. Se deshace al terminar. */
@SpringBootTest
@Transactional
class CorreccionLoteTest {

    @Autowired private ServicioCorreccionLotes correcciones;
    @Autowired private JdbcTemplate haero;
    @Autowired private EntityManager em;

    @Test
    void corrigeYDejaElAntesYElDespues() {
        Map<String, Object> lote = haero.queryForMap("SELECT TOP 1 id, piezas FROM farmacia_lote ORDER BY id");
        long id = ((Number) lote.get("id")).longValue();
        int antes = ((Number) lote.get("piezas")).intValue();
        String usuario = haero.queryForObject("SELECT TOP 1 nombre_usuario FROM usuario ORDER BY id", String.class);

        var r = correcciones.corregir(id, new ServicioCorreccionLotes.Correccion("PRUEBA-CORR", LocalDate.of(2030, 1, 31), antes + 5, "Error de captura"), usuario);
        em.flush();

        assertThat(r.getLote()).isEqualTo("PRUEBA-CORR");
        assertThat(haero.queryForObject("SELECT piezas FROM farmacia_lote WHERE id = ?", Integer.class, id)).isEqualTo(antes + 5);
        assertThat(haero.queryForObject("SELECT COUNT(*) FROM farmacia_correccion_lote WHERE farmacia_lote_id = ? AND piezas_antes = ? AND piezas_despues = ?",
                Integer.class, id, antes, antes + 5)).isEqualTo(1);
        assertThat(haero.queryForObject("SELECT COUNT(*) FROM farmacia_movimiento WHERE farmacia_lote_id = ? AND tipo = 'AJUSTE' AND piezas = 5",
                Integer.class, id)).isEqualTo(1);
        assertThatThrownBy(() -> correcciones.corregir(id, new ServicioCorreccionLotes.Correccion(null, null, null, ""), usuario))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("por qué");
    }
}
