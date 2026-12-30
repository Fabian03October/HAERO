package com.example.backend.almacen.service;

import com.example.backend.farmacia.service.ServicioFinanciamientoIntelisis;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Lo que rodea a la entrada de un pedido en Almacén: lo que se sugiere al recibir (red fría, fondo,
 * carta canje), las entradas registradas por periodo (comprobante y reporte) y las citas con el proveedor.
 */
@Service
public class ServicioEntradasAlmacen {

    public static final Set<String> FONDOS = Set.of("SAEPGC", "SAEAC", "SADMI", "SFAS", "SIN FUENTE");
    private static final Set<String> ESTADOS_CITA = Set.of("PENDIENTE", "LLEGO", "CANCELADA");

    // Texto de la descripción que dice que se guarda en refrigeración.
    private static final List<String> TEXTO_FRIO = List.of("REFRIGER", "2 °C", "2°C", "2 A 8", "2-8", "RED FRIA", "CADENA DE FRIO");
    // Familias que casi siempre van en red fría aunque la descripción no lo diga.
    private static final List<String> FAMILIAS_FRIO = List.of("INSULINA", "VACUNA", "TOXOIDE", "INMUNOGLOBULINA", "EPOETINA",
            "ERITROPOYETINA", "FILGRASTIM", "INTERFERON", "TRASTUZUMAB", "RITUXIMAB", "BEVACIZUMAB", "INFLIXIMAB", "ADALIMUMAB",
            "CETUXIMAB", "PEMBROLIZUMAB", "NIVOLUMAB", "TOCILIZUMAB", "OMALIZUMAB", "DENOSUMAB", "PALIVIZUMAB", "BASILIXIMAB",
            "OCTREOTIDA", "LEUPRORELINA", "SOMATROPINA", "OXITOCINA", "SUXAMETONIO", "ROCURONIO");

    private final JdbcTemplate haero;

    public ServicioEntradasAlmacen(JdbcTemplate haero) {
        this.haero = haero;
    }

    public record Sugerencia(boolean redFria, String motivoRedFria, String ordenSuministro, String fondo, String cartaCanje) {
    }

    /** Lo que se le propone a Almacén al elegir el registro de Intelisis; lo confirma o lo cambia. */
    public Sugerencia sugerencia(String clave, Long pedidoId, String lote, LocalDate caducidad, LocalDate llegada, String referencia) {
        String orden = null;
        if (pedidoId != null) {
            orden = haero.query("SELECT TOP 1 orden_suministro FROM pedido_detalle WHERE pedido_id = ? AND medicamento_clave = ?",
                    rs -> rs.next() ? rs.getString(1) : null, pedidoId, clave);
        }
        if (orden == null && referencia != null && referencia.matches(".*-20\\d\\d-.*")) orden = referencia.strip();
        String motivo = motivoRedFria(clave);
        return new Sugerencia(motivo != null, motivo, orden, ServicioFinanciamientoIntelisis.fuente(orden, lote),
                ServicioFinanciamientoIntelisis.cartaCanje(lote, caducidad, llegada == null ? LocalDate.now() : llegada));
    }

    /** Por qué se cree que la clave va en red fría; null si no hay indicio. */
    String motivoRedFria(String clave) {
        Boolean marcada = haero.query("SELECT red_fria FROM medicamento_seguridad WHERE clave = ?",
                rs -> rs.next() ? rs.getBoolean(1) : null, clave);
        if (Boolean.TRUE.equals(marcada)) return "La clave ya está marcada como red fría";
        String texto = haero.query("SELECT CONCAT(nombre_generico, ' ', presentacion, ' ', descripcion, ' ', concentracion) FROM medicamento WHERE clave = ?",
                rs -> rs.next() ? rs.getString(1) : null, clave);
        return motivoPorTexto(texto);
    }

