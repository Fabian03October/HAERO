package com.example.backend.farmacia.service;

import com.example.backend.usuarios.entity.Usuario;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Acta de entrega de caducados y dañados de Farmacia a Almacén. Farmacia arma el acta con lo dado de baja que se
 * entrega físicamente (caducidad y daño; un extravío no se entrega) y Almacén la marca como recibida, con lo que
 * llegó de cada lote. Así Farmacia tiene el respaldo de qué entregó, cuándo y quién lo recibió.
 */
@Service
public class ServicioActasCaducos {

    static final List<String> MOTIVOS_QUE_SE_ENTREGAN = List.of("CADUCIDAD", "DANO");
    private static final int MAXIMO_PARTIDAS = 300;

    private final JdbcTemplate haero;
    private final ServicioInventarioFarmacia inventario;

    public ServicioActasCaducos(JdbcTemplate haero, ServicioInventarioFarmacia inventario) {
        this.haero = haero;
        this.inventario = inventario;
    }

    public record Pendiente(long bajaId, String clave, String medicamento, String lote, LocalDate caducidad, String ubicacion,
                            int piezas, String motivo, String detalle, LocalDateTime fecha) {
    }

    public record Partida(long id, long bajaId, String clave, String medicamento, String lote, LocalDate caducidad, String ubicacion,
                          String motivo, int piezasEnviadas, Integer piezasRecibidas, String motivoDiferencia) {
    }

    public record Acta(long id, String folio, LocalDateTime fecha, String entrego, String observaciones, String estatus,
                       String recibio, LocalDateTime fechaRecepcion, List<Partida> partidas,
                       String deshizo, LocalDateTime fechaDeshecha, String motivoDeshacer) {
    }

    public record CrearActaRequest(List<Long> bajaIds, String observaciones) {
    }

    public record RecibirPartida(Long partidaId, Integer piezasRecibidas, String motivo) {
    }

    public record RecibirActaRequest(List<RecibirPartida> partidas) {
    }

    public record DeshacerActaRequest(String motivo) {
    }

    public static String folio(long id) {
        return "CAD-" + String.format("%04d", id);
    }

    private static final String DATOS_BAJA = """
            SELECT b.id, f.medicamento_clave, m.nombre_generico, f.numero_lote, f.caducidad, f.ubicacion, b.piezas, b.motivo, b.detalle, b.fecha
            FROM farmacia_baja b JOIN farmacia_lote f ON f.id = b.farmacia_lote_id JOIN medicamento m ON m.clave = f.medicamento_clave
            """;

    /** Lo dado de baja por caducidad o daño que todavía no va en ninguna acta. */
    public List<Pendiente> pendientes() {
        return haero.query(DATOS_BAJA + " WHERE b.motivo IN ('CADUCIDAD', 'DANO') "
                + "AND NOT EXISTS (SELECT 1 FROM farmacia_acta_caducos_partida p WHERE p.baja_id = b.id AND p.deshecha = 0) ORDER BY b.fecha, f.medicamento_clave",
                (rs, n) -> new Pendiente(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getDate(5).toLocalDate(),
                        rs.getString(6), rs.getInt(7), rs.getString(8), rs.getString(9), rs.getTimestamp(10).toLocalDateTime()));
    }

