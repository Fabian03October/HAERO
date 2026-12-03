package com.example.backend.farmacia.service;

import com.example.backend.farmacia.dto.LoteFarmaciaResponse;
import com.example.backend.farmacia.entity.LoteFarmacia;
import com.example.backend.farmacia.entity.MovimientoFarmacia;
import com.example.backend.farmacia.repository.LoteFarmaciaRepository;
import com.example.backend.usuarios.entity.Usuario;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Corrección de un lote de Farmacia (número de lote, caducidad y piezas) por un error de captura. Solo los
 * responsables (lo revisa el controlador). Queda el antes y el después con motivo, quién y cuándo
 * (farmacia_correccion_lote), y la diferencia de piezas como movimiento AJUSTE.
 */
@Service
public class ServicioCorreccionLotes {

    private final JdbcTemplate haero;
    private final LoteFarmaciaRepository lotes;
    private final ServicioInventarioFarmacia inventario;

    public ServicioCorreccionLotes(JdbcTemplate haero, LoteFarmaciaRepository lotes, ServicioInventarioFarmacia inventario) {
        this.haero = haero;
        this.lotes = lotes;
        this.inventario = inventario;
    }

    public record Correccion(String lote, LocalDate caducidad, Integer piezas, String motivo) {
    }

    @Transactional
    public LoteFarmaciaResponse corregir(Long loteId, Correccion c, String nombreUsuario) {
        LoteFarmacia lote = lotes.findById(loteId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Ese lote no está en Farmacia"));
        String motivo = ServicioInventarioFarmacia.texto(c.motivo());
        if (motivo == null) {
            throw malo("Escribe por qué se corrige el lote");
        }
        String nuevoLote = ServicioInventarioFarmacia.texto(c.lote()) == null ? lote.getNumeroLote() : ServicioInventarioFarmacia.texto(c.lote());
        if (nuevoLote.length() > 50) {
            throw malo("El lote puede tener hasta 50 caracteres");
        }
        LocalDate caducidad = c.caducidad() == null ? lote.getCaducidad() : c.caducidad();
        int piezas = c.piezas() == null ? lote.getPiezas() : c.piezas();
        if (piezas < 0) {
            throw malo("Las piezas no pueden ser negativas");
        }
        if (nuevoLote.equals(lote.getNumeroLote()) && caducidad.equals(lote.getCaducidad()) && piezas == lote.getPiezas()) {
            throw malo("No cambiaste nada del lote");
        }
        if (!nuevoLote.equalsIgnoreCase(lote.getNumeroLote())) {
            lotes.findByMedicamentoClaveAndNumeroLoteIgnoreCase(lote.getMedicamento().getClave(), nuevoLote)
                    .filter(otro -> !otro.getId().equals(lote.getId()))
                    .ifPresent(otro -> {
                        throw new ResponseStatusException(HttpStatus.CONFLICT, "Ya existe el lote " + nuevoLote + " de esta clave en Farmacia ("
                                + otro.getPiezas() + " piezas): corrige las piezas de ese y deja este en 0");
                    });
        }
        Usuario usuario = inventario.usuario(nombreUsuario);
        haero.update("""
                INSERT INTO farmacia_correccion_lote (farmacia_lote_id, lote_antes, lote_despues, caducidad_antes, caducidad_despues,
                                                      piezas_antes, piezas_despues, motivo, usuario_id, fecha)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, lote.getId(), lote.getNumeroLote(), nuevoLote, Date.valueOf(lote.getCaducidad()), Date.valueOf(caducidad),
                lote.getPiezas(), piezas, motivo.length() > 300 ? motivo.substring(0, 300) : motivo, usuario.getId(),
                Timestamp.valueOf(LocalDateTime.now()));
        int diferencia = piezas - lote.getPiezas();
        lote.setNumeroLote(nuevoLote);
        lote.setCaducidad(caducidad);
        if (diferencia != 0) {
            inventario.mover(lote, MovimientoFarmacia.AJUSTE, diferencia, null, usuario);
        } else {
            lotes.save(lote);
        }
        return inventario.aRespuesta(lote, ServicioInventarioFarmacia.lotesFefo(lotes.findByMedicamentoClave(lote.getMedicamento().getClave())));
    }

    private static ResponseStatusException malo(String mensaje) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, mensaje);
    }
}
