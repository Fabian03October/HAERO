package com.example.backend.intelisis.service;

import com.example.backend.intelisis.config.ConexionIntelisis;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * HU67: copia los contratos, pedidos y entradas de compra de Intelisis (con su contrato, proveedor y lotes) a
 * intelisis_compra / _partida / _lote. Solo lee Intelisis. Cada compra lleva una huella de todos sus datos: solo se
 * reescriben las que cambiaron o son nuevas, y se quitan las que ya no están (canceladas).
 *
 * shortcut: la liga compra → contrato (Compra.ContratoMovID = Contrato.MovID) no se pudo comprobar fuera de la red del
 * hospital; si sale vacía, revisar esa liga antes de usar los reportes de Transparencia.
 */
@Service
public class ServicioSincronizacionCompras {

    private static final Logger log = LoggerFactory.getLogger(ServicioSincronizacionCompras.class);
    public static final List<String> MOVIMIENTOS = List.of("Contrato Abierto", "Plurianual", "Pedido Proveedor", "Entrada Compra", "Ent. Compra Farmacia");
    public static final List<String> ENTRADAS = List.of("Entrada Compra", "Ent. Compra Farmacia");

    private final ConexionIntelisis conexion;
    private final JdbcTemplate haero;
    private final TransactionTemplate transaccion;
    private final LocalDate desde;

    public ServicioSincronizacionCompras(ConexionIntelisis conexion, JdbcTemplate haero, PlatformTransactionManager transactionManager,
                                         @Value("${intelisis.compras.desde:2025-01-01}") String desde) {
        this.conexion = conexion;
        this.haero = haero;
        this.transaccion = new TransactionTemplate(transactionManager);
        this.desde = LocalDate.parse(desde);
    }

    public record Partida(int renglon, String articulo, BigDecimal cantidad, BigDecimal minima, BigDecimal maxima, BigDecimal costo,
                          String clavePresupuestal) {
    }

    public record LoteCompra(String articulo, String lote, BigDecimal cantidad) {
    }

