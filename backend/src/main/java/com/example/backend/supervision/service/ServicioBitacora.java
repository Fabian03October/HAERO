package com.example.backend.supervision.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Bitácora de movimientos para Auditoría: todo lo que guardó cada persona en Farmacia y Almacén en una sola lista,
 * respondiendo qué hizo, quién, cuándo (y cuándo lo capturó si fue otro día), dónde, con qué (clave, lote, cantidad),
 * por qué (motivo) y con qué folio. Solo lee las tablas donde cada pantalla ya guarda su movimiento; no trae nombres
 * de pacientes, solo el folio de la receta.
 */
@Service
public class ServicioBitacora {

    /** Más renglones que esto no se mandan a la pantalla: hay que acotar el periodo o filtrar. */
    static final int MAXIMO = 20000;

    /** El área a la que se surtió, por el folio de la receta. */
    private static final String AREA_RECETA = "CASE WHEN r.folio LIKE 'HOSP-%' THEN 'Hospitalización' WHEN r.folio LIKE 'QUIM-%' THEN 'Quimioterapia' "
            + "WHEN r.folio LIKE 'QX-%' THEN 'Quirófano' ELSE 'Ventanilla' END";
    private static final String FOLIO_ACTA = "'CAD-' + RIGHT('0000' + CAST(a.id AS VARCHAR(10)), 4)";
    private static final String DIA = "CONVERT(VARCHAR(10), %s, 103)";

