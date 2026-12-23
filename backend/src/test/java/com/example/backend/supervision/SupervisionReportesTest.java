package com.example.backend.supervision;

import com.example.backend.farmacia.service.ServicioActasCaducos;
import com.example.backend.farmacia.service.ServicioDocumentosFirmados;
import com.example.backend.supervision.service.ServicioAuditoria;
import org.springframework.mock.web.MockMultipartFile;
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

/** Reportes de Supervisión (HU62–HU72) contra la base local; todo se deshace al terminar. */
@SpringBootTest
@Transactional
class SupervisionReportesTest {

    @Autowired private ServicioAuditoria auditoria;
    @Autowired private JdbcTemplate haero;
    @Autowired private ServicioActasCaducos actas;
    @Autowired private ServicioDocumentosFirmados documentos;
    @Autowired private com.example.backend.supervision.service.ServicioBitacora bitacora;
    @Autowired private com.example.backend.supervision.service.ServicioAlertasAuditoria alertas;
    @Autowired private com.example.backend.farmacia.service.ServicioResponsables responsables;

    private static final LocalDate DESDE = LocalDate.of(2020, 1, 1);
    private static final LocalDate HASTA = LocalDate.now().plusDays(1);

    /** Un lote de Farmacia que ya se entregó: [clave, lote]. */
    private Map<String, Object> loteEntregado() {
        List<Map<String, Object>> l = haero.queryForList("""
                SELECT TOP 1 fl.medicamento_clave AS clave, fl.numero_lote AS lote FROM farmacia_entrega_partida p
                JOIN farmacia_lote fl ON fl.id = p.farmacia_lote_id WHERE p.piezas > p.piezas_devueltas
                GROUP BY fl.medicamento_clave, fl.numero_lote ORDER BY COUNT(*) DESC""");
        Assumptions.assumeFalse(l.isEmpty(), "La base local no tiene entregas");
        return l.get(0);
    }

    private long piezasDe(String clave, String lote) {
        return haero.queryForObject("""
                SELECT SUM(p.piezas - p.piezas_devueltas) FROM farmacia_entrega_partida p JOIN farmacia_lote fl ON fl.id = p.farmacia_lote_id
                WHERE fl.medicamento_clave = ? AND fl.numero_lote = ? AND p.piezas > p.piezas_devueltas""", Long.class, clave, lote);
    }

    @Test
    void hu62_elConsumoSeSumaPorLaFuenteGuardadaYSinFuenteSeSenala() {
        Map<String, Object> l = loteEntregado();
        String clave = (String) l.get("clave"), lote = (String) l.get("lote");
        haero.update("DELETE FROM lote_fuente WHERE medicamento_clave = ? AND numero_lote = ?", clave, lote);

        assertThat(auditoria.consumoPorFuente(DESDE, HASTA, null, clave, null))
                .anyMatch(c -> c.fuente().equals("Sin fuente identificada"));

        haero.update("INSERT INTO lote_fuente (medicamento_clave, numero_lote, fuente, refrescado_en) VALUES (?, ?, 'FUENTE DE PRUEBA', SYSDATETIME())", clave, lote);
        List<ServicioAuditoria.ConsumoFuente> deLaFuente = auditoria.consumoPorFuente(DESDE, HASTA, null, clave, "FUENTE DE PRUEBA");
        assertThat(deLaFuente).allMatch(c -> c.clave().equals(clave) && c.lotes() == 1);
        assertThat(deLaFuente.stream().mapToLong(ServicioAuditoria.ConsumoFuente::piezas).sum()).isEqualTo(piezasDe(clave, lote));
    }

    @Test
    void hu63_elGeneralSumaLosLotesYElDesgloseCuadraConLasEntregas() {
        Map<String, Object> l = loteEntregado();
        String clave = (String) l.get("clave"), lote = (String) l.get("lote");

        var general = auditoria.entradasSalidas("FARMACIA", DESDE, HASTA, clave, null);
        assertThat(general).singleElement().satisfies(g -> {
            assertThat(g.existencia()).isEqualTo(haero.queryForObject("SELECT SUM(piezas) FROM farmacia_lote WHERE medicamento_clave = ?", Long.class, clave));
            assertThat(g.salidas()).isPositive();
        });
        assertThat(auditoria.entradasSalidas("ALMACEN", DESDE, HASTA, null, null)).allMatch(g -> g.existencia() >= 0);

        var partidas = auditoria.desglose(DESDE, HASTA, null, clave, lote, null, null);
        assertThat(partidas).allMatch(x -> x.clave().equals(clave) && x.lote().equals(lote) && x.receta() != null);
        assertThat(partidas.stream().mapToLong(ServicioAuditoria.Partida::piezas).sum()).isEqualTo(piezasDe(clave, lote));
    }

