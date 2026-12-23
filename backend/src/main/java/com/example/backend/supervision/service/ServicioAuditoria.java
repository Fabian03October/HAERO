package com.example.backend.supervision.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Reportes de auditoría de Supervisión (HU62–HU66). Solo leen SICOMED: la fuente de cada lote sale de la copia
 * guardada en lote_fuente (HU62 CA4), nunca de Intelisis en vivo.
 */
@Service
public class ServicioAuditoria {

    /** A qué área se fue una entrega de Farmacia, por el folio de su receta. */
    static final String AREA_SQL = """
            CASE WHEN r.folio LIKE 'HOSP-%' THEN 'HOSPITALIZACION' WHEN r.folio LIKE 'QUIM-%' THEN 'QUIMIOTERAPIA'
                 WHEN r.folio LIKE 'QX-%' THEN 'QUIROFANO' ELSE 'CONSULTA' END""";
    static final String SIN_FUENTE = "Sin fuente identificada";

    private final JdbcTemplate jdbc;

    public ServicioAuditoria(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record ConsumoFuente(String clave, String descripcion, String area, String fuente, long piezas, int lotes) {
    }

    /** HU62 CA3: piezas entregadas (menos lo devuelto) por clave, área y fuente en el periodo. */
    public List<ConsumoFuente> consumoPorFuente(LocalDate desde, LocalDate hasta, String area, String clave, String fuente) {
        List<Object> p = new ArrayList<>(List.of(Date.valueOf(desde), Date.valueOf(hasta.plusDays(1))));
        String filtros = filtro("x.area", area, p) + filtro("x.clave", clave, p) + filtro("x.fuente", fuente, p);
        return jdbc.query("""
                SELECT x.clave, MAX(m.nombre_generico), x.area, x.fuente, SUM(x.piezas), COUNT(DISTINCT x.lote)
                FROM (SELECT fl.medicamento_clave AS clave, fl.numero_lote AS lote, p.piezas - p.piezas_devueltas AS piezas,
                             COALESCE(lf.fuente, ?) AS fuente,\s""" + AREA_SQL + """
                       AS area
                      FROM farmacia_entrega_partida p
                      JOIN farmacia_entrega e ON e.id = p.entrega_id
                      JOIN farmacia_receta r ON r.id = e.receta_id
                      JOIN farmacia_lote fl ON fl.id = p.farmacia_lote_id
                      LEFT JOIN lote_fuente lf ON lf.medicamento_clave = fl.medicamento_clave AND lf.numero_lote = fl.numero_lote
                      WHERE e.fecha >= ? AND e.fecha < ?) x
                JOIN medicamento m ON m.clave = x.clave
                WHERE x.piezas > 0\s""" + filtros + """
                GROUP BY x.clave, x.area, x.fuente
                ORDER BY x.clave, x.area, x.fuente
                """, (rs, n) -> new ConsumoFuente(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getLong(5), rs.getInt(6)), conPrimero(SIN_FUENTE, p));
    }

    public record EntradaSalida(String clave, String descripcion, long entradas, long salidas, long bajas, long ajustes, long existencia) {
    }

    /**
     * HU63 CA1: por clave, lo que entró y salió en el periodo y lo que hay hoy, con los lotes sumados. Almacén cuenta
     * cajas (entradas = recepción, alta inicial y lo que llegó por canje, préstamo o transferencia; salidas = a Farmacia
     * y a otras instituciones; bajas = caducados); Farmacia cuenta piezas (entradas = recepciones, entradas directas y
     * devoluciones; salidas = entregas y cajas de quirófano; bajas = caducados, daños y extravíos).
     */
    public List<EntradaSalida> entradasSalidas(String area, LocalDate desde, LocalDate hasta, String clave, String fuente) {
        boolean almacen = "ALMACEN".equals(area);
        List<Object> p = new ArrayList<>(List.of(Date.valueOf(desde), Date.valueOf(hasta.plusDays(1))));
        String filtroMov = filtro("l.medicamento_clave", clave, p) + filtro("COALESCE(lf.fuente, '" + SIN_FUENTE + "')", fuente, p);
        String filtroExis = filtro("l.medicamento_clave", clave, p) + filtro("COALESCE(lf.fuente, '" + SIN_FUENTE + "')", fuente, p);
        String fuenteJoin = " LEFT JOIN lote_fuente lf ON lf.medicamento_clave = l.medicamento_clave AND lf.numero_lote = l.numero_lote ";
        String sql = almacen ? """
                SELECT y.clave, MAX(m.nombre_generico), SUM(y.entradas), SUM(y.salidas), SUM(y.bajas), SUM(y.ajustes), SUM(y.existencia)
                FROM (
                    SELECT l.medicamento_clave AS clave,
                           SUM(CASE WHEN x.tipo IN ('ENTRADA', 'CARGA_INICIAL') OR (x.tipo NOT IN ('REUBICACION', 'AJUSTE', 'BAJA_CADUCIDAD') AND x.sentido = 'ENTRADA') THEN x.cantidad_cajas ELSE 0 END) AS entradas,
                           SUM(CASE WHEN x.tipo = 'SALIDA' OR (x.tipo NOT IN ('REUBICACION', 'AJUSTE', 'BAJA_CADUCIDAD', 'ENTRADA', 'CARGA_INICIAL') AND x.sentido = 'SALIDA') THEN x.cantidad_cajas ELSE 0 END) AS salidas,
                           SUM(CASE WHEN x.tipo = 'BAJA_CADUCIDAD' THEN x.cantidad_cajas ELSE 0 END) AS bajas,
                           SUM(CASE WHEN x.tipo = 'AJUSTE' THEN CASE WHEN x.sentido = 'SALIDA' THEN -x.cantidad_cajas ELSE x.cantidad_cajas END ELSE 0 END) AS ajustes,
                           0 AS existencia
                    FROM movimiento x JOIN existencia e ON e.id = x.existencia_id JOIN lote l ON l.id = e.lote_id""" + fuenteJoin + """
                    WHERE x.fecha >= ? AND x.fecha < ?""" + filtroMov + """
                    GROUP BY l.medicamento_clave
                    UNION ALL
                    SELECT l.medicamento_clave, 0, 0, 0, 0, SUM(e.cantidad_cajas)
                    FROM existencia e JOIN lote l ON l.id = e.lote_id""" + fuenteJoin + """
                    WHERE 1 = 1""" + filtroExis + """
                    GROUP BY l.medicamento_clave
                ) y JOIN medicamento m ON m.clave = y.clave
                GROUP BY y.clave HAVING SUM(y.entradas) + SUM(y.salidas) + SUM(y.bajas) + ABS(SUM(y.ajustes)) + SUM(y.existencia) > 0
                ORDER BY y.clave
                """ : """
                SELECT y.clave, MAX(m.nombre_generico), SUM(y.entradas), SUM(y.salidas), SUM(y.bajas), SUM(y.ajustes), SUM(y.existencia)
                FROM (
                    SELECT l.medicamento_clave AS clave,
                           SUM(CASE WHEN x.tipo IN ('RECEPCION', 'ENTRADA_DIRECTA', 'DEVOLUCION') AND x.piezas > 0 THEN x.piezas ELSE 0 END) AS entradas,
                           SUM(CASE WHEN x.tipo IN ('ENTREGA', 'CAJA_QUIROFANO') THEN -x.piezas ELSE 0 END) AS salidas,
                           SUM(CASE WHEN x.tipo = 'BAJA' THEN -x.piezas ELSE 0 END) AS bajas,
                           SUM(CASE WHEN x.tipo NOT IN ('RECEPCION', 'ENTRADA_DIRECTA', 'DEVOLUCION', 'ENTREGA', 'CAJA_QUIROFANO', 'BAJA') THEN x.piezas ELSE 0 END) AS ajustes,
                           0 AS existencia
                    FROM farmacia_movimiento x JOIN farmacia_lote l ON l.id = x.farmacia_lote_id""" + fuenteJoin + """
                    WHERE x.fecha >= ? AND x.fecha < ?""" + filtroMov + """
                    GROUP BY l.medicamento_clave
                    UNION ALL
                    SELECT l.medicamento_clave, 0, 0, 0, 0, SUM(l.piezas)
                    FROM farmacia_lote l""" + fuenteJoin + """
                    WHERE 1 = 1""" + filtroExis + """
                    GROUP BY l.medicamento_clave
                ) y JOIN medicamento m ON m.clave = y.clave
                GROUP BY y.clave HAVING SUM(y.entradas) + SUM(y.salidas) + SUM(y.bajas) + ABS(SUM(y.ajustes)) + SUM(y.existencia) > 0
                ORDER BY y.clave
                """;
        return jdbc.query(sql, (rs, n) -> new EntradaSalida(rs.getString(1), rs.getString(2), rs.getLong(3), rs.getLong(4),
                rs.getLong(5), rs.getLong(6), rs.getLong(7)), p.toArray());
    }

    public record Partida(java.time.LocalDateTime fecha, String area, String receta, String paciente, String expediente, String clave,
                          String descripcion, String lote, String fuente, long piezas) {
    }

    static final int MAXIMO_DESGLOSE = 5000;

    /**
     * HU63 CA2: cada entrega de Farmacia (menos lo devuelto) con su paciente, lote y fuente: qué consumió un paciente o a
     * quién se le dio un lote. Hasta MAXIMO_DESGLOSE renglones, los más recientes.
     */
    public List<Partida> desglose(LocalDate desde, LocalDate hasta, String area, String clave, String lote, String fuente, String paciente) {
        List<Object> p = new ArrayList<>(List.of(SIN_FUENTE, Date.valueOf(desde), Date.valueOf(hasta.plusDays(1))));
        String filtros = filtro("x.area", area, p) + filtro("x.clave", clave, p) + filtro("x.lote", lote, p) + filtro("x.fuente", fuente, p);
        if (paciente != null && !paciente.isBlank()) {
            String t = "%" + paciente.strip().replace("[", "[[]").replace("%", "[%]").replace("_", "[_]") + "%";
            p.add(t);
            p.add(t);
            filtros += " AND (x.paciente LIKE ? OR x.expediente LIKE ?)";
        }
        return jdbc.query("SELECT TOP " + MAXIMO_DESGLOSE + """
                 x.fecha, x.area, x.folio, x.paciente, x.expediente, x.clave, m.nombre_generico, x.lote, x.fuente, x.piezas
                FROM (SELECT e.fecha, r.folio, r.paciente_nombre AS paciente, r.paciente_expediente AS expediente,
                             fl.medicamento_clave AS clave, fl.numero_lote AS lote, p.piezas - p.piezas_devueltas AS piezas,
                             COALESCE(lf.fuente, ?) AS fuente,\s""" + AREA_SQL + """
                       AS area
                      FROM farmacia_entrega_partida p
                      JOIN farmacia_entrega e ON e.id = p.entrega_id
                      JOIN farmacia_receta r ON r.id = e.receta_id
                      JOIN farmacia_lote fl ON fl.id = p.farmacia_lote_id
                      LEFT JOIN lote_fuente lf ON lf.medicamento_clave = fl.medicamento_clave AND lf.numero_lote = fl.numero_lote
                      WHERE e.fecha >= ? AND e.fecha < ?) x
                JOIN medicamento m ON m.clave = x.clave
                WHERE x.piezas > 0\s""" + filtros + """
                ORDER BY x.fecha DESC, x.folio
                """, (rs, n) -> new Partida(rs.getTimestamp(1).toLocalDateTime(), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9), rs.getLong(10)), p.toArray());
    }

