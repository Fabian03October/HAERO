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
                       c.mov + COALESCE(' ' + c.mov_id, ''), c.fecha, c.factura, NULLIF(NULLIF(LTRIM(RTRIM(c.no_procedimiento)), ''), '0'), c.tipo_procedimiento, c.tipo_compra,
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

    public record AvanceContrato(String contrato, String evento, String proveedor, String fabricante, LocalDate inicio, LocalDate termino,
                                 BigDecimal avance, String estado, BigDecimal precio, BigDecimal maxima, BigDecimal minima,
                                 BigDecimal solicitada, BigDecimal atendida, String clave, String descripcion) {
    }

    /** "010" → claves 010.*; vacío = 010, 020, 030 y 040 (medicamentos, vacunas, lácteos, estupefacientes y psicotrópicos). */
    static String filtroGrupo(String columna, String grupo, List<Object> p) {
        if (grupo == null || grupo.isBlank()) return " AND " + columna + " LIKE '0[1234]0.%'";
        if (!grupo.matches("0[1234]0")) throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.BAD_REQUEST, "El grupo debe ser 010, 020, 030 o 040");
        p.add(grupo + ".%");
        return " AND " + columna + " LIKE ?";
    }

    /** Número de procedimiento útil: Intelisis pone "0" cuando no lo tiene. */
    private static final String EVENTO = "NULLIF(NULLIF(LTRIM(RTRIM(%s)), ''), '0')";

    /**
     * HU68 reporte 1 (solicitud 343021300703326): contratos vigentes a la fecha de corte, por contrato y clave, con la
     * cantidad solicitada (pedidos al proveedor ligados al contrato) y atendida (entradas ligadas) hasta el corte, y el
     * avance = atendida / máxima. Las cantidades van en la unidad del artículo del contrato.
     */
    public List<AvanceContrato> avanceContratos(LocalDate corte, String grupo) {
        java.sql.Date c = java.sql.Date.valueOf(corte);
        List<Object> p = new ArrayList<>(List.of(c, c, c, c));
        String filtro = filtroGrupo("ct.clave_base", grupo, p);
        String movContrato = "COALESCE(ct.contrato_mov_id, ct.mov_id)";
        return jdbc.query("""
                WITH ct AS (
                    SELECT c.compra_id, c.mov_id, c.contrato, c.contrato_mov_id, c.proveedor_nombre, c.contrato_desde, c.contrato_hasta,
                           c.contrato_estatus, c.no_procedimiento, d.articulo, d.clave_base, d.cantidad_minima, d.cantidad_maxima, d.costo
                    FROM intelisis_compra c JOIN intelisis_compra_partida d ON d.compra_id = c.compra_id
                    WHERE c.mov IN ('Contrato Abierto', 'Plurianual')
                      AND (c.contrato_desde IS NULL OR c.contrato_desde <= ?) AND (c.contrato_hasta IS NULL OR c.contrato_hasta >= ?)
                )
                SELECT COALESCE(ct.contrato, ct.mov_id),
                       COALESCE(""" + EVENTO.formatted("ct.no_procedimiento") + """
                , (SELECT MAX(""" + EVENTO.formatted("e.no_procedimiento") + """
                ) FROM intelisis_compra e WHERE e.contrato_mov_id =\s""" + movContrato + """
                )),
                       ct.proveedor_nombre, ct.contrato_desde, ct.contrato_hasta, ct.contrato_estatus, ct.costo, ct.cantidad_maxima, ct.cantidad_minima,
                       (SELECT SUM(pd.cantidad) FROM intelisis_compra pe JOIN intelisis_compra_partida pd ON pd.compra_id = pe.compra_id
                        WHERE pe.mov = 'Pedido Proveedor' AND pe.contrato_mov_id =\s""" + movContrato + """
                 AND pd.articulo = ct.articulo AND pe.fecha <= ?),
                       (SELECT SUM(ed.cantidad) FROM intelisis_compra en JOIN intelisis_compra_partida ed ON ed.compra_id = en.compra_id
                        WHERE en.mov IN ('Entrada Compra', 'Ent. Compra Farmacia') AND en.contrato_mov_id =\s""" + movContrato + """
                 AND ed.articulo = ct.articulo AND en.fecha <= ?),
                       ct.clave_base, COALESCE(m.descripcion_completa, m.descripcion, m.nombre_generico)
                FROM ct LEFT JOIN medicamento m ON m.clave = ct.clave_base
                WHERE 1 = 1""" + filtro + """
                 ORDER BY 1, ct.clave_base
                """, (rs, n) -> {
            BigDecimal maxima = rs.getBigDecimal(8), atendida = rs.getBigDecimal(11);
            LocalDate termino = rs.getDate(5) == null ? null : rs.getDate(5).toLocalDate();
            String estatus = rs.getString(6);
            boolean terminado = (termino != null && termino.isBefore(corte)) || (estatus != null && estatus.toUpperCase().startsWith("CONCLU"));
            BigDecimal avance = maxima == null || maxima.signum() == 0 || atendida == null ? null
                    : atendida.multiply(BigDecimal.valueOf(100)).divide(maxima, 1, java.math.RoundingMode.HALF_UP);
            return new AvanceContrato(rs.getString(1), rs.getString(2), rs.getString(3), null,
                    rs.getDate(4) == null ? null : rs.getDate(4).toLocalDate(), termino, avance, terminado ? "Terminado" : "Vigente",
                    rs.getBigDecimal(7), maxima, rs.getBigDecimal(9), rs.getBigDecimal(10), atendida, rs.getString(12), rs.getString(13));
        }, p.toArray());
    }

    public record CompraDelMes(String unidad, String mes, String tipoProcedimiento, String evento, String facturaOContrato,
                               String proveedor, String descripcion, String clave, String marca, BigDecimal piezas,
                               BigDecimal precioUnitario, BigDecimal importe) {
    }

    /**
     * HU68 reporte 2 (solicitud 343021300707526): un renglón por cada compra, entrada o donación recibida en el mes.
     * Las compras de Almacén vienen en cajas y se pasan a piezas con las piezas por caja de la clave (el precio
     * unitario queda por pieza); si no se sabe, van como vienen. Lo que no existe va vacío (CA5).
     */
    public List<CompraDelMes> comprasDelMes(int anio, int mes, String grupo) {
        LocalDate inicio = LocalDate.of(anio, mes, 1);
        java.sql.Date d = java.sql.Date.valueOf(inicio), h = java.sql.Date.valueOf(inicio.plusMonths(1));
        String mesTexto = inicio.getMonth().getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.forLanguageTag("es-MX")) + " " + anio;
        List<Object> p = new ArrayList<>(List.of(d, h));
        String filtroCompras = filtroGrupo("pd.clave_base", grupo, p);
        p.addAll(List.of(d, h));
        String filtroDonaciones = filtroGrupo("il.clave_base", grupo, p);
        return jdbc.query("""
                SELECT x.* FROM (
                    SELECT CASE WHEN c.mov = 'Ent. Compra Farmacia' THEN 'Farmacia' ELSE 'Almacén de medicamentos' END AS unidad,
                           c.fecha, COALESCE(c.tipo_procedimiento, c.tipo_licitacion) AS tipo,\s""" + EVENTO.formatted("c.no_procedimiento") + """
                 AS evento,
                           COALESCE(c.factura, c.contrato) AS factura, c.proveedor_nombre AS proveedor,
                           COALESCE(m.descripcion_completa, m.descripcion, m.nombre_generico) AS descripcion, pd.clave_base AS clave,
                           CASE WHEN pd.articulo LIKE '%-1' OR m.piezas_por_caja IS NULL OR m.piezas_por_caja <= 0 THEN pd.cantidad
                                ELSE pd.cantidad * m.piezas_por_caja END AS piezas,
                           CASE WHEN pd.articulo LIKE '%-1' OR m.piezas_por_caja IS NULL OR m.piezas_por_caja <= 0 THEN pd.costo
                                ELSE pd.costo / m.piezas_por_caja END AS precio,
                           pd.cantidad * pd.costo AS importe
                    FROM intelisis_compra c
                    JOIN intelisis_compra_partida pd ON pd.compra_id = c.compra_id
                    LEFT JOIN medicamento m ON m.clave = pd.clave_base
                    WHERE c.mov IN ('Entrada Compra', 'Ent. Compra Farmacia') AND c.fecha >= ? AND c.fecha < ?""" + filtroCompras + """

                    UNION ALL
                    SELECT 'Almacén de medicamentos', i.fecha_emision,
                           CASE WHEN i.mov LIKE 'Donaci%' THEN 'Donación' ELSE 'Traspaso' END, NULL,
                           i.mov + COALESCE(' ' + i.mov_id, ''),
                           CASE WHEN i.mov LIKE 'Donacion %' THEN SUBSTRING(i.mov, 10, 30) WHEN i.mov LIKE 'IMSS%' THEN 'IMSS' ELSE i.proveedor END,
                           COALESCE(m.descripcion_completa, m.descripcion, m.nombre_generico), il.clave_base, SUM(il.cantidad), NULL, NULL
                    FROM intelisis_entrada_inv i
                    JOIN intelisis_entrada_inv_lote il ON il.inv_id = i.inv_id
                    LEFT JOIN medicamento m ON m.clave = il.clave_base
                    WHERE i.fecha_emision >= ? AND i.fecha_emision < ?""" + filtroDonaciones + """

                    GROUP BY i.inv_id, i.mov, i.mov_id, i.fecha_emision, i.proveedor, il.clave_base, m.descripcion_completa, m.descripcion, m.nombre_generico
                ) x ORDER BY x.fecha, x.factura, x.clave
                """, (rs, n) -> new CompraDelMes(rs.getString(1), mesTexto, rs.getString(3), rs.getString(4), rs.getString(5),
                rs.getString(6), rs.getString(7), rs.getString(8), null, rs.getBigDecimal(9), rs.getBigDecimal(10), rs.getBigDecimal(11)), p.toArray());
    }

    public record InventarioClave(String clave, String descripcion, long cajasAlmacen, long piezasFarmacia, Integer piezasPorCaja,
                                  Long totalPiezas, int lotes) {
    }

    private static final String LOTES_SQL = """
            SELECT l.medicamento_clave AS clave, l.numero_lote AS lote, MIN(l.caducidad) AS caducidad, SUM(e.cantidad_cajas) AS cajas, 0 AS piezas
            FROM lote l JOIN existencia e ON e.lote_id = l.id WHERE e.cantidad_cajas > 0 GROUP BY l.medicamento_clave, l.numero_lote
            UNION ALL
            SELECT medicamento_clave, numero_lote, MIN(caducidad), 0, SUM(piezas) FROM farmacia_lote WHERE piezas > 0 GROUP BY medicamento_clave, numero_lote""";

    /** HU69 CA1: por clave, la existencia de Almacén (cajas) y de Farmacia (piezas), y el total en piezas si se sabe cuántas trae la caja. */
    public List<InventarioClave> inventarioGenerico(String clave) {
        List<Object> p = new ArrayList<>();
        String filtro = ServicioAuditoria.filtro("x.clave", clave, p);
        return jdbc.query("""
                SELECT x.clave, MAX(m.nombre_generico), SUM(x.cajas), SUM(x.piezas), MAX(m.piezas_por_caja), COUNT(DISTINCT x.lote)
                FROM (""" + LOTES_SQL + """
                ) x JOIN medicamento m ON m.clave = x.clave WHERE 1 = 1""" + filtro + """
                 GROUP BY x.clave ORDER BY x.clave
                """, (rs, n) -> {
            long cajas = rs.getLong(3), piezas = rs.getLong(4);
            Integer porCaja = rs.getObject(5) == null ? null : rs.getInt(5);
            Long total = cajas == 0 ? Long.valueOf(piezas) : porCaja == null || porCaja <= 0 ? null : cajas * porCaja + piezas;
            return new InventarioClave(rs.getString(1), rs.getString(2), cajas, piezas, porCaja, total, rs.getInt(6));
        }, p.toArray());
    }

    public record LoteInventario(String lote, LocalDate caducidad, long cajasAlmacen, long piezasFarmacia, String fuente) {
    }

    /** HU69 CA1: los lotes de una clave. */
    public List<LoteInventario> lotesDeClave(String clave) {
        return jdbc.query("""
                SELECT x.lote, MIN(x.caducidad), SUM(x.cajas), SUM(x.piezas), MAX(lf.fuente)
                FROM (""" + LOTES_SQL + """
                ) x LEFT JOIN lote_fuente lf ON lf.medicamento_clave = x.clave AND lf.numero_lote = x.lote
                WHERE x.clave = ? GROUP BY x.lote ORDER BY MIN(x.caducidad), x.lote
                """, (rs, n) -> new LoteInventario(rs.getString(1), rs.getDate(2).toLocalDate(), rs.getLong(3), rs.getLong(4),
                rs.getString(5) == null ? ServicioAuditoria.SIN_FUENTE : rs.getString(5)), clave);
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