    @Test
    void hu64_cadaTotalDeRecetasTieneSusRecetas() {
        var conteo = auditoria.conteoRecetas(DESDE, HASTA);
        Assumptions.assumeFalse(conteo.isEmpty(), "La base local no tiene recetas");
        var area = conteo.get(0);
        assertThat(area.total()).isEqualTo(haero.queryForObject("SELECT COUNT(*) FROM farmacia_receta", Long.class)
                - conteo.stream().skip(1).mapToLong(ServicioAuditoria.ConteoRecetas::total).sum());
        assertThat(auditoria.recetas(DESDE, HASTA, area.area(), "SURTIDA")).hasSize((int) area.completas())
                .allMatch(r -> r.estado().equals("SURTIDA") && r.area().equals(area.area()));
        assertThat(auditoria.recetas(DESDE, HASTA, area.area(), "PARCIAL")).hasSize((int) area.parciales());
        assertThat(auditoria.recetas(DESDE, HASTA, area.area(), "RESURTIMIENTO")).hasSize((int) area.resurtimiento()).allMatch(ServicioAuditoria.RecetaDetalle::resurtida);
    }

    @Test
    void hu65_elDesabastoCuentaVecesYPacientesDeLosFaltantesSinExistencia() {
        var receta = haero.queryForList("SELECT TOP 1 c.id, c.medicamento_clave FROM farmacia_receta_clave c JOIN farmacia_receta r ON r.id = c.receta_id");
        Long usuario = haero.queryForList("SELECT TOP 1 id FROM usuario", Long.class).stream().findFirst().orElse(null);
        Assumptions.assumeTrue(!receta.isEmpty() && usuario != null, "La base local no tiene recetas");
        long claveId = ((Number) receta.get(0).get("id")).longValue();
        String clave = (String) receta.get(0).get("medicamento_clave");
        long antes = auditoria.desabasto(DESDE, HASTA, null, clave).stream().mapToLong(ServicioAuditoria.Desabasto::veces).sum();
        for (String motivo : List.of("Sin existencia", "Sin existencia suficiente", "El paciente no quiso")) {
            haero.update("INSERT INTO farmacia_receta_faltante (receta_clave_id, tipo, piezas, motivo, usuario_id, fecha) VALUES (?, 'NO_DISPENSADA', 3, ?, ?, SYSDATETIME())",
                    claveId, motivo, usuario);
        }
        var d = auditoria.desabasto(DESDE, HASTA, null, clave);
        assertThat(d).singleElement().satisfies(x -> {
            assertThat(x.veces()).isEqualTo(antes + 2);
            assertThat(x.pacientes()).isPositive();
        });
        assertThat(auditoria.pacientesDesabasto(DESDE, HASTA, null, clave)).hasSize((int) (antes + 2))
                .allMatch(x -> x.motivo().toLowerCase().contains("sin existencia"));
    }

    @Test
    void hu66_losCaducadosTraenSuLoteFuenteYActa() {
        long bajas = haero.queryForObject("SELECT COUNT(*) FROM farmacia_baja WHERE motivo = 'CADUCIDAD'", Long.class);
        long almacen = haero.queryForObject("SELECT COUNT(*) FROM movimiento WHERE tipo = 'BAJA_CADUCIDAD'", Long.class);
        var caducados = auditoria.caducados(DESDE, HASTA, null, null, null);
        assertThat(caducados).hasSize((int) (bajas + almacen)).allMatch(c -> c.lote() != null && c.fuente() != null);
        assertThat(caducados).filteredOn(c -> c.area().equals("ALMACEN")).allMatch(c -> c.unidad().equals("cajas") && c.actaId() == null);
        assertThat(auditoria.caducados(DESDE, HASTA, "FARMACIA", null, null)).hasSize((int) bajas);
    }