    @Transactional
    public Acta crear(CrearActaRequest request, String nombreUsuario) {
        List<Long> ids = request == null || request.bajaIds() == null ? List.of()
                : request.bajaIds().stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Elige lo que se entrega a Almacén");
        }
        if (ids.size() > MAXIMO_PARTIDAS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Un acta puede llevar hasta " + MAXIMO_PARTIDAS + " lotes");
        }
        String observaciones = ServicioInventarioFarmacia.texto(request.observaciones());
        if (observaciones != null && observaciones.length() > 300) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Las observaciones no pueden pasar de 300 caracteres");
        }
        Map<Long, Pendiente> disponibles = pendientes().stream().collect(Collectors.toMap(Pendiente::bajaId, p -> p));
        for (Long id : ids) {
            if (!disponibles.containsKey(id)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "La baja " + id
                        + " ya va en otra acta o no es de caducidad ni de daño (un extravío no se entrega). Recarga la lista");
            }
        }
        Usuario usuario = inventario.usuario(nombreUsuario);
        Long actaId = haero.queryForObject("INSERT INTO farmacia_acta_caducos (entrego_id, observaciones) OUTPUT INSERTED.id VALUES (?, ?)",
                Long.class, usuario.getId(), observaciones);
        try {
            for (Long id : ids) {
                haero.update("INSERT INTO farmacia_acta_caducos_partida (acta_id, baja_id, piezas_enviadas) VALUES (?, ?, ?)",
                        actaId, id, disponibles.get(id).piezas());
            }
        } catch (DuplicateKeyException e) {
            // Otra persona la mandó al mismo tiempo: la transacción se deshace completa.
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Alguien más acaba de mandar uno de esos lotes a Almacén. Recarga la lista");
        }
        return acta(actaId);
    }

    public List<Acta> actas() {
        List<Long> ids = haero.queryForList("SELECT TOP 200 id FROM farmacia_acta_caducos ORDER BY CASE WHEN estatus = 'ENVIADA' THEN 0 ELSE 1 END, id DESC", Long.class);
        return ids.stream().map(this::acta).toList();
    }

    public Acta acta(long id) {
        List<Acta> encontradas = haero.query("""
                SELECT a.id, a.fecha, ue.nombre_completo, a.observaciones, a.estatus, ur.nombre_completo, a.fecha_recepcion,
                       ud.nombre_completo, a.fecha_deshecha, a.motivo_deshacer
                FROM farmacia_acta_caducos a JOIN usuario ue ON ue.id = a.entrego_id LEFT JOIN usuario ur ON ur.id = a.recibio_id
                LEFT JOIN usuario ud ON ud.id = a.deshizo_id
                WHERE a.id = ?""", (rs, n) -> {
            Timestamp recepcion = rs.getTimestamp(7);
            Timestamp deshecha = rs.getTimestamp(9);
            return new Acta(rs.getLong(1), folio(rs.getLong(1)), rs.getTimestamp(2).toLocalDateTime(), rs.getString(3), rs.getString(4),
                    rs.getString(5), rs.getString(6), recepcion == null ? null : recepcion.toLocalDateTime(), partidas(rs.getLong(1)),
                    rs.getString(8), deshecha == null ? null : deshecha.toLocalDateTime(), rs.getString(10));
        }, id);
        if (encontradas.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No existe el acta " + folio(id));
        }
        return encontradas.get(0);
    }

    private List<Partida> partidas(long actaId) {
        return haero.query("""
                SELECT p.id, b.id, f.medicamento_clave, m.nombre_generico, f.numero_lote, f.caducidad, f.ubicacion, b.motivo,
                       p.piezas_enviadas, p.piezas_recibidas, p.motivo_diferencia
                FROM farmacia_acta_caducos_partida p JOIN farmacia_baja b ON b.id = p.baja_id
                JOIN farmacia_lote f ON f.id = b.farmacia_lote_id JOIN medicamento m ON m.clave = f.medicamento_clave
                WHERE p.acta_id = ? ORDER BY f.medicamento_clave, f.numero_lote""",
                (rs, n) -> new Partida(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getDate(6).toLocalDate(), rs.getString(7), rs.getString(8), rs.getInt(9),
                        (Integer) rs.getObject(10), rs.getString(11)), actaId);
    }

    /** Almacén recibe el acta: por omisión llegó lo enviado; lo distinto lleva su motivo. Una sola vez. */
    @Transactional
    public Acta recibir(long id, RecibirActaRequest request, String nombreUsuario) {
        Acta acta = acta(id);
        if ("DESHECHA".equals(acta.estatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "El acta " + acta.folio() + " se deshizo (" + acta.deshizo() + "): ya no se recibe");
        }
        if (!"ENVIADA".equals(acta.estatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "El acta " + acta.folio() + " ya se recibió (" + acta.recibio() + ")");
        }
        Map<Long, RecibirPartida> capturadas = new HashMap<>();
        if (request != null && request.partidas() != null) {
            for (RecibirPartida p : request.partidas()) {
                if (p.partidaId() != null) capturadas.put(p.partidaId(), p);
            }
        }
        Usuario usuario = inventario.usuario(nombreUsuario);
        for (Partida partida : acta.partidas()) {
            RecibirPartida capturada = capturadas.get(partida.id());
            int recibidas = capturada == null || capturada.piezasRecibidas() == null ? partida.piezasEnviadas() : capturada.piezasRecibidas();
            if (recibidas < 0 || recibidas > partida.piezasEnviadas()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, partida.clave() + " lote " + partida.lote()
                        + ": lo recibido debe ser de 0 a " + partida.piezasEnviadas() + " piezas");
            }
            String motivo = capturada == null ? null : ServicioInventarioFarmacia.texto(capturada.motivo());
            if (recibidas != partida.piezasEnviadas() && motivo == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, partida.clave() + " lote " + partida.lote() + ": llegaron "
                        + recibidas + " de " + partida.piezasEnviadas() + " piezas; escribe por qué");
            }
            if (motivo != null && motivo.length() > 200) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El motivo no puede pasar de 200 caracteres");
            }
            haero.update("UPDATE farmacia_acta_caducos_partida SET piezas_recibidas = ?, motivo_diferencia = ? WHERE id = ?",
                    recibidas, recibidas == partida.piezasEnviadas() ? null : motivo, partida.id());
        }
        // El WHERE estatus = 'ENVIADA' evita que dos personas la reciban a la vez.
        int cambiadas = haero.update("UPDATE farmacia_acta_caducos SET estatus = 'RECIBIDA', recibio_id = ?, fecha_recepcion = ? "
                + "WHERE id = ? AND estatus = 'ENVIADA'", usuario.getId(), Timestamp.valueOf(LocalDateTime.now()), id);
        if (cambiadas == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Alguien más acaba de recibir el acta " + acta.folio());
        }
        return acta(id);
    }

    /**
     * Deshace un acta que se armó mal, solo si Almacén no la ha recibido. El acta y sus partidas se quedan (historial,
     * con quién, cuándo y por qué) y sus bajas vuelven a "pendientes de acta" para mandarlas en otra.
     */
    @Transactional
    public Acta deshacer(long id, DeshacerActaRequest request, String nombreUsuario) {
        Acta acta = acta(id);
        if (!"ENVIADA".equals(acta.estatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "RECIBIDA".equals(acta.estatus())
                    ? "El acta " + acta.folio() + " ya la recibió Almacén (" + acta.recibio() + "): ya no se puede deshacer"
                    : "El acta " + acta.folio() + " ya se deshizo");
        }
        String motivo = request == null ? null : ServicioInventarioFarmacia.texto(request.motivo());
        if (motivo == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Escribe por qué se deshace el acta");
        }
        if (motivo.length() > 300) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El motivo no puede pasar de 300 caracteres");
        }
        Usuario usuario = inventario.usuario(nombreUsuario);
        // El WHERE estatus = 'ENVIADA' evita que Almacén la reciba mientras se deshace.
        int cambiadas = haero.update("UPDATE farmacia_acta_caducos SET estatus = 'DESHECHA', deshizo_id = ?, fecha_deshecha = ?, motivo_deshacer = ? "
                + "WHERE id = ? AND estatus = 'ENVIADA'", usuario.getId(), Timestamp.valueOf(LocalDateTime.now()), motivo, id);
        if (cambiadas == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Alguien más acaba de recibir o deshacer el acta " + acta.folio());
        }
        haero.update("UPDATE farmacia_acta_caducos_partida SET deshecha = 1 WHERE acta_id = ?", id);
        return acta(id);
    }
}
