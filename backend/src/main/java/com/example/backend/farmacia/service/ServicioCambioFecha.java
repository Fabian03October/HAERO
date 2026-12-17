package com.example.backend.farmacia.service;

import com.example.backend.usuarios.entity.Usuario;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * Cambiar la fecha de un surtido que se capturó con otra fecha (Ventanilla, Quimio u Hospitalización). Se conserva la hora;
 * se mueven también sus movimientos de inventario (ENTREGA) y, en Hospitalización, la hoja del paciente (mismo folio).
 * shortcut: la baja por volumen del área se queda en el día en que se terminó el carrito; si ya se capturó en Intelisis, se ajusta a mano.
 */
@Service
public class ServicioCambioFecha {

    private final JdbcTemplate haero;
    private final ServicioInventarioFarmacia inventario;
    private final FoliosAnuales folios;

    public ServicioCambioFecha(JdbcTemplate haero, ServicioInventarioFarmacia inventario, FoliosAnuales folios) {
        this.folios = folios;
        this.haero = haero;
        this.inventario = inventario;
    }

    @Transactional
    public int cambiar(List<Long> entregas, LocalDate dia, String motivo, String nombreUsuario) {
        String razon = ServicioInventarioFarmacia.texto(motivo);
        if (entregas == null || entregas.isEmpty()) throw malo("Elige el surtido");
        // El motivo es opcional: quién y cuándo siempre se guardan.
        if (razon == null) razon = "Sin motivo escrito";
        if (dia == null || dia.isAfter(LocalDate.now()) || dia.isBefore(LocalDate.now().withDayOfYear(1))) {
            throw malo("La fecha puede ser de hoy o de días anteriores desde el 1 de enero");
        }
        Usuario usuario = inventario.usuario(nombreUsuario);
        int cambiadas = 0;
        for (Long id : entregas) {
            Map<String, Object> e = haero.queryForList("SELECT e.fecha, r.folio FROM farmacia_entrega e JOIN farmacia_receta r ON r.id = e.receta_id WHERE e.id = ?", id)
                    .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No existe la entrega " + id));
            LocalDateTime antes = ((Timestamp) e.get("fecha")).toLocalDateTime();
            LocalDateTime nueva = dia.atTime(antes.toLocalTime());
            if (nueva.equals(antes)) continue;
            haero.update("INSERT INTO farmacia_cambio_fecha (entrega_id, fecha_antes, fecha_despues, motivo, usuario_id, fecha) VALUES (?, ?, ?, ?, ?, ?)",
                    id, Timestamp.valueOf(antes), Timestamp.valueOf(nueva), razon.length() > 300 ? razon.substring(0, 300) : razon,
                    usuario.getId(), Timestamp.valueOf(LocalDateTime.now()));
            haero.update("UPDATE farmacia_entrega SET fecha = ? WHERE id = ?", Timestamp.valueOf(nueva), id);
            haero.update("UPDATE farmacia_movimiento SET fecha = ? WHERE tipo = 'ENTREGA' AND referencia_id IN (SELECT id FROM farmacia_entrega_partida WHERE entrega_id = ?)",
                    Timestamp.valueOf(nueva), id);
            LocalDate antesHoja = haero.queryForList("SELECT h.dia FROM " + HOJA_DE_ENTREGA, java.sql.Date.class, id)
                    .stream().findFirst().map(java.sql.Date::toLocalDate).orElse(dia);
            // Hospitalización: la hoja de ese despacho pasa al día real, para que salga en los surtidos y el censo de ese día.
            haero.update("UPDATE h SET dia = ? FROM " + HOJA_DE_ENTREGA, java.sql.Date.valueOf(dia), id);
            reacomodarFolio(id, (String) e.get("folio"), antes.toLocalDate(), antesHoja, dia);
            cambiadas++;
        }
        return cambiadas;
    }

    // La hoja (h) del despacho de la entrega e.id = ?.
    private static final String HOJA_DE_ENTREGA = "farmacia_hoja_baja h JOIN farmacia_entrega e ON e.receta_id = h.receta_id AND "
            + ServicioHojasCarrito.ENTREGA_DE_HOJA + " WHERE e.id = ?";

    // Turno del folio: el que ya tenía; si no, el del usuario que surtió; sin turno, por la hora (como FoliosAnuales.turnoDe).
    private static final String TURNO_SQL = "COALESCE(x.folio_turno, LEFT(u.turno, 1), CASE WHEN DATEPART(HOUR, x.fecha) < 14 THEN 'M' ELSE 'V' END)";

    /**
     * El surtido toma el folio que le toca por su nueva fecha: los folios de su área y turno se vuelven a numerar en orden
     * desde el día más antiguo de los dos (el de antes o el nuevo). Hospitalización: el folio es el de la hoja del paciente.
     * shortcut: si la fecha de antes era del año pasado, ese año queda con un hueco; solo pasa en los primeros días de enero.
     */
    private void reacomodarFolio(long entregaId, String folioReceta, LocalDate antes, LocalDate antesHoja, LocalDate dia) {
        String area = ServicioHojasCarrito.areaDeReceta(folioReceta);
        if ("VENTANILLA".equals(area) || "QUIMIOTERAPIA".equals(area)) {
            String turno = haero.queryForObject("SELECT " + TURNO_SQL + " FROM farmacia_entrega x JOIN usuario u ON u.id = x.usuario_id WHERE x.id = ?",
                    String.class, entregaId);
            haero.update("UPDATE farmacia_entrega SET folio_turno = ?, folio_anio = ? WHERE id = ?", turno, dia.getYear(), entregaId);
            folios.reacomodar(area, turno, dia.getYear(), antes.isBefore(dia) ? antes : dia);
        } else if ("HOSPITALIZACION".equals(area)) {
            haero.queryForList("SELECT x.folio, " + TURNO_SQL + " AS turno FROM farmacia_hoja_baja x JOIN usuario u ON u.id = x.usuario_id "
                    + "WHERE x.folio IN (SELECT h.folio FROM " + HOJA_DE_ENTREGA + ")", entregaId).forEach(h -> {
                String turno = (String) h.get("turno");
                haero.update("UPDATE farmacia_hoja_baja SET folio_turno = ?, folio_anio = ? WHERE folio = ?", turno, dia.getYear(), h.get("folio"));
                folios.reacomodar("HOSPITALIZACION", turno, dia.getYear(), antesHoja.isBefore(dia) ? antesHoja : dia);
            });
        }
    }

    private static ResponseStatusException malo(String mensaje) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, mensaje);
    }
}