    public record ConteoRecetas(String area, long completas, long parciales, long resurtimiento, long canceladas, long total) {
    }

    private static final String RECETAS_SQL = """
            SELECT r.id, r.folio, r.fecha, r.estado, r.paciente_nombre, r.paciente_expediente, COALESCE(r.medico, r.medico_adscrito) AS medico,
                   CASE WHEN EXISTS (SELECT 1 FROM farmacia_resurtimiento s WHERE s.receta_id = r.id) THEN 1 ELSE 0 END AS resurtida,\s""" + AREA_SQL + """
             AS area
            FROM farmacia_receta r
            WHERE r.fecha >= ? AND r.fecha < ?""";

    /**
     * HU64 CA1: recetas del periodo por área: surtidas completas, parciales, con resurtimiento (puede ser completa o
     * parcial a la vez) y canceladas. Sin datos de pacientes (también lo ve Transparencia, CA3).
     */
    public List<ConteoRecetas> conteoRecetas(LocalDate desde, LocalDate hasta) {
        return jdbc.query("""
                SELECT x.area, SUM(CASE WHEN x.estado = 'SURTIDA' THEN 1 ELSE 0 END), SUM(CASE WHEN x.estado = 'PARCIAL' THEN 1 ELSE 0 END),
                       SUM(x.resurtida), SUM(CASE WHEN x.estado = 'CANCELADA' THEN 1 ELSE 0 END), COUNT(*)
                FROM (""" + RECETAS_SQL + """
                ) x GROUP BY x.area ORDER BY x.area
                """, (rs, n) -> new ConteoRecetas(rs.getString(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5), rs.getLong(6)),
                Date.valueOf(desde), Date.valueOf(hasta.plusDays(1)));
    }