    /**
     * Cada renglón: fecha, registrado (si se capturó en otro momento), area, donde, tipo, usuario_id, clave, lote,
     * cantidad, unidad, motivo, detalle, folio. Los parámetros (desde, hasta) se repiten en cada parte.
     */
    static final String[] PARTES = {
            // ---------- Farmacia ----------
            """
            SELECT e.fecha, NULL, 'FARMACIA', """ + AREA_RECETA + """
                    + COALESCE(' · ' + hb.central + ' ' + hb.espacio, ''),
                   'Surtido', e.usuario_id, fl.medicamento_clave, fl.numero_lote, p.piezas, 'piezas',
                   COALESCE(e.justificacion_repetida, e.justificacion_dos_meses),
                   CASE WHEN p.piezas_devueltas > 0 THEN 'Después se devolvieron ' + CAST(p.piezas_devueltas AS VARCHAR(10)) + ' pzs' END, r.folio
            FROM farmacia_entrega_partida p JOIN farmacia_entrega e ON e.id = p.entrega_id JOIN farmacia_receta r ON r.id = e.receta_id
            JOIN farmacia_lote fl ON fl.id = p.farmacia_lote_id
            OUTER APPLY (SELECT TOP 1 h.central, h.espacio FROM farmacia_hoja_baja h WHERE h.receta_id = r.id ORDER BY h.fecha DESC) hb
            WHERE e.fecha >= ? AND e.fecha < ?""",
            """
            SELECT d.fecha, NULL, 'FARMACIA', """ + AREA_RECETA + """
                   , CASE WHEN dp.danado = 1 THEN 'Devolución (dañado)' ELSE 'Devolución o cancelación' END, d.usuario_id,
                   fl.medicamento_clave, fl.numero_lote, dp.piezas, 'piezas', d.motivo, 'Lo había surtido ' + us.nombre_completo, r.folio
            FROM farmacia_devolucion d JOIN farmacia_devolucion_partida dp ON dp.devolucion_id = d.id
            JOIN farmacia_entrega_partida ep ON ep.id = dp.entrega_partida_id JOIN farmacia_entrega e ON e.id = ep.entrega_id
            JOIN farmacia_receta r ON r.id = e.receta_id JOIN farmacia_lote fl ON fl.id = ep.farmacia_lote_id
            LEFT JOIN usuario us ON us.id = e.usuario_id
            WHERE d.fecha >= ? AND d.fecha < ?""",
            """
            SELECT c.fecha, NULL, 'FARMACIA', CASE c.area WHEN 'HOSPITALIZACION' THEN 'Hospitalización' WHEN 'QUIMIOTERAPIA' THEN 'Quimioterapia'
                   WHEN 'QUIROFANO' THEN 'Quirófano' WHEN 'CONSULTA' THEN 'Ventanilla' ELSE c.area END, 'Cambio de clave', c.usuario_id, c.clave_nueva, NULL, NULL, NULL, c.motivo,
                   'De ' + c.clave_original + ' a ' + c.clave_nueva + CASE WHEN c.para_todos = 1 THEN ' en todas sus recetas' ELSE '' END, c.referencia
            FROM farmacia_cambio_clave c WHERE c.fecha >= ? AND c.fecha < ?""",
            """
            SELECT c.fecha, NULL, 'FARMACIA', """ + AREA_RECETA + """
                   , 'Cambio de fecha del surtido', c.usuario_id, NULL, NULL, NULL, NULL, c.motivo,
                   N'Del ' + %s + N' al ' + %s, r.folio
            FROM farmacia_cambio_fecha c JOIN farmacia_entrega e ON e.id = c.entrega_id JOIN farmacia_receta r ON r.id = e.receta_id
            WHERE c.fecha >= ? AND c.fecha < ?""".formatted(DIA.formatted("c.fecha_antes"), DIA.formatted("c.fecha_despues")),
            """
            SELECT c.fecha, NULL, 'FARMACIA', c.nueva, CASE c.origen WHEN 'CAMBIO' THEN 'Cambio de estante' WHEN 'ALTA_INICIAL' THEN 'Estante asignado en el conteo'
                   ELSE 'Estante asignado al recibir' END, c.usuario_id, fl.medicamento_clave, fl.numero_lote, NULL, NULL, NULL,
                   COALESCE(c.anterior, N'Sin estante') + N' → ' + c.nueva, NULL
            FROM farmacia_cambio_ubicacion c JOIN farmacia_lote fl ON fl.id = c.farmacia_lote_id WHERE c.fecha >= ? AND c.fecha < ?""",
            """
            SELECT b.fecha, b.registrado_en, 'FARMACIA', fl.ubicacion, CASE b.motivo WHEN 'CADUCIDAD' THEN 'Baja por caducidad' WHEN 'DANO' THEN 'Baja por daño'
                   WHEN 'EXTRAVIO' THEN 'Baja por extravío' WHEN 'STOCK_AREA' THEN 'Baja por stock de un área' ELSE 'Baja: ' + b.motivo END,
                   b.usuario_id, fl.medicamento_clave, fl.numero_lote, b.piezas, 'piezas', b.detalle, NULL,
                   CASE WHEN b.motivo = 'STOCK_AREA' THEN 'S-' + RIGHT('000000' + CAST(b.id AS VARCHAR(10)), 6) END
            FROM farmacia_baja b JOIN farmacia_lote fl ON fl.id = b.farmacia_lote_id WHERE b.fecha >= ? AND b.fecha < ?""",
            """
            SELECT c.fecha, NULL, 'FARMACIA', fl.ubicacion, 'Corrección de lote', c.usuario_id, fl.medicamento_clave, c.lote_despues, NULL, NULL, c.motivo,
                   STUFF(CASE WHEN c.lote_antes <> c.lote_despues THEN N'; lote ' + c.lote_antes + N' → ' + c.lote_despues ELSE '' END
                       + CASE WHEN c.caducidad_antes <> c.caducidad_despues THEN N'; caducidad ' + %s + N' → ' + %s ELSE '' END
                       + CASE WHEN c.piezas_antes <> c.piezas_despues THEN N'; piezas ' + CAST(c.piezas_antes AS VARCHAR(10)) + N' → '
                           + CAST(c.piezas_despues AS VARCHAR(10)) ELSE '' END, 1, 2, ''), NULL
            FROM farmacia_correccion_lote c JOIN farmacia_lote fl ON fl.id = c.farmacia_lote_id WHERE c.fecha >= ? AND c.fecha < ?"""
                    .formatted(DIA.formatted("c.caducidad_antes"), DIA.formatted("c.caducidad_despues")),
            """
            SELECT q.fecha, NULL, 'FARMACIA', """ + AREA_RECETA + """
                   , 'Clave quitada de la receta', q.usuario_id, q.clave, NULL, NULL, NULL, q.motivo, NULL, r.folio
            FROM farmacia_receta_clave_quitada q JOIN farmacia_receta r ON r.id = q.receta_id WHERE q.fecha >= ? AND q.fecha < ?""",
            """
            SELECT f.fecha, NULL, 'FARMACIA', """ + AREA_RECETA + """
                   , CASE WHEN f.tipo = 'ANTES_HAERO' THEN 'Receta cerrada: entregado antes de SICOMED' ELSE 'Faltante al surtir' END,
                   f.usuario_id, rc.medicamento_clave, NULL, f.piezas, 'piezas', f.motivo,
                   CASE WHEN f.tipo = 'ANTES_HAERO' THEN N'Se cerró sin mover inventario: según la hoja ya se había entregado' END, r.folio
            FROM farmacia_receta_faltante f JOIN farmacia_receta_clave rc ON rc.id = f.receta_clave_id JOIN farmacia_receta r ON r.id = rc.receta_id
            WHERE f.fecha >= ? AND f.fecha < ?""",
            """
            SELECT x.fecha, NULL, 'FARMACIA', """ + AREA_RECETA + """
                   , 'Resurtimiento', x.usuario_id, NULL, NULL, NULL, NULL, x.motivo,
                   'Resurtimiento ' + CAST(x.numero AS VARCHAR(10)), r.folio
            FROM farmacia_resurtimiento x JOIN farmacia_receta r ON r.id = x.receta_id WHERE x.fecha >= ? AND x.fecha < ?""",
            """
            SELECT x.fecha, NULL, 'FARMACIA', 'Quimioterapia', 'Reprogramación de quimio', x.usuario_id, NULL, NULL, NULL, NULL, x.motivo,
                   N'Del ' + %s + N' al ' + %s, 'Solicitud ' + CAST(x.folio AS VARCHAR(10))
            FROM quimio_reprogramacion x WHERE x.fecha >= ? AND x.fecha < ?""".formatted(DIA.formatted("x.fecha_anterior"), DIA.formatted("x.fecha_nueva")),
            """
            SELECT x.fecha, NULL, 'FARMACIA', 'Hospitalización', 'Alta del paciente', x.usuario_id, NULL, NULL, NULL, NULL, x.motivo, NULL,
                   'A-' + RIGHT('000000' + CAST(x.folio AS VARCHAR(10)), 6)
            FROM farmacia_alta x WHERE x.fecha >= ? AND x.fecha < ?""",
            """
            SELECT r.fecha, NULL, 'FARMACIA', fl.ubicacion, 'Recepción de Almacén', r.usuario_id, fl.medicamento_clave, fl.numero_lote, p.piezas_recibidas, 'piezas',
                   r.motivo_diferencia, CASE WHEN p.cajas_recibidas <> p.cajas_despachadas THEN 'Recibió ' + CAST(p.cajas_recibidas AS VARCHAR(10)) + ' de '
                   + CAST(p.cajas_despachadas AS VARCHAR(10)) + ' cajas' END, 'Solicitud ' + CAST(r.solicitud_id AS VARCHAR(20))
            FROM farmacia_recepcion r JOIN farmacia_recepcion_partida p ON p.recepcion_id = r.id JOIN farmacia_lote fl ON fl.id = p.farmacia_lote_id
            WHERE r.fecha >= ? AND r.fecha < ?""",
            """
            SELECT m.fecha, NULL, 'FARMACIA', fl.ubicacion, 'Entrada directa', m.usuario_id, fl.medicamento_clave, fl.numero_lote, m.piezas, 'piezas', ed.motivo,
                   NULL, NULL
            FROM farmacia_movimiento m JOIN farmacia_entrada_directa ed ON ed.id = m.referencia_id JOIN farmacia_lote fl ON fl.id = m.farmacia_lote_id
            WHERE m.tipo = 'ENTRADA_DIRECTA' AND m.fecha >= ? AND m.fecha < ?""",
            """
            SELECT x.fecha, NULL, 'FARMACIA', 'Quirófano · ' + c.nombre, CASE x.accion WHEN 'ALTA' THEN 'Caja de quirófano: alta' WHEN 'ARMADO' THEN 'Caja de quirófano: armado'
                   WHEN 'ENTREGA' THEN 'Caja de quirófano: entrega' WHEN 'DEVOLUCION' THEN 'Caja de quirófano: devolución'
                   WHEN 'CAMBIO_CODIGO' THEN 'Caja de quirófano: cambio de código' ELSE 'Caja de quirófano: ' + x.accion END,
                   x.usuario_id, NULL, NULL, NULL, NULL, NULL, x.detalle, c.codigo
            FROM quirofano_caja_evento x JOIN quirofano_caja c ON c.id = x.caja_id WHERE x.fecha >= ? AND x.fecha < ?""",
            """
            SELECT x.registrado_en, NULL, 'FARMACIA', fl.ubicacion, 'Conteo del responsable', x.usuario_id, fl.medicamento_clave, fl.numero_lote, x.cantidad, 'piezas',
                   NULL, 'El sistema decía ' + CAST(x.sistema AS VARCHAR(10)) + CASE WHEN x.cantidad <> x.sistema THEN ' (diferencia de '
                   + CAST(x.cantidad - x.sistema AS VARCHAR(10)) + ')' ELSE '' END, NULL
            FROM conteo_responsable x JOIN farmacia_lote fl ON fl.id = x.farmacia_lote_id WHERE x.registrado_en >= ? AND x.registrado_en < ?""",
            "SELECT a.fecha, NULL, 'FARMACIA', NULL, 'Acta de caducados entregada a Almacén', a.entrego_id, NULL, NULL, NULL, NULL, a.observaciones, NULL, "
                    + FOLIO_ACTA + " FROM farmacia_acta_caducos a WHERE a.fecha >= ? AND a.fecha < ?",
            "SELECT a.fecha_recepcion, NULL, 'ALMACEN', NULL, 'Acta de caducados recibida', a.recibio_id, NULL, NULL, NULL, NULL, NULL, NULL, "
                    + FOLIO_ACTA + " FROM farmacia_acta_caducos a WHERE a.recibio_id IS NOT NULL AND a.fecha_recepcion >= ? AND a.fecha_recepcion < ?",
            "SELECT a.fecha_deshecha, NULL, 'FARMACIA', NULL, 'Acta de caducados deshecha', a.deshizo_id, NULL, NULL, NULL, NULL, a.motivo_deshacer, NULL, "
                    + FOLIO_ACTA + " FROM farmacia_acta_caducos a WHERE a.deshizo_id IS NOT NULL AND a.fecha_deshecha >= ? AND a.fecha_deshecha < ?",
            """
            SELECT d.subido_en, NULL, CASE d.tipo WHEN 'DESPACHO' THEN 'FARMACIA' ELSE 'ALMACEN' END, NULL,
                   CASE d.tipo WHEN 'ACTA' THEN 'Subió el acta firmada' WHEN 'DESPACHO' THEN 'Subió el vale de despacho firmado' ELSE 'Subió documento de carta canje' END,
                   d.usuario_id, NULL, NULL, NULL, NULL, NULL, d.nombre_archivo, d.tipo + ' ' + CAST(d.referencia_id AS VARCHAR(20))
            FROM documento_firmado d WHERE d.subido_en >= ? AND d.subido_en < ?""",
            """
            SELECT CAST(h.dia AS DATETIME2), h.fecha, 'FARMACIA', 'Hospitalización · ' + h.central + ' ' + h.espacio, 'Hoja de baja', h.usuario_id,
                   NULL, NULL, NULL, NULL, NULL, CASE WHEN h.cierre IS NOT NULL THEN 'Del cierre de turno' END,
                   COALESCE(CAST(h.folio_anual AS VARCHAR(10)) + '-' + h.folio_turno, CAST(h.folio AS VARCHAR(10)))
            FROM farmacia_hoja_baja h WHERE h.fecha >= ? AND h.fecha < ?""",
            """
            SELECT CAST(v.dia AS DATETIME2), v.fecha, 'FARMACIA', 'Hospitalización · ' + v.central, 'Baja por volumen a Intelisis', v.usuario_id,
                   NULL, NULL, NULL, NULL, NULL, NULL, 'V-' + CAST(v.folio AS VARCHAR(10))
            FROM farmacia_baja_volumen v WHERE v.fecha >= ? AND v.fecha < ?""",
            """
            SELECT c.cerrado_en, NULL, 'FARMACIA', 'Hospitalización · ' + c.central, 'Cierre de carrito', c.usuario_id, NULL, NULL, NULL, NULL, NULL,
                   N'Del día ' + CONVERT(VARCHAR(10), c.dia, 103), NULL
            FROM farmacia_carrito_cierre c WHERE c.cerrado_en >= ? AND c.cerrado_en < ?""",
            """
            SELECT n.fecha, NULL, 'FARMACIA', 'Quimioterapia', 'Revisó cambios en la nota de quimio', n.usuario_id, NULL, NULL, NULL, NULL, n.decision,
                   n.cambios, 'Solicitud ' + n.folio_solicitud
            FROM quimio_nota_revisada n WHERE n.fecha >= ? AND n.fecha < ?""",
            """
            SELECT s.fecha, NULL, 'FARMACIA', NULL, 'Solicitud a Almacén', s.usuario_id, s.medicamento_clave, NULL, s.cantidad_solicitada, 'cajas', NULL,
                   NULL, 'Solicitud ' + CAST(s.id AS VARCHAR(20))
            FROM solicitud s WHERE s.fecha >= ? AND s.fecha < ?""",
            """
            SELECT h.desde, NULL, 'FARMACIA', NULL, 'Responsable de clave asignado', (SELECT u.id FROM usuario u WHERE u.nombre_usuario = h.asignado_por),
                   h.medicamento_clave, NULL, NULL, NULL, h.motivo, 'Responsable: ' + r.nombre_completo, NULL
            FROM clave_responsable_historial h JOIN usuario r ON r.id = h.usuario_id WHERE h.desde >= ? AND h.desde < ?""",
            """
            SELECT h.hasta, NULL, 'FARMACIA', NULL, 'Responsable de clave quitado', (SELECT u.id FROM usuario u WHERE u.nombre_usuario = h.quitado_por),
                   h.medicamento_clave, NULL, NULL, NULL, h.motivo_quitado, 'Dejó de ser responsable: ' + r.nombre_completo, NULL
            FROM clave_responsable_historial h JOIN usuario r ON r.id = h.usuario_id WHERE h.hasta >= ? AND h.hasta < ?""",
            // ---------- Almacén ----------
            """
            SELECT m.fecha, NULL, 'ALMACEN', e.ubicacion, CASE m.tipo WHEN 'ENTRADA' THEN 'Entrada' WHEN 'CARGA_INICIAL' THEN 'Carga inicial'
                   WHEN 'SALIDA' THEN 'Salida a Farmacia' WHEN 'BAJA_CADUCIDAD' THEN 'Baja por caducidad' WHEN 'REUBICACION' THEN 'Reubicación'
                   WHEN 'AJUSTE' THEN 'Ajuste (' + LOWER(COALESCE(m.sentido, '')) + ')' WHEN 'CANJE' THEN 'Canje (' + LOWER(COALESCE(m.sentido, '')) + ')'
                   ELSE m.tipo + COALESCE(' (' + LOWER(m.sentido) + ')', '') END,
                   m.usuario_id, l.medicamento_clave, l.numero_lote, m.cantidad_cajas, 'cajas', m.motivo, m.institucion_externa,
                   CASE WHEN m.solicitud_id IS NOT NULL THEN 'Solicitud ' + CAST(m.solicitud_id AS VARCHAR(20)) END
            FROM movimiento m JOIN existencia e ON e.id = m.existencia_id JOIN lote l ON l.id = e.lote_id WHERE m.fecha >= ? AND m.fecha < ?""",
            """
            SELECT s.fecha_cierre, NULL, 'ALMACEN', NULL, CASE s.estatus WHEN 'CANCELADA' THEN 'Solicitud cancelada' WHEN 'RECHAZADA' THEN 'Solicitud rechazada'
                   ELSE 'Solicitud cerrada' END, s.cerrada_por, s.medicamento_clave, NULL, s.cantidad_atendida, 'cajas', s.motivo_cierre,
                   'Pidió ' + CAST(s.cantidad_solicitada AS VARCHAR(10)) + ' cajas', 'Solicitud ' + CAST(s.id AS VARCHAR(20))
            FROM solicitud s WHERE s.cerrada_por IS NOT NULL AND s.fecha_cierre >= ? AND s.fecha_cierre < ?""",
            """
            SELECT f.fecha, NULL, 'ALMACEN', NULL, 'Faltante al despachar', f.usuario_id, s.medicamento_clave, NULL, f.cajas, 'cajas', f.motivo, NULL,
                   'Solicitud ' + CAST(s.id AS VARCHAR(20))
            FROM solicitud_faltante f JOIN solicitud s ON s.id = f.solicitud_id WHERE f.fecha >= ? AND f.fecha < ?""",
            """
            SELECT p.fecha_cancelacion, NULL, 'ALMACEN', NULL, 'Pedido cancelado', p.usuario_cancelacion_id, NULL, NULL, NULL, NULL, p.motivo_cancelacion,
                   p.proveedor, p.numero_pedido
            FROM pedido p WHERE p.usuario_cancelacion_id IS NOT NULL AND p.fecha_cancelacion >= ? AND p.fecha_cancelacion < ?""",
            """
            SELECT b.fecha, NULL, 'ALMACEN', NULL, 'Baja definitiva (recolección)', b.usuario_id, l.medicamento_clave, l.numero_lote, bl.cajas, 'cajas',
                   b.observaciones, N'Recogió ' + b.empresa + N' el ' + %s, b.folio_acta
            FROM almacen_baja_definitiva b JOIN almacen_baja_definitiva_lote bl ON bl.baja_id = b.id JOIN lote l ON l.id = bl.lote_id
            WHERE b.fecha >= ? AND b.fecha < ?""".formatted(DIA.formatted("b.fecha_recoleccion")),
            """
            SELECT c.creada_en, NULL, 'ALMACEN', NULL, 'Cita con proveedor', c.usuario_id, NULL, NULL, NULL, NULL, c.notas,
                   N'Para el ' + CONVERT(VARCHAR(10), c.fecha_hora, 103) + ' ' + CONVERT(VARCHAR(5), c.fecha_hora, 108) + ' · ' + c.estado,
                   p.numero_pedido
            FROM cita_proveedor c JOIN pedido p ON p.id = c.pedido_id WHERE c.creada_en >= ? AND c.creada_en < ?""",
            """
            SELECT x.fecha_registro, NULL, 'ALMACEN', x.institucion, CASE WHEN x.tipo = 'PRESTAMO' THEN N'Préstamo' ELSE N'Transferencia' END
                   + CASE WHEN x.sentido = 'SALIDA' THEN ' a otra institución' ELSE ' de otra institución' END,
                   x.usuario_id, x.medicamento_clave, NULL, x.cajas, 'cajas', x.observaciones,
                   CASE WHEN x.fecha_limite IS NOT NULL THEN N'Límite ' + CONVERT(VARCHAR(10), x.fecha_limite, 103) ELSE '' END + ' · ' + x.estatus,
                   'Expediente ' + CAST(x.id AS VARCHAR(20))
            FROM expediente_externo x WHERE x.fecha_registro >= ? AND x.fecha_registro < ?""",
            """
            SELECT x.fecha, NULL, 'ALMACEN', NULL, 'Solicitud de pedido', x.usuario_id, NULL, NULL, NULL, NULL, x.observaciones, NULL,
                   'Solicitud de pedido ' + CAST(x.id AS VARCHAR(20))
            FROM solicitud_pedido x WHERE x.fecha >= ? AND x.fecha < ?""",
    };

