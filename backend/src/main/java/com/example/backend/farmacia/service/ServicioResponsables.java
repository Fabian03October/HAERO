package com.example.backend.farmacia.service;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Químico responsable de cada clave (HU59): la jefa de área (o el jefe general) se las asigna; recibe los avisos de
 * caducidad de sus claves y luego los de documentos pendientes y el conteo opcional (HU60, HU61).
 */
@Service
public class ServicioResponsables {

    static final Set<String> PUEDEN_ASIGNAR = Set.of("JEFA_AREA", "JEFE_GENERAL");

    public record Asignacion(String clave, String medicamento, long usuarioId, String quimico, String asignadoPor, LocalDateTime asignadoEn) {
    }

    public record ClaveSinResponsable(String clave, String medicamento, int piezas) {
    }

    public record Quimico(long id, String nombre) {
    }

    /** restante = cuánto le queda ("2 meses y 5 días"). */
    public record LotePorCaducar(String clave, String medicamento, String lote, LocalDate caducidad, int piezas, String restante) {
    }

    /** HU60: un lote de mis claves con lo contado hoy (null = aún no). Conteo a ciegas: lo que dice el sistema no se le manda al químico. */
    public record LoteAContar(long loteId, String clave, String medicamento, String lote, LocalDate caducidad, String estante,
                              String folioEstante, @com.fasterxml.jackson.annotation.JsonIgnore int sistema, Integer conteo1, Integer conteo2, Integer conteo3) {
    }

    /** HU60: un conteo registrado, para la jefa de área y Supervisión. */
    public record ConteoRegistrado(LocalDate dia, String quimico, String clave, String lote, String estante, int numero,
                                   int cantidad, int sistema, LocalDateTime registradoEn) {
    }

    private final JdbcTemplate haero;
    private final ServicioFolioEstante folios;

    public ServicioResponsables(JdbcTemplate haero, ServicioFolioEstante folios) {
        this.haero = haero;
        this.folios = folios;
    }

    /** Lotes con existencia de las claves a cargo del químico, en orden de estante, con sus conteos de hoy. */
    public List<LoteAContar> miConteo(String nombreUsuario) {
        Map<String, String> folio = folios.folios(ServicioConteoInicial.FARMACIA);
        List<LoteAContar> lista = haero.query("""
                SELECT l.id, l.medicamento_clave, m.nombre_generico, l.numero_lote, l.caducidad, l.ubicacion, l.piezas,
                       (SELECT cantidad FROM conteo_responsable c WHERE c.farmacia_lote_id = l.id AND c.usuario_id = u.id AND c.dia = :hoy AND c.numero = 1),
                       (SELECT cantidad FROM conteo_responsable c WHERE c.farmacia_lote_id = l.id AND c.usuario_id = u.id AND c.dia = :hoy AND c.numero = 2),
                       (SELECT cantidad FROM conteo_responsable c WHERE c.farmacia_lote_id = l.id AND c.usuario_id = u.id AND c.dia = :hoy AND c.numero = 3)
                FROM farmacia_lote l JOIN medicamento m ON m.clave = l.medicamento_clave
                JOIN clave_responsable r ON r.medicamento_clave = l.medicamento_clave JOIN usuario u ON u.id = r.usuario_id
                WHERE u.nombre_usuario = ? AND l.piezas > 0""".replace(":hoy", "'" + LocalDate.now() + "'"),
                (rs, i) -> new LoteAContar(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getDate(5).toLocalDate(),
                        rs.getString(6), rs.getString(6) == null ? null : folio.get(rs.getString(6).trim()), rs.getInt(7),
                        (Integer) rs.getObject(8), (Integer) rs.getObject(9), (Integer) rs.getObject(10)), nombreUsuario);
        return lista.stream().sorted(java.util.Comparator
                .comparing((LoteAContar l) -> l.estante() == null ? "\uffff" : l.estante().trim(), ServicioFolioEstante.ORDEN_ESTANTE)
                .thenComparing(LoteAContar::clave).thenComparing(LoteAContar::lote)).toList();
    }

