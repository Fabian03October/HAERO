package com.example.backend.farmacia.service;

import com.example.backend.farmacia.dto.HojaBajaResponse;
import com.example.backend.farmacia.dto.PartidaDevueltaRequest;
import com.example.backend.farmacia.dto.RegistrarDevolucionRequest;
import com.example.backend.farmacia.entity.LoteFarmacia;
import com.example.backend.farmacia.entity.MovimientoFarmacia;
import com.example.backend.farmacia.entity.PartidaDevolucion;
import com.example.backend.farmacia.repository.LoteFarmaciaRepository;
import com.example.backend.usuarios.entity.Usuario;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Alta por devolución de stock: lo que regresa a Farmacia de Ventanilla, Quimio u Hospitalización. Con paciente,
 * cada renglón se liga a la partida que se le entregó y se registra como devolución (reutiliza ServicioDevoluciones);
 * sin paciente, las piezas solo vuelven al lote. Todo queda en una "hoja de alta" con folio para imprimir.
 */
@Service
public class ServicioAltasFarmacia {

    public record PartidaAlta(Long loteId, String clave, String lote, Integer piezas, Long partidaEntregaId) {
    }

    public record NuevaAlta(String motivo, String paciente, String expediente, List<PartidaAlta> partidas) {
    }

    private final JdbcTemplate haero;
    private final LoteFarmaciaRepository lotes;
    private final ServicioInventarioFarmacia inventario;
    private final ServicioDevoluciones devoluciones;
    private final ServicioHojasCarrito hojas;

    public ServicioAltasFarmacia(JdbcTemplate haero, LoteFarmaciaRepository lotes, ServicioInventarioFarmacia inventario,
                                 ServicioDevoluciones devoluciones, ServicioHojasCarrito hojas) {
        this.haero = haero;
        this.lotes = lotes;
        this.inventario = inventario;
        this.devoluciones = devoluciones;
        this.hojas = hojas;
    }

    @Transactional
    public List<HojaBajaResponse> registrar(NuevaAlta alta, String nombreUsuario) {
        String motivo = ServicioInventarioFarmacia.texto(alta.motivo());
        if (motivo == null) {
            throw malo("Escribe por qué regresa el medicamento");
        }
        List<PartidaAlta> partidas = alta.partidas() == null ? List.of()
                : alta.partidas().stream().filter(p -> p.piezas() != null && p.piezas() > 0).toList();
        if (partidas.isEmpty()) {
            throw malo("Agrega al menos un medicamento con sus piezas");
        }
        Usuario usuario = inventario.usuario(nombreUsuario);
        GeneratedKeyHolder llave = new GeneratedKeyHolder();
        haero.update(c -> {
            PreparedStatement ps = c.prepareStatement("INSERT INTO farmacia_alta (fecha, usuario_id, motivo, paciente_nombre, paciente_expediente) "
                    + "VALUES (?, ?, ?, ?, ?)", Statement.RETURN_GENERATED_KEYS);
            ps.setTimestamp(1, Timestamp.valueOf(LocalDateTime.now()));
            ps.setLong(2, usuario.getId());
            ps.setString(3, motivo.length() > 300 ? motivo.substring(0, 300) : motivo);
            ps.setString(4, ServicioInventarioFarmacia.texto(alta.paciente()));
            ps.setString(5, ServicioInventarioFarmacia.texto(alta.expediente()));
            return ps;
        }, llave);
        int folio = llave.getKey().intValue();

        // Con paciente: una devolución por entrega (regresa las piezas a su lote y se resta de su hoja de baja).
        Map<Long, List<PartidaDevueltaRequest>> porEntrega = new LinkedHashMap<>();
        for (PartidaAlta p : partidas) {
            LoteFarmacia lote;
            if (p.partidaEntregaId() != null) {
                Map<String, Object> partida = haero.queryForList("SELECT entrega_id, farmacia_lote_id FROM farmacia_entrega_partida WHERE id = ?",
                        p.partidaEntregaId()).stream().findFirst().orElseThrow(() -> malo("Esa partida entregada no existe"));
                PartidaDevueltaRequest d = new PartidaDevueltaRequest();
                d.setPartidaId(p.partidaEntregaId());
                d.setPiezas(p.piezas());
                d.setVerificacion(PartidaDevolucion.MANUAL);
                porEntrega.computeIfAbsent(((Number) partida.get("entrega_id")).longValue(), k -> new ArrayList<>()).add(d);
                lote = lotes.findById(((Number) partida.get("farmacia_lote_id")).longValue()).orElseThrow();
            } else {
                // Sin paciente: el lote de Farmacia por id o por clave y número de lote; las piezas vuelven a él.
                lote = p.loteId() != null ? lotes.findById(p.loteId()).orElse(null)
                        : lotes.findByMedicamentoClaveAndNumeroLoteIgnoreCase(String.valueOf(p.clave()).trim(), String.valueOf(p.lote()).trim()).orElse(null);
                if (lote == null) {
                    throw malo("El lote " + p.lote() + " de " + p.clave() + " no está en Farmacia: revisa la clave y el lote de la caja");
                }
                inventario.mover(lote, MovimientoFarmacia.ALTA_DEVOLUCION, p.piezas(), (long) folio, usuario);
            }
            haero.update("INSERT INTO farmacia_alta_partida (alta_folio, farmacia_lote_id, piezas, partida_entrega_id) VALUES (?, ?, ?, ?)",
                    folio, lote.getId(), p.piezas(), p.partidaEntregaId());
        }
        porEntrega.forEach((entregaId, devueltas) -> {
            RegistrarDevolucionRequest r = new RegistrarDevolucionRequest();
            r.setEntregaId(entregaId);
            r.setMotivo("Alta A-" + String.format("%06d", folio) + ": " + motivo);
            r.setPartidas(devueltas);
            devoluciones.registrar(r, nombreUsuario);
        });
        return hoja(folio);
    }

