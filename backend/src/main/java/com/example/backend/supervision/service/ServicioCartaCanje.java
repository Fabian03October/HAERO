package com.example.backend.supervision.service;

import com.example.backend.farmacia.service.ServicioDocumentosFirmados;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Carta canje (HU70, HU71). Un lote trae carta canje (CCC) si así lo dice su entrada en Intelisis (lote_fuente), si
 * Almacén lo confirmó al recibirlo (lote.carta_canje) o si su número de lote lo dice. El proveedor sale de su entrada
 * de compra (copia de Intelisis, HU67); el correo, de Intelisis o del que capture Transparencia (proveedor_contacto).
 */
@Service
public class ServicioCartaCanje {

    /** Quién lleva la carta canje y captura contactos. */
    static final Set<String> PUEDEN_CAPTURAR = Set.of("AUXILIAR_TRANSPARENCIA", "JEFE_GENERAL");
    private static final Pattern CORREO = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final JdbcTemplate jdbc;
    private final ServicioDocumentosFirmados documentos;

    public ServicioCartaCanje(JdbcTemplate jdbc, ServicioDocumentosFirmados documentos) {
        this.jdbc = jdbc;
        this.documentos = documentos;
    }

    /** Lotes con carta canje y existencia en Almacén o Farmacia, con su entrada de compra (si se encontró). */
    static final String LOTES_CCC_SQL = """
            WITH ex AS (
                SELECT l.medicamento_clave AS clave, l.numero_lote AS lote, MIN(l.caducidad) AS caducidad, SUM(e.cantidad_cajas) AS cajas, 0 AS piezas,
                       MAX(l.carta_canje) AS ccc_sicomed, MAX(l.orden_suministro) AS orden, MAX(l.contrato) AS contrato_sicomed, MAX(l.proveedor) AS proveedor_sicomed
                FROM lote l JOIN existencia e ON e.lote_id = l.id WHERE e.cantidad_cajas > 0
                GROUP BY l.medicamento_clave, l.numero_lote
                UNION ALL
                SELECT fl.medicamento_clave, fl.numero_lote, MIN(fl.caducidad), 0, SUM(fl.piezas), MAX(l.carta_canje), MAX(l.orden_suministro), MAX(l.contrato), MAX(l.proveedor)
                FROM farmacia_lote fl LEFT JOIN lote l ON l.id = fl.lote_id WHERE fl.piezas > 0
                GROUP BY fl.medicamento_clave, fl.numero_lote
            ), lotes AS (
                SELECT clave, lote, MIN(caducidad) AS caducidad, SUM(cajas) AS cajas, SUM(piezas) AS piezas, MAX(ccc_sicomed) AS ccc_sicomed,
                       MAX(orden) AS orden, MAX(contrato_sicomed) AS contrato_sicomed, MAX(proveedor_sicomed) AS proveedor_sicomed
                FROM ex GROUP BY clave, lote
            ), ccc AS (
                SELECT lotes.* FROM lotes
                LEFT JOIN lote_fuente lf ON lf.medicamento_clave = lotes.clave AND lf.numero_lote = lotes.lote
                WHERE COALESCE(lf.carta_canje, lotes.ccc_sicomed,
                               CASE WHEN lotes.lote LIKE '%CCC%' OR lotes.lote LIKE '%C.C.C%' THEN 'CCC' END) = 'CCC'
            ), y AS (
            SELECT ccc.clave, m.nombre_generico, ccc.lote, ccc.caducidad, ccc.cajas, ccc.piezas, ccc.orden,
                   COALESCE(c.contrato, ccc.contrato_sicomed) AS contrato, c.mov + COALESCE(' ' + c.mov_id, '') AS entrada, c.fecha AS fecha_entrada,
                   c.proveedor, COALESCE(c.proveedor_nombre, ccc.proveedor_sicomed) AS proveedor_nombre, c.proveedor_correo, pc.correo AS correo_capturado,
                   pc.contacto, pc.telefono
            FROM ccc
            JOIN medicamento m ON m.clave = ccc.clave
            OUTER APPLY (SELECT TOP 1 cl.compra_id FROM intelisis_compra_lote cl JOIN intelisis_compra ic ON ic.compra_id = cl.compra_id
                         WHERE cl.clave_base = ccc.clave AND (cl.serie_lote = ccc.lote OR cl.serie_lote LIKE ccc.lote + '[ /]%')
                         ORDER BY ic.fecha DESC, ic.compra_id DESC) x
            LEFT JOIN intelisis_compra c ON c.compra_id = x.compra_id
            LEFT JOIN proveedor_contacto pc ON pc.proveedor = c.proveedor
            )
            """;