    @Test
    void hu66_elCaducadoTraeTodaSuCadenaDeQuienYCuando() {
        var lotes = haero.queryForList("SELECT TOP 1 id FROM farmacia_lote WHERE piezas > 0 ORDER BY id");
        var usuarios = haero.queryForList("SELECT TOP 2 id, nombre_usuario, nombre_completo FROM usuario ORDER BY id");
        Assumptions.assumeTrue(!lotes.isEmpty() && usuarios.size() == 2, "Faltan lotes o usuarios en la base local");
        String farmacia = (String) usuarios.get(0).get("nombre_usuario"), almacen = (String) usuarios.get(1).get("nombre_usuario");
        // Baja de caducidad de ayer, capturada hoy.
        Long bajaId = haero.queryForObject("""
                INSERT INTO farmacia_baja (farmacia_lote_id, piezas, motivo, detalle, fecha, usuario_id, registrado_en)
                OUTPUT INSERTED.id VALUES (?, 5, 'CADUCIDAD', 'Caducó en estante', ?, ?, SYSDATETIME())""", Long.class,
                lotes.get(0).get("id"), java.sql.Timestamp.valueOf(LocalDate.now().minusDays(1).atTime(9, 0)), usuarios.get(0).get("id"));

        var acta = actas.crear(new ServicioActasCaducos.CrearActaRequest(List.of(bajaId), null), farmacia);
        long partida = acta.partidas().get(0).id();
        actas.recibir(acta.id(), new ServicioActasCaducos.RecibirActaRequest(List.of(new ServicioActasCaducos.RecibirPartida(partida, 4, "Una caja rota"))), almacen);
        documentos.subir("ACTA", acta.id(), new MockMultipartFile("documento", "acta.pdf", "application/pdf", "%PDF-1.4 prueba".getBytes()), almacen);

        var fila = auditoria.caducados(LocalDate.now().minusDays(2), LocalDate.now(), "FARMACIA", null, null).stream()
                .filter(c -> acta.id() == (c.actaId() == null ? -1 : c.actaId())).findFirst().orElseThrow();
        assertThat(fila.bajaPor()).isEqualTo(usuarios.get(0).get("nombre_completo"));
        assertThat(fila.capturadaEn().toLocalDate()).isEqualTo(LocalDate.now());
        assertThat(fila.motivo()).isEqualTo("Caducó en estante");
        assertThat(fila.entrego()).isEqualTo(usuarios.get(0).get("nombre_completo"));
        assertThat(fila.recibio()).isEqualTo(usuarios.get(1).get("nombre_completo"));
        assertThat(fila.recibidaEn()).isNotNull();
        assertThat(fila.piezasEnviadas()).isEqualTo(5);
        assertThat(fila.piezasRecibidas()).isEqualTo(4);
        assertThat(fila.motivoDiferencia()).isEqualTo("Una caja rota");
        assertThat(fila.firmada()).isTrue();
        assertThat(fila.firmadaPor()).isEqualTo(usuarios.get(1).get("nombre_completo"));
        assertThat(fila.actaEstatus()).isEqualTo("RECIBIDA");
        assertThat(fila.deshizo()).isNull();
    }

