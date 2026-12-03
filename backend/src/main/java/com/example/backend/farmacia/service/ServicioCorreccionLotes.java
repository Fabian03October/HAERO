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

    private final com.example.backend.farmacia.repository.ConteoInicialRenglonRepository renglones;

    public ServicioCorreccionLotes(JdbcTemplate haero, LoteFarmaciaRepository lotes, ServicioInventarioFarmacia inventario,
                                   com.example.backend.farmacia.repository.ConteoInicialRenglonRepository renglones) {
        this.renglones = renglones;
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

    /**
     * Corrige las piezas de un renglón del inventario inicial de Farmacia que ya se guardó (se contó mal). A la
     * existencia del lote solo se le suma o resta la diferencia, así que lo surtido y dado de baja después se respeta:
     * contaron 110, se bajaron 30 (quedan 80) y eran 150 → el renglón queda en 150 y el lote en 120.
     */
    @Transactional
    public LoteFarmaciaResponse corregirConteoGuardado(long renglonId, Integer cantidad, String motivo, String nombreUsuario) {
        var renglon = renglones.findByIdAndArea(renglonId, ServicioConteoInicial.FARMACIA)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Ese renglón no está en el inventario inicial de Farmacia"));
        if (renglon.getGuardadoEn() == null) {
            throw malo("Ese renglón todavía no se guarda: corrige sus piezas en el conteo");
        }
        if (cantidad == null || cantidad < 0) {
            throw malo("Escribe las piezas que de verdad se contaron");
        }
        String razon = ServicioInventarioFarmacia.texto(motivo);
        if (razon == null) {
            throw malo("Escribe por qué se corrige el conteo");
        }
        int antes = renglon.getCantidad() == null ? 0 : renglon.getCantidad();
        int diferencia = cantidad - antes;
        if (diferencia == 0) {
            throw malo("Es la misma cantidad que ya tenía");
        }
        String clave = renglon.getMedicamento().getClave();
        LoteFarmacia lote = lotes.findByMedicamentoClaveAndNumeroLoteIgnoreCase(clave, renglon.getLote())
                .orElseThrow(() -> malo("El lote " + renglon.getLote() + " de " + clave + " no está en Existencias (se contó en 0): captúralo en el conteo"));
        if (lote.getPiezas() + diferencia < 0) {
            throw malo("El lote solo tiene " + lote.getPiezas() + " piezas: no se le pueden quitar " + (-diferencia)
                    + ". Si ya se surtieron, corrige con lo que quede en el anaquel desde Existencias.");
        }
        LoteFarmaciaResponse respuesta = corregir(lote.getId(), new Correccion(null, null, lote.getPiezas() + diferencia,
                "Conteo inicial (estante " + renglon.getUbicacion() + "): de " + antes + " a " + cantidad + " piezas. " + razon), nombreUsuario);
        renglon.setCantidad(cantidad);
        renglon.setContadoPor(inventario.usuario(nombreUsuario));
        renglon.setContadoEn(LocalDateTime.now());
        return respuesta;
    }

    private static ResponseStatusException malo(String mensaje) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, mensaje);
    }
}
