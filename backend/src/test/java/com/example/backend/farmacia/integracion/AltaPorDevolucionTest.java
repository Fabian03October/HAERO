package com.example.backend.farmacia.integracion;

import com.example.backend.farmacia.dto.HojaBajaResponse;
import com.example.backend.farmacia.service.ServicioAltasFarmacia;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Alta sin paciente contra la base real: las piezas vuelven al lote y sale la hoja de alta. Se deshace al terminar. */
@SpringBootTest
@Transactional
class AltaPorDevolucionTest {

    @Autowired private ServicioAltasFarmacia altas;
    @Autowired private JdbcTemplate haero;
    @Autowired private jakarta.persistence.EntityManager em;

    @Test
    void sinPaciente_regresaAlLoteYArmaLaHoja() {
        Map<String, Object> lote = haero.queryForMap("SELECT TOP 1 id, medicamento_clave, numero_lote, piezas FROM farmacia_lote ORDER BY id");
        String usuario = haero.queryForObject("SELECT TOP 1 nombre_usuario FROM usuario ORDER BY id", String.class);
        int antes = ((Number) lote.get("piezas")).intValue();

        List<HojaBajaResponse> hoja = altas.registrar(new ServicioAltasFarmacia.NuevaAlta("Sobró del stock", null, null,
                List.of(new ServicioAltasFarmacia.PartidaAlta(null, (String) lote.get("medicamento_clave"), (String) lote.get("numero_lote"), 3, null))), usuario);

        assertThat(hoja).singleElement().satisfies(h -> {
            assertThat(h.getArea()).isEqualTo("ALTA");
            assertThat(h.getTotalPiezas()).isEqualTo(3);
        });
        em.flush();
        assertThat(haero.queryForObject("SELECT piezas FROM farmacia_lote WHERE id = ?", Integer.class, lote.get("id"))).isEqualTo(antes + 3);
    }
}