    public record RecetaDetalle(String folio, java.time.LocalDateTime fecha, String area, String estado, boolean resurtida,
                                String paciente, String expediente, String medico, int claves, long indicadas, long entregadas) {
    }

    /** HU64 CA2: las recetas que forman un total (tipo SURTIDA, PARCIAL, RESURTIMIENTO o CANCELADA; vacío = todas). */
    public List<RecetaDetalle> recetas(LocalDate desde, LocalDate hasta, String area, String tipo) {
        List<Object> p = new ArrayList<>(List.of(Date.valueOf(desde), Date.valueOf(hasta.plusDays(1))));
        String filtros = filtro("x.area", area, p);
        if ("RESURTIMIENTO".equals(tipo)) filtros += " AND x.resurtida = 1";
        else filtros += filtro("x.estado", tipo, p);
        return jdbc.query("SELECT TOP " + MAXIMO_DESGLOSE + """
                 x.folio, x.fecha, x.area, x.estado, x.resurtida, x.paciente_nombre, x.paciente_expediente, x.medico,
                       (SELECT COUNT(*) FROM farmacia_receta_clave c WHERE c.receta_id = x.id),
                       (SELECT COALESCE(SUM(c.piezas_indicadas), 0) FROM farmacia_receta_clave c WHERE c.receta_id = x.id),
                       (SELECT COALESCE(SUM(c.piezas_entregadas), 0) FROM farmacia_receta_clave c WHERE c.receta_id = x.id)
                FROM (""" + RECETAS_SQL + """
                ) x WHERE 1 = 1""" + filtros + """
                 ORDER BY x.fecha DESC
                """, (rs, n) -> new RecetaDetalle(rs.getString(1), rs.getTimestamp(2).toLocalDateTime(), rs.getString(3), rs.getString(4),
                rs.getInt(5) == 1, rs.getString(6), rs.getString(7), rs.getString(8), rs.getInt(9), rs.getLong(10), rs.getLong(11)), p.toArray());
    }