    /** Guarda (o corrige el mismo día) el conteo 1, 2 o 3 de un lote de sus claves. No mueve la existencia. */
    @Transactional
    public LoteAContar contar(String nombreUsuario, long loteId, int numero, int cantidad) {
        if (numero < 1 || numero > 3) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El conteo es el 1, el 2 o el 3");
        if (cantidad < 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La cantidad no puede ser negativa");
        LoteAContar lote = miConteo(nombreUsuario).stream().filter(l -> l.loteId() == loteId).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ese lote no es de tus claves"));
        long usuarioId = haero.queryForObject("SELECT id FROM usuario WHERE nombre_usuario = ?", Long.class, nombreUsuario);
        Timestamp ahora = Timestamp.valueOf(LocalDateTime.now());
        int cambiados = haero.update("""
                UPDATE conteo_responsable SET cantidad = ?, sistema = ?, registrado_en = ?
                WHERE farmacia_lote_id = ? AND usuario_id = ? AND dia = ? AND numero = ?""",
                cantidad, lote.sistema(), ahora, loteId, usuarioId, java.sql.Date.valueOf(LocalDate.now()), numero);
        if (cambiados == 0) {
            haero.update("""
                    INSERT INTO conteo_responsable (farmacia_lote_id, usuario_id, dia, numero, cantidad, sistema, registrado_en)
                    VALUES (?, ?, ?, ?, ?, ?, ?)""", loteId, usuarioId, java.sql.Date.valueOf(LocalDate.now()), numero, cantidad, lote.sistema(), ahora);
        }
        return miConteo(nombreUsuario).stream().filter(l -> l.loteId() == loteId).findFirst().orElseThrow();
    }

    /** Lo último que contestó hoy a "¿Quieres contar tus claves?": DESPUES o HOY_NO; null si no ha contestado. */
    public String respuestaDeHoy(String nombreUsuario) {
        return haero.queryForList("""
                SELECT TOP 1 r.respuesta FROM conteo_responsable_respuesta r JOIN usuario u ON u.id = r.usuario_id
                WHERE u.nombre_usuario = ? AND r.dia = ? ORDER BY r.id DESC""", String.class, nombreUsuario, java.sql.Date.valueOf(LocalDate.now()))
                .stream().findFirst().orElse(null);
    }

    /** Guarda "Después" u "Hoy no" (el motivo es opcional) de un químico con claves a su cargo. */
    public void responder(String nombreUsuario, String respuesta, String motivo) {
        if (!"DESPUES".equals(respuesta) && !"HOY_NO".equals(respuesta)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La respuesta es Después u Hoy no");
        }
        String texto = motivo == null || motivo.isBlank() ? null : motivo.trim();
        if (texto != null && texto.length() > 200) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El motivo no puede pasar de 200 caracteres");
        int guardadas = haero.update("""
                INSERT INTO conteo_responsable_respuesta (usuario_id, dia, respuesta, motivo, registrado_en)
                SELECT u.id, ?, ?, ?, ? FROM usuario u WHERE u.nombre_usuario = ? AND EXISTS (SELECT 1 FROM clave_responsable c WHERE c.usuario_id = u.id)""",
                java.sql.Date.valueOf(LocalDate.now()), respuesta, texto, Timestamp.valueOf(LocalDateTime.now()), nombreUsuario);
        if (guardadas == 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No tienes claves a tu cargo");
    }

    /** Un día de un químico: cuántos lotes contó y, si no contó, qué contestó y por qué. */
    public record ConteoDelDia(LocalDate dia, String quimico, int lotesContados, String respuesta, String motivo, LocalDateTime contestadoEn) {
    }

    /**
     * Quién contó y quién no, por día. Sale cada químico que contó o contestó, y los que surtieron ese día con claves a su
     * cargo sin contar ni contestar (los que no surtieron no se listan: pudo ser su descanso).
     */
    public List<ConteoDelDia> conteoPorDia(LocalDate desde, LocalDate hasta) {
        java.sql.Date d = java.sql.Date.valueOf(desde), h = java.sql.Date.valueOf(hasta);
        return haero.query("""
                SELECT x.dia, u.nombre_completo,
                       (SELECT COUNT(DISTINCT c.farmacia_lote_id) FROM conteo_responsable c WHERE c.usuario_id = x.usuario_id AND c.dia = x.dia),
                       z.respuesta, z.motivo, z.registrado_en
                FROM (SELECT dia, usuario_id FROM conteo_responsable WHERE dia BETWEEN ? AND ?
                      UNION SELECT dia, usuario_id FROM conteo_responsable_respuesta WHERE dia BETWEEN ? AND ?
                      UNION SELECT CAST(e.fecha AS DATE), e.usuario_id FROM farmacia_entrega e
                            WHERE e.fecha >= ? AND e.fecha < DATEADD(DAY, 1, CAST(? AS DATETIME2))
                              AND EXISTS (SELECT 1 FROM clave_responsable_historial k WHERE k.usuario_id = e.usuario_id
                                          AND CAST(k.desde AS DATE) <= CAST(e.fecha AS DATE) AND (k.hasta IS NULL OR k.hasta > e.fecha))) x
                JOIN usuario u ON u.id = x.usuario_id
                OUTER APPLY (SELECT TOP 1 r.respuesta, r.motivo, r.registrado_en FROM conteo_responsable_respuesta r
                             WHERE r.usuario_id = x.usuario_id AND r.dia = x.dia ORDER BY r.id DESC) z
                ORDER BY x.dia DESC, u.nombre_completo""",
                (rs, i) -> new ConteoDelDia(rs.getDate(1).toLocalDate(), rs.getString(2), rs.getInt(3), rs.getString(4), rs.getString(5),
                        rs.getTimestamp(6) == null ? null : rs.getTimestamp(6).toLocalDateTime()), d, h, d, h, d, h);
    }

    public List<ConteoRegistrado> conteos(LocalDate desde, LocalDate hasta) {
        return haero.query("""
                SELECT c.dia, u.nombre_completo, l.medicamento_clave, l.numero_lote, l.ubicacion, c.numero, c.cantidad, c.sistema, c.registrado_en
                FROM conteo_responsable c JOIN farmacia_lote l ON l.id = c.farmacia_lote_id JOIN usuario u ON u.id = c.usuario_id
                WHERE c.dia BETWEEN ? AND ? ORDER BY c.dia DESC, u.nombre_completo, l.medicamento_clave, l.numero_lote, c.numero""",
                (rs, i) -> new ConteoRegistrado(rs.getDate(1).toLocalDate(), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getInt(6), rs.getInt(7), rs.getInt(8), rs.getTimestamp(9).toLocalDateTime()),
                java.sql.Date.valueOf(desde), java.sql.Date.valueOf(hasta));
    }

    public List<Asignacion> asignaciones() {
        return haero.query("""
                SELECT r.medicamento_clave, m.nombre_generico, r.usuario_id, u.nombre_completo, r.asignado_por, r.asignado_en
                FROM clave_responsable r JOIN medicamento m ON m.clave = r.medicamento_clave JOIN usuario u ON u.id = r.usuario_id
                ORDER BY u.nombre_completo, r.medicamento_clave""",
                (rs, i) -> new Asignacion(rs.getString(1), rs.getString(2), rs.getLong(3), rs.getString(4), rs.getString(5),
                        rs.getTimestamp(6).toLocalDateTime()));
    }

    /** Claves que hay en Farmacia y nadie tiene a su cargo. */
    public List<ClaveSinResponsable> sinResponsable() {
        return haero.query("""
                SELECT l.medicamento_clave, MAX(m.nombre_generico), SUM(l.piezas)
                FROM farmacia_lote l JOIN medicamento m ON m.clave = l.medicamento_clave
                WHERE l.piezas > 0 AND NOT EXISTS (SELECT 1 FROM clave_responsable r WHERE r.medicamento_clave = l.medicamento_clave)
                GROUP BY l.medicamento_clave ORDER BY l.medicamento_clave""",
                (rs, i) -> new ClaveSinResponsable(rs.getString(1), rs.getString(2), rs.getInt(3)));
    }

    public List<Quimico> quimicos() {
        return haero.query("""
                SELECT u.id, u.nombre_completo FROM usuario u JOIN rol r ON r.id = u.rol_id
                WHERE r.nombre = 'FARMACIA' AND u.activo = 1 AND u.nombre_usuario <> 'sistema' ORDER BY u.nombre_completo""",
                (rs, i) -> new Quimico(rs.getLong(1), rs.getString(2)));
    }

    /**
     * Deja las claves a cargo del químico (o sin responsable si usuarioId es null). Solo la jefa de área o el jefe
     * general. Cada químico afectado recibe en la bitácora qué claves ganó o perdió, quién y el motivo.
     */
    @Transactional
    public int asignar(Long usuarioId, List<String> claves, String quien, String motivo) {
        String puesto = haero.queryForList("SELECT puesto FROM usuario WHERE nombre_usuario = ?", String.class, quien).stream().findFirst().orElse("");
        if (!PUEDEN_ASIGNAR.contains(puesto)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Solo la jefa de área o el jefe general asignan responsables");
        }
        LinkedHashSet<String> lista = new LinkedHashSet<>();
        for (String c : claves == null ? List.<String>of() : claves) if (c != null && !c.isBlank()) lista.add(c.trim());
        if (lista.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indica al menos una clave");
        List<String> noExisten = lista.stream().filter(c -> haero.queryForObject("SELECT COUNT(*) FROM medicamento WHERE clave = ?", Integer.class, c) == 0).toList();
        if (!noExisten.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Claves que no existen: " + String.join(", ", noExisten));
        if (usuarioId != null && quimicos().stream().noneMatch(q -> q.id() == usuarioId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El responsable debe ser un químico activo de Farmacia");
        }
        LocalDateTime ahora = LocalDateTime.now();
        Map<Long, List<String>> ganan = new TreeMap<>(), pierden = new TreeMap<>();
        int cambiadas = 0;
        for (String clave : lista) {
            Long antes = haero.queryForList("SELECT usuario_id FROM clave_responsable WHERE medicamento_clave = ?", Long.class, clave).stream().findFirst().orElse(null);
            if (java.util.Objects.equals(antes, usuarioId)) continue;
            haero.update("DELETE FROM clave_responsable WHERE medicamento_clave = ?", clave);
            // Historial para Auditoría: se cierra el periodo del anterior y se abre el del nuevo.
            String motivoTexto = motivo == null || motivo.isBlank() ? null : motivo.trim();
            haero.update("UPDATE clave_responsable_historial SET hasta = ?, quitado_por = ?, motivo_quitado = ? WHERE medicamento_clave = ? AND hasta IS NULL",
                    Timestamp.valueOf(ahora), quien, motivoTexto, clave);
            if (usuarioId != null) {
                haero.update("INSERT INTO clave_responsable (medicamento_clave, usuario_id, asignado_por, asignado_en) VALUES (?, ?, ?, ?)",
                        clave, usuarioId, quien, Timestamp.valueOf(ahora));
                haero.update("INSERT INTO clave_responsable_historial (medicamento_clave, usuario_id, desde, asignado_por, motivo) VALUES (?, ?, ?, ?, ?)",
                        clave, usuarioId, Timestamp.valueOf(ahora), quien, motivoTexto);
                ganan.computeIfAbsent(usuarioId, k -> new ArrayList<>()).add(clave);
            }
            if (antes != null) pierden.computeIfAbsent(antes, k -> new ArrayList<>()).add(clave);
            cambiadas++;
        }
        String porque = motivo == null || motivo.isBlank() ? "" : " · Motivo: " + motivo.trim();
        ganan.forEach((u, c) -> bitacora(u, quien, ahora, "Claves a su cargo: + " + String.join(", ", c) + porque));
        pierden.forEach((u, c) -> bitacora(u, quien, ahora, "Claves a su cargo: − " + String.join(", ", c) + porque));
        return cambiadas;
    }

    /** "2 meses y 5 días", "1 mes", "12 días"; "solo hoy" en su último día; "ya caducó" después. */
    public static String tiempoRestante(LocalDate hoy, LocalDate caducidad) {
        if (caducidad.isBefore(hoy)) return "ya caducó";
        if (caducidad.equals(hoy)) return "solo hoy";
        java.time.Period p = hoy.until(caducidad);
        long meses = p.toTotalMonths();
        String m = meses == 0 ? "" : meses + (meses == 1 ? " mes" : " meses");
        String d = p.getDays() == 0 ? "" : p.getDays() + (p.getDays() == 1 ? " día" : " días");
        return m.isEmpty() ? d : d.isEmpty() ? m : m + " y " + d;
    }

    /** Lotes por caducar (9 meses o menos) de las claves a cargo del químico. */
    public List<LotePorCaducar> misPorCaducar(String nombreUsuario) {
        return haero.query("""
                SELECT l.medicamento_clave, m.nombre_generico, l.numero_lote, l.caducidad, l.piezas
                FROM farmacia_lote l JOIN medicamento m ON m.clave = l.medicamento_clave
                JOIN clave_responsable r ON r.medicamento_clave = l.medicamento_clave JOIN usuario u ON u.id = r.usuario_id
                WHERE u.nombre_usuario = ? AND l.piezas > 0 AND l.caducidad <= ? ORDER BY l.caducidad""",
                (rs, i) -> new LotePorCaducar(rs.getString(1), rs.getString(2), rs.getString(3), rs.getDate(4).toLocalDate(), rs.getInt(5),
                        tiempoRestante(LocalDate.now(), rs.getDate(4).toLocalDate())),
                nombreUsuario, java.sql.Date.valueOf(LocalDate.now().plusMonths(ServicioInventarioFarmacia.MESES_POR_CADUCAR)));
    }

    private void bitacora(long usuarioId, String quien, LocalDateTime cuando, String detalle) {
        haero.update("INSERT INTO bitacora_usuario (fecha, realizado_por, usuario_id, accion, detalle) VALUES (?, ?, ?, 'CLAVES', ?)",
                Timestamp.valueOf(cuando), quien, usuarioId, detalle.length() <= 400 ? detalle : detalle.substring(0, 397) + "…");
    }
}