    public record LoteCanje(String clave, String descripcion, String lote, LocalDate caducidad, long cajas, long piezas, String ordenSuministro,
                            String contrato, String entrada, LocalDate fechaEntrada, String proveedor, String proveedorNombre, String correo,
                            String contacto, String telefono) {
    }

    /** HU70 CA1: los lotes con carta canje que caducan antes de "hasta" (o todos), con el correo del proveedor del contrato. */
    public List<LoteCanje> lotesConCartaCanje(LocalDate hasta) {
        return jdbc.query(LOTES_CCC_SQL + "SELECT * FROM y" + (hasta == null ? "" : " WHERE y.caducidad <= ?") + " ORDER BY y.caducidad, y.clave, y.lote",
                (rs, n) -> new LoteCanje(rs.getString(1), rs.getString(2), rs.getString(3), rs.getDate(4).toLocalDate(), rs.getLong(5),
                        rs.getLong(6), rs.getString(7), rs.getString(8), rs.getString(9), rs.getDate(10) == null ? null : rs.getDate(10).toLocalDate(),
                        rs.getString(11), rs.getString(12), rs.getString(14) != null ? rs.getString(14) : rs.getString(13), rs.getString(15),
                        rs.getString(16)),
                hasta == null ? new Object[0] : new Object[]{java.sql.Date.valueOf(hasta)});
    }

    public record ProveedorSinCorreo(String proveedor, String nombre, int lotes, String contratos, String correoCapturado, String contacto,
                                     String telefono) {
    }

    /** HU71 CA1: proveedores de lotes con carta canje sin correo en Intelisis, con cuántos lotes tienen y sus contratos. */
    public List<ProveedorSinCorreo> proveedoresSinCorreo() {
        return jdbc.query(LOTES_CCC_SQL + "SELECT y.proveedor, MAX(y.proveedor_nombre), COUNT(DISTINCT y.clave + '|' + y.lote), MAX(y.contrato), MIN(y.contrato), "
                        + "MAX(y.correo_capturado), MAX(y.contacto), MAX(y.telefono) FROM y "
                        + "WHERE y.proveedor IS NOT NULL AND y.proveedor_correo IS NULL GROUP BY y.proveedor ORDER BY COUNT(*) DESC, MAX(y.proveedor_nombre)",
                (rs, n) -> {
                    String max = rs.getString(4), min = rs.getString(5);
                    String contratos = max == null ? null : max.equals(min) ? max : min + ", " + max + (rs.getInt(3) > 2 ? "…" : "");
                    return new ProveedorSinCorreo(rs.getString(1), rs.getString(2), rs.getInt(3), contratos, rs.getString(6), rs.getString(7),
                            rs.getString(8));
                });
    }

