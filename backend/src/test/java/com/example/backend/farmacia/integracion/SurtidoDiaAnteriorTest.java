package com.example.backend.farmacia.integracion;

import com.example.backend.farmacia.service.ServicioHojasCarrito;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Paracetamol indicado hace 4 días y cancelado ayer: se puede registrar lo que se dio hace 2 días (con su fecha, sin folio,
 * su hoja y la baja por volumen de ese día), y también lo de hace 5 días (todavía no estaba indicado: no se bloquea). Se deshace al terminar.
 */
@SpringBootTest
@Transactional
class SurtidoDiaAnteriorTest {

    @Autowired private ServicioHojasCarrito hojas;
    @Autowired private JdbcTemplate haero;
    @Autowired private com.example.backend.farmacia.service.ServicioCarrito carrito;
    @Autowired private jakarta.persistence.EntityManager em;
    @Autowired private com.example.backend.farmacia.service.ServicioCambioFecha cambiosFecha;

    @Test
    void registraLoIndicadoEseDiaAunqueDespuesSeCancelara() {
        List<Map<String, Object>> internado = haero.queryForList("SELECT TOP 1 e.id_ingreso FROM " + com.example.backend.hospitalizacion.service.ServicioHospitalizacion.OCUPANTES
                + " e JOIN hosp_cama c ON c.espacio = e.espacio");
        List<Map<String, Object>> lote = haero.queryForList("SELECT TOP 1 medicamento_clave, numero_lote FROM farmacia_lote WHERE piezas >= 5 AND caducidad > GETDATE() ORDER BY id");
        Assumptions.assumeTrue(!internado.isEmpty() && !lote.isEmpty(), "La base local no tiene pacientes en cama o existencias");
        int ingreso = ((Number) internado.get(0).get("id_ingreso")).intValue();
        String clave = (String) lote.get(0).get("medicamento_clave");
        String usuario = haero.queryForObject("SELECT TOP 1 nombre_usuario FROM usuario ORDER BY id", String.class);
        LocalDate hoy = LocalDate.now();
        haero.update("""
                INSERT INTO hosp_medicamento (id, id_ind_medica, id_ingreso, clave, medicamento, indicado_en, activo, suspendido_en, actualizado_en)
                VALUES (-990001, -990001, ?, ?, 'PRUEBA', ?, 0, ?, SYSDATETIME())
                """, ingreso, clave, Timestamp.valueOf(hoy.minusDays(4).atTime(9, 0)), Timestamp.valueOf(hoy.minusDays(1).atTime(10, 0)));
        LocalDate dia = hoy.minusDays(2);
        Assumptions.assumeTrue(dia.getYear() == hoy.getYear(), "Cerca del 1 de enero la prueba no aplica");

        var surtido = hojas.surtirDiaAnterior(ingreso, dia, clave, 2, null, null, null, usuario);

        String folio = "HOSP-" + dia.format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE) + "-" + ingreso;
        Map<String, Object> entrega = haero.queryForMap("""
                SELECT TOP 1 e.fecha, e.folio_anual, e.baja_volumen_folio FROM farmacia_entrega e JOIN farmacia_receta r ON r.id = e.receta_id
                WHERE r.folio = ? ORDER BY e.id DESC""", folio);
        assertThat(((Timestamp) entrega.get("fecha")).toLocalDateTime().toLocalDate()).isEqualTo(dia);
        assertThat(entrega.get("folio_anual")).isNull();
        assertThat(((Number) entrega.get("baja_volumen_folio")).intValue()).isEqualTo(surtido.bajaVolumen());
        assertThat(hojas.hojasBaja(surtido.central(), dia, ingreso, surtido.cierre())).hasSize(1);
        // Si luego se cambia su fecha, su hoja se sigue abriendo en el día nuevo (la receta conserva el folio de su día original).
        Long idEntrega = haero.queryForObject("SELECT TOP 1 e.id FROM farmacia_entrega e JOIN farmacia_receta r ON r.id = e.receta_id WHERE r.folio = ? ORDER BY e.id DESC", Long.class, folio);
        cambiosFecha.cambiar(List.of(idEntrega), dia.minusDays(1), null, usuario);
        assertThat(hojas.hojasBaja(surtido.central(), dia.minusDays(1), ingreso, null)).hasSize(1);
        cambiosFecha.cambiar(List.of(idEntrega), dia, null, usuario);
        // La hoja de ese día toma folio de su turno, en el lugar que le toca por su fecha.
        assertThat(haero.queryForObject("SELECT h.folio_anual FROM farmacia_hoja_baja h JOIN farmacia_receta r ON r.id = h.receta_id WHERE r.folio = ?",
                Integer.class, folio)).isNotNull();
        // Otro medicamento en la misma sesión del carrito con esa fecha: misma hoja (mismo cierre), no una nueva.
        var otro = hojas.surtirDiaAnterior(ingreso, dia, clave, 1, null, surtido.cierre(), null, usuario);
        assertThat(otro.cierre()).isEqualTo(surtido.cierre());