    public record Compra(int id, String mov, String movId, String estatus, LocalDate fecha, String almacen, String proveedor,
                         String proveedorNombre, String proveedorCorreo, String factura, String noProcedimiento, String tipoLicitacion,
                         String contratoMovId, String contrato, String tipoProcedimiento, String tipoCompra, BigDecimal montoMinimo,
                         BigDecimal montoMaximo, LocalDate contratoDesde, LocalDate contratoHasta, String contratoEstatus,
                         List<Partida> partidas, List<LoteCompra> lotes) {

        /** Todos los datos de la compra en una cadena: si cambia cualquiera, cambia la huella. */
        String huella() {
            String texto = this.toString();
            try {
                byte[] h = MessageDigest.getInstance("SHA-256").digest(texto.getBytes(StandardCharsets.UTF_8));
                return HexFormat.of().formatHex(h);
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    public record Resultado(int leidas, int nuevasOCambiadas, int quitadas) {
    }

    @Scheduled(initialDelayString = "${intelisis.compras.retraso-inicial:PT5M}", fixedDelayString = "${intelisis.compras.intervalo:PT6H}")
    public void sincronizarProgramada() {
        if (!conexion.disponible()) return;
        try {
            Resultado r = sincronizar();
            log.info("Compras de Intelisis: {} leídas, {} nuevas o cambiadas, {} quitadas", r.leidas(), r.nuevasOCambiadas(), r.quitadas());
        } catch (DataAccessException | IllegalStateException e) {
            log.warn("No se pudieron copiar las compras de Intelisis: {}", e.getMessage());
        }
    }

    public Resultado sincronizar() {
        JdbcTemplate intelisis = conexion.plantilla().orElseThrow(() -> new IllegalStateException(conexion.motivoNoDisponible()));
        return guardar(leer(intelisis));
    }

    private static final String COMPRAS_SQL = """
            SELECT c.ID, c.Mov, c.MovID, c.Estatus, c.FechaEmision, c.Almacen, c.Proveedor, p.Nombre, p.eMail1, p.eMail2,
                   c.NoFactura, c.NoProcedimiento, c.TipoLicitacion, c.ContratoMovID,
                   ct.Contrato, ct.TipoProcedimiento, ct.TipoDeProcedimiento, ct.MinimoAdquirirMonto, ct.MaximoAdquirirMonto,
                   ct.Desde, ct.Hasta, ct.Estatus,
                   d.RenglonID, d.Articulo, d.Cantidad, d.CantidadMin, d.CantidadMax, d.Costo, d.ClavePresupuestal
            FROM Compra c WITH (NOLOCK)
            JOIN CompraD d WITH (NOLOCK) ON d.ID = c.ID
            LEFT JOIN Prov p WITH (NOLOCK) ON p.Proveedor = c.Proveedor
            OUTER APPLY (SELECT TOP 1 x.Contrato, x.TipoProcedimiento, x.TipoDeProcedimiento, x.MinimoAdquirirMonto, x.MaximoAdquirirMonto,
                                x.Desde, x.Hasta, x.Estatus
                         FROM Contrato x WITH (NOLOCK)
                         WHERE x.MovID = COALESCE(NULLIF(LTRIM(RTRIM(c.ContratoMovID)), ''),
                                                  CASE WHEN c.Mov IN ('Contrato Abierto', 'Plurianual') THEN c.MovID END)
                         ORDER BY x.ID DESC) ct
            WHERE c.FechaEmision >= ? AND c.Estatus NOT IN ('CANCELADO', 'SINAFECTAR') AND d.Articulo LIKE '0[1234]0.%'
              AND c.Mov IN (""";

    Collection<Compra> leer(JdbcTemplate intelisis) {
        List<Object> p = new ArrayList<>();
        p.add(Date.valueOf(desde));
        p.addAll(MOVIMIENTOS);
        Map<Integer, Compra> compras = new LinkedHashMap<>();
        intelisis.query(COMPRAS_SQL + MOVIMIENTOS.stream().map(m -> "CAST(? AS VARCHAR(30))").collect(Collectors.joining(", "))
                + ") ORDER BY c.ID, d.RenglonID", rs -> {
            int id = rs.getInt(1);
            Compra c = compras.computeIfAbsent(id, k -> {
                try {
                    String correo = texto(rs.getString(9), 200) != null ? texto(rs.getString(9), 200) : texto(rs.getString(10), 200);
                    return new Compra(id, texto(rs.getString(2), 30), texto(rs.getString(3), 20), texto(rs.getString(4), 15), dia(rs.getTimestamp(5)),
                            texto(rs.getString(6), 10), texto(rs.getString(7), 20), texto(rs.getString(8), 200), correo, texto(rs.getString(11), 60),
                            texto(rs.getString(12), 100), texto(rs.getString(13), 60), texto(rs.getString(14), 20), texto(rs.getString(15), 60),
                            texto(rs.getString(16), 60), texto(rs.getString(17), 30), rs.getBigDecimal(18), rs.getBigDecimal(19),
                            dia(rs.getTimestamp(20)), dia(rs.getTimestamp(21)), texto(rs.getString(22), 15), new ArrayList<>(), new ArrayList<>());
                } catch (java.sql.SQLException e) {
                    throw new IllegalStateException(e);
                }
            });
            String articulo = texto(rs.getString(24), 20);
            int renglon = rs.getInt(23);
            if (articulo != null && c.partidas().stream().noneMatch(x -> x.renglon() == renglon)) {
                c.partidas().add(new Partida(renglon, articulo, rs.getBigDecimal(25), rs.getBigDecimal(26), rs.getBigDecimal(27),
                        rs.getBigDecimal(28), texto(rs.getString(29), 60)));
            }
        }, p.toArray());

        List<Object> pl = new ArrayList<>();
        pl.add(Date.valueOf(desde));
        pl.addAll(ENTRADAS);
        intelisis.query("""
                SELECT s.ID, s.Articulo, s.SerieLote, SUM(s.Cantidad)
                FROM SerieLoteMov s WITH (NOLOCK) JOIN Compra c WITH (NOLOCK) ON c.ID = s.ID
                WHERE s.Modulo = 'COMS' AND c.FechaEmision >= ? AND c.Estatus NOT IN ('CANCELADO', 'SINAFECTAR') AND c.Mov IN (\s"""
                + ENTRADAS.stream().map(m -> "CAST(? AS VARCHAR(30))").collect(Collectors.joining(", ")) + """
                ) GROUP BY s.ID, s.Articulo, s.SerieLote
                """, rs -> {
            Compra c = compras.get(rs.getInt(1));
            String articulo = texto(rs.getString(2), 20), lote = texto(rs.getString(3), 50);
            if (c != null && articulo != null && lote != null) {
                c.lotes().add(new LoteCompra(articulo, lote, rs.getBigDecimal(4) == null ? BigDecimal.ZERO : rs.getBigDecimal(4).abs()));
            }
        }, pl.toArray());
        compras.values().forEach(c -> c.lotes().sort(Comparator.comparing(LoteCompra::articulo).thenComparing(LoteCompra::lote)));
        return compras.values();
    }

    /** Guarda solo lo nuevo o cambiado y quita lo que ya no viene de Intelisis. */
    public Resultado guardar(Collection<Compra> compras) {
        Map<Integer, String> guardadas = new HashMap<>();
        haero.query("SELECT compra_id, huella FROM intelisis_compra", rs -> { guardadas.put(rs.getInt(1), rs.getString(2)); });
        List<Compra> cambiar = compras.stream().filter(c -> !c.huella().equals(guardadas.get(c.id()))).toList();
        Set<Integer> vigentes = compras.stream().map(Compra::id).collect(Collectors.toSet());
        List<Integer> quitar = guardadas.keySet().stream().filter(id -> !vigentes.contains(id)).toList();
        Timestamp ahora = Timestamp.valueOf(LocalDateTime.now());
        // De 200 en 200: transacciones cortas.
        for (int i = 0; i < cambiar.size(); i += 200) {
            List<Compra> grupo = cambiar.subList(i, Math.min(i + 200, cambiar.size()));
            transaccion.executeWithoutResult(t -> {
                borrar(grupo.stream().map(Compra::id).toList());
                haero.batchUpdate("""
                        INSERT INTO intelisis_compra (compra_id, huella, mov, mov_id, estatus, fecha, almacen, proveedor, proveedor_nombre,
                            proveedor_correo, factura, no_procedimiento, tipo_licitacion, contrato_mov_id, contrato, tipo_procedimiento, tipo_compra,
                            monto_minimo, monto_maximo, contrato_desde, contrato_hasta, contrato_estatus, refrescado_en)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                        grupo.stream().map(c -> new Object[]{c.id(), c.huella(), c.mov(), c.movId(), c.estatus(), sql(c.fecha()), c.almacen(),
                                c.proveedor(), c.proveedorNombre(), c.proveedorCorreo(), c.factura(), c.noProcedimiento(), c.tipoLicitacion(),
                                c.contratoMovId(), c.contrato(), c.tipoProcedimiento(), c.tipoCompra(), c.montoMinimo(), c.montoMaximo(),
                                sql(c.contratoDesde()), sql(c.contratoHasta()), c.contratoEstatus(), ahora}).toList());
                haero.batchUpdate("""
                        INSERT INTO intelisis_compra_partida (compra_id, renglon_id, articulo, clave_base, cantidad, cantidad_minima,
                            cantidad_maxima, costo, clave_presupuestal) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                        grupo.stream().flatMap(c -> c.partidas().stream().map(d -> new Object[]{c.id(), d.renglon(), d.articulo(),
                                base(d.articulo()), d.cantidad(), d.minima(), d.maxima(), d.costo(), d.clavePresupuestal()}))
                                .toList());
                // Un mismo lote puede venir en dos renglones de la entrada: se suman.
                Map<List<Object>, BigDecimal> lotes = new LinkedHashMap<>();
                grupo.forEach(c -> c.lotes().forEach(l -> lotes.merge(List.of(c.id(), l.articulo(), l.lote()), l.cantidad(), BigDecimal::add)));
                haero.batchUpdate("INSERT INTO intelisis_compra_lote (compra_id, articulo, clave_base, serie_lote, cantidad) VALUES (?, ?, ?, ?, ?)",
                        lotes.entrySet().stream().map(e -> new Object[]{e.getKey().get(0), e.getKey().get(1),
                                base((String) e.getKey().get(1)), e.getKey().get(2), e.getValue()}).toList());
            });
        }
        for (int i = 0; i < quitar.size(); i += 500) {
            List<Integer> grupo = quitar.subList(i, Math.min(i + 500, quitar.size()));
            transaccion.executeWithoutResult(t -> borrar(grupo));
        }
        return new Resultado(compras.size(), cambiar.size(), quitar.size());
    }

    private void borrar(List<Integer> ids) {
        if (ids.isEmpty()) return;
        String en = ids.stream().map(x -> "?").collect(Collectors.joining(", "));
        Object[] p = ids.toArray();
        haero.update("DELETE FROM intelisis_compra_lote WHERE compra_id IN (" + en + ")", p);
        haero.update("DELETE FROM intelisis_compra_partida WHERE compra_id IN (" + en + ")", p);
        haero.update("DELETE FROM intelisis_compra WHERE compra_id IN (" + en + ")", p);
    }

    /** Clave de Almacén del artículo (sin el "-1" de Farmacia), como en el resto de la copia de Intelisis. */
    static String base(String articulo) {
        return ServicioSincronizacionIntelisis.claveBase(ServicioSincronizacionIntelisis.limpiarArticulo(articulo.strip()));
    }

    private static String texto(String valor, int largo) {
        if (valor == null || valor.isBlank()) return null;
        String t = valor.replace('\t', ' ').strip();
        return t.length() > largo ? t.substring(0, largo) : t;
    }

    private static LocalDate dia(Timestamp t) {
        return t == null ? null : t.toLocalDateTime().toLocalDate();
    }

    private static Date sql(LocalDate d) {
        return d == null ? null : Date.valueOf(d);
    }
}
