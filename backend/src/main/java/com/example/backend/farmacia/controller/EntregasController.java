package com.example.backend.farmacia.controller;

import com.example.backend.farmacia.dto.EntregaPreviaResponse;
import com.example.backend.farmacia.dto.ClavePendienteResponse;
import com.example.backend.farmacia.dto.EntregaEncontradaResponse;
import com.example.backend.farmacia.dto.EntregaResponse;
import com.example.backend.farmacia.dto.PacienteResponse;
import com.example.backend.farmacia.dto.RecetaIntelisisResponse;
import com.example.backend.farmacia.dto.RecetaResponse;
import com.example.backend.farmacia.dto.RegistrarEntregaRequest;
import com.example.backend.farmacia.service.ServicioDevoluciones;
import com.example.backend.farmacia.service.ServicioEntregas;
import com.example.backend.farmacia.service.ServicioPacientesIntelisis;
import com.example.backend.farmacia.service.ServicioRecetasIntelisis;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Arrays;
import java.util.List;

/** Dispensación: HU28 (entrega y paciente), HU29 (recetas parciales y no dispensadas). */
@RestController
@RequestMapping("/api/farmacia")
public class EntregasController {

    private final ServicioEntregas servicioEntregas;
    private final ServicioPacientesIntelisis servicioPacientes;
    private final ServicioDevoluciones servicioDevoluciones;
    private final ServicioRecetasIntelisis servicioRecetasIntelisis;
    private final com.example.backend.farmacia.service.ServicioHojasCarrito hojas;

    public EntregasController(ServicioEntregas servicioEntregas,
                              ServicioPacientesIntelisis servicioPacientes,
                              ServicioDevoluciones servicioDevoluciones,
                              ServicioRecetasIntelisis servicioRecetasIntelisis,
                              com.example.backend.farmacia.service.ServicioHojasCarrito hojas) {
        this.hojas = hojas;
        this.servicioEntregas = servicioEntregas;
        this.servicioPacientes = servicioPacientes;
        this.servicioDevoluciones = servicioDevoluciones;
        this.servicioRecetasIntelisis = servicioRecetasIntelisis;
    }

    @GetMapping("/pacientes")
    public ResponseEntity<List<PacienteResponse>> pacientes(@RequestParam(required = false) String expediente,
                                                            @RequestParam(required = false) String nombre,
                                                            @RequestParam(required = false) String curp) {
        return ResponseEntity.ok(servicioPacientes.buscar(expediente, nombre, curp));
    }

    // Recetas firmadas del paciente en Intelisis, para elegir una sin teclear folio ni claves.
    @GetMapping("/pacientes/{expediente}/recetas")
    public ResponseEntity<List<RecetaIntelisisResponse>> recetasDelPaciente(@PathVariable String expediente) {
        return ResponseEntity.ok(servicioRecetasIntelisis.delPaciente(expediente));
    }

    @GetMapping("/recetas-intelisis/{folio}")
    public ResponseEntity<RecetaIntelisisResponse> recetaDeIntelisis(@PathVariable String folio) {
        return ResponseEntity.ok(servicioRecetasIntelisis.porFolio(folio));
    }

    @PostMapping("/entregas")
    public ResponseEntity<EntregaResponse> registrar(@RequestBody RegistrarEntregaRequest request, Authentication authentication) {
        return ResponseEntity.status(HttpStatus.CREATED).body(servicioEntregas.registrar(request, authentication.getName()));
    }

    /** Historial de surtidos de todas las áreas (por defecto, hoy) para reimprimir hojas de baja. */
    @GetMapping("/entregas/historial")
    public ResponseEntity<List<com.example.backend.farmacia.service.ServicioHojasCarrito.SurtidoHistorial>> historial(
            @RequestParam(required = false) java.time.LocalDate desde, @RequestParam(required = false) java.time.LocalDate hasta,
            @RequestParam(required = false) String area, @RequestParam(required = false) String buscar) {
        java.time.LocalDate hoy = java.time.LocalDate.now();
        return ResponseEntity.ok(hojas.historial(desde != null ? desde : hoy, hasta != null ? hasta : (desde != null ? desde : hoy), area, buscar));
    }