    /** Faltantes de Ventanilla, Quimio y Hospitalización por falta de existencia ("Sin existencia", "… suficiente"). */
    private static final String DESABASTO_SQL = """
            SELECT f.fecha, c.medicamento_clave AS clave, f.piezas, f.motivo, r.folio, r.paciente_nombre, r.paciente_expediente,
                   u.nombre_completo AS registro,\s""" + AREA_SQL + """
             AS area
            FROM farmacia_receta_faltante f
            JOIN farmacia_receta_clave c ON c.id = f.receta_clave_id
            JOIN farmacia_receta r ON r.id = c.receta_id
            LEFT JOIN usuario u ON u.id = f.usuario_id
            WHERE f.fecha >= ? AND f.fecha < ? AND f.motivo LIKE '%sin existencia%'""";

    public record Desabasto(String clave, String descripcion, long veces, long pacientes, long piezas,
                            java.time.LocalDateTime primera, java.time.LocalDateTime ultima) {
    }

    /** HU65 CA1–CA2: por clave, cuántas veces faltó en el periodo, a cuántos pacientes afectó y cuántas piezas. */
    public List<Desabasto> desabasto(LocalDate desde, LocalDate hasta, String area, String clave) {
        List<Object> p = new ArrayList<>(List.of(Date.valueOf(desde), Date.valueOf(hasta.plusDays(1))));
        String filtros = filtro("x.area", area, p) + filtro("x.clave", clave, p);
        return jdbc.query("""
                SELECT x.clave, MAX(m.nombre_generico), COUNT(*), COUNT(DISTINCT COALESCE(x.paciente_expediente, x.paciente_nombre)),
                       SUM(x.piezas), MIN(x.fecha), MAX(x.fecha)
                FROM (""" + DESABASTO_SQL + """
                ) x JOIN medicamento m ON m.clave = x.clave WHERE 1 = 1""" + filtros + """
                 GROUP BY x.clave ORDER BY COUNT(*) DESC, x.clave
                """, (rs, n) -> new Desabasto(rs.getString(1), rs.getString(2), rs.getLong(3), rs.getLong(4), rs.getLong(5),
                rs.getTimestamp(6).toLocalDateTime(), rs.getTimestamp(7).toLocalDateTime()), p.toArray());
    }

