package com.example.backend.supervision.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Auditoría: errores por químico y alertas. Todo sale de lo que ya se guarda (no se escribe nada).
 * - Error: algo que la persona hizo mal y se tuvo que corregir (devolución o cancelación por error de captura o al
 *   surtir, que se le cuenta a quien surtió; corrección de lote, a quien la hizo).
 * - Irregularidad: algo capturado en un día distinto al que pasó (surtido capturado después, baja o hoja de baja de otro día).
 * - Alertas: el químico que junta muchos errores, y cada punto de la cadena del medicamento que no se cumplió.
 */
@Service
public class ServicioAlertasAuditoria {

    /** Palabras con que los químicos escriben que fue un error (los motivos son texto libre). */
    static final String ES_ERROR = """
            (LOWER(d.motivo) LIKE '%error%' OR LOWER(d.motivo) LIKE '%equivo%' OR LOWER(d.motivo) LIKE '%corregid%'
             OR LOWER(d.motivo) LIKE '%mal surt%' OR LOWER(d.motivo) LIKE '%mal captur%')""";

    private static final String CASOS_SQL = """
            SELECT x.fecha, x.usuario_id, u.nombre_completo, x.categoria, x.tipo, x.clave, x.lote, x.motivo, x.folio FROM (
                SELECT d.fecha, e.usuario_id, 'ERROR' AS categoria, CASE WHEN r.estado = 'CANCELADA' THEN 'Receta cancelada por error'
                       ELSE N'Devolución por error' END AS tipo, fl.medicamento_clave AS clave, fl.numero_lote AS lote,
                       d.motivo + COALESCE(' (la corrigió ' + c.nombre_completo + ')', '') AS motivo, r.folio
                FROM farmacia_devolucion d JOIN farmacia_entrega e ON e.id = d.entrega_id JOIN farmacia_receta r ON r.id = e.receta_id
                LEFT JOIN usuario c ON c.id = d.usuario_id AND d.usuario_id <> e.usuario_id
                OUTER APPLY (SELECT TOP 1 fl.medicamento_clave, fl.numero_lote FROM farmacia_devolucion_partida dp
                             JOIN farmacia_entrega_partida ep ON ep.id = dp.entrega_partida_id JOIN farmacia_lote fl ON fl.id = ep.farmacia_lote_id
                             WHERE dp.devolucion_id = d.id) fl
                WHERE ES_ERROR AND d.fecha >= ? AND d.fecha < ?
                UNION ALL
                SELECT c.fecha, c.usuario_id, 'ERROR', N'Corrección de lote', fl.medicamento_clave, c.lote_despues, c.motivo, NULL
                FROM farmacia_correccion_lote c JOIN farmacia_lote fl ON fl.id = c.farmacia_lote_id WHERE c.fecha >= ? AND c.fecha < ?
                UNION ALL
                SELECT c.fecha, c.usuario_id, 'IRREGULARIDAD', N'Surtido capturado después', NULL, NULL, c.motivo, r.folio
                FROM farmacia_cambio_fecha c JOIN farmacia_entrega e ON e.id = c.entrega_id JOIN farmacia_receta r ON r.id = e.receta_id
                WHERE c.motivo LIKE 'Capturado despu%' AND c.fecha >= ? AND c.fecha < ?
                UNION ALL
                SELECT b.registrado_en, b.usuario_id, 'IRREGULARIDAD', N'Baja capturada otro día', fl.medicamento_clave, fl.numero_lote,
                       N'Baja del ' + CONVERT(VARCHAR(10), b.fecha, 103) + N' capturada el ' + CONVERT(VARCHAR(10), b.registrado_en, 103)
                       + COALESCE(': ' + b.detalle, ''), NULL
                FROM farmacia_baja b JOIN farmacia_lote fl ON fl.id = b.farmacia_lote_id JOIN usuario ub ON ub.id = b.usuario_id
                WHERE ub.nombre_usuario <> 'sistema' AND CAST(b.fecha AS DATE) <> CAST(b.registrado_en AS DATE) AND b.registrado_en >= ? AND b.registrado_en < ?
                UNION ALL
                SELECT h.fecha, h.usuario_id, 'IRREGULARIDAD', N'Hoja de baja de otro día', NULL, NULL,
                       N'Hoja del día ' + CONVERT(VARCHAR(10), h.dia, 103) + N' hecha el ' + CONVERT(VARCHAR(10), h.fecha, 103),
                       COALESCE(CAST(h.folio_anual AS VARCHAR(10)) + '-' + h.folio_turno, CAST(h.folio AS VARCHAR(10)))
                FROM farmacia_hoja_baja h WHERE h.cierre IS NULL AND h.dia <> CAST(h.fecha AS DATE) AND h.fecha >= ? AND h.fecha < ?
            ) x LEFT JOIN usuario u ON u.id = x.usuario_id WHERE 1 = 1""".replace("ES_ERROR", ES_ERROR);

