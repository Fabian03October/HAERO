package com.example.backend.farmacia.integracion;

import com.example.backend.farmacia.dto.CajaEntregaRequest;
import com.example.backend.farmacia.dto.ClaveRecetaRequest;
import com.example.backend.farmacia.dto.PacienteRequest;
import com.example.backend.farmacia.dto.RegistrarEntregaRequest;
import com.example.backend.farmacia.service.ServicioEntregas;
import com.example.backend.farmacia.service.ServicioInventarioFarmacia;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.sql.Date;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Un lote se surte hasta el final de su último día, y lo surtido antes de caducar se puede capturar después. */
@SpringBootTest
@Transactional
class LoteCaducadoTest {

    @Autowired private ServicioEntregas entregas;
    @Autowired private ServicioInventarioFarmacia inventario;
    @Autowired private com.example.backend.supervision.service.ServicioAlertasAuditoria alertas;
    @Autowired private JdbcTemplate haero;
    @Autowired private jakarta.persistence.EntityManager em;

    private final LocalDate hoy = LocalDate.now();
    private long loteId;
    private String clave;
    private String numero;

    @BeforeEach
    void unLoteConDiezPiezas() {
        // Con fecha de ayer: en la primera semana del año el día queda en el año anterior y "Cambiar fecha" no lo permite.
        Assumptions.assumeTrue(hoy.getDayOfYear() > 6, "Se surte con fecha de este año");
        var l = haero.queryForList("SELECT TOP 1 id, medicamento_clave, numero_lote FROM farmacia_lote WHERE piezas > 0 ORDER BY id DESC");
        Assumptions.assumeTrue(!l.isEmpty(), "La base local no tiene existencias");
        loteId = ((Number) l.get(0).get("id")).longValue();
        clave = (String) l.get(0).get("medicamento_clave");
        numero = (String) l.get(0).get("numero_lote");
        haero.update("DELETE FROM farmacia_acta_caducos_partida WHERE baja_id IN (SELECT id FROM farmacia_baja WHERE farmacia_lote_id = ? AND motivo = 'CADUCIDAD')", loteId);
        haero.update("DELETE FROM farmacia_baja WHERE farmacia_lote_id = ? AND motivo = 'CADUCIDAD'", loteId);
        haero.update("UPDATE farmacia_lote SET piezas = 10 WHERE id = ?", loteId);
    }

    @AfterEach
    void limpiar() {
        RequestContextHolder.resetRequestAttributes();
    }

    private void caduca(LocalDate dia) {
        haero.update("UPDATE farmacia_lote SET caducidad = ? WHERE id = ?", Date.valueOf(dia), loteId);
        em.clear();
    }

    private RegistrarEntregaRequest surtir(int piezas, LocalDate dia) {
        ClaveRecetaRequest c = new ClaveRecetaRequest();
        c.setClave(clave);
        c.setPiezasIndicadas(piezas);
        CajaEntregaRequest caja = new CajaEntregaRequest();
        caja.setClave(clave);
        caja.setLote(numero);
        caja.setPiezas(piezas);
        PacienteRequest p = new PacienteRequest();
        p.setNombre("Paciente De Prueba");
        p.setExpediente("PRUEBA-CAD");
        RegistrarEntregaRequest r = new RegistrarEntregaRequest();
        r.setFolioReceta("PRUEBA-CAD-1");
        r.setPaciente(p);
        r.setClaves(List.of(c));
        r.setCajas(List.of(caja));
        r.setFecha(dia);
        return r;
    }

    private int piezas() {
        em.flush();
        return haero.queryForObject("SELECT piezas FROM farmacia_lote WHERE id = ?", Integer.class, loteId);
    }

    private int caducadas() {
        em.flush();
        return haero.queryForObject("SELECT COALESCE(SUM(piezas), 0) FROM farmacia_baja WHERE farmacia_lote_id = ? AND motivo = 'CADUCIDAD'", Integer.class, loteId);
    }