    public record PacienteDesabasto(java.time.LocalDateTime fecha, String area, String receta, String paciente, String expediente,
                                    long piezas, String motivo, String registro) {
    }

    /** HU65 CA2: los pacientes a los que les faltó una clave. */
    public List<PacienteDesabasto> pacientesDesabasto(LocalDate desde, LocalDate hasta, String area, String clave) {
        List<Object> p = new ArrayList<>(List.of(Date.valueOf(desde), Date.valueOf(hasta.plusDays(1))));
        String filtros = filtro("x.area", area, p) + filtro("x.clave", clave, p);
        return jdbc.query("SELECT TOP " + MAXIMO_DESGLOSE + """
                 x.fecha, x.area, x.folio, x.paciente_nombre, x.paciente_expediente, x.piezas, x.motivo, x.registro
                FROM (""" + DESABASTO_SQL + """
                ) x WHERE 1 = 1""" + filtros + """
                 ORDER BY x.fecha DESC
                """, (rs, n) -> new PacienteDesabasto(rs.getTimestamp(1).toLocalDateTime(), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getString(5), rs.getLong(6), rs.getString(7), rs.getString(8)), p.toArray());
    }

    public record Caducado(java.time.LocalDateTime fecha, String area, String clave, String descripcion, String lote,
                           LocalDate caducidad, long cantidad, String unidad, String origen, String proveedor, String fuente,
                           Long actaId, String actaEstatus, boolean firmada,
                           // Toda la cadena (quién y cuándo en cada paso):
                           String bajaPor, java.time.LocalDateTime capturadaEn, String motivo,
                           String entrego, java.time.LocalDateTime actaEn, String recibio, java.time.LocalDateTime recibidaEn,
                           Long piezasEnviadas, Long piezasRecibidas, String motivoDiferencia,
                           String firmadaPor, java.time.LocalDateTime firmadaEn,
                           String deshizo, java.time.LocalDateTime deshechaEn, String motivoDeshacer) {
    }