        // Aunque ese día todavía no estuviera indicado: Farmacia sabe que se dio, no se bloquea.
        assertThat(hojas.surtirDiaAnterior(ingreso, hoy.minusDays(5), clave, 1, null, null, null, usuario).dia()).isEqualTo(hoy.minusDays(5));
        assertThatThrownBy(() -> hojas.surtirDiaAnterior(ingreso, hoy, clave, 1, null, null, null, usuario))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("día anterior");

        // Ya salió de la cama (egreso de hoy): no tiene carrito, así que lo de hoy también se registra aquí.
        haero.update("""
                INSERT INTO hosp_medicamento (id, id_ind_medica, id_ingreso, clave, medicamento, indicado_en, activo, suspendido_en, actualizado_en)
                VALUES (-990002, -990002, ?, ?, 'PRUEBA', ?, 1, NULL, SYSDATETIME())
                """, ingreso, clave, Timestamp.valueOf(hoy.minusDays(4).atTime(9, 0)));
        haero.update("UPDATE hosp_estancia SET activa = 0, egreso_detectado = SYSDATETIME() WHERE id_ingreso = ?", ingreso);
        var deHoy = hojas.surtirDiaAnterior(ingreso, hoy, clave, 1, null, null, null, usuario);
        assertThat(deHoy.dia()).isEqualTo(hoy);
    }

    @Test
    void loMetidoHoyAlCarritoPasaAOtroDia() {
        List<Map<String, Object>> internado = haero.queryForList("SELECT TOP 1 e.id_ingreso FROM " + com.example.backend.hospitalizacion.service.ServicioHospitalizacion.OCUPANTES
                + " e JOIN hosp_cama c ON c.espacio = e.espacio");
        List<Map<String, Object>> lote = haero.queryForList("SELECT TOP 1 medicamento_clave FROM farmacia_lote WHERE piezas >= 5 AND caducidad > GETDATE() ORDER BY id");
        Assumptions.assumeTrue(!internado.isEmpty() && !lote.isEmpty(), "La base local no tiene pacientes en cama o existencias");
        int ingreso = ((Number) internado.get(0).get("id_ingreso")).intValue();
        String clave = (String) lote.get(0).get("medicamento_clave");
        String usuario = haero.queryForObject("SELECT TOP 1 nombre_usuario FROM usuario ORDER BY id", String.class);
        LocalDate hoy = LocalDate.now();
        LocalDate dia = hoy.minusDays(2);
        Assumptions.assumeTrue(dia.getYear() == hoy.getYear(), "Cerca del 1 de enero la prueba no aplica");
        haero.update("""
                INSERT INTO hosp_medicamento (id, id_ind_medica, id_ingreso, clave, medicamento, indicado_en, activo, actualizado_en)
                VALUES (-990002, -990002, ?, ?, 'PRUEBA', ?, 1, SYSDATETIME())
                """, ingreso, clave, Timestamp.valueOf(hoy.minusDays(4).atTime(9, 0)));
        var pedido = new com.example.backend.farmacia.dto.SurtirCarritoRequest();
        pedido.setIdIngreso(ingreso);
        pedido.setClave(clave);
        pedido.setPiezas(3);
        carrito.surtir(pedido, usuario);
        int antes = haero.queryForObject("SELECT COALESCE(SUM(piezas), 0) FROM farmacia_lote WHERE medicamento_clave = ?", Integer.class, clave);

        var surtido = hojas.pasarADiaAnterior(ingreso, List.of(clave), dia, usuario);
        em.flush();

        assertThat(haero.queryForObject("""
                SELECT COALESCE(SUM(p.piezas - p.piezas_devueltas), 0) FROM farmacia_entrega_partida p JOIN farmacia_entrega e ON e.id = p.entrega_id
                JOIN farmacia_receta r ON r.id = e.receta_id JOIN farmacia_receta_clave rc ON rc.id = p.receta_clave_id
                WHERE r.folio = ? AND rc.medicamento_clave = ?""", Integer.class,
                "HOSP-" + hoy.format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE) + "-" + ingreso, clave)).isZero();
        String folio = "HOSP-" + dia.format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE) + "-" + ingreso;
        assertThat(haero.queryForObject("""
                SELECT SUM(p.piezas - p.piezas_devueltas) FROM farmacia_entrega_partida p JOIN farmacia_entrega e ON e.id = p.entrega_id
                JOIN farmacia_receta r ON r.id = e.receta_id WHERE r.folio = ? AND CAST(e.fecha AS date) = ?""", Integer.class, folio, java.sql.Date.valueOf(dia))).isEqualTo(3);
        // Las piezas no se cuentan dos veces: el inventario queda igual que con el surtido de hoy.
        assertThat(haero.queryForObject("SELECT COALESCE(SUM(piezas), 0) FROM farmacia_lote WHERE medicamento_clave = ?", Integer.class, clave)).isEqualTo(antes);
        assertThat(hojas.hojasBaja(surtido.central(), dia, ingreso, surtido.cierre())).hasSize(1);
    }
}
