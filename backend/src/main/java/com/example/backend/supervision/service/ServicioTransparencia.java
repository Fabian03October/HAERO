package com.example.backend.supervision.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Reportes de Transparencia (HU67–HU69). Leen la copia de Intelisis en SICOMED (intelisis_compra*, sincronizada por
 * ServicioSincronizacionCompras), nunca Intelisis en vivo. No traen datos de pacientes.
 */
@Service
public class ServicioTransparencia {

    private final JdbcTemplate jdbc;

    public ServicioTransparencia(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record DatosCompraLote(String clave, String descripcion, String lote, long piezasFarmacia, long cajasAlmacen,
                                  String entrada, LocalDate fechaEntrada, String factura, String noProcedimiento, String tipoProcedimiento,
                                  String tipoCompra, String contrato, BigDecimal montoMinimo, BigDecimal montoMaximo,
                                  String clavePresupuestal, BigDecimal precio, String proveedor, String proveedorCorreo,
                                  String ordenSuministro, String fuente, String revisar) {
    }

    /** HU67 CA1–CA4: por cada lote con existencia, los datos de su entrada de compra y de su contrato. */
    public List<DatosCompraLote> datosCompraPorLote(String clave) {
        List<Object> p = new ArrayList<>();
        String filtro = ServicioAuditoria.filtro("l2.clave", clave, p);
        return jdbc.query("""
                WITH lotes AS (
                    SELECT medicamento_clave AS clave, numero_lote AS lote, SUM(piezas) AS farmacia, 0 AS almacen, CAST(NULL AS VARCHAR(50)) AS orden
                    FROM farmacia_lote WHERE piezas > 0 GROUP BY medicamento_clave, numero_lote
                    UNION ALL
                    SELECT l.medicamento_clave, l.numero_lote, 0, SUM(e.cantidad_cajas), MAX(l.orden_suministro)
                    FROM lote l JOIN existencia e ON e.lote_id = l.id WHERE e.cantidad_cajas > 0 GROUP BY l.medicamento_clave, l.numero_lote
                ), l2 AS (
                    SELECT clave, lote, SUM(farmacia) AS farmacia, SUM(almacen) AS almacen, MAX(orden) AS orden FROM lotes GROUP BY clave, lote
                )
                SELECT l2.clave, m.nombre_generico, l2.lote, l2.farmacia, l2.almacen,
                       c.mov + COALESCE(' ' + c.mov_id, ''), c.fecha, c.factura, c.no_procedimiento, c.tipo_procedimiento, c.tipo_compra,
                       c.contrato, c.monto_minimo, c.monto_maximo, d.clave_presupuestal, d.costo, c.proveedor_nombre, c.proveedor_correo,
                       l2.orden, lf.fuente, c.compra_id
                FROM l2
                JOIN medicamento m ON m.clave = l2.clave
                OUTER APPLY (SELECT TOP 1 cl.compra_id FROM intelisis_compra_lote cl JOIN intelisis_compra ic ON ic.compra_id = cl.compra_id
                             WHERE cl.clave_base = l2.clave AND (cl.serie_lote = l2.lote OR cl.serie_lote LIKE l2.lote + '[ /]%')
                             ORDER BY ic.fecha DESC, ic.compra_id DESC) x
                LEFT JOIN intelisis_compra c ON c.compra_id = x.compra_id
                OUTER APPLY (SELECT TOP 1 pd.clave_presupuestal, pd.costo FROM intelisis_compra_partida pd
                             WHERE pd.compra_id = x.compra_id AND pd.clave_base = l2.clave ORDER BY pd.renglon_id) d
                LEFT JOIN lote_fuente lf ON lf.medicamento_clave = l2.clave AND lf.numero_lote = l2.lote
                WHERE 1 = 1""" + filtro + """
                 ORDER BY l2.clave, l2.lote
                """, (rs, n) -> {
            boolean conCompra = rs.getObject(21) != null;
            String fuente = rs.getString(20);
            BigDecimal minimo = rs.getBigDecimal(13), maximo = rs.getBigDecimal(14);
            return new DatosCompraLote(rs.getString(1), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getLong(5), rs.getString(6),
                    rs.getDate(7) == null ? null : rs.getDate(7).toLocalDate(), rs.getString(8), rs.getString(9), rs.getString(10),
                    tipoCompra(rs.getString(11)), rs.getString(12), minimo, maximo, rs.getString(15), rs.getBigDecimal(16), rs.getString(17),
                    rs.getString(18), rs.getString(19), fuente,
                    revisar(conCompra, fuente, rs.getString(12), rs.getString(8), minimo, maximo, rs.getString(18)));
        }, p.toArray());
    }

    public record Estado(long compras, java.time.LocalDateTime ultimaCopia) {
    }

    /** Cuántas compras hay copiadas de Intelisis y cuándo se copiaron por última vez. */
    public Estado estado() {
        return jdbc.queryForObject("SELECT COUNT(*), MAX(refrescado_en) FROM intelisis_compra", (rs, n) -> new Estado(rs.getLong(1),
                rs.getTimestamp(2) == null ? null : rs.getTimestamp(2).toLocalDateTime()));
    }

    /** "HRAEO" en Intelisis = compra del hospital; "Consolidadas" = compra consolidada. */
    static String tipoCompra(String tipoDeProcedimiento) {
        if (tipoDeProcedimiento == null) return null;
        String t = tipoDeProcedimiento.strip().toUpperCase(java.util.Locale.ROOT);
        if (t.startsWith("CONSOLID")) return "Consolidada";
        if (t.equals("HRAEO")) return "Del hospital";
        return tipoDeProcedimiento.strip();
    }

    /** HU67 CA4: lo que viene incompleto o raro y conviene revisar en Intelisis. Vacío = nada que revisar. */
    static String revisar(boolean conCompra, String fuente, String contrato, String factura, BigDecimal minimo, BigDecimal maximo, String correo) {
        List<String> notas = new ArrayList<>();
        if (!conCompra) {
            // Donaciones (FONSABI, UNOPS…) y traspasos no son compras: no tienen contrato ni factura.
            boolean donacion = fuente != null && (fuente.startsWith("FONSABI") || fuente.contains("UNOPS") || fuente.contains("donación") || fuente.contains("IMSS"));
            if (!donacion) notas.add("No se encontró su entrada de compra en Intelisis");
            return String.join(" · ", notas);
        }
        if (contrato == null) notas.add("Sin contrato");
        if (factura == null) notas.add("Sin factura");
        if (minimo != null && maximo != null && maximo.compareTo(minimo) < 0) notas.add("Monto máximo menor que el mínimo");
        if (correo == null) notas.add("Proveedor sin correo");
        return String.join(" · ", notas);
    }
}