    /** La hoja de alta (mismo formato que la hoja de baja) para imprimirla o reimprimirla. */
    public List<HojaBajaResponse> hoja(int folio) {
        List<Map<String, Object>> filas = haero.queryForList("""
                SELECT a.folio, CAST(a.fecha AS date) AS dia, a.fecha, CAST(NULL AS varchar(40)) AS espacio, 'ALTA' AS central,
                       CAST(NULL AS varchar(40)) AS receta_folio, a.paciente_nombre, a.paciente_expediente, u.nombre_completo, a.motivo
                FROM farmacia_alta a JOIN usuario u ON u.id = a.usuario_id WHERE a.folio = ?""", folio);
        if (filas.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No existe la hoja de alta " + folio);
        }
        Map<Long, List<Object[]>> partidas = new HashMap<>();
        haero.query("""
                SELECT m.clave, fl.numero_lote, fl.caducidad, SUM(p.piezas)
                FROM farmacia_alta_partida p JOIN farmacia_lote fl ON fl.id = p.farmacia_lote_id JOIN medicamento m ON m.clave = fl.medicamento_clave
                WHERE p.alta_folio = ? GROUP BY m.clave, fl.numero_lote, fl.caducidad ORDER BY m.clave
                """, rs -> {
            partidas.computeIfAbsent((long) folio, k -> new ArrayList<>())
                    .add(new Object[]{rs.getString(1), rs.getString(2), rs.getDate(3).toLocalDate(), rs.getInt(4)});
        }, folio);
        return hojas.armar(filas, "folio", partidas, "A-");
    }

    public record AltaResumen(int folio, LocalDateTime fecha, String motivo, String paciente, String expediente, String registro, int piezas) {
    }

    /** Las altas de un día, para reimprimir su hoja. */
    public List<AltaResumen> delDia(LocalDate dia) {
        return haero.query("""
                SELECT a.folio, a.fecha, a.motivo, a.paciente_nombre, a.paciente_expediente, u.nombre_completo,
                       (SELECT SUM(piezas) FROM farmacia_alta_partida p WHERE p.alta_folio = a.folio)
                FROM farmacia_alta a JOIN usuario u ON u.id = a.usuario_id
                WHERE a.fecha >= ? AND a.fecha < ? ORDER BY a.folio DESC
                """, (rs, n) -> new AltaResumen(rs.getInt(1), rs.getTimestamp(2).toLocalDateTime(), rs.getString(3), rs.getString(4),
                rs.getString(5), rs.getString(6), rs.getInt(7)), Timestamp.valueOf(dia.atStartOfDay()), Timestamp.valueOf(dia.plusDays(1).atStartOfDay()));
    }

    private static ResponseStatusException malo(String mensaje) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, mensaje);
    }
}