    private static void confirmar(String motivo) {
        MockHttpServletRequest peticion = new MockHttpServletRequest();
        peticion.addHeader("X-Confirma-Caducado", motivo);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(peticion));
    }

    @Test
    void elDiaQueCaducaTodaviaSeSurte() {
        caduca(hoy);
        inventario.bajasAutomaticasPorCaducidad();
        assertThat(piezas()).isEqualTo(10);
        entregas.registrar(surtir(4, null), "farmacia");
        assertThat(piezas()).isEqualTo(6);
    }

    @Test
    void capturadoTarde_pideConfirmarYNoDescuentaDosVeces() {
        caduca(hoy.minusDays(2));
        inventario.bajasAutomaticasPorCaducidad();
        assertThat(piezas()).isZero();
        assertThat(caducadas()).isEqualTo(10);
        assertThat(inventario.caducadosVigentesEl(hoy.minusDays(4))).anyMatch(l -> l.getId() == loteId && l.getPiezas() == 10);
        assertThat(inventario.caducadosVigentesEl(hoy.minusDays(1))).noneMatch(l -> l.getId() == loteId);

        assertThatThrownBy(() -> entregas.registrar(surtir(4, hoy.minusDays(4)), "farmacia")).hasMessageContaining("LOTE CADUCADO: ");
        assertThat(caducadas()).isEqualTo(10);

        confirmar("Se%20fue%20la%20luz");
        entregas.registrar(surtir(4, hoy.minusDays(4)), "farmacia");
        assertThat(piezas()).isZero();
        assertThat(caducadas()).isEqualTo(6);
        assertThat(haero.queryForObject("SELECT SUM(piezas) FROM farmacia_movimiento WHERE farmacia_lote_id = ? AND tipo = 'BAJA' AND registrado_en >= ?",
                Integer.class, loteId, Date.valueOf(hoy))).isEqualTo(-6);
        assertThat(haero.queryForObject("SELECT TOP 1 motivo FROM farmacia_correccion_lote WHERE farmacia_lote_id = ? ORDER BY id DESC", String.class, loteId))
                .contains("antes de caducar", "Se fue la luz");
        // No se le cuenta como error de lote: ya sale como surtido capturado después.
        assertThat(alertas.casos(hoy, hoy, null)).noneMatch(c -> c.motivo() != null && c.motivo().contains("Se fue la luz"));
    }

    @Test
    void siYaEstabaCaducadoEseDia_niConfirmandoSeSurte() {
        caduca(hoy.minusDays(4));
        inventario.bajasAutomaticasPorCaducidad();
        confirmar("");
        assertThatThrownBy(() -> entregas.registrar(surtir(4, hoy.minusDays(2)), "farmacia")).hasMessageContaining("venció el");
        assertThatThrownBy(() -> entregas.registrar(surtir(4, null), "farmacia")).hasMessageContaining("venció el");
        assertThat(caducadas()).isEqualTo(10);
    }

    @Test
    void loQueYaFueEnUnActaNoSeRecupera() {
        caduca(hoy.minusDays(2));
        inventario.bajasAutomaticasPorCaducidad();
        em.flush();
        Long usuario = haero.queryForObject("SELECT id FROM usuario WHERE nombre_usuario = 'farmacia'", Long.class);
        Long acta = haero.queryForObject("INSERT INTO farmacia_acta_caducos (entrego_id) OUTPUT INSERTED.id VALUES (?)", Long.class, usuario);
        haero.update("INSERT INTO farmacia_acta_caducos_partida (acta_id, baja_id, piezas_enviadas) SELECT ?, id, piezas FROM farmacia_baja "
                + "WHERE farmacia_lote_id = ? AND motivo = 'CADUCIDAD'", acta, loteId);
        confirmar("");
        assertThatThrownBy(() -> entregas.registrar(surtir(4, hoy.minusDays(4)), "farmacia")).hasMessageContaining("en un acta a Almacén");
    }
}