    @Test
    void bitacora_cadaMovimientoDiceQuienCuandoDondeYPorQue() {
        var lotes = haero.queryForList("SELECT TOP 1 id, medicamento_clave AS clave, numero_lote AS lote FROM farmacia_lote WHERE piezas > 0 ORDER BY id");
        var usuarios = haero.queryForList("SELECT TOP 1 id, nombre_completo FROM usuario ORDER BY id");
        Assumptions.assumeTrue(!lotes.isEmpty() && !usuarios.isEmpty(), "Faltan lotes o usuarios en la base local");
        Object loteId = lotes.get(0).get("id"), usuarioId = usuarios.get(0).get("id");
        String clave = (String) lotes.get(0).get("clave"), lote = (String) lotes.get(0).get("lote");
        // Una baja de ayer capturada hoy y un cambio de estante.
        haero.update("""
                INSERT INTO farmacia_baja (farmacia_lote_id, piezas, motivo, detalle, fecha, usuario_id, registrado_en)
                VALUES (?, 2, 'DANO', 'Se cayó la caja', ?, ?, SYSDATETIME())""", loteId,
                java.sql.Timestamp.valueOf(LocalDate.now().minusDays(1).atTime(10, 0)), usuarioId);
        haero.update("INSERT INTO farmacia_cambio_ubicacion (farmacia_lote_id, anterior, nueva, origen, usuario_id, fecha) VALUES (?, 'A1', 'B7', 'CAMBIO', ?, SYSDATETIME())",
                loteId, usuarioId);

        // Toda la consulta (las 25 partes) corre sobre un periodo largo.
        assertThat(bitacora.movimientos(LocalDate.now().minusYears(2), HASTA, null, null, null, null, null).movimientos()).isNotEmpty();

        var mios = bitacora.movimientos(LocalDate.now().minusDays(2), LocalDate.now(), ((Number) usuarioId).longValue(), "FARMACIA", null, clave, lote).movimientos();
        assertThat(mios).filteredOn(m -> m.tipo().equals("Baja por daño")).singleElement().satisfies(m -> {
            assertThat(m.usuario()).isEqualTo(usuarios.get(0).get("nombre_completo"));
            assertThat(m.fecha().toLocalDate()).isEqualTo(LocalDate.now().minusDays(1));
            assertThat(m.registrado().toLocalDate()).isEqualTo(LocalDate.now());
            assertThat(m.cantidad()).isEqualTo(2);
            assertThat(m.motivo()).isEqualTo("Se cayó la caja");
        });
        assertThat(mios).filteredOn(m -> m.tipo().equals("Cambio de estante")).singleElement().satisfies(m -> {
            assertThat(m.donde()).isEqualTo("B7");
            assertThat(m.detalle()).isEqualTo("A1 → B7");
        });
        // El filtro por tipo deja solo ese.
        assertThat(bitacora.movimientos(LocalDate.now().minusDays(2), LocalDate.now(), null, null, "Cambio de estante", clave, lote).movimientos())
                .extracting(com.example.backend.supervision.service.ServicioBitacora.Movimiento::tipo).containsOnly("Cambio de estante");
    }

    @Test
    void errores_cincoDevolucionesPorErrorDanAlertaAlQueSurtio() {
        var entregas = haero.queryForList("""
                SELECT TOP 5 e.id, e.usuario_id FROM farmacia_entrega e WHERE EXISTS (SELECT 1 FROM farmacia_entrega_partida p WHERE p.entrega_id = e.id)
                ORDER BY e.id DESC""");
        Assumptions.assumeTrue(entregas.size() == 5, "Faltan entregas en la base local");
        // Que las cinco las haya surtido la misma persona y que las corrija otra.
        Object surtio = entregas.get(0).get("usuario_id");
        Object corrigio = haero.queryForObject("SELECT TOP 1 id FROM usuario WHERE id <> ? ORDER BY id", Object.class, surtio);
        haero.update("DELETE FROM farmacia_cambio_fecha WHERE fecha >= ?", java.sql.Timestamp.valueOf(LocalDate.now().atStartOfDay()));
        for (var e : entregas) {
            haero.update("UPDATE farmacia_entrega SET usuario_id = ? WHERE id = ?", surtio, e.get("id"));
            haero.update("INSERT INTO farmacia_devolucion (entrega_id, motivo, fecha, usuario_id, dia_resumen, en_resumen) VALUES (?, 'Error de captura', SYSDATETIME(), ?, CAST(SYSDATETIME() AS DATE), 'ESTE_DIA')",
                    e.get("id"), corrigio);
        }
        var q = alertas.erroresPorQuimico(LocalDate.now(), LocalDate.now()).stream().filter(x -> x.usuarioId() == ((Number) surtio).longValue()).findFirst().orElseThrow();
        assertThat(q.errores()).isGreaterThanOrEqualTo(5);
        assertThat(q.alerta()).isTrue();
        assertThat(alertas.casos(LocalDate.now(), LocalDate.now(), ((Number) surtio).longValue()))
                .filteredOn(c -> c.motivo().startsWith("Error de captura")).hasSizeGreaterThanOrEqualTo(5)
                .allMatch(c -> c.motivo().contains("la corrigió"));
        assertThat(alertas.alertas()).anyMatch(a -> a.tipo().equals("ERRORES") && a.quien().equals(q.usuario()));
    }

