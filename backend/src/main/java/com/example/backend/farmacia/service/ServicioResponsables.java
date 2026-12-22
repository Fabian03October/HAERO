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

    public record LotePorCaducar(String clave, String medicamento, String lote, LocalDate caducidad, int piezas) {
    }

    private final JdbcTemplate haero;

    public ServicioResponsables(JdbcTemplate haero) {
        this.haero = haero;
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
            if (usuarioId != null) {
                haero.update("INSERT INTO clave_responsable (medicamento_clave, usuario_id, asignado_por, asignado_en) VALUES (?, ?, ?, ?)",
                        clave, usuarioId, quien, Timestamp.valueOf(ahora));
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

    /** Lotes por caducar (9 meses o menos) de las claves a cargo del químico. */
    public List<LotePorCaducar> misPorCaducar(String nombreUsuario) {
        return haero.query("""
                SELECT l.medicamento_clave, m.nombre_generico, l.numero_lote, l.caducidad, l.piezas
                FROM farmacia_lote l JOIN medicamento m ON m.clave = l.medicamento_clave
                JOIN clave_responsable r ON r.medicamento_clave = l.medicamento_clave JOIN usuario u ON u.id = r.usuario_id
                WHERE u.nombre_usuario = ? AND l.piezas > 0 AND l.caducidad <= ? ORDER BY l.caducidad""",
                (rs, i) -> new LotePorCaducar(rs.getString(1), rs.getString(2), rs.getString(3), rs.getDate(4).toLocalDate(), rs.getInt(5)),
                nombreUsuario, java.sql.Date.valueOf(LocalDate.now().plusMonths(ServicioInventarioFarmacia.MESES_POR_CADUCAR)));
    }

    private void bitacora(long usuarioId, String quien, LocalDateTime cuando, String detalle) {
        haero.update("INSERT INTO bitacora_usuario (fecha, realizado_por, usuario_id, accion, detalle) VALUES (?, ?, ?, 'CLAVES', ?)",
                Timestamp.valueOf(cuando), quien, usuarioId, detalle.length() <= 400 ? detalle : detalle.substring(0, 397) + "…");
    }
}
