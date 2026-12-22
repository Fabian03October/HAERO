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