    /**
     * HU66: lo que caducó en el periodo con su lote, de dónde venía (la entrada de Intelisis y el proveedor) y su fuente.
     * Farmacia (piezas) con toda su cadena: quién la dio de baja y cuándo lo capturó, el acta (quién la entregó), la
     * recepción en Almacén (quién, cuándo y si llegaron todas las piezas), el acta firmada (quién la subió) y, si el acta
     * se deshizo, quién, cuándo y por qué. Si la baja pasó por varias actas se muestra la vigente (o la última deshecha).
     * Almacén (cajas) con quién la dio de baja.
     */
    public List<Caducado> caducados(LocalDate desde, LocalDate hasta, String area, String clave, String fuente) {
        List<Object> p = new ArrayList<>();
        Date d = Date.valueOf(desde), h = Date.valueOf(hasta.plusDays(1));
        p.addAll(List.of(d, h, d, h));
        String filtros = filtro("x.area", area, p) + filtro("x.clave", clave, p) + filtro("x.fuente", fuente, p);
        String sinFuente = "'" + SIN_FUENTE + "'";
        return jdbc.query("""
                SELECT x.* FROM (
                    SELECT b.fecha, 'FARMACIA' AS area, fl.medicamento_clave AS clave, m.nombre_generico, fl.numero_lote, fl.caducidad,
                           b.piezas AS cantidad, 'piezas' AS unidad, l.movimiento_intelisis, l.proveedor,
                           COALESCE(lf.fuente,\s""" + sinFuente + """
                    ) AS fuente, a.acta_id, a.estatus, CASE WHEN df.id IS NULL THEN 0 ELSE 1 END AS firmada,
                           ub.nombre_completo AS baja_por, b.registrado_en, b.detalle,
                           ue.nombre_completo AS entrego, a.fecha AS acta_en, ur.nombre_completo AS recibio, a.fecha_recepcion,
                           a.piezas_enviadas, a.piezas_recibidas, a.motivo_diferencia,
                           uf.nombre_completo AS firmada_por, df.subido_en,
                           ud.nombre_completo AS deshizo, a.fecha_deshecha, a.motivo_deshacer
                    FROM farmacia_baja b
                    JOIN farmacia_lote fl ON fl.id = b.farmacia_lote_id
                    JOIN medicamento m ON m.clave = fl.medicamento_clave
                    LEFT JOIN usuario ub ON ub.id = b.usuario_id
                    LEFT JOIN lote l ON l.id = fl.lote_id
                    LEFT JOIN lote_fuente lf ON lf.medicamento_clave = fl.medicamento_clave AND lf.numero_lote = fl.numero_lote
                    OUTER APPLY (SELECT TOP 1 pa.acta_id, ac.estatus, ac.fecha, ac.entrego_id, ac.recibio_id, ac.fecha_recepcion,
                                        pa.piezas_enviadas, pa.piezas_recibidas, pa.motivo_diferencia, ac.deshizo_id, ac.fecha_deshecha, ac.motivo_deshacer
                                 FROM farmacia_acta_caducos_partida pa JOIN farmacia_acta_caducos ac ON ac.id = pa.acta_id
                                 WHERE pa.baja_id = b.id ORDER BY pa.deshecha, pa.id DESC) a
                    LEFT JOIN usuario ue ON ue.id = a.entrego_id
                    LEFT JOIN usuario ur ON ur.id = a.recibio_id
                    LEFT JOIN usuario ud ON ud.id = a.deshizo_id
                    OUTER APPLY (SELECT TOP 1 x.id, x.usuario_id, x.subido_en FROM documento_firmado x
                                 WHERE x.tipo = 'ACTA' AND x.referencia_id = a.acta_id ORDER BY x.subido_en DESC) df
                    LEFT JOIN usuario uf ON uf.id = df.usuario_id
                    WHERE b.motivo = 'CADUCIDAD' AND b.fecha >= ? AND b.fecha < ?
                    UNION ALL
                    SELECT mv.fecha, 'ALMACEN', l.medicamento_clave, m.nombre_generico, l.numero_lote, l.caducidad,
                           mv.cantidad_cajas, 'cajas', l.movimiento_intelisis, l.proveedor,
                           COALESCE(lf.fuente,\s""" + sinFuente + """
                    ), NULL, NULL, 0,
                           u.nombre_completo, mv.fecha, mv.motivo, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL
                    FROM movimiento mv
                    JOIN existencia e ON e.id = mv.existencia_id
                    JOIN lote l ON l.id = e.lote_id
                    JOIN medicamento m ON m.clave = l.medicamento_clave
                    LEFT JOIN usuario u ON u.id = mv.usuario_id
                    LEFT JOIN lote_fuente lf ON lf.medicamento_clave = l.medicamento_clave AND lf.numero_lote = l.numero_lote
                    WHERE mv.tipo = 'BAJA_CADUCIDAD' AND mv.fecha >= ? AND mv.fecha < ?
                ) x WHERE 1 = 1""" + filtros + """
                 ORDER BY x.fecha DESC
                """, (rs, n) -> new Caducado(rs.getTimestamp(1).toLocalDateTime(), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getString(5), rs.getDate(6).toLocalDate(), rs.getLong(7), rs.getString(8), rs.getString(9), rs.getString(10),
                rs.getString(11), rs.getObject(12) == null ? null : rs.getLong(12), rs.getString(13), rs.getInt(14) == 1,
                rs.getString(15), fechaHora(rs, 16), rs.getString(17), rs.getString(18), fechaHora(rs, 19), rs.getString(20), fechaHora(rs, 21),
                rs.getObject(22) == null ? null : rs.getLong(22), rs.getObject(23) == null ? null : rs.getLong(23), rs.getString(24),
                rs.getString(25), fechaHora(rs, 26), rs.getString(27), fechaHora(rs, 28), rs.getString(29)), p.toArray());
    }

    private static java.time.LocalDateTime fechaHora(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        java.sql.Timestamp t = rs.getTimestamp(i);
        return t == null ? null : t.toLocalDateTime();
    }

    /** Periodo de los reportes: la fecha inicial no puede ser después de la final ni abarcar más de 3 años. */
    public static void validarPeriodo(LocalDate desde, LocalDate hasta) {
        if (desde.isAfter(hasta) || desde.plusYears(3).isBefore(hasta)) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST,
                    "Elige un periodo válido: la fecha inicial antes de la final y no más de 3 años.");
        }
    }

    static String filtro(String columna, String valor, List<Object> p) {
        if (valor == null || valor.isBlank()) return "";
        p.add(valor.strip());
        return " AND " + columna + " = ?";
    }

    private static Object[] conPrimero(Object primero, List<Object> resto) {
        List<Object> todos = new ArrayList<>(resto.size() + 1);
        todos.add(primero);
        todos.addAll(resto);
        return todos.toArray();
    }
}