    @Test
    void responsables_elHistorialDiceQuienRespondiaYDesdeCuando() {
        var quimicos = responsables.quimicos();
        String jefe = haero.queryForObject("SELECT TOP 1 nombre_usuario FROM usuario ORDER BY id", String.class);
        String clave = haero.queryForObject("SELECT TOP 1 medicamento_clave FROM farmacia_lote WHERE piezas > 0 ORDER BY id", String.class);
        Assumptions.assumeTrue(quimicos.size() >= 2, "Hacen falta dos químicos de Farmacia");
        haero.update("UPDATE usuario SET puesto = 'JEFE_GENERAL' WHERE nombre_usuario = ?", jefe);
        responsables.asignar(quimicos.get(0).id(), List.of(clave), jefe, "Primera asignación");
        responsables.asignar(quimicos.get(1).id(), List.of(clave), jefe, "Cambio de turno");
        var historial = bitacora.historialResponsable(clave);
        assertThat(historial.get(0).responsable()).isEqualTo(quimicos.get(1).nombre());
        assertThat(historial.get(0).hasta()).isNull();
        assertThat(historial.get(1).responsable()).isEqualTo(quimicos.get(0).nombre());
        assertThat(historial.get(1).hasta()).isNotNull();
        assertThat(historial.get(1).motivoQuitado()).isEqualTo("Cambio de turno");
        assertThat(bitacora.responsables()).filteredOn(r -> r.clave().equals(clave)).singleElement()
                .satisfies(r -> assertThat(r.responsable()).isEqualTo(quimicos.get(1).nombre()));
        assertThat(bitacora.movimientos(LocalDate.now(), LocalDate.now(), null, null, "Responsable de clave quitado", clave, null).movimientos()).isNotEmpty();
    }

    @Test
    void consultasYUsuarios_corren() {
        assertThat(bitacora.consultas(LocalDate.now().minusYears(1), LocalDate.now(), null)).isNotNull();
        assertThat(bitacora.usuarios(LocalDate.now().minusYears(1), LocalDate.now())).isNotNull();
        assertThat(alertas.alertas()).isNotNull();
    }

    @Test
    void sinEntrar_cuentaDiasHabilesParaMatutinoYTodosParaDiurno() {
        java.time.LocalDate viernes = java.time.LocalDate.of(2026, 12, 18), martes = java.time.LocalDate.of(2026, 12, 22);
        // Sábado, domingo y lunes pasaron; hoy no cuenta.
        assertThat(com.example.backend.supervision.service.ServicioAlertasAuditoria.diasSinEntrar(viernes, martes, true)).isEqualTo(1);
        assertThat(com.example.backend.supervision.service.ServicioAlertasAuditoria.diasSinEntrar(viernes, martes, false)).isEqualTo(3);
        assertThat(com.example.backend.supervision.service.ServicioAlertasAuditoria.diasSinEntrar(martes, martes, true)).isZero();

        Long id = haero.queryForList("""
                SELECT TOP 1 u.id FROM usuario u JOIN rol r ON r.id = u.rol_id
                WHERE r.nombre = 'FARMACIA' AND u.activo = 1 AND u.nombre_usuario <> 'sistema'""", Long.class).stream().findFirst().orElse(null);
        org.junit.jupiter.api.Assumptions.assumeTrue(id != null, "La base local no tiene químicos");
        haero.update("UPDATE usuario SET turno = 'MATUTINO', ultimo_acceso = DATEADD(DAY, -15, GETDATE()) WHERE id = ?", id);
        String nombre = haero.queryForObject("SELECT nombre_completo FROM usuario WHERE id = ?", String.class, id);
        boolean surtioHace15 = Boolean.TRUE.equals(haero.queryForObject(
                "SELECT CASE WHEN EXISTS (SELECT 1 FROM farmacia_entrega WHERE usuario_id = ? AND fecha > DATEADD(DAY, -12, GETDATE())) THEN 1 ELSE 0 END",
                Boolean.class, id));
        if (!surtioHace15) {
            assertThat(alertas.alertas()).anyMatch(a -> a.tipo().equals("SIN_ENTRAR") && nombre.equals(a.quien()));
        }
    }
}
