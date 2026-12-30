package com.example.backend.farmacia.controller;

import com.example.backend.farmacia.dto.AltaInicialRequest;
import com.example.backend.farmacia.dto.AltaInicialResponse;
import com.example.backend.farmacia.dto.BajaResponse;
import com.example.backend.farmacia.dto.LoteFarmaciaResponse;
import com.example.backend.farmacia.dto.QuimioterapiaDtos.CodigoMedicamento;
import com.example.backend.farmacia.dto.RegistrarBajaRequest;
import com.example.backend.farmacia.service.ServicioConteoInicial;
import com.example.backend.farmacia.service.ServicioInventarioFarmacia;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Inventario de Farmacia: HU25 (alta inicial), HU27 (existencias), HU30 (lote FEFO) y HU35 (bajas). */
@RestController
@RequestMapping("/api/farmacia")
public class InventarioFarmaciaController {

    private final ServicioInventarioFarmacia servicio;
    private final ServicioConteoInicial conteoInicial;

    private final com.example.backend.farmacia.service.ServicioStockMinimoFarmacia stockMinimo;

    private final com.example.backend.farmacia.service.ServicioCorreccionLotes correcciones;
    private final com.example.backend.farmacia.service.ServicioCambioFecha cambiosFecha;

    /** Fecha real de un surtido que se guardó con otra (con motivo; queda registrado). */
    public record CambioFecha(java.util.List<Long> entregas, java.time.LocalDate fecha, String motivo) {
    }

    // Cualquier químico de Farmacia (van atrasados y despachan lo de otros días); queda quién, cuándo y por qué.
    @PutMapping("/surtidos/fecha")
    public ResponseEntity<Integer> cambiarFecha(@RequestBody CambioFecha cambio, Authentication authentication) {
        return ResponseEntity.ok(cambiosFecha.cambiar(cambio.entregas(), cambio.fecha(), cambio.motivo(), authentication.getName()));
    }

    public InventarioFarmaciaController(ServicioInventarioFarmacia servicio, ServicioConteoInicial conteoInicial,
                                        com.example.backend.farmacia.service.ServicioStockMinimoFarmacia stockMinimo,
                                        com.example.backend.farmacia.service.ServicioCorreccionLotes correcciones,
                                        com.example.backend.farmacia.service.ServicioCambioFecha cambiosFecha) {
        this.cambiosFecha = cambiosFecha;
        this.correcciones = correcciones;
        this.servicio = servicio;
        this.conteoInicial = conteoInicial;
        this.stockMinimo = stockMinimo;
    }

    @GetMapping("/existencias")
    public ResponseEntity<List<LoteFarmaciaResponse>> existencias() {
        return ResponseEntity.ok(servicio.existencias());
    }

    /** Lotes que ya caducaron pero estaban vigentes ese día: para capturar tarde lo que se surtió entonces. */
    @GetMapping("/existencias/caducados-vigentes")
    public ResponseEntity<List<LoteFarmaciaResponse>> caducadosVigentes(
            @org.springframework.web.bind.annotation.RequestParam
            @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate dia) {
        return ResponseEntity.ok(servicio.caducadosVigentesEl(dia));
    }

    public record UbicacionRequest(String ubicacion) {
    }

    // Cambiar de estante un lote (queda quién, cuándo y de dónde a dónde).
    @PutMapping("/existencias/{id}/ubicacion")
    public ResponseEntity<LoteFarmaciaResponse> cambiarUbicacion(@PathVariable Long id, @RequestBody UbicacionRequest request,
                                                                 Authentication authentication) {
        return ResponseEntity.ok(servicio.cambiarUbicacion(id, request.ubicacion(), authentication.getName()));
    }

    /** Si el usuario puede corregir lotes y deshacer actas: todo Farmacia (Supervision solo consulta). Queda a su nombre. */
    @GetMapping("/existencias/puedo-corregir")
    public ResponseEntity<Boolean> puedoCorregir(Authentication authentication) {
        return ResponseEntity.ok(authentication.getAuthorities().stream().anyMatch(a -> "ROLE_FARMACIA".equals(a.getAuthority())));
    }

    // Corregir número de lote, caducidad y piezas de un lote (todo Farmacia, por SecurityConfig; con motivo y bitácora).
    @PutMapping("/existencias/{id}/correccion")
    public ResponseEntity<LoteFarmaciaResponse> corregirLote(@PathVariable Long id,
                                                             @RequestBody com.example.backend.farmacia.service.ServicioCorreccionLotes.Correccion correccion,
                                                             Authentication authentication) {
        return ResponseEntity.ok(correcciones.corregir(id, correccion, authentication.getName()));
    }

