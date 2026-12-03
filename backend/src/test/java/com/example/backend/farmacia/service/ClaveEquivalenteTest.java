package com.example.backend.farmacia.service;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Un medicamento sin clave del catálogo (FCB-18…) queda surtible en cuanto Farmacia elige su clave. Se deshace al terminar. */
@SpringBootTest
@Transactional
class ClaveEquivalenteTest {

    @Autowired private ServicioCarrito carrito;
    @Autowired private JdbcTemplate haero;

    @Test
    void laClaveElegidaSeUsaEnElCarrito() {
        List<Map<String, Object>> sinClave = haero.queryForList("""
                SELECT TOP 1 m.id_ingreso, m.clave, m.medicamento FROM hosp_medicamento m JOIN hosp_estancia e ON e.id_ingreso = m.id_ingreso AND e.activa = 1
                WHERE m.activo = 1 AND m.clave IS NOT NULL AND NOT EXISTS (SELECT 1 FROM medicamento c WHERE c.clave = m.clave)""");
        Assumptions.assumeTrue(!sinClave.isEmpty(), "La base local no tiene medicamentos sin clave del catálogo");
        int ingreso = ((Number) sinClave.get(0).get("id_ingreso")).intValue();
        String claveIntelisis = (String) sinClave.get(0).get("clave");
        String usuario = haero.queryForObject("SELECT TOP 1 nombre_usuario FROM usuario ORDER BY id", String.class);

        carrito.elegirClave(claveIntelisis, (String) sinClave.get(0).get("medicamento"), "040.000.2106.00", usuario);

        assertThat(carrito.lineas(ingreso, LocalDate.now()))
                .anySatisfy(l -> {
                    assertThat(l.getClave()).isEqualTo("040.000.2106.00");
                    assertThat(l.isEnCatalogo()).isTrue();
                });
    }
}