    /** Hoja de baja de un surtido (mismo formato que la del carrito), para imprimirla. */
    @GetMapping("/entregas/{id}/hoja-baja")
    public ResponseEntity<List<com.example.backend.farmacia.dto.HojaBajaResponse>> hojaBaja(@PathVariable long id) {
        return ResponseEntity.ok(hojas.hojaDeEntrega(List.of(id)));
    }

    /** Una sola hoja con varias entregas (las del carrito de un paciente en el día). */
    @GetMapping("/entregas/hoja-baja")
    public ResponseEntity<List<com.example.backend.farmacia.dto.HojaBajaResponse>> hojaBajaDeVarias(@RequestParam List<Long> ids) {
        return ResponseEntity.ok(hojas.hojaDeEntrega(ids));
    }

    /** Hoja de una baja por stock de un área (mismo formato, sin paciente): ids = las bajas que se registraron juntas. */
    @GetMapping("/bajas/hoja-baja")
    public ResponseEntity<List<com.example.backend.farmacia.dto.HojaBajaResponse>> hojaBajaStock(@RequestParam List<Long> ids) {
        return ResponseEntity.ok(hojas.hojaDeStock(ids));
    }

    public record ResurtirRequest(String motivo) {
    }

    // Reabre una receta de Ventanilla ya surtida con las mismas cantidades (paciente crónico con la misma receta).
    @PostMapping("/recetas/{folio}/resurtir")
    public ResponseEntity<RecetaResponse> resurtir(@PathVariable String folio, @RequestBody ResurtirRequest request, Authentication authentication) {
        return ResponseEntity.ok(servicioEntregas.resurtir(folio, request.motivo(), authentication.getName()));
    }

    public record CerrarRecetaRequest(String motivo) {
    }

    // Cierra una receta de antes de HAERO: lo que falta ya se entregó antes (anotado en la hoja). No mueve inventario.
    @PostMapping("/recetas/{folio}/cerrar-antes-haero")
    public ResponseEntity<RecetaResponse> cerrarAntesDeHaero(@PathVariable String folio, @RequestBody CerrarRecetaRequest request, Authentication authentication) {
        return ResponseEntity.ok(servicioEntregas.cerrarAntesDeHaero(folio, request.motivo(), authentication.getName()));
    }

    // Lo que ya se le entregó al paciente de esas claves en los últimos días (7 si no se dice; Ventanilla pide seis meses),
    // en cualquier área, para avisar antes de repetir.
    @GetMapping("/entregas/previas")
    public ResponseEntity<List<EntregaPreviaResponse>> entregasPrevias(@RequestParam String expediente, @RequestParam List<String> claves,
                                                                       @RequestParam(required = false) String excluirReceta,
                                                                       @RequestParam(defaultValue = "7") int dias) {
        return ResponseEntity.ok(servicioEntregas.entregasPrevias(expediente, claves, excluirReceta, dias));
    }

    // HU34 CA1: por folio de la entrega, folio de la receta, expediente o lote.
    @GetMapping("/entregas")
    public ResponseEntity<List<EntregaEncontradaResponse>> buscarEntregas(@RequestParam String buscar) {
        return ResponseEntity.ok(servicioDevoluciones.buscar(buscar));
    }

    @GetMapping("/recetas")
    public ResponseEntity<List<RecetaResponse>> recetas(@RequestParam(defaultValue = "PARCIAL,NO_DISPENSADA") String estado) {
        return ResponseEntity.ok(servicioEntregas.recetas(Arrays.stream(estado.split(",")).map(String::trim).toList()));
    }

    @GetMapping("/recetas/claves-pendientes")
    public ResponseEntity<List<ClavePendienteResponse>> clavesPendientes() {
        return ResponseEntity.ok(servicioEntregas.clavesPendientes());
    }

    @GetMapping("/recetas/{folio}")
    public ResponseEntity<RecetaResponse> receta(@PathVariable String folio) {
        return ResponseEntity.ok(servicioEntregas.receta(folio));
    }

    /** Claves de la receta de Intelisis que no quedaron guardadas en SICOMED (se quitaron antes sin motivo). */
    @GetMapping("/recetas/{folio}/claves-no-guardadas")
    public ResponseEntity<List<com.example.backend.farmacia.dto.ClaveNoGuardadaResponse>> clavesNoGuardadas(@PathVariable String folio) {
        return ResponseEntity.ok(servicioEntregas.clavesNoGuardadas(folio));
    }
}