    // Claves por debajo de su mínimo (lo vigente no cubre los días de cobertura).
    @GetMapping("/existencias/bajo-minimo")
    public ResponseEntity<com.example.backend.farmacia.service.ServicioStockMinimoFarmacia.StockMinimo> bajoMinimo() {
        return ResponseEntity.ok(stockMinimo.bajoMinimo());
    }

    @GetMapping("/existencias/estantes")
    public ResponseEntity<List<String>> estantes() {
        return ResponseEntity.ok(servicio.estantes());
    }

    @GetMapping("/existencias/fefo")
    public ResponseEntity<LoteFarmaciaResponse> loteFefo(@RequestParam String clave) {
        return servicio.loteFefo(clave).map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.noContent().build());
    }

    /** A qué clave pertenece el código de barras de una caja; 404 si todavía no se conoce. */
    @GetMapping("/codigos/{codigo}")
    public ResponseEntity<CodigoMedicamento> codigo(@PathVariable String codigo) {
        return servicio.buscarCodigo(codigo.trim())
                .map(c -> ResponseEntity.ok(new CodigoMedicamento(c.getCodigo(), c.getMedicamento().getClave(),
                        c.getMedicamento().getDescripcionCompleta() != null ? c.getMedicamento().getDescripcionCompleta() : c.getMedicamento().getNombreGenerico())))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /** Enlaza el código de la caja a una clave que se dio de alta sin código. Body: { codigo, clave }. */
    @PostMapping("/codigos")
    public ResponseEntity<Void> enlazarCodigo(@RequestBody java.util.Map<String, String> datos) {
        servicio.enlazarCodigo(datos.get("codigo"), datos.get("clave"));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/alta-inicial")
    public ResponseEntity<AltaInicialResponse> altaInicial(@RequestBody AltaInicialRequest request, Authentication authentication) {
        // El alta inicial se hace una sola vez: después de guardar el conteo inicial ya no se acepta.
        conteoInicial.exigirAbierto(ServicioConteoInicial.FARMACIA);
        return ResponseEntity.status(HttpStatus.CREATED).body(servicio.altaInicial(request, authentication.getName()));
    }

    @GetMapping("/bajas")
    public ResponseEntity<List<BajaResponse>> bajas() {
        try {
            servicio.bajasAutomaticasPorCaducidad();
        } catch (org.springframework.dao.OptimisticLockingFailureException yaLoHizoOtro) {
            // A la misma hora lo estaba haciendo la tarea de las 00:00; la lista sale igual.
        }
        return ResponseEntity.ok(servicio.bajas());
    }

    @GetMapping("/bajas/sugeridas")
    public ResponseEntity<List<LoteFarmaciaResponse>> sugeridas() {
        try {
            servicio.bajasAutomaticasPorCaducidad();
        } catch (org.springframework.dao.OptimisticLockingFailureException yaLoHizoOtro) {
            // A la misma hora lo estaba haciendo la tarea de las 00:00; la lista sale igual.
        }
        return ResponseEntity.ok(servicio.sugeridosParaBaja());
    }

    @PostMapping("/bajas")
    public ResponseEntity<BajaResponse> registrarBaja(@RequestBody RegistrarBajaRequest request, Authentication authentication) {
        return ResponseEntity.status(HttpStatus.CREATED).body(servicio.registrarBaja(request, authentication.getName()));
    }

    /** Lote y piezas de la baja de varias claves. */
    public record PartidaBaja(Long loteId, Integer piezas) {
    }

    /** Baja de varias claves a la vez: mismo motivo, el porqué del químico y la fecha; todo o nada. */
    public record BajasVarias(java.util.List<PartidaBaja> partidas, String motivo, String detalle, java.time.LocalDate fecha) {
    }

    @PostMapping("/bajas/varias")
    public ResponseEntity<java.util.List<BajaResponse>> registrarBajas(@RequestBody BajasVarias request, Authentication authentication) {
        if (request.partidas() == null || request.partidas().isEmpty()) {
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.BAD_REQUEST, "Elige al menos un lote para dar de baja");
        }
        java.util.List<RegistrarBajaRequest> bajas = request.partidas().stream().map(p -> {
            RegistrarBajaRequest r = new RegistrarBajaRequest();
            r.setLoteId(p.loteId());
            r.setPiezas(p.piezas());
            r.setMotivo(request.motivo());
            r.setDetalle(request.detalle());
            r.setFecha(request.fecha());
            return r;
        }).toList();
        return ResponseEntity.status(HttpStatus.CREATED).body(servicio.registrarBajas(bajas, authentication.getName()));
    }
}