    public record Caso(LocalDateTime fecha, Long usuarioId, String usuario, String categoria, String tipo, String clave, String lote,
                       String motivo, String folio) {
    }

    public record ErroresQuimico(long usuarioId, String usuario, long surtidos, int errores, int irregularidades, double porcentaje,
                                 Map<String, Integer> porTipo, boolean alerta) {
    }

    public record Alerta(String gravedad, String tipo, String titulo, String detalle, String quien, String clave, String lote, String folio,
                         LocalDateTime fecha) {
    }

    private final JdbcTemplate jdbc;
    private final int erroresParaAlerta;
    private final int diasParaAlerta;
    private final int diasHabilesSinEntrar;
    private final int diasSinEntrarDiurno;

    public ServicioAlertasAuditoria(JdbcTemplate jdbc,
                                    @Value("${auditoria.alerta.errores:5}") int erroresParaAlerta,
                                    @Value("${auditoria.alerta.dias:30}") int diasParaAlerta,
                                    @Value("${auditoria.alerta.dias-sin-entrar:2}") int diasHabilesSinEntrar,
                                    @Value("${auditoria.alerta.dias-sin-entrar-diurno:7}") int diasSinEntrarDiurno) {
        this.jdbc = jdbc;
        this.erroresParaAlerta = erroresParaAlerta;
        this.diasParaAlerta = diasParaAlerta;
        this.diasHabilesSinEntrar = diasHabilesSinEntrar;
        this.diasSinEntrarDiurno = diasSinEntrarDiurno;
    }

    /** Días que no usó el sistema, sin contar hoy: de lunes a viernes para matutino y vespertino, todos los días para los demás. */
    public static long diasSinEntrar(LocalDate ultima, LocalDate hoy, boolean soloHabiles) {
        long n = 0;
        for (LocalDate d = ultima.plusDays(1); d.isBefore(hoy); d = d.plusDays(1)) {
            if (!soloHabiles || d.getDayOfWeek().getValue() <= 5) n++;
        }
        return n;
    }

