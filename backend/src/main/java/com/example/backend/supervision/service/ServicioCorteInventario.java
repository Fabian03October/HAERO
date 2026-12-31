package com.example.backend.supervision.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Corte de año del inventario: lo que había el 31 de diciembre a las 8:00 p. m., con el costo de ese momento, guardado para
 * siempre. Lo que se movió a las 8:00 o después ya es del año siguiente. Se guarda solo; el botón es por si no se pudo.
 */
@Service
public class ServicioCorteInventario {

    private static final Logger log = LoggerFactory.getLogger(ServicioCorteInventario.class);
    static final int HORA = 20;
    /** Hasta cuándo lo intenta solo si a las 8 no había Intelisis o el servidor estaba apagado. */
    private static final int DIAS_DE_INTENTO = 3;

    private final JdbcTemplate jdbc;
    private final ServicioAuditoria auditoria;
    private final ObjectMapper json;

    public ServicioCorteInventario(JdbcTemplate jdbc, ServicioAuditoria auditoria, ObjectMapper json) {
        this.jdbc = jdbc;
        this.auditoria = auditoria;
        this.json = json;
    }

    /** guardadoPor null = lo guardó el sistema solo. */
    public record Corte(long id, LocalDateTime corte, LocalDateTime guardadoEn, String guardadoPor) {
    }

    public record Detalle(List<ServicioAuditoria.LoteInventario> lotes, List<ServicioAuditoria.Costo> costos) {
    }

    /** El último cierre de año que ya pasó. */
    static LocalDateTime ultimoCierre(LocalDateTime ahora) {
        LocalDateTime deEsteAnio = LocalDateTime.of(ahora.getYear(), 12, 31, HORA, 0);
        return ahora.isBefore(deEsteAnio) ? deEsteAnio.minusYears(1) : deEsteAnio;
    }

    @Scheduled(cron = "0 */5 * * * *")
    public void guardarSolo() {
        LocalDateTime ahora = LocalDateTime.now(), cierre = ultimoCierre(ahora);
        if (ahora.isAfter(cierre.plusDays(DIAS_DE_INTENTO)) || cortes().stream().anyMatch(c -> c.corte().equals(cierre))) return;
        try {
            guardar(cierre, null);
            log.info("Corte de inventario al {} guardado", cierre);
        } catch (RuntimeException e) {
            log.warn("No se pudo guardar el corte de inventario al {}; se intenta en 5 minutos: {}", cierre, e.getMessage());
        }
    }

    public Corte guardar(String usuario) {
        LocalDateTime ahora = LocalDateTime.now(), cierre = ultimoCierre(ahora);
        if (ahora.isAfter(cierre.plusMonths(1))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "El corte de año se guarda desde el 31 de diciembre a las 8:00 p. m. y durante enero.");
        }
        return guardar(cierre, usuario);
    }

    Corte guardar(LocalDateTime cierre, String usuario) {
        List<ServicioAuditoria.Costo> costos = auditoria.costos();
        if (costos.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Intelisis no respondió y sin costos no hay montos: no se guardó el corte. Intenta en unos minutos.");
        }
        LocalDateTime ahora = LocalDateTime.now();
        jdbc.update("INSERT INTO corte_inventario (corte, guardado_en, usuario_id, lotes, costos) VALUES (?, ?, (SELECT id FROM usuario WHERE nombre_usuario = ?), ?, ?)",
                Timestamp.valueOf(cierre), Timestamp.valueOf(ahora), usuario, json.writeValueAsString(auditoria.inventarioAntesDe(cierre)), json.writeValueAsString(costos));
        return cortes().get(0);
    }

    /** El más reciente primero. */
    public List<Corte> cortes() {
        return jdbc.query("""
                SELECT c.id, c.corte, c.guardado_en, u.nombre_completo FROM corte_inventario c LEFT JOIN usuario u ON u.id = c.usuario_id ORDER BY c.id DESC""",
                (rs, n) -> new Corte(rs.getLong(1), rs.getTimestamp(2).toLocalDateTime(), rs.getTimestamp(3).toLocalDateTime(), rs.getString(4)));
    }

    public Detalle detalle(long id) {
        return jdbc.query("SELECT lotes, costos FROM corte_inventario WHERE id = ?", (rs, n) -> new Detalle(
                        json.readValue(rs.getString(1), new TypeReference<List<ServicioAuditoria.LoteInventario>>() { }),
                        json.readValue(rs.getString(2), new TypeReference<List<ServicioAuditoria.Costo>>() { })), id)
                .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Ese corte no existe"));
    }
}
