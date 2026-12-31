package com.example.backend.supervision.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Reportes de auditoría de Supervisión (HU62–HU66). Solo leen SICOMED: la fuente de cada lote sale de la copia
 * guardada en lote_fuente (HU62 CA4), nunca de Intelisis en vivo. La excepción es el costo del inventario (costos).
 */
@Service
public class ServicioAuditoria {

    /** A qué área se fue una entrega de Farmacia, por el folio de su receta. */
    static final String AREA_SQL = """
            CASE WHEN r.folio LIKE 'HOSP-%' THEN 'HOSPITALIZACION' WHEN r.folio LIKE 'QUIM-%' THEN 'QUIMIOTERAPIA'
                 WHEN r.folio LIKE 'QX-%' THEN 'QUIROFANO' ELSE 'CONSULTA' END""";
    static final String SIN_FUENTE = "Sin fuente identificada";

    private final JdbcTemplate jdbc;
    private final com.example.backend.farmacia.service.ServicioFolioEstante folios;
    private final com.example.backend.farmacia.service.ServicioHojasCarrito hojas;

    public ServicioAuditoria(JdbcTemplate jdbc, com.example.backend.farmacia.service.ServicioFolioEstante folios,
                             com.example.backend.farmacia.service.ServicioHojasCarrito hojas) {
        this.hojas = hojas;
        this.jdbc = jdbc;
        this.folios = folios;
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

    /** clave, lote, caducidad y fuente van según cómo se agrupa; lo que no aplica es null. saldoFinal = al cierre del periodo. */
    public record EntradaSalida(String clave, String descripcion, String lote, LocalDate caducidad, String fuente, long inicial, long entradas,
                                long salidas, long bajas, long ajustes, long saldoFinal, long existencia) {
    }

    /**
     * HU63 CA1: lo que había al empezar el periodo, lo que entró y salió, lo que quedó al cerrarlo y lo que hay hoy; por
     * CLAVE (lotes sumados), por LOTE o por FUENTE. Almacén cuenta cajas (entradas = recepción, alta inicial y lo que llegó
     * por canje, préstamo o transferencia; salidas = a Farmacia y a otras instituciones; bajas = caducados); Farmacia cuenta
     * piezas (entradas = recepciones, entradas directas y devoluciones; salidas = entregas y cajas de quirófano; bajas =
     * caducados, daños y extravíos; ajustes = lo demás, con el conteo inicial). GENERAL suma las dos áreas en piezas. Los saldos se sacan de la existencia de hoy
     * hacia atrás, así inicial + entradas − salidas − bajas + ajustes = final siempre cuadra.
     */
    public List<EntradaSalida> entradasSalidas(String area, LocalDate desde, LocalDate hasta, String clave, String fuente, String agrupar) {
        return entradasSalidas(area, desde.atStartOfDay(), hasta.plusDays(1).atStartOfDay(), clave, fuente, agrupar);
    }

    /** Igual, con hora: desde ese momento y antes de "fin". */
    private List<EntradaSalida> entradasSalidas(String area, java.time.LocalDateTime desde, java.time.LocalDateTime fin, String clave, String fuente, String agrupar) {
        String fuenteSql = "COALESCE(lf.fuente, '" + SIN_FUENTE + "')";
        String lote = " SELECT l.medicamento_clave AS clave, l.numero_lote AS lote, l.caducidad, " + fuenteSql + " AS fuente, ";
        String fuenteJoin = " LEFT JOIN lote_fuente lf ON lf.medicamento_clave = l.medicamento_clave AND lf.numero_lote = l.numero_lote ";
        boolean general = "GENERAL".equals(area);
        List<Object> p = new ArrayList<>();
        List<String> partes = new ArrayList<>();
        for (boolean almacen : general ? new boolean[]{true, false} : new boolean[]{"ALMACEN".equals(area)}) {
            // General: Almacén pasa a piezas (por caja si no se sabe cuántas trae) para sumarse con Farmacia.
            String x = general && almacen ? " * COALESCE(NULLIF(md.piezas_por_caja, 0), 1)" : "";
            String medicamento = x.isEmpty() ? "" : " JOIN medicamento md ON md.clave = l.medicamento_clave ";
            // Lo que pasa de Almacén a Farmacia no entra ni sale del hospital: va en ajustes y se cancela al recibirse.
            String traspaso = !general ? "1 = 0" : almacen ? "(x.tipo = 'SALIDA' AND x.solicitud_id IS NOT NULL)" : "x.tipo = 'RECEPCION'";
            String movimientos = almacen ? """
                    CASE WHEN x.tipo IN ('ENTRADA', 'CARGA_INICIAL') OR (x.tipo NOT IN ('REUBICACION', 'AJUSTE', 'BAJA_CADUCIDAD') AND x.sentido = 'ENTRADA') THEN x.cantidad_cajas ELSE 0 END%1$s AS entrada,
                    CASE WHEN %2$s THEN 0 WHEN x.tipo = 'SALIDA' OR (x.tipo NOT IN ('REUBICACION', 'AJUSTE', 'BAJA_CADUCIDAD', 'ENTRADA', 'CARGA_INICIAL') AND x.sentido = 'SALIDA') THEN x.cantidad_cajas ELSE 0 END%1$s AS salida,
                    CASE WHEN x.tipo = 'BAJA_CADUCIDAD' THEN x.cantidad_cajas ELSE 0 END%1$s AS baja,
                    CASE WHEN %2$s THEN -x.cantidad_cajas WHEN x.tipo = 'AJUSTE' THEN CASE WHEN x.sentido = 'SALIDA' THEN -x.cantidad_cajas ELSE x.cantidad_cajas END ELSE 0 END%1$s AS ajuste,
                    0 AS existencia
                    FROM movimiento x JOIN existencia e ON e.id = x.existencia_id JOIN lote l ON l.id = e.lote_id""".formatted(x, traspaso) : """
                    CASE WHEN %1$s THEN 0 WHEN x.tipo IN ('RECEPCION', 'ENTRADA_DIRECTA', 'DEVOLUCION') THEN x.piezas ELSE 0 END AS entrada,
                    CASE WHEN x.tipo IN ('ENTREGA', 'CAJA_QUIROFANO') THEN -x.piezas ELSE 0 END AS salida,
                    CASE WHEN x.tipo = 'BAJA' THEN -x.piezas ELSE 0 END AS baja,
                    CASE WHEN %1$s OR x.tipo NOT IN ('RECEPCION', 'ENTRADA_DIRECTA', 'DEVOLUCION', 'ENTREGA', 'CAJA_QUIROFANO', 'BAJA') THEN x.piezas ELSE 0 END AS ajuste,
                    0 AS existencia
                    FROM farmacia_movimiento x JOIN farmacia_lote l ON l.id = x.farmacia_lote_id""".formatted(traspaso);
            p.add(java.sql.Timestamp.valueOf(fin));
            p.add(java.sql.Timestamp.valueOf(desde));
            partes.add(lote + "CASE WHEN x.fecha < ? THEN 1 ELSE 0 END AS en_periodo, " + movimientos + fuenteJoin + medicamento + " WHERE x.fecha >= ?"
                    + filtro("l.medicamento_clave", clave, p) + filtro(fuenteSql, fuente, p));
            partes.add(lote + "0, 0, 0, 0, 0, " + (almacen ? "e.cantidad_cajas" + x + " FROM existencia e JOIN lote l ON l.id = e.lote_id" : "l.piezas FROM farmacia_lote l")
                    + fuenteJoin + medicamento + " WHERE 1 = 1" + filtro("l.medicamento_clave", clave, p) + filtro(fuenteSql, fuente, p));
        }
        boolean porFuente = "FUENTE".equals(agrupar), porLote = "LOTE".equals(agrupar);
        String grupo = porFuente ? "y.fuente" : porLote ? "y.clave, y.lote, y.fuente" : "y.clave";
        String sql = "SELECT MAX(y.clave), MAX(m.nombre_generico), MAX(y.lote), MIN(y.caducidad), MAX(y.fuente), "
                + " SUM(y.existencia) - SUM(y.entrada - y.salida - y.baja + y.ajuste) AS inicial,"
                + " SUM(y.en_periodo * y.entrada) AS entradas, SUM(y.en_periodo * y.salida) AS salidas, SUM(y.en_periodo * y.baja) AS bajas,"
                + " SUM(y.en_periodo * y.ajuste) AS ajustes, SUM(y.existencia) AS existencia FROM ("
                + String.join(" UNION ALL", partes)
                + ") y JOIN medicamento m ON m.clave = y.clave GROUP BY " + grupo + " ORDER BY " + grupo;
        return jdbc.query(sql, (rs, n) -> {
            long inicial = rs.getLong(6), entradas = rs.getLong(7), salidas = rs.getLong(8), bajas = rs.getLong(9), ajustes = rs.getLong(10);
            return new EntradaSalida(porFuente ? null : rs.getString(1), porFuente ? null : rs.getString(2), porLote ? rs.getString(3) : null,
                    porLote ? rs.getDate(4).toLocalDate() : null, porFuente || porLote ? rs.getString(5) : null,
                    inicial, entradas, salidas, bajas, ajustes, inicial + entradas - salidas - bajas + ajustes, rs.getLong(11));
        }, p.toArray()).stream().filter(r -> r.inicial() != 0 || r.entradas() != 0 || r.salidas() != 0 || r.bajas() != 0 || r.ajustes() != 0
                || r.saldoFinal() != 0 || r.existencia() != 0).toList();
    }

    public record LoteEnEstante(String area, String folio, String estante, String clave, String descripcion, String lote, LocalDate caducidad,
                                long cantidad, String unidad, String fuente, String responsable) {
    }

    /** Censo de auditoría: lo que hay hoy en cada estante, en orden de folio (INV-001…), de Almacén y Farmacia; de una clave o de todas. */
    public List<LoteEnEstante> inventarioPorEstante(String clave) {
        java.util.Map<String, java.util.Map<String, String>> folio = new java.util.HashMap<>();
        for (String area : List.of("ALMACEN", "FARMACIA")) {
            java.util.Map<String, String> m = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            m.putAll(folios.folios(area));
            folio.put(area, m);
        }
        List<Object> p = new ArrayList<>();
        String filtro = filtro("x.clave", clave, p);
        return jdbc.query("""
                SELECT x.area, LTRIM(RTRIM(x.estante)), x.clave, m.nombre_generico, x.lote, x.caducidad, x.cantidad, COALESCE(lf.fuente, '""" + SIN_FUENTE + """
                '), u.nombre_completo
                FROM (SELECT 'ALMACEN' AS area, e.ubicacion AS estante, l.medicamento_clave AS clave, l.numero_lote AS lote, l.caducidad, e.cantidad_cajas AS cantidad
                      FROM existencia e JOIN lote l ON l.id = e.lote_id WHERE e.cantidad_cajas > 0
                      UNION ALL
                      SELECT 'FARMACIA', ubicacion, medicamento_clave, numero_lote, caducidad, piezas FROM farmacia_lote WHERE piezas > 0) x
                JOIN medicamento m ON m.clave = x.clave
                LEFT JOIN lote_fuente lf ON lf.medicamento_clave = x.clave AND lf.numero_lote = x.lote
                LEFT JOIN clave_responsable cr ON cr.medicamento_clave = x.clave AND x.area = 'FARMACIA'
                LEFT JOIN usuario u ON u.id = cr.usuario_id
                WHERE 1 = 1""" + filtro, (rs, n) -> {
            String area = rs.getString(1), estante = rs.getString(2);
            boolean sinEstante = estante == null || estante.isEmpty();
            return new LoteEnEstante(area, sinEstante ? null : folio.get(area).get(estante), sinEstante ? null : estante, rs.getString(3), rs.getString(4),
                    rs.getString(5), rs.getDate(6).toLocalDate(), rs.getLong(7), "ALMACEN".equals(area) ? "cajas" : "piezas", rs.getString(8), rs.getString(9));
        }, p.toArray()).stream().sorted(java.util.Comparator.comparing(LoteEnEstante::area)
                .thenComparing(LoteEnEstante::folio, java.util.Comparator.nullsLast(java.util.Comparator.comparingInt(String::length)
                        .thenComparing(java.util.Comparator.naturalOrder())))
                .thenComparing(LoteEnEstante::clave).thenComparing(LoteEnEstante::caducidad).thenComparing(LoteEnEstante::lote)).toList();
    }

    /** porCaja = piezas por caja (null si no se sabe): con eso la pantalla convierte cajas de Almacén a piezas y al revés. */
    public record LoteInventario(String clave, String descripcion, String completa, String grupo, Integer porCaja, String lote, LocalDate caducidad, String fuente,
                                 long cajasAlmacen, long piezasFarmacia) {
    }

    /** El inventario por lote al terminar ese día (hoy = lo que hay ahora), de Almacén y Farmacia; sin lo que quedó en cero. */
    public List<LoteInventario> inventarioAl(LocalDate dia) {
        return inventarioAntesDe(dia.plusDays(1).atStartOfDay());
    }

    /** Lo que había justo antes de ese momento: lo que se movió a esa hora o después no cuenta. */
    public List<LoteInventario> inventarioAntesDe(java.time.LocalDateTime momento) {
        java.util.Map<String, Object[]> medicamentos = new java.util.HashMap<>();
        jdbc.query("SELECT clave, NULLIF(LTRIM(RTRIM(grupo_terapeutico)), ''), piezas_por_caja, COALESCE(descripcion_completa, descripcion, nombre_generico) FROM medicamento", rs -> {
            medicamentos.put(rs.getString(1), new Object[]{rs.getString(2), rs.getInt(3) > 0 ? rs.getInt(3) : null, rs.getString(4)});
        });
        java.util.Map<String, LoteInventario> lotes = new java.util.TreeMap<>();
        for (String area : List.of("ALMACEN", "FARMACIA")) {
            for (EntradaSalida e : entradasSalidas(area, momento, momento, null, null, "LOTE")) {
                if (e.saldoFinal() == 0) continue;
                Object[] m = medicamentos.get(e.clave());
                boolean almacen = "ALMACEN".equals(area);
                lotes.merge(e.clave() + "|" + e.lote(), new LoteInventario(e.clave(), e.descripcion(), (String) m[2], (String) m[0], (Integer) m[1], e.lote(), e.caducidad(),
                        e.fuente(), almacen ? e.saldoFinal() : 0, almacen ? 0 : e.saldoFinal()), (a, b) -> new LoteInventario(a.clave(), a.descripcion(), a.completa(), a.grupo(),
                        a.porCaja(), a.lote(), a.caducidad(), a.fuente(), a.cajasAlmacen() + b.cajasAlmacen(), a.piezasFarmacia() + b.piezasFarmacia()));
            }
        }
        return List.copyOf(lotes.values());
    }

    public record Costo(String clave, java.math.BigDecimal caja, java.math.BigDecimal pieza) {
    }

    /**
     * Costo promedio de hoy en Intelisis de cada clave con lotes en SICOMED: por caja (artículo de Almacén) y por pieza (el "-1" de
     * Farmacia), el mismo de las hojas de baja y del reporte del conteo. null = Intelisis no lo tiene; vacío = no hay conexión.
     */
    public List<Costo> costos() {
        List<String> claves = jdbc.queryForList("SELECT medicamento_clave FROM lote UNION SELECT medicamento_clave FROM farmacia_lote", String.class);
        java.util.Map<String, java.math.BigDecimal> precios = new java.util.HashMap<>();
        // De 1000 en 1000 (dos artículos por clave): SQL Server no acepta más de 2,100 parámetros.
        for (int i = 0; i < claves.size(); i += 1000) {
            precios.putAll(hojas.precios(claves.subList(i, Math.min(i + 1000, claves.size())).stream().flatMap(c -> java.util.stream.Stream.of(c, c + "-1")).toList()));
            if (precios.isEmpty()) return List.of();
        }
        return claves.stream().map(c -> new Costo(c, precios.get(c), precios.get(c + "-1"))).toList();
    }

    public record Partida(java.time.LocalDateTime fecha, String area, String receta, String paciente, String expediente, String clave,
                          String descripcion, String lote, String fuente, long piezas) {
    }

    static final int MAXIMO_DESGLOSE = 20000;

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

    public record ConteoRecetas(String area, long completas, long parciales, long noSurtidas, long resurtimiento, long canceladas, long total) {
    }

    private static final String RECETAS_SQL = """
            SELECT r.id, r.folio, r.fecha, r.estado, r.paciente_nombre, r.paciente_expediente, COALESCE(r.medico, r.medico_adscrito) AS medico,
                   CASE WHEN EXISTS (SELECT 1 FROM farmacia_resurtimiento s WHERE s.receta_id = r.id) THEN 1 ELSE 0 END AS resurtida,\s""" + AREA_SQL + """
             AS area
            FROM farmacia_receta r
            WHERE r.fecha >= ? AND r.fecha < ?""";

    /**
     * HU64 CA1: recetas del periodo por área: total (como la dio el médico), surtidas al 100 %, parciales, no surtidas (no
     * se entregó nada), con resurtimiento (puede ser completa o parcial a la vez) y canceladas. Sin datos de pacientes (también lo ve Transparencia, CA3).
     */
    public List<ConteoRecetas> conteoRecetas(LocalDate desde, LocalDate hasta) {
        return jdbc.query("""
                SELECT x.area, SUM(CASE WHEN x.estado = 'SURTIDA' THEN 1 ELSE 0 END), SUM(CASE WHEN x.estado = 'PARCIAL' THEN 1 ELSE 0 END),
                       SUM(CASE WHEN x.estado = 'NO_DISPENSADA' THEN 1 ELSE 0 END), SUM(x.resurtida), SUM(CASE WHEN x.estado = 'CANCELADA' THEN 1 ELSE 0 END), COUNT(*)
                FROM (""" + RECETAS_SQL + """
                ) x GROUP BY x.area ORDER BY x.area
                """, (rs, n) -> new ConteoRecetas(rs.getString(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5), rs.getLong(6), rs.getLong(7)),
                Date.valueOf(desde), Date.valueOf(hasta.plusDays(1)));
    }

    public record CausaReceta(String estado, String motivo, long recetas) {
    }

    /** Por qué quedaron parciales o sin surtir las recetas del periodo: cuántas tuvieron cada motivo (una puede tener varios). */
    public List<CausaReceta> causasRecetas(LocalDate desde, LocalDate hasta) {
        return jdbc.query("""
                SELECT z.estado, z.motivo, COUNT(DISTINCT z.id) FROM (
                    SELECT r.id, r.estado, CASE WHEN f.motivo LIKE '%sin existencia%' THEN 'Desabasto (sin existencia)'
                           WHEN f.motivo LIKE 'Por periodos%' THEN 'Por periodos (indicación médica)' ELSE f.motivo END AS motivo
                    FROM farmacia_receta r JOIN farmacia_receta_clave c ON c.receta_id = r.id JOIN farmacia_receta_faltante f ON f.receta_clave_id = c.id
                    WHERE r.fecha >= ? AND r.fecha < ? AND r.estado IN ('PARCIAL', 'NO_DISPENSADA')) z
                GROUP BY z.estado, z.motivo ORDER BY 3 DESC""", (rs, n) -> new CausaReceta(rs.getString(1), rs.getString(2), rs.getLong(3)),
                Date.valueOf(desde), Date.valueOf(hasta.plusDays(1)));
    }

    public record RecetaDetalle(String folio, java.time.LocalDateTime fecha, String area, String estado, boolean resurtida,
                                String paciente, String expediente, String medico, int claves, long indicadas, long entregadas) {
    }

    /** HU64 CA2: las recetas que forman un total (tipo SURTIDA, PARCIAL, NO_DISPENSADA, RESURTIMIENTO o CANCELADA; vacío = todas). */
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
    static final String DESABASTO_SQL = """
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

    public record ExistenciaClave(String clave, String descripcion, String fuente, String area, long piezas) {
    }

    /** paciente = número que solo sirve para contar pacientes distintos (sin sus datos). */
    public record Falta(String clave, String descripcion, String servicio, long paciente, long piezas) {
    }

    /** dias = los que de verdad cubre el consumo: el periodo, sin contar antes de la primera entrega en SICOMED ni después de hoy. */
    public record Situacion(long dias, List<ExistenciaClave> existencias, List<ConsumoFuente> consumo, List<Falta> faltas) {
    }

    /**
     * Análisis situacional: lo que hay hoy (vigente, en piezas) por clave, fuente y área; lo que consumió cada servicio en el
     * periodo y lo que le faltó. Con eso la pantalla dice qué está en desabasto, en riesgo, en abasto o en sobreabasto.
     */
    public Situacion situacion(LocalDate desde, LocalDate hasta) {
        LocalDate hoy = LocalDate.now();
        java.sql.Timestamp primera = jdbc.queryForObject("SELECT MIN(fecha) FROM farmacia_entrega", java.sql.Timestamp.class);
        LocalDate inicio = primera == null || !primera.toLocalDateTime().toLocalDate().isAfter(desde) ? desde : primera.toLocalDateTime().toLocalDate();
        LocalDate fin = hasta.isAfter(hoy) ? hoy : hasta;
        long dias = Math.max(1, java.time.temporal.ChronoUnit.DAYS.between(inicio, fin) + 1);
        // Almacén cuenta cajas: aquí van en piezas para poder sumarlas con Farmacia.
        List<ExistenciaClave> existencias = jdbc.query("""
                SELECT x.clave, MAX(m.nombre_generico), COALESCE(lf.fuente, ?), x.area,
                       SUM(CASE WHEN x.area = 'ALMACEN' THEN CAST(x.cantidad AS BIGINT) * COALESCE(NULLIF(m.piezas_por_caja, 0), 1) ELSE x.cantidad END)
                FROM (SELECT 'ALMACEN' AS area, l.medicamento_clave AS clave, l.numero_lote AS lote, l.caducidad, e.cantidad_cajas AS cantidad
                      FROM existencia e JOIN lote l ON l.id = e.lote_id WHERE e.cantidad_cajas > 0
                      UNION ALL
                      SELECT 'FARMACIA', medicamento_clave, numero_lote, caducidad, piezas FROM farmacia_lote WHERE piezas > 0) x
                JOIN medicamento m ON m.clave = x.clave
                LEFT JOIN lote_fuente lf ON lf.medicamento_clave = x.clave AND lf.numero_lote = x.lote
                WHERE x.caducidad >= ? GROUP BY x.clave, lf.fuente, x.area""",
                (rs, n) -> new ExistenciaClave(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getLong(5)), SIN_FUENTE, Date.valueOf(hoy));
        List<Falta> faltas = jdbc.query("SELECT x.clave, m.nombre_generico, x.area, DENSE_RANK() OVER (ORDER BY COALESCE(x.paciente_expediente, x.paciente_nombre)), x.piezas FROM ("
                + DESABASTO_SQL + ") x JOIN medicamento m ON m.clave = x.clave",
                (rs, n) -> new Falta(rs.getString(1), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getLong(5)),
                Date.valueOf(desde), Date.valueOf(hasta.plusDays(1)));
        return new Situacion(dias, existencias, consumoPorFuente(desde, hasta, null, null, null), faltas);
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