    /** Los errores e irregularidades del periodo, de una persona o de todas. */
    public List<Caso> casos(LocalDate desde, LocalDate hasta, Long usuario) {
        ServicioAuditoria.validarPeriodo(desde, hasta);
        Date d = Date.valueOf(desde), h = Date.valueOf(hasta.plusDays(1));
        List<Object> p = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            p.add(d);
            p.add(h);
        }
        String filtro = "";
        if (usuario != null) {
            filtro = " AND x.usuario_id = ?";
            p.add(usuario);
        }
        return jdbc.query(CASOS_SQL + filtro + " ORDER BY x.fecha DESC", (rs, n) -> new Caso(rs.getTimestamp(1).toLocalDateTime(),
                rs.getObject(2) == null ? null : rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6),
                rs.getString(7), rs.getString(8), rs.getString(9)), p.toArray());
    }

    /** Por persona: cuánto surtió, cuántos errores e irregularidades y de qué tipo; con alerta si llega al límite en el periodo. */
    public List<ErroresQuimico> erroresPorQuimico(LocalDate desde, LocalDate hasta) {
        List<Caso> casos = casos(desde, hasta, null);
        Map<Long, Long> surtidos = new LinkedHashMap<>();
        Map<Long, String> nombres = new LinkedHashMap<>();
        jdbc.query("""
                SELECT e.usuario_id, u.nombre_completo, COUNT(*) FROM farmacia_entrega e JOIN usuario u ON u.id = e.usuario_id
                WHERE e.fecha >= ? AND e.fecha < ? GROUP BY e.usuario_id, u.nombre_completo""", rs -> {
            surtidos.put(rs.getLong(1), rs.getLong(3));
            nombres.put(rs.getLong(1), rs.getString(2));
        }, Date.valueOf(desde), Date.valueOf(hasta.plusDays(1)));
        Map<Long, List<Caso>> porPersona = new LinkedHashMap<>();
        for (Caso c : casos) {
            if (c.usuarioId() == null) continue;
            porPersona.computeIfAbsent(c.usuarioId(), k -> new ArrayList<>()).add(c);
            nombres.putIfAbsent(c.usuarioId(), c.usuario());
        }
        List<ErroresQuimico> lista = new ArrayList<>();
        for (var e : nombres.entrySet()) {
            List<Caso> suyos = porPersona.getOrDefault(e.getKey(), List.of());
            int errores = (int) suyos.stream().filter(c -> c.categoria().equals("ERROR")).count();
            int irregularidades = suyos.size() - errores;
            Map<String, Integer> porTipo = new LinkedHashMap<>();
            suyos.forEach(c -> porTipo.merge(c.tipo(), 1, Integer::sum));
            long s = surtidos.getOrDefault(e.getKey(), 0L);
            lista.add(new ErroresQuimico(e.getKey(), e.getValue(), s, errores, irregularidades,
                    s == 0 ? 0 : Math.round(errores * 1000.0 / s) / 10.0, porTipo, errores >= erroresParaAlerta));
        }
        lista.sort(Comparator.comparingInt(ErroresQuimico::errores).reversed().thenComparing(ErroresQuimico::usuario,
                Comparator.nullsLast(Comparator.naturalOrder())));
        return lista;
    }

    /** Las alertas de hoy: lo que un auditor tendría que revisar. Las más graves primero. */
    public List<Alerta> alertas() {
        LocalDate hoy = LocalDate.now();
        LocalDate inicio = hoy.minusDays(diasParaAlerta - 1L);
        List<Alerta> a = new ArrayList<>();
        LocalDateTime documentosDesde = instalacionDocumentos();

        // 1. Químicos con muchos errores en los últimos días.
        for (ErroresQuimico q : erroresPorQuimico(inicio, hoy)) {
            if (q.alerta()) {
                a.add(new Alerta("ALTA", "ERRORES", q.usuario() + " tiene " + q.errores() + " errores en " + diasParaAlerta + " días",
                        "De " + q.surtidos() + " surtidos (" + q.porcentaje() + " %). " + q.porTipo(), q.usuario(), null, null, null, null));
            }
        }
        // 2. Surtidos de un lote que ya estaba caducado.
        jdbc.query("""
                SELECT e.fecha, u.nombre_completo, fl.medicamento_clave, fl.numero_lote, r.folio, fl.caducidad
                FROM farmacia_entrega_partida p JOIN farmacia_entrega e ON e.id = p.entrega_id JOIN farmacia_receta r ON r.id = e.receta_id
                JOIN farmacia_lote fl ON fl.id = p.farmacia_lote_id LEFT JOIN usuario u ON u.id = e.usuario_id
                WHERE CAST(e.fecha AS DATE) > fl.caducidad AND p.piezas > p.piezas_devueltas AND e.fecha >= ?""", rs -> {
            a.add(new Alerta("ALTA", "CADUCADO_SURTIDO", "Se surtió un lote caducado", "Caducó el " + rs.getDate(6).toLocalDate(), rs.getString(2),
                    rs.getString(3), rs.getString(4), rs.getString(5), rs.getTimestamp(1).toLocalDateTime()));
        }, Date.valueOf(inicio));
        // 3. Caducos o dañados de Farmacia que no se han mandado a Almacén en un acta (más de 7 días).
        jdbc.query("""
                SELECT b.fecha, u.nombre_completo, fl.medicamento_clave, fl.numero_lote, b.piezas, b.motivo
                FROM farmacia_baja b JOIN farmacia_lote fl ON fl.id = b.farmacia_lote_id LEFT JOIN usuario u ON u.id = b.usuario_id
                WHERE b.motivo IN ('CADUCIDAD', 'DANO') AND b.fecha < ?
                  AND NOT EXISTS (SELECT 1 FROM farmacia_acta_caducos_partida pa WHERE pa.baja_id = b.id AND pa.deshecha = 0)""", rs -> {
            a.add(new Alerta("MEDIA", "SIN_ACTA", "Baja sin mandar a Almacén", rs.getInt(5) + " piezas dadas de baja por "
                    + ("DANO".equals(rs.getString(6)) ? "daño" : "caducidad") + " sin acta de entrega", rs.getString(2), rs.getString(3),
                    rs.getString(4), null, rs.getTimestamp(1).toLocalDateTime()));
        }, Timestamp.valueOf(hoy.minusDays(7).atStartOfDay()));
        // 4. Actas enviadas que Almacén no ha recibido (más de 3 días), y recibidas con piezas de menos.
        jdbc.query("""
                SELECT a.id, a.fecha, u.nombre_completo, a.estatus, a.fecha_recepcion, r.nombre_completo,
                       (SELECT SUM(pa.piezas_enviadas - pa.piezas_recibidas) FROM farmacia_acta_caducos_partida pa WHERE pa.acta_id = a.id AND pa.piezas_recibidas IS NOT NULL),
                       CASE WHEN EXISTS (SELECT 1 FROM documento_firmado d WHERE d.tipo = 'ACTA' AND d.referencia_id = a.id) THEN 1 ELSE 0 END
                FROM farmacia_acta_caducos a LEFT JOIN usuario u ON u.id = a.entrego_id LEFT JOIN usuario r ON r.id = a.recibio_id
                WHERE a.estatus IN ('ENVIADA', 'RECIBIDA')""", rs -> {
            String folio = "CAD-" + String.format("%04d", rs.getLong(1));
            LocalDateTime enviada = rs.getTimestamp(2).toLocalDateTime();
            if ("ENVIADA".equals(rs.getString(4)) && enviada.isBefore(hoy.minusDays(3).atStartOfDay())) {
                a.add(new Alerta("MEDIA", "ACTA_SIN_RECIBIR", "Acta de caducados sin recibir en Almacén", "La entregó " + rs.getString(3),
                        rs.getString(3), null, null, folio, enviada));
            }
            if ("RECIBIDA".equals(rs.getString(4))) {
                if (rs.getInt(7) > 0) {
                    a.add(new Alerta("ALTA", "ACTA_DIFERENCIA", "Faltaron piezas al recibir un acta de caducados",
                            "Faltaron " + rs.getInt(7) + " piezas; la recibió " + rs.getString(6), rs.getString(6), null, null, folio,
                            rs.getTimestamp(5).toLocalDateTime()));
                }
                if (rs.getInt(8) == 0 && rs.getTimestamp(5).toLocalDateTime().isBefore(hoy.minusDays(3).atStartOfDay())
                        && !rs.getTimestamp(5).toLocalDateTime().isBefore(documentosDesde)) {
                    a.add(new Alerta("MEDIA", "ACTA_SIN_FIRMA", "Acta recibida sin documento firmado", "La recibió " + rs.getString(6),
                            rs.getString(6), null, null, folio, rs.getTimestamp(5).toLocalDateTime()));
                }
            }
        });
        // 5. Despachos que Farmacia recibió de Almacén con cajas de menos, o sin el vale firmado (más de 3 días).
        jdbc.query("""
                SELECT r.id, r.fecha, u.nombre_completo, r.solicitud_id, r.motivo_diferencia,
                       (SELECT SUM(p.cajas_despachadas - p.cajas_recibidas) FROM farmacia_recepcion_partida p WHERE p.recepcion_id = r.id),
                       CASE WHEN EXISTS (SELECT 1 FROM documento_firmado d WHERE d.tipo = 'DESPACHO' AND d.referencia_id = r.id) THEN 1 ELSE 0 END
                FROM farmacia_recepcion r LEFT JOIN usuario u ON u.id = r.usuario_id WHERE r.fecha >= ?""", rs -> {
            LocalDateTime fecha = rs.getTimestamp(2).toLocalDateTime();
            String folio = "Solicitud " + rs.getLong(4);
            if (rs.getInt(6) > 0) {
                a.add(new Alerta("ALTA", "DESPACHO_DIFERENCIA", "Llegaron cajas de menos de Almacén",
                        "Faltaron " + rs.getInt(6) + " cajas" + (rs.getString(5) == null ? "" : ": " + rs.getString(5)), rs.getString(3), null, null, folio, fecha));
            }
            if (rs.getInt(7) == 0 && fecha.isBefore(hoy.minusDays(3).atStartOfDay()) && !fecha.isBefore(documentosDesde)) {
                a.add(new Alerta("MEDIA", "DESPACHO_SIN_FIRMA", "Despacho recibido sin vale firmado", "Lo recibió " + rs.getString(3),
                        rs.getString(3), null, null, folio, fecha));
            }
        }, Date.valueOf(inicio));
        // 6. Claves con muchas devoluciones en los últimos días: posible mal uso o mala indicación.
        jdbc.query("""
                SELECT fl.medicamento_clave, COUNT(DISTINCT d.id), SUM(dp.piezas) FROM farmacia_devolucion d
                JOIN farmacia_devolucion_partida dp ON dp.devolucion_id = d.id JOIN farmacia_entrega_partida ep ON ep.id = dp.entrega_partida_id
                JOIN farmacia_lote fl ON fl.id = ep.farmacia_lote_id
                WHERE d.fecha >= ? AND NOT (LOWER(d.motivo) LIKE '%alta%' OR LOWER(d.motivo) LIKE '%defun%' OR LOWER(d.motivo) LIKE '%sac%carrito%')
                GROUP BY fl.medicamento_clave HAVING COUNT(DISTINCT d.id) >= ?""", rs -> {
            a.add(new Alerta("MEDIA", "CLAVE_DEVOLUCIONES", "Clave con muchas devoluciones", rs.getInt(2) + " devoluciones (" + rs.getInt(3)
                    + " piezas) en " + diasParaAlerta + " días, sin contar altas, defunciones ni lo que se sacó del carrito", null,
                    rs.getString(1), null, null, null));
        }, Date.valueOf(inicio), erroresParaAlerta);
        // 7. Conteos de los responsables que no cuadran con el sistema (el químico no lo ve; cuenta a ciegas). Solo el último conteo del día.
        jdbc.query("""
                SELECT c.registrado_en, u.nombre_completo, fl.medicamento_clave, fl.numero_lote, c.cantidad, c.sistema, c.numero
                FROM conteo_responsable c JOIN farmacia_lote fl ON fl.id = c.farmacia_lote_id LEFT JOIN usuario u ON u.id = c.usuario_id
                WHERE c.cantidad <> c.sistema AND c.registrado_en >= ?
                  AND NOT EXISTS (SELECT 1 FROM conteo_responsable c2 WHERE c2.farmacia_lote_id = c.farmacia_lote_id
                                  AND c2.usuario_id = c.usuario_id AND c2.dia = c.dia AND c2.numero > c.numero)""", rs -> {
            int dif = rs.getInt(5) - rs.getInt(6);
            a.add(new Alerta(dif < 0 ? "ALTA" : "MEDIA", "CONTEO_DIFERENCIA", dif < 0 ? "Faltan piezas en el conteo" : "Sobran piezas en el conteo",
                    "Contó " + rs.getInt(5) + " (conteo " + rs.getInt(7) + "), el sistema decía " + rs.getInt(6) + ": "
                    + (dif < 0 ? "faltan " + -dif : "sobran " + dif) + ". ¿Qué pasó?", rs.getString(2), rs.getString(3), rs.getString(4), null,
                    rs.getTimestamp(1).toLocalDateTime()));
        }, Date.valueOf(inicio));
        // 8. Extravíos.
        jdbc.query("""
                SELECT b.fecha, u.nombre_completo, fl.medicamento_clave, fl.numero_lote, b.piezas, b.detalle
                FROM farmacia_baja b JOIN farmacia_lote fl ON fl.id = b.farmacia_lote_id LEFT JOIN usuario u ON u.id = b.usuario_id
                WHERE b.motivo = 'EXTRAVIO' AND b.fecha >= ?""", rs -> {
            a.add(new Alerta("ALTA", "EXTRAVIO", "Medicamento extraviado", rs.getInt(5) + " piezas" + (rs.getString(6) == null ? "" : ": " + rs.getString(6)),
                    rs.getString(2), rs.getString(3), rs.getString(4), null, rs.getTimestamp(1).toLocalDateTime()));
        }, Date.valueOf(inicio));
        // 9. Préstamos a otras instituciones que ya pasaron su fecha límite sin cerrarse.
        jdbc.query("""
                SELECT x.fecha_registro, u.nombre_completo, x.medicamento_clave, x.institucion, x.cajas, x.cajas_devueltas, x.fecha_limite, x.id
                FROM expediente_externo x LEFT JOIN usuario u ON u.id = x.usuario_id
                WHERE x.tipo = 'PRESTAMO' AND x.estatus <> 'CERRADO' AND x.fecha_limite < ?""", rs -> {
            a.add(new Alerta("MEDIA", "PRESTAMO_VENCIDO", "Préstamo vencido sin cerrar", rs.getString(4) + ": " + rs.getInt(5) + " cajas, devueltas "
                    + rs.getInt(6) + "; límite " + rs.getDate(7).toLocalDate(), rs.getString(2), rs.getString(3), null, "Expediente " + rs.getLong(8),
                    rs.getTimestamp(1).toLocalDateTime()));
        }, Date.valueOf(hoy));
        // 10. Químicos que no han usado el sistema: ni han entrado ni han surtido.
        jdbc.query("""
                SELECT u.nombre_completo, u.turno, u.ultimo_acceso, u.fecha_creacion,
                       (SELECT MAX(e.fecha) FROM farmacia_entrega e WHERE e.usuario_id = u.id)
                FROM usuario u JOIN rol r ON r.id = u.rol_id
                WHERE r.nombre = 'FARMACIA' AND u.activo = 1 AND u.nombre_usuario <> 'sistema'""", rs -> {
            Timestamp acceso = rs.getTimestamp(3), surtio = rs.getTimestamp(5);
            Timestamp ultima = acceso == null ? surtio : surtio == null || acceso.after(surtio) ? acceso : surtio;
            Timestamp base = ultima != null ? ultima : rs.getTimestamp(4);
            if (base == null) return;
            String turno = rs.getString(2);
            boolean habiles = "MATUTINO".equals(turno) || "VESPERTINO".equals(turno);
            long dias = diasSinEntrar(base.toLocalDateTime().toLocalDate(), hoy, habiles);
            if (dias < (habiles ? diasHabilesSinEntrar : diasSinEntrarDiurno)) return;
            String cuando = ultima == null ? "Nunca ha entrado" : "Entró por última vez el " + ultima.toLocalDateTime().toLocalDate()
                    .format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"));
            a.add(new Alerta("MEDIA", "SIN_ENTRAR", "Químico que no ha usado el sistema", cuando + ": " + dias + (habiles ? " días hábiles" : " días")
                    + " sin entrar (turno " + (turno == null ? "sin capturar" : turno.toLowerCase()) + ")", rs.getString(1), null, null, null,
                    ultima == null ? null : ultima.toLocalDateTime()));
        });

        a.sort(Comparator.comparing((Alerta x) -> "ALTA".equals(x.gravedad()) ? 0 : 1)
                .thenComparing(Alerta::fecha, Comparator.nullsFirst(Comparator.reverseOrder())));
        return a;
    }

    /** Los documentos firmados (HU61) solo se piden desde que se instaló esa versión. */
    private LocalDateTime instalacionDocumentos() {
        Timestamp t = jdbc.queryForObject("SELECT MIN(installed_on) FROM flyway_schema_history WHERE version = '87'", Timestamp.class);
        return t == null ? LocalDateTime.now() : t.toLocalDateTime();
    }
}