    static String motivoPorTexto(String texto) {
        String t = texto == null ? "" : Normalizer.normalize(texto, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toUpperCase(Locale.ROOT);
        for (String frio : TEXTO_FRIO) {
            if (t.contains(frio)) return "La descripción indica refrigeración";
        }
        for (String familia : FAMILIAS_FRIO) {
            if (t.contains(familia)) return "Es " + familia.toLowerCase(Locale.ROOT) + ", que suele ir en red fría";
        }
        if (t.matches("(?s).*\\b\\w+MAB\\b.*")) return "Es un anticuerpo monoclonal, que suele ir en red fría";
        return null;
    }

    private static final String ENTRADAS_SQL = """
            SELECT l.id, CONVERT(VARCHAR(19), l.fecha_alta, 126) AS fecha_alta, CONVERT(VARCHAR(10), l.fecha_llegada, 23) AS fecha_llegada, l.entregado_por, l.medicamento_clave, m.nombre_generico, m.presentacion,
                   l.numero_lote, CONVERT(VARCHAR(10), l.caducidad, 23) AS caducidad,
                   l.cajas_confirmadas, l.cajas_intelisis, l.proveedor, p.numero_pedido, COALESCE(l.contrato, p.contrato) AS contrato,
                   COALESCE(l.orden_suministro, d.orden_suministro) AS orden_suministro, l.fondo, l.carta_canje, l.red_fria,
                   l.cajas_red_fria, l.motivo_red_fria, l.movimiento_intelisis, l.observaciones,
                   (SELECT TOP 1 u.nombre_completo FROM existencia e JOIN movimiento mv ON mv.existencia_id = e.id
                      JOIN usuario u ON u.id = mv.usuario_id WHERE e.lote_id = l.id AND mv.tipo = 'ENTRADA' ORDER BY mv.id) AS usuario,
                   -- FOR XML PATH en lugar de STRING_AGG: producción es SQL Server 2012.
                   STUFF((SELECT ', ' + e.ubicacion + ': ' + CAST(e.cantidad_cajas AS VARCHAR(10)) + CASE WHEN e.red_fria = 1 THEN ' en red fría' ELSE '' END
                      FROM existencia e WHERE e.lote_id = l.id FOR XML PATH(''), TYPE).value('.', 'NVARCHAR(MAX)'), 1, 2, '') AS ubicaciones
            FROM lote l
            JOIN medicamento m ON m.clave = l.medicamento_clave
            LEFT JOIN pedido p ON p.id = l.pedido_id
            LEFT JOIN pedido_detalle d ON d.pedido_id = l.pedido_id AND d.medicamento_clave = l.medicamento_clave
            WHERE l.origen_intelisis IN ('COMPRA', 'INV') AND l.fecha_alta >= ? AND l.fecha_alta < ?
            """;

    /** Entradas (no el alta inicial) registradas entre dos días, para el comprobante y el reporte. */
    public List<Map<String, Object>> entradas(LocalDate desde, LocalDate hasta, Long loteId) {
        if (desde == null || hasta == null || hasta.isBefore(desde)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Revisa el periodo: la fecha final no puede ser antes de la inicial");
        }
        String sql = ENTRADAS_SQL + (loteId == null ? "" : " AND l.id = " + loteId) + " ORDER BY l.fecha_alta DESC, l.id DESC";
        return haero.queryForList(sql, Timestamp.valueOf(desde.atStartOfDay()), Timestamp.valueOf(hasta.plusDays(1).atStartOfDay()));
    }

    /** Almacén corrige después lo que confirmó al recibir. La red fría también se guarda para la clave. */
    @Transactional
    public void corregirEntrada(long loteId, String fondo, String cartaCanje, Boolean redFria) {
        validar(fondo, cartaCanje);
        int n = haero.update("UPDATE lote SET fondo = ?, carta_canje = ?, red_fria = ?, cajas_red_fria = CASE WHEN ? = 1 THEN cajas_confirmadas "
                        + "WHEN ? = 0 THEN 0 ELSE cajas_red_fria END WHERE id = ? AND origen_intelisis IN ('COMPRA', 'INV')",
                vacio(fondo), vacio(cartaCanje), redFria, redFria, redFria, loteId);
        if (n == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Esa entrada no existe");
        // Sí o no para todo el lote: todas sus cajas pasan a esa marca. Para una parte, se usa la reubicación.
        // shortcut: si el lote tenía en un estante un montón con y otro sin red fría, quedan dos renglones con la misma
        // marca en ese estante (no se juntan); juntarlos si a Almacén le estorba.
        if (redFria != null) {
            haero.update("UPDATE existencia SET red_fria = ?, version = version + 1 WHERE lote_id = ?", redFria, loteId);
        }
    }

    public static void validar(String fondo, String cartaCanje) {
        if (vacio(fondo) != null && !FONDOS.contains(fondo)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Fondo no válido: usa SAEPGC, SAEAC, SADMI, SFAS o SIN FUENTE");
        }
        if (vacio(cartaCanje) != null && !Set.of("CCC", "SCC").contains(cartaCanje)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Carta canje no válida: usa CCC o SCC");
        }
    }

    private static String vacio(String valor) {
        return valor == null || valor.isBlank() ? null : valor.strip();
    }

    // ---- Citas con el proveedor ----

    /** Citas desde un día (por omisión, hoy), con las partidas del pedido para saber qué orden de suministro trae. */
    public List<Map<String, Object>> citas(LocalDate desde, LocalDate hasta) {
        LocalDate inicio = desde == null ? LocalDate.now() : desde;
        LocalDate fin = hasta == null ? inicio.plusDays(60) : hasta;
        List<Map<String, Object>> citas = haero.queryForList("""
                SELECT c.id, c.pedido_id, CONVERT(VARCHAR(16), c.fecha_hora, 126) AS fecha_hora, c.notas, c.estado, u.nombre_completo AS usuario,
                       p.numero_pedido, p.proveedor, p.contrato, p.estatus, p.origen, CONVERT(VARCHAR(10), p.fecha_entrega, 23) AS fecha_entrega
                FROM cita_proveedor c JOIN pedido p ON p.id = c.pedido_id JOIN usuario u ON u.id = c.usuario_id
                WHERE c.fecha_hora >= ? AND c.fecha_hora < ?
                ORDER BY c.fecha_hora""", Timestamp.valueOf(inicio.atStartOfDay()), Timestamp.valueOf(fin.plusDays(1).atStartOfDay()));
        if (citas.isEmpty()) return citas;
        Map<Long, List<Map<String, Object>>> partidas = new LinkedHashMap<>();
        List<Object> ids = citas.stream().map(c -> c.get("pedido_id")).distinct().toList();
        haero.queryForList("""
                SELECT d.pedido_id, d.medicamento_clave AS clave, m.nombre_generico, d.cantidad_esperada, d.cantidad_recibida,
                       d.recibida_intelisis, d.cancelada_intelisis, d.orden_suministro
                FROM pedido_detalle d JOIN medicamento m ON m.clave = d.medicamento_clave
                WHERE d.pedido_id IN (%s) ORDER BY d.medicamento_clave""".formatted(String.join(",", ids.stream().map(i -> "?").toList())),
                ids.toArray()).forEach(f -> partidas.computeIfAbsent(((Number) f.get("pedido_id")).longValue(), k -> new ArrayList<>()).add(f));
        for (Map<String, Object> cita : citas) {
            cita.put("partidas", partidas.getOrDefault(((Number) cita.get("pedido_id")).longValue(), List.of()));
        }
        return citas;
    }

    @Transactional
    public long agendar(long pedidoId, LocalDateTime fechaHora, String notas, String nombreUsuario) {
        if (fechaHora == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Elige el día y la hora de la cita");
        Integer existe = haero.queryForObject("SELECT COUNT(*) FROM pedido WHERE id = ?", Integer.class, pedidoId);
        if (existe == null || existe == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Ese pedido no existe");
        Long usuario = usuarioId(nombreUsuario);
        return haero.queryForObject("INSERT INTO cita_proveedor (pedido_id, fecha_hora, notas, usuario_id) OUTPUT INSERTED.id VALUES (?, ?, ?, ?)",
                Long.class, pedidoId, Timestamp.valueOf(fechaHora), recortar(notas, 300), usuario);
    }

    /** Cambiar día/hora o notas, o marcar que el proveedor llegó o que la cita se canceló. */
    @Transactional
    public void actualizarCita(long id, LocalDateTime fechaHora, String notas, String estado) {
        if (estado != null && !ESTADOS_CITA.contains(estado)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Estado no válido");
        }
        int n = haero.update("UPDATE cita_proveedor SET fecha_hora = COALESCE(?, fecha_hora), notas = COALESCE(?, notas), estado = COALESCE(?, estado) WHERE id = ?",
                fechaHora == null ? null : Timestamp.valueOf(fechaHora), notas == null ? null : recortar(notas, 300), estado, id);
        if (n == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Esa cita no existe");
    }

    private Long usuarioId(String nombreUsuario) {
        return haero.query("SELECT id FROM usuario WHERE nombre_usuario = ?", rs -> rs.next() ? rs.getLong(1) : null, nombreUsuario);
    }

    private static String recortar(String valor, int maximo) {
        if (valor == null || valor.isBlank()) return null;
        String t = valor.strip();
        return t.length() > maximo ? t.substring(0, maximo) : t;
    }
}
