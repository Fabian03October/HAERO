package com.example.backend.farmacia.integracion;

import com.example.backend.farmacia.dto.SurtirCarritoRequest;
import com.example.backend.farmacia.service.ServicioCarrito;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Potasio como aditivo de una solución indicada: se da de baja el potasio y en el carrito no sale como cancelado. */
@SpringBootTest
@Transactional
class AditivoSolucionTest {

    @Autowired private ServicioCarrito carrito;
    @Autowired private JdbcTemplate haero;

    @Test
    void seSurteElAditivoSinQueEsteIndicado() {
        List<Map<String, Object>> conSolucion = haero.queryForList("""
                SELECT TOP 1 m.id_ingreso, m.clave FROM hosp_medicamento m JOIN hosp_estancia e ON e.id_ingreso = m.id_ingreso AND e.activa = 1
                WHERE m.activo = 1 AND m.infusion = 1 AND m.clave IS NOT NULL AND m.clave <> '010.000.0524.00'
                  AND NOT EXISTS (SELECT 1 FROM hosp_medicamento k WHERE k.id_ingreso = m.id_ingreso AND k.activo = 1 AND k.clave = '010.000.0524.00')""");
        Integer stock = haero.queryForObject("SELECT COALESCE(SUM(piezas), 0) FROM farmacia_lote WHERE medicamento_clave = '010.000.0524.00' AND caducidad > GETDATE()", Integer.class);
        Assumptions.assumeTrue(!conSolucion.isEmpty() && stock > 2, "La base local no tiene un paciente con solución o potasio en existencia");
        int ingreso = ((Number) conSolucion.get(0).get("id_ingreso")).intValue();
        String solucion = (String) conSolucion.get(0).get("clave");
        String usuario = haero.queryForObject("SELECT TOP 1 nombre_usuario FROM usuario ORDER BY id", String.class);

        SurtirCarritoRequest r = new SurtirCarritoRequest();
        r.setIdIngreso(ingreso);
        r.setClave("010.000.0524.00");
        r.setPiezas(2);
        r.setAditivoDe(solucion);
        var surtido = carrito.surtir(r, usuario);

        assertThat(surtido.getLinea().getEstado()).isEqualTo("SURTIDO");
        assertThat(surtido.getLinea().getPosologia()).startsWith("Aditivo de");
    }
}
