package com.example.backend.farmacia.integracion;

import com.example.backend.farmacia.service.ServicioSurtidoDeMas;
import com.example.backend.supervision.service.ServicioAlertasAuditoria;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Lo entregado de más en Hospitalización se compara con lo que indicó el médico ese día y queda por revisar, no como error. */
@SpringBootTest
@Transactional
class SurtidoDeMasTest {

    private static final int INGRESO = 99999901;

    @Autowired private ServicioSurtidoDeMas servicio;
    @Autowired private ServicioAlertasAuditoria alertas;
    @Autowired private JdbcTemplate haero;

    private final LocalDate hoy = LocalDate.now();
    private final String folio = "HOSP-" + hoy.format(DateTimeFormatter.BASIC_ISO_DATE) + "-" + INGRESO;
    private String clave;
    private long usuario;
    private long recetaClave;
    private long receta;
    private long lote;

    @BeforeEach
    void unaRecetaDeHospitalizacion() {
        var l = haero.queryForList("SELECT TOP 1 id, medicamento_clave FROM farmacia_lote ORDER BY id");
        Assumptions.assumeTrue(!l.isEmpty(), "La base local no tiene lotes");
        lote = ((Number) l.get(0).get("id")).longValue();
        clave = (String) l.get(0).get("medicamento_clave");
        usuario = haero.queryForObject("SELECT id FROM usuario WHERE nombre_usuario = 'farmacia'", Long.class);
        receta = haero.queryForObject("INSERT INTO farmacia_receta (folio, paciente_nombre, fecha, usuario_id, estado) OUTPUT INSERTED.id VALUES (?, 'Paciente De Prueba', ?, ?, 'SURTIDA')",
                Long.class, folio, Timestamp.valueOf(LocalDateTime.now()), usuario);
        recetaClave = haero.queryForObject("INSERT INTO farmacia_receta_clave (receta_id, medicamento_clave, piezas_indicadas, piezas_entregadas) OUTPUT INSERTED.id VALUES (?, ?, 9, 9)",
                Long.class, receta, clave);
    }

    private void indicar(int id, String unidad, int dosis, Integer cada, Integer dosis24h, boolean activo) {
        haero.update("INSERT INTO hosp_medicamento (id, id_ind_medica, id_ingreso, clave, medicamento, dosis, unidad, cada, cada_unidad, dosis_24h, indicado_en, activo, suspendido_en, actualizado_en) "
                        + "VALUES (?, 1, ?, ?, 'Prueba', ?, ?, ?, 'horas', ?, ?, ?, ?, SYSDATETIME())", 99999900 + id, INGRESO, clave, dosis, unidad, cada, dosis24h,
                Timestamp.valueOf(hoy.minusDays(1).atTime(9, 0)), activo, activo ? null : Timestamp.valueOf(hoy.atStartOfDay().plusMinutes(1)));
    }

    private void entregar(int piezas, int devueltas) {
        long e = haero.queryForObject("INSERT INTO farmacia_entrega (receta_id, usuario_id, fecha) OUTPUT INSERTED.id VALUES (?, ?, ?)",
                Long.class, receta, usuario, Timestamp.valueOf(LocalDateTime.now()));
        haero.update("INSERT INTO farmacia_entrega_partida (entrega_id, receta_clave_id, farmacia_lote_id, piezas, piezas_devueltas) VALUES (?, ?, ?, ?, ?)", e, recetaClave, lote, piezas, devueltas);
    }

    private List<ServicioSurtidoDeMas.DeMas> deMas() {
        return servicio.enPeriodo(hoy, hoy).stream().filter(d -> d.folio().equals(folio)).toList();
    }

    @Test
    void saleLoQueSePasoYNoCuentaComoError() {
        indicar(1, "TABLETA", 1, 8, 3, true);
        // La misma dosis indicada otra vez no sube lo que tocaba.
        indicar(2, "TABLETA", 1, 8, 3, true);
        entregar(3, 0);
        assertThat(deMas()).isEmpty();
        int antes = alertas.erroresPorQuimico(hoy, hoy).stream().filter(q -> q.usuarioId() == usuario).mapToInt(ServicioAlertasAuditoria.ErroresQuimico::errores).sum();
        entregar(5, 1);
        assertThat(deMas()).singleElement().satisfies(d -> {
            assertThat(d.indicadas()).isEqualTo(3);
            assertThat(d.entregadas()).isEqualTo(7);
            assertThat(d.deMas()).isEqualTo(4);
        });
        assertThat(alertas.erroresPorQuimico(hoy, hoy)).filteredOn(q -> q.usuarioId() == usuario).singleElement().satisfies(q -> {
            assertThat(q.errores()).isEqualTo(antes);
            assertThat(q.porRevisar()).isPositive();
        });
        assertThat(alertas.casos(hoy, hoy, usuario)).anyMatch(c -> c.categoria().equals("REVISAR") && folio.equals(c.folio()) && c.motivo().contains("4 de más"));
        assertThat(alertas.alertas()).anyMatch(a -> a.tipo().equals("SURTIDO_DE_MAS") && folio.equals(a.folio()));
    }

    @Test
    void siLaDosisCambioEseDiaCuentanLasDos() {
        indicar(1, "TABLETA", 1, 8, 3, false);
        indicar(2, "TABLETA", 2, 8, 3, true);
        entregar(9, 0);
        assertThat(deMas()).isEmpty();
        entregar(1, 0);
        assertThat(deMas()).singleElement().satisfies(d -> assertThat(d.indicadas()).isEqualTo(9));
    }

    @Test
    void sinFrecuenciaOEnMililitrosNoSeSabeYNoSale() {
        indicar(1, "TABLETA", 1, null, 1, true);
        entregar(9, 0);
        assertThat(deMas()).isEmpty();
        haero.update("UPDATE hosp_medicamento SET cada = 0 WHERE id_ingreso = ?", INGRESO);
        assertThat(deMas()).isEmpty();
        haero.update("UPDATE hosp_medicamento SET cada = 24, unidad = 'MILILITRO' WHERE id_ingreso = ?", INGRESO);
        assertThat(deMas()).isEmpty();
        haero.update("DELETE FROM hosp_medicamento WHERE id_ingreso = ?", INGRESO);
        assertThat(deMas()).isEmpty();
    }
}