    public record Movimiento(LocalDateTime fecha, LocalDateTime registrado, String area, String donde, String tipo, Long usuarioId, String usuario,
                             String clave, String lote, Integer cantidad, String unidad, String motivo, String detalle, String folio) {
    }

    public record Resultado(List<Movimiento> movimientos, boolean recortado) {
    }

    public record Persona(long id, String nombre, String area) {
    }

    private final JdbcTemplate jdbc;

    public ServicioBitacora(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Resultado movimientos(LocalDate desde, LocalDate hasta, Long usuario, String area, String tipo, String clave, String lote) {
        ServicioAuditoria.validarPeriodo(desde, hasta);
        List<Object> p = new ArrayList<>();
        StringBuilder union = new StringBuilder();
        Date d = Date.valueOf(desde), h = Date.valueOf(hasta.plusDays(1));
        for (String parte : PARTES) {
            if (!union.isEmpty()) union.append("\nUNION ALL\n");
            union.append(parte);
            p.add(d);
            p.add(h);
        }
        StringBuilder filtros = new StringBuilder();
        if (usuario != null) {
            filtros.append(" AND x.usuario_id = ?");
            p.add(usuario);
        }
        filtros.append(ServicioAuditoria.filtro("x.area", area, p)).append(ServicioAuditoria.filtro("x.tipo", tipo, p))
                .append(ServicioAuditoria.filtro("x.clave", clave, p)).append(ServicioAuditoria.filtro("x.lote", lote, p));
        List<Movimiento> lista = jdbc.query("SELECT TOP " + (MAXIMO + 1) + " x.*, u.nombre_completo FROM (" + union
                        + ") x (fecha, registrado, area, donde, tipo, usuario_id, clave, lote, cantidad, unidad, motivo, detalle, folio)"
                        + " LEFT JOIN usuario u ON u.id = x.usuario_id WHERE x.fecha IS NOT NULL" + filtros + " ORDER BY x.fecha DESC",
                (rs, n) -> new Movimiento(fecha(rs, 1), fecha(rs, 2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getObject(6) == null ? null : rs.getLong(6), rs.getString(14), rs.getString(7), rs.getString(8),
                        rs.getObject(9) == null ? null : rs.getInt(9), rs.getString(10), rs.getString(11), rs.getString(12), rs.getString(13)),
                p.toArray());
        boolean recortado = lista.size() > MAXIMO;
        return new Resultado(recortado ? lista.subList(0, MAXIMO) : lista, recortado);
    }

    /** Para el filtro: quienes trabajan en Farmacia o Almacén (incluido el usuario "sistema" de lo automático). */
    public List<Persona> personas() {
        return jdbc.query("""
                SELECT u.id, u.nombre_completo, r.nombre FROM usuario u JOIN rol r ON r.id = u.rol_id
                WHERE r.nombre IN ('FARMACIA', 'ALMACEN') OR u.nombre_usuario = 'sistema' ORDER BY r.nombre, u.nombre_completo""",
                (rs, n) -> new Persona(rs.getLong(1), rs.getString(2), rs.getString(3)));
    }

    public record Ficha(long id, String nombre, String usuario, String rol, String puesto, String turno, boolean activo,
                        LocalDateTime ultimoAcceso, LocalDateTime alta, int clavesACargo, long surtidos, long piezasSurtidas,
                        long devolucionesHechas, Map<String, Long> bajas, long entradasDirectas, long cambiosFecha, long conteos,
                        long conteosConDiferencia) {
    }

    /** Ficha de una persona para auditoría: quién es y cuánto hizo de cada cosa en el periodo (el detalle sale de la bitácora). */
    public Ficha ficha(long usuarioId, LocalDate desde, LocalDate hasta) {
        ServicioAuditoria.validarPeriodo(desde, hasta);
        var u = jdbc.queryForList("""
                SELECT u.id, u.nombre_completo, u.nombre_usuario, r.nombre AS rol, u.puesto, u.turno, u.activo, u.ultimo_acceso, u.fecha_creacion,
                       (SELECT COUNT(*) FROM clave_responsable c WHERE c.usuario_id = u.id) AS claves
                FROM usuario u JOIN rol r ON r.id = u.rol_id WHERE u.id = ?""", usuarioId);
        if (u.isEmpty()) throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND, "No existe esa persona");
        Map<String, Object> x = u.get(0);
        java.sql.Date d = java.sql.Date.valueOf(desde), h = java.sql.Date.valueOf(hasta.plusDays(1));
        Map<String, Object> n = jdbc.queryForMap("""
                SELECT (SELECT COUNT(*) FROM farmacia_entrega e WHERE e.usuario_id = ? AND e.fecha >= ? AND e.fecha < ?) AS surtidos,
                       (SELECT COALESCE(SUM(p.piezas - p.piezas_devueltas), 0) FROM farmacia_entrega_partida p JOIN farmacia_entrega e ON e.id = p.entrega_id
                        WHERE e.usuario_id = ? AND e.fecha >= ? AND e.fecha < ?) AS piezas,
                       (SELECT COUNT(*) FROM farmacia_devolucion v WHERE v.usuario_id = ? AND v.fecha >= ? AND v.fecha < ?) AS devoluciones,
                       (SELECT COUNT(*) FROM farmacia_movimiento m WHERE m.usuario_id = ? AND m.tipo = 'ENTRADA_DIRECTA' AND m.fecha >= ? AND m.fecha < ?) AS entradas,
                       (SELECT COUNT(*) FROM farmacia_cambio_fecha c WHERE c.usuario_id = ? AND c.fecha >= ? AND c.fecha < ?) AS cambios,
                       (SELECT COUNT(*) FROM conteo_responsable c WHERE c.usuario_id = ? AND c.registrado_en >= ? AND c.registrado_en < ?) AS conteos,
                       (SELECT COUNT(*) FROM conteo_responsable c WHERE c.usuario_id = ? AND c.cantidad <> c.sistema AND c.registrado_en >= ? AND c.registrado_en < ?) AS dif
                """, usuarioId, d, h, usuarioId, d, h, usuarioId, d, h, usuarioId, d, h, usuarioId, d, h, usuarioId, d, h, usuarioId, d, h);
        Map<String, Long> bajas = new java.util.LinkedHashMap<>();
        jdbc.query("""
                SELECT CASE b.motivo WHEN 'CADUCIDAD' THEN 'Caducidad' WHEN 'DANO' THEN 'Daño' WHEN 'EXTRAVIO' THEN 'Extravío'
                       WHEN 'STOCK_AREA' THEN 'Stock de un área' ELSE b.motivo END, COUNT(*)
                FROM farmacia_baja b WHERE b.usuario_id = ? AND b.fecha >= ? AND b.fecha < ? GROUP BY b.motivo ORDER BY 2 DESC""",
                rs -> { bajas.put(rs.getString(1), rs.getLong(2)); }, usuarioId, d, h);
        java.util.function.Function<String, LocalDateTime> fh = k -> x.get(k) == null ? null : ((java.sql.Timestamp) x.get(k)).toLocalDateTime();
        java.util.function.Function<String, Long> num = k -> ((Number) n.get(k)).longValue();
        return new Ficha(((Number) x.get("id")).longValue(), (String) x.get("nombre_completo"), (String) x.get("nombre_usuario"), (String) x.get("rol"),
                (String) x.get("puesto"), (String) x.get("turno"), Boolean.TRUE.equals(x.get("activo")), fh.apply("ultimo_acceso"), fh.apply("fecha_creacion"),
                ((Number) x.get("claves")).intValue(), num.apply("surtidos"), num.apply("piezas"), num.apply("devoluciones"), bajas,
                num.apply("entradas"), num.apply("cambios"), num.apply("conteos"), num.apply("dif"));
    }

    public record Consulta(LocalDateTime fecha, String usuario, String area, String que, String valor) {
    }

    /** Quién consultó qué: trazabilidad (por lote, clave o paciente), carritos de Hospitalización y solicitudes de quimio. */
    public List<Consulta> consultas(LocalDate desde, LocalDate hasta, Long usuario) {
        ServicioAuditoria.validarPeriodo(desde, hasta);
        Date d = Date.valueOf(desde), h = Date.valueOf(hasta.plusDays(1));
        List<Object> p = new ArrayList<>(List.of(d, h, d, h, d, h));
        String filtro = "";
        if (usuario != null) {
            filtro = " AND x.usuario_id = ?";
            p.add(usuario);
        }
        return jdbc.query("SELECT TOP " + MAXIMO + """
                 x.fecha, u.nombre_completo, x.area, x.que, x.valor FROM (
                    SELECT c.fecha, c.usuario_id, 'Farmacia' AS area, 'Trazabilidad por ' + LOWER(c.modo) AS que, c.valor
                    FROM farmacia_consulta_trazabilidad c WHERE c.fecha >= ? AND c.fecha < ?
                    UNION ALL
                    SELECT c.fecha, c.usuario_id, N'Hospitalización', 'Abrió el carrito o la cama', c.espacio FROM hosp_consulta c WHERE c.fecha >= ? AND c.fecha < ?
                    UNION ALL
                    SELECT c.fecha, c.usuario_id, 'Quimioterapia', 'Abrió la solicitud de quimio', CAST(c.folio AS NVARCHAR(50))
                    FROM quimio_consulta c WHERE c.fecha >= ? AND c.fecha < ?
                ) x LEFT JOIN usuario u ON u.id = x.usuario_id WHERE 1 = 1""" + filtro + " ORDER BY x.fecha DESC",
                (rs, n) -> new Consulta(fecha(rs, 1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5)), p.toArray());
    }

    public record CambioUsuario(LocalDateTime fecha, String realizadoPor, String usuario, String accion, String detalle) {
    }

    /** Altas, bajas, permisos, puestos, contraseñas y claves a cargo: lo que guardó la bitácora de usuarios. */
    public List<CambioUsuario> usuarios(LocalDate desde, LocalDate hasta) {
        ServicioAuditoria.validarPeriodo(desde, hasta);
        return jdbc.query("""
                SELECT TOP 20000 b.fecha, COALESCE(q.nombre_completo, b.realizado_por), u.nombre_completo, b.accion, b.detalle
                FROM bitacora_usuario b LEFT JOIN usuario u ON u.id = b.usuario_id LEFT JOIN usuario q ON q.nombre_usuario = b.realizado_por
                WHERE b.fecha >= ? AND b.fecha < ? ORDER BY b.fecha DESC""",
                (rs, n) -> new CambioUsuario(fecha(rs, 1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5)),
                Date.valueOf(desde), Date.valueOf(hasta.plusDays(1)));
    }

    public record Responsable(String clave, String descripcion, long piezas, String responsable, LocalDateTime desde, String asignadoPor) {
    }

    /** Cada clave con existencia en Farmacia y quién responde por ella hoy (null = nadie). */
    public List<Responsable> responsables() {
        return jdbc.query("""
                SELECT m.clave, m.nombre_generico, x.piezas, u.nombre_completo, r.asignado_en, COALESCE(q.nombre_completo, r.asignado_por)
                FROM (SELECT medicamento_clave, SUM(piezas) AS piezas FROM farmacia_lote WHERE piezas > 0 GROUP BY medicamento_clave) x
                JOIN medicamento m ON m.clave = x.medicamento_clave
                LEFT JOIN clave_responsable r ON r.medicamento_clave = m.clave LEFT JOIN usuario u ON u.id = r.usuario_id
                LEFT JOIN usuario q ON q.nombre_usuario = r.asignado_por
                ORDER BY CASE WHEN r.usuario_id IS NULL THEN 0 ELSE 1 END, m.clave""",
                (rs, n) -> new Responsable(rs.getString(1), rs.getString(2), rs.getLong(3), rs.getString(4), fecha(rs, 5), rs.getString(6)));
    }

    public record PeriodoResponsable(String responsable, LocalDateTime desde, String asignadoPor, String motivo, LocalDateTime hasta,
                                     String quitadoPor, String motivoQuitado) {
    }

    /** Quién fue responsable de la clave y desde/hasta cuándo (el más reciente primero). */
    public List<PeriodoResponsable> historialResponsable(String clave) {
        return jdbc.query("""
                SELECT u.nombre_completo, h.desde, COALESCE(a.nombre_completo, h.asignado_por), h.motivo, h.hasta,
                       COALESCE(q.nombre_completo, h.quitado_por), h.motivo_quitado
                FROM clave_responsable_historial h JOIN usuario u ON u.id = h.usuario_id
                LEFT JOIN usuario a ON a.nombre_usuario = h.asignado_por LEFT JOIN usuario q ON q.nombre_usuario = h.quitado_por
                WHERE h.medicamento_clave = ? ORDER BY h.desde DESC""",
                (rs, n) -> new PeriodoResponsable(rs.getString(1), fecha(rs, 2), rs.getString(3), rs.getString(4), fecha(rs, 5), rs.getString(6),
                        rs.getString(7)), clave);
    }

    private static LocalDateTime fecha(ResultSet rs, int i) throws SQLException {
        Timestamp t = rs.getTimestamp(i);
        return t == null ? null : t.toLocalDateTime();
    }
}
