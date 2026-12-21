package com.example.backend.almacen.controller;

import com.example.backend.almacen.dto.RegistrarEntradaRequest;
import com.example.backend.almacen.dto.RegistrarEntradaResponse;
import com.example.backend.almacen.dto.RegistroIntelisisResponse;
import com.example.backend.almacen.dto.ResolverCodigoResponse;
import com.example.backend.almacen.service.ServicioEntradasAlmacen;
import com.example.backend.almacen.service.ServicioMedicamentos;
import com.example.backend.almacen.service.ServicioRecepcion;
import com.example.backend.farmacia.service.ServicioConteoInicial;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/almacen")
public class RecepcionController {

    private final ServicioRecepcion servicioRecepcion;
    private final ServicioConteoInicial conteoInicial;
    private final ServicioEntradasAlmacen entradas;
    private final ServicioMedicamentos medicamentos;

    public RecepcionController(ServicioRecepcion servicioRecepcion, ServicioConteoInicial conteoInicial,
                               ServicioEntradasAlmacen entradas, ServicioMedicamentos medicamentos) {
        this.servicioRecepcion = servicioRecepcion;
        this.conteoInicial = conteoInicial;
        this.entradas = entradas;
        this.medicamentos = medicamentos;
    }

    @GetMapping("/codigos-barras/{codigo}")
    public ResponseEntity<ResolverCodigoResponse> resolverCodigo(@PathVariable String codigo) {
        return ResponseEntity.ok(servicioRecepcion.resolverCodigo(codigo));
    }

    /** Registros de Intelisis para elegir al recibir (tipo=ENTRADA) o al dar de alta lo que ya hay (tipo=ALTA_INICIAL). */
    @GetMapping("/registros-intelisis")
    public ResponseEntity<List<RegistroIntelisisResponse>> registrosIntelisis(@RequestParam String clave,
                                                                              @RequestParam(defaultValue = "ENTRADA") String tipo) {
        return ResponseEntity.ok(servicioRecepcion.registrosIntelisis(clave, tipo));
    }

    @PostMapping("/entradas")
    public ResponseEntity<RegistrarEntradaResponse> registrarEntrada(@RequestBody RegistrarEntradaRequest request,
                                                                      Authentication authentication) {
        // El alta inicial se hace una sola vez: después de guardar el conteo inicial ya no se acepta.
        if ("EXISTENCIA".equals(request.getOrigen())) {
            conteoInicial.exigirAbierto(ServicioConteoInicial.ALMACEN);
        }
        ServicioEntradasAlmacen.validar(request.getFondo(), request.getCartaCanje());
        RegistrarEntradaResponse response = servicioRecepcion.registrarEntrada(request, authentication.getName());
        if (request.getRedFria() != null) {
            medicamentos.marcarRedFria(request.getClave().strip(), request.getRedFria(), authentication.getName());
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    /** Red fría, fondo y carta canje que se le proponen a Almacén al elegir el registro de Intelisis. */
    @GetMapping("/entradas/sugerencia")
    public ServicioEntradasAlmacen.Sugerencia sugerencia(@RequestParam String clave, @RequestParam(required = false) Long pedidoId,
                                                         @RequestParam(required = false) String lote,
                                                         @RequestParam(required = false) LocalDate caducidad,
                                                         @RequestParam(required = false) LocalDate llegada,
                                                         @RequestParam(required = false) String referencia) {
        return entradas.sugerencia(clave.strip(), pedidoId, lote, caducidad, llegada, referencia);
    }

    /** Entradas registradas en el periodo (o una sola, con lote): para el comprobante y el reporte. */
    @GetMapping("/entradas")
    public List<Map<String, Object>> entradasRegistradas(@RequestParam LocalDate desde, @RequestParam LocalDate hasta,
                                                         @RequestParam(required = false) Long lote) {
        return entradas.entradas(desde, hasta, lote);
    }

    public record CorreccionEntrada(String clave, String fondo, String cartaCanje, Boolean redFria) {
    }

    @PutMapping("/entradas/{loteId}")
    public ResponseEntity<Void> corregirEntrada(@PathVariable long loteId, @RequestBody CorreccionEntrada body, Authentication authentication) {
        entradas.corregirEntrada(loteId, body.fondo(), body.cartaCanje(), body.redFria());
        // Una entrega puede llegar sin red fría aunque la clave sí lo sea (V82): aquí solo se marca la clave, no se desmarca
        // (eso se hace en "Alto riesgo y red fría").
        if (Boolean.TRUE.equals(body.redFria()) && body.clave() != null) {
            medicamentos.marcarRedFria(body.clave().strip(), true, authentication.getName());
        }
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/citas")
    public List<Map<String, Object>> citas(@RequestParam(required = false) LocalDate desde, @RequestParam(required = false) LocalDate hasta) {
        return entradas.citas(desde, hasta);
    }

    public record CitaRequest(Long pedidoId, LocalDateTime fechaHora, String notas, String estado) {
    }

    @PostMapping("/citas")
    public ResponseEntity<Map<String, Long>> agendar(@RequestBody CitaRequest body, Authentication authentication) {
        if (body.pedidoId() == null) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.BAD_REQUEST, "Falta el pedido");
        long id = entradas.agendar(body.pedidoId(), body.fechaHora(), body.notas(), authentication.getName());
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("id", id));
    }

    @PutMapping("/citas/{id}")
    public ResponseEntity<Void> actualizarCita(@PathVariable long id, @RequestBody CitaRequest body) {
        entradas.actualizarCita(id, body.fechaHora(), body.notas(), body.estado());
        return ResponseEntity.noContent().build();
    }
}