    /** HU71 CA2–CA3: guarda el correo y contacto del proveedor (no los toca la sincronización) y deja el historial. */
    @Transactional
    public void capturarContacto(String proveedor, String correo, String contacto, String telefono, String motivo, String nombreUsuario) {
        long usuario = usuarioQuePuede(nombreUsuario);
        String c = limpio(correo, 200), k = limpio(contacto, 200), t = limpio(telefono, 40), m = limpio(motivo, 300);
        if (c == null && k == null && t == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Escribe el correo, el contacto o el teléfono");
        if (c != null && !CORREO.matcher(c).matches()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El correo no es válido: " + c);
        Integer existe = jdbc.queryForObject("SELECT COUNT(*) FROM intelisis_compra WHERE proveedor = ?", Integer.class, proveedor);
        if (existe == null || existe == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No hay compras de ese proveedor en Intelisis");
        Timestamp ahora = Timestamp.valueOf(LocalDateTime.now());
        if (jdbc.update("UPDATE proveedor_contacto SET correo = ?, contacto = ?, telefono = ?, actualizado_por = ?, actualizado_en = ? WHERE proveedor = ?",
                c, k, t, usuario, ahora, proveedor) == 0) {
            jdbc.update("INSERT INTO proveedor_contacto (proveedor, correo, contacto, telefono, actualizado_por, actualizado_en) VALUES (?, ?, ?, ?, ?, ?)",
                    proveedor, c, k, t, usuario, ahora);
        }
        jdbc.update("INSERT INTO proveedor_contacto_historial (proveedor, correo, contacto, telefono, motivo, usuario_id, fecha) VALUES (?, ?, ?, ?, ?, ?, ?)",
                proveedor, c, k, t, m, usuario, ahora);
    }

    public record CambioContacto(String proveedor, String correo, String contacto, String telefono, String motivo, String usuario, LocalDateTime fecha) {
    }

    public List<CambioContacto> historialContacto(String proveedor) {
        return jdbc.query("""
                SELECT h.proveedor, h.correo, h.contacto, h.telefono, h.motivo, u.nombre_completo, h.fecha
                FROM proveedor_contacto_historial h JOIN usuario u ON u.id = h.usuario_id WHERE h.proveedor = ? ORDER BY h.fecha DESC
                """, (rs, n) -> new CambioContacto(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                rs.getString(6), rs.getTimestamp(7).toLocalDateTime()), proveedor);
    }

    // ---------- HU68 CA7: marca o fabricante del lote ----------

    /** Guarda (o quita, si viene vacío) el fabricante de un lote. Queda en el historial con el anterior. */
    public void capturarFabricante(String clave, String lote, String fabricante, String motivo, String nombreUsuario) {
        long usuario = usuarioQuePuede(nombreUsuario);
        String c = limpio(clave, 20), l = limpio(lote, 50), f = limpio(fabricante, 150), m = limpio(motivo, 300);
        if (c == null || l == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Falta la clave o el lote");
        Integer existe = jdbc.queryForObject("""
                SELECT (SELECT COUNT(*) FROM farmacia_lote WHERE medicamento_clave = ? AND numero_lote = ?)
                     + (SELECT COUNT(*) FROM lote WHERE medicamento_clave = ? AND numero_lote = ?)""", Integer.class, c, l, c, l);
        if (existe == null || existe == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Ese lote no existe en SICOMED");
        List<String> antes = jdbc.queryForList("SELECT fabricante FROM lote_fabricante WHERE medicamento_clave = ? AND numero_lote = ?", String.class, c, l);
        String anterior = antes.isEmpty() ? null : antes.get(0);
        if (java.util.Objects.equals(anterior, f)) return;
        Timestamp ahora = Timestamp.valueOf(LocalDateTime.now());
        if (f == null) {
            jdbc.update("DELETE FROM lote_fabricante WHERE medicamento_clave = ? AND numero_lote = ?", c, l);
        } else if (jdbc.update("UPDATE lote_fabricante SET fabricante = ?, actualizado_por = ?, actualizado_en = ? WHERE medicamento_clave = ? AND numero_lote = ?",
                f, usuario, ahora, c, l) == 0) {
            jdbc.update("INSERT INTO lote_fabricante (medicamento_clave, numero_lote, fabricante, actualizado_por, actualizado_en) VALUES (?, ?, ?, ?, ?)",
                    c, l, f, usuario, ahora);
        }
        jdbc.update("""
                INSERT INTO lote_fabricante_historial (medicamento_clave, numero_lote, fabricante, anterior, motivo, usuario_id, fecha)
                VALUES (?, ?, ?, ?, ?, ?, ?)""", c, l, f, anterior, m, usuario, ahora);
    }

    public record CambioFabricante(String fabricante, String anterior, String motivo, String usuario, LocalDateTime fecha) {
    }

    public List<CambioFabricante> historialFabricante(String clave, String lote) {
        return jdbc.query("""
                SELECT h.fabricante, h.anterior, h.motivo, u.nombre_completo, h.fecha
                FROM lote_fabricante_historial h JOIN usuario u ON u.id = h.usuario_id
                WHERE h.medicamento_clave = ? AND h.numero_lote = ? ORDER BY h.fecha DESC, h.id DESC
                """, (rs, n) -> new CambioFabricante(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getTimestamp(5).toLocalDateTime()), clave, lote);
    }

    // ---------- HU70: expediente de carta canje ----------

    static final Set<String> ABIERTAS = Set.of("EN_GESTION", "FECHA_PACTADA", "RECEPCION_ACTIVADA");

    /** El canje que Almacén registró del lote (HU18): el lote nuevo que quedó ligado al de origen. */
    public record CanjeRecibido(String loteNuevo, LocalDate caducidad, int cajas, LocalDateTime fecha, String usuario) {
    }

    public record Documento(long id, String nombre, String usuario, LocalDateTime fecha) {
    }

    public record Etapa(long id, String etapa, LocalDate fechaPactada, String nota, String usuario, LocalDateTime fecha, List<Documento> documentos) {
    }

    public record Expediente(long id, String clave, String descripcion, String lote, LocalDate caducidad, String proveedor, String proveedorNombre,
                             String correo, String contrato, String etapa, LocalDate fechaPactada, String abrio, LocalDateTime abierto,
                             CanjeRecibido canje, List<Etapa> etapas) {
    }

    private static final String EXPEDIENTE_SQL = """
            SELECT x.id, x.medicamento_clave, m.nombre_generico, x.numero_lote, (SELECT MIN(l.caducidad) FROM lote l WHERE l.medicamento_clave = x.medicamento_clave AND l.numero_lote = x.numero_lote),
                   x.proveedor, (SELECT TOP 1 c.proveedor_nombre FROM intelisis_compra c WHERE c.proveedor = x.proveedor),
                   COALESCE(x.correo, (SELECT pc.correo FROM proveedor_contacto pc WHERE pc.proveedor = x.proveedor)), x.contrato, x.etapa, x.fecha_pactada, u.nombre_completo, x.creado_en
            FROM carta_canje_expediente x JOIN medicamento m ON m.clave = x.medicamento_clave JOIN usuario u ON u.id = x.creado_por
            """;

    /** Los expedientes (abiertos primero), con sus etapas, documentos y el canje si Almacén ya lo registró. */
    public List<Expediente> expedientes(Long id) {
        List<Object[]> base = jdbc.query(EXPEDIENTE_SQL + (id == null ? "" : " WHERE x.id = ?")
                        + " ORDER BY CASE WHEN x.etapa IN ('CERRADO', 'CANCELADO') THEN 1 ELSE 0 END, x.fecha_pactada, x.creado_en DESC",
                (rs, n) -> new Object[]{rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getDate(5) == null ? null : rs.getDate(5).toLocalDate(),
                        rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9), rs.getString(10),
                        rs.getDate(11) == null ? null : rs.getDate(11).toLocalDate(), rs.getString(12), rs.getTimestamp(13).toLocalDateTime()},
                id == null ? new Object[0] : new Object[]{id});
        Map<Long, List<Documento>> docs = new LinkedHashMap<>();
        jdbc.query("""
                SELECT d.referencia_id, d.id, d.nombre_archivo, u.nombre_completo, d.subido_en FROM documento_firmado d JOIN usuario u ON u.id = d.usuario_id
                WHERE d.tipo = 'CANJE' ORDER BY d.subido_en""", rs -> {
            docs.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>())
                    .add(new Documento(rs.getLong(2), rs.getString(3), rs.getString(4), rs.getTimestamp(5).toLocalDateTime()));
        });
        Map<Long, List<Etapa>> etapas = new LinkedHashMap<>();
        jdbc.query("""
                SELECT e.expediente_id, e.id, e.etapa, e.fecha_pactada, e.nota, u.nombre_completo, e.fecha FROM carta_canje_etapa e
                JOIN usuario u ON u.id = e.usuario_id WHERE (? IS NULL OR e.expediente_id = ?) ORDER BY e.fecha, e.id""", rs -> {
            etapas.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(new Etapa(rs.getLong(2), rs.getString(3),
                    rs.getDate(4) == null ? null : rs.getDate(4).toLocalDate(), rs.getString(5), rs.getString(6), rs.getTimestamp(7).toLocalDateTime(),
                    docs.getOrDefault(rs.getLong(2), List.of())));
        }, id, id);
        return base.stream().map(r -> new Expediente((long) r[0], (String) r[1], (String) r[2], (String) r[3], (LocalDate) r[4], (String) r[5],
                (String) r[6], (String) r[7], (String) r[8], (String) r[9], (LocalDate) r[10], (String) r[11], (LocalDateTime) r[12],
                canjeRecibido((String) r[1], (String) r[3]), etapas.getOrDefault((long) r[0], List.of()))).toList();
    }

    CanjeRecibido canjeRecibido(String clave, String lote) {
        return jdbc.query("""
                SELECT TOP 1 n.numero_lote, n.caducidad, (SELECT SUM(m.cantidad_cajas) FROM movimiento m JOIN existencia e ON e.id = m.existencia_id
                                                          WHERE e.lote_id = n.id AND m.tipo = 'CANJE' AND m.sentido = 'ENTRADA'),
                       mv.fecha, u.nombre_completo
                FROM lote o JOIN lote n ON n.lote_origen_id = o.id
                OUTER APPLY (SELECT TOP 1 m.fecha, m.usuario_id FROM movimiento m JOIN existencia e ON e.id = m.existencia_id
                             WHERE e.lote_id = n.id AND m.tipo = 'CANJE' ORDER BY m.fecha) mv
                LEFT JOIN usuario u ON u.id = mv.usuario_id
                WHERE o.medicamento_clave = ? AND o.numero_lote = ? AND o.estatus = 'CANJEADO' ORDER BY n.id DESC""",
                (rs, n) -> new CanjeRecibido(rs.getString(1), rs.getDate(2).toLocalDate(), rs.getInt(3),
                        rs.getTimestamp(4) == null ? null : rs.getTimestamp(4).toLocalDateTime(), rs.getString(5)), clave, lote).stream().findFirst().orElse(null);
    }

    /** CA1–CA2: abre el expediente de un lote con carta canje, con el proveedor, el correo y el contrato de su compra. */
    @Transactional
    public Expediente abrir(String clave, String lote, String nota, String nombreUsuario) {
        long usuario = usuarioQuePuede(nombreUsuario);
        var lotes = jdbc.query(LOTES_CCC_SQL + "SELECT * FROM y WHERE y.clave = ? AND y.lote = ?", (rs, n) -> new String[]{
                rs.getString("proveedor"), rs.getString("correo_capturado") != null ? rs.getString("correo_capturado") : rs.getString("proveedor_correo"),
                rs.getString("contrato")}, clave, lote);
        if (lotes.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ese lote no tiene carta canje o ya no tiene existencia");
        Integer abiertos = jdbc.queryForObject("SELECT COUNT(*) FROM carta_canje_expediente WHERE medicamento_clave = ? AND numero_lote = ? "
                + "AND etapa NOT IN ('CERRADO', 'CANCELADO')", Integer.class, clave, lote);
        if (abiertos != null && abiertos > 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Ese lote ya tiene un expediente abierto");
        String[] l = lotes.get(0);
        Timestamp ahora = Timestamp.valueOf(LocalDateTime.now());
        Long id = jdbc.queryForObject("""
                INSERT INTO carta_canje_expediente (medicamento_clave, numero_lote, proveedor, correo, contrato, etapa, creado_por, creado_en)
                OUTPUT INSERTED.id VALUES (?, ?, ?, ?, ?, 'EN_GESTION', ?, ?)""", Long.class, clave, lote, l[0], l[1], l[2], usuario, ahora);
        etapa(id, "EN_GESTION", null, limpio(nota, 500), usuario, ahora);
        return expedientes(id).get(0);
    }

    /** CA2: avanza el expediente (fecha pactada, recepción activada) o lo cancela; una nueva fecha pactada la reprograma. */
    @Transactional
    public Expediente avanzar(long id, String etapa, LocalDate fechaPactada, String nota, String nombreUsuario) {
        long usuario = usuarioQuePuede(nombreUsuario);
        var actual = jdbc.query("SELECT etapa, fecha_pactada FROM carta_canje_expediente WITH (UPDLOCK) WHERE id = ?",
                (rs, n) -> new Object[]{rs.getString(1), rs.getDate(2)}, id);
        if (actual.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No existe ese expediente");
        String de = (String) actual.get(0)[0];
        if (!ABIERTAS.contains(de)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El expediente ya está cerrado");
        String m = limpio(nota, 500);
        LocalDate fecha = actual.get(0)[1] == null ? null : ((java.sql.Date) actual.get(0)[1]).toLocalDate();
        switch (etapa == null ? "" : etapa) {
            case "FECHA_PACTADA" -> {
                if (fechaPactada == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Escribe la fecha que se pactó con el proveedor");
                if (fechaPactada.isBefore(LocalDate.now())) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La fecha pactada no puede ser pasada");
                fecha = fechaPactada;
            }
            case "RECEPCION_ACTIVADA" -> {
                if (fecha == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Primero registra la fecha pactada con el proveedor");
                if (de.equals("RECEPCION_ACTIVADA")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La recepción ya está activada");
            }
            case "CANCELADO" -> {
                if (m == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Escribe por qué se cancela el expediente");
            }
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Etapa inválida");
        }
        Timestamp ahora = Timestamp.valueOf(LocalDateTime.now());
        jdbc.update("UPDATE carta_canje_expediente SET etapa = ?, fecha_pactada = ? WHERE id = ?", etapa, fecha == null ? null : java.sql.Date.valueOf(fecha), id);
        etapa(id, etapa, "FECHA_PACTADA".equals(etapa) ? fecha : null, m, usuario, ahora);
        return expedientes(id).get(0);
    }

    /** CA5: documento de una etapa (oficio, correo impreso, acuse...). */
    @Transactional
    public Expediente subirDocumento(long etapaId, MultipartFile archivo, String nombreUsuario) {
        usuarioQuePuede(nombreUsuario);
        Long id = jdbc.query("SELECT expediente_id FROM carta_canje_etapa WHERE id = ?", (rs, n) -> rs.getLong(1), etapaId).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No existe ese paso del expediente"));
        documentos.subir("CANJE", etapaId, archivo, nombreUsuario);
        return expedientes(id).get(0);
    }

    /** CA3: lo que Almacén espera por canje: expedientes con la recepción activada cuya fecha pactada ya llegó (o pasó). */
    public List<Expediente> porRecibirEnAlmacen() {
        LocalDate hoy = LocalDate.now();
        return expedientes(null).stream()
                .filter(x -> "RECEPCION_ACTIVADA".equals(x.etapa()) && x.fechaPactada() != null && !x.fechaPactada().isAfter(hoy)).toList();
    }

    /** CA4: Almacén ya registró el canje del lote (HU18) y sube la factura en 0: el expediente se cierra solo. */
    @Transactional
    public Expediente facturaEnCero(long id, MultipartFile factura, String nombreUsuario) {
        var x = expedientes(id).stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No existe ese expediente"));
        if (!"RECEPCION_ACTIVADA".equals(x.etapa())) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La recepción de este canje no está activada");
        if (x.canje() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Primero registra el canje del lote " + x.lote() + " en Movimientos especiales");
        if (factura == null || factura.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Adjunta la factura en 0");
        long usuario = jdbc.queryForObject("SELECT id FROM usuario WHERE nombre_usuario = ?", Long.class, nombreUsuario);
        Timestamp ahora = Timestamp.valueOf(LocalDateTime.now());
        long etapaId = etapa(id, "CERRADO", null, "Canje recibido en Almacén: lote " + x.canje().loteNuevo() + ". Factura en 0", usuario, ahora);
        documentos.subir("CANJE", etapaId, factura, nombreUsuario);
        jdbc.update("UPDATE carta_canje_expediente SET etapa = 'CERRADO' WHERE id = ?", id);
        return expedientes(id).get(0);
    }

    private long etapa(long expediente, String etapa, LocalDate fechaPactada, String nota, long usuario, Timestamp fecha) {
        return jdbc.queryForObject("""
                INSERT INTO carta_canje_etapa (expediente_id, etapa, fecha_pactada, nota, usuario_id, fecha) OUTPUT INSERTED.id VALUES (?, ?, ?, ?, ?, ?)""",
                Long.class, expediente, etapa, fechaPactada == null ? null : java.sql.Date.valueOf(fechaPactada), nota, usuario, fecha);
    }

    /** id del usuario si su puesto lleva la carta canje; si no, 403. */
    long usuarioQuePuede(String nombreUsuario) {
        var u = jdbc.queryForList("SELECT id, puesto FROM usuario WHERE nombre_usuario = ?", nombreUsuario);
        if (u.isEmpty() || !PUEDEN_CAPTURAR.contains((String) u.get(0).get("puesto"))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "La carta canje la llevan Transparencia y el jefe general");
        }
        return ((Number) u.get(0).get("id")).longValue();
    }

    static String limpio(String valor, int largo) {
        if (valor == null || valor.isBlank()) return null;
        String t = valor.strip();
        if (t.length() > largo) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El texto no puede pasar de " + largo + " caracteres");
        return t;
    }
}
