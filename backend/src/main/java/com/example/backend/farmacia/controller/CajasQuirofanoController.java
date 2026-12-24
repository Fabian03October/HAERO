package com.example.backend.farmacia.controller;

import com.example.backend.farmacia.dto.CajasQuirofanoDtos.ArmarRequest;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.CajaDadaDeBaja;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.CajaResponse;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.CodigoResponse;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.EntregarRequest;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.GuardarCajaRequest;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.GuiaReposicion;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.ReponerRequest;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.MotivoCajaRequest;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.RecibirRequest;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.SacarRequest;
import com.example.backend.farmacia.service.ServicioCajasQuirofano;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Cajas de anestesia de quirófano: catálogo, armado, entrega (vale del turno) y devolución con
 * lo utilizado por paciente. La devolución es multipart con la parte "datos" (JSON).
 */
@RestController
@RequestMapping("/api/farmacia/quirofano")
public class CajasQuirofanoController {

    private final ServicioCajasQuirofano servicio;
    private final com.example.backend.farmacia.service.ServicioHojasCarrito hojas;

    public CajasQuirofanoController(ServicioCajasQuirofano servicio, com.example.backend.farmacia.service.ServicioHojasCarrito hojas) {
        this.servicio = servicio;
        this.hojas = hojas;
    }

    /** Hojas de baja de lo que se usó con un vale: una por paciente (solo los medicamentos que sí se dieron). */
    @GetMapping("/vales/{valeId}/hojas-baja")
    public ResponseEntity<List<com.example.backend.farmacia.dto.HojaBajaResponse>> hojasBajaDelVale(@PathVariable long valeId) {
        return ResponseEntity.ok(servicio.entregasDelValePorPaciente(valeId).stream().flatMap(ids -> hojas.hojaDeEntrega(ids).stream()).toList());
    }

    @GetMapping("/cajas")
    public ResponseEntity<List<CajaResponse>> listar() {
        return ResponseEntity.ok(servicio.listar());
    }

    @GetMapping("/cajas/{codigo}")
    public ResponseEntity<CajaResponse> detalle(@PathVariable String codigo) {
        return ResponseEntity.ok(servicio.detalle(codigo));
    }

    @PostMapping("/cajas")
    public ResponseEntity<CajaResponse> crear(@RequestBody GuardarCajaRequest request, Authentication authentication) {
        return ResponseEntity.status(HttpStatus.CREATED).body(servicio.crear(request, authentication.getName()));
    }

    @PutMapping("/cajas/{codigo}")
    public ResponseEntity<CajaResponse> cambiar(@PathVariable String codigo, @RequestBody GuardarCajaRequest request,
                                                Authentication authentication) {
        return ResponseEntity.ok(servicio.cambiar(codigo, request, authentication.getName()));
    }

    // Dar de baja: no se borra (su historial es trazabilidad); lo que trae regresa al estante.
    @PostMapping("/cajas/{codigo}/baja")
    public ResponseEntity<Void> darDeBaja(@PathVariable String codigo, @RequestBody MotivoCajaRequest request,
                                          Authentication authentication) {
        servicio.darDeBaja(codigo, request, authentication.getName());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/cajas/{codigo}/reactivar")
    public ResponseEntity<CajaResponse> reactivar(@PathVariable String codigo, @RequestBody MotivoCajaRequest request,
                                                  Authentication authentication) {
        return ResponseEntity.ok(servicio.reactivar(codigo, request, authentication.getName()));
    }

    @GetMapping("/cajas-de-baja")
    public ResponseEntity<List<CajaDadaDeBaja>> dadasDeBaja() {
        return ResponseEntity.ok(servicio.dadasDeBaja());
    }

    @PostMapping("/cajas/{codigo}/armar")
    public ResponseEntity<CajaResponse> armar(@PathVariable String codigo, @RequestBody ArmarRequest request, Authentication authentication) {
        return ResponseEntity.ok(servicio.armar(codigo, request, authentication.getName()));
    }

    // Guía para reponer sin escanear: qué tomar de cada clave, de qué lote (el que caduca primero) y de qué estante.
    @GetMapping("/cajas/{codigo}/guia-reposicion")
    public ResponseEntity<GuiaReposicion> guiaReposicion(@PathVariable String codigo) {
        return ResponseEntity.ok(servicio.guiaReposicion(codigo));
    }

    @PostMapping("/cajas/{codigo}/reponer")
    public ResponseEntity<CajaResponse> reponer(@PathVariable String codigo, @RequestBody ReponerRequest request, Authentication authentication) {
        return ResponseEntity.ok(servicio.reponer(codigo, request, authentication.getName()));
    }

    @PostMapping("/cajas/{codigo}/sacar")
    public ResponseEntity<CajaResponse> sacar(@PathVariable String codigo, @RequestBody SacarRequest request, Authentication authentication) {
        return ResponseEntity.ok(servicio.sacar(codigo, request, authentication.getName()));
    }

    // Deshacer lo último que se regresó al estante: vuelve a la caja del mismo lote.
    @PostMapping("/cajas/{codigo}/deshacer-sacado")
    public ResponseEntity<CajaResponse> deshacerSacado(@PathVariable String codigo, @RequestBody SacarRequest request, Authentication authentication) {
        return ResponseEntity.ok(servicio.deshacerSacado(codigo, request, authentication.getName()));
    }

    // Medicamento temporal (fuera del listado) que se lleva a la sala con el vale abierto de la caja.
    @PostMapping("/cajas/{codigo}/extras")
    public ResponseEntity<com.example.backend.farmacia.dto.CajasQuirofanoDtos.ExtraResponse> agregarExtra(
            @PathVariable String codigo, @RequestBody com.example.backend.farmacia.dto.CajasQuirofanoDtos.ExtraRequest request,
            Authentication authentication) {
        return ResponseEntity.ok(servicio.agregarExtra(codigo, request, authentication.getName()));
    }

    // Temporales pendientes de justificar y los justificados en las últimas 24 h.
    @GetMapping("/extras")
    public ResponseEntity<List<com.example.backend.farmacia.dto.CajasQuirofanoDtos.ExtraResponse>> extras() {
        return ResponseEntity.ok(servicio.extras());
    }

    // Justificar el temporal: lo usado al paciente (entrega QX) y lo que no se usó regresa al estante.
    @PostMapping("/extras/{id}/resolver")
    public ResponseEntity<com.example.backend.farmacia.dto.CajasQuirofanoDtos.ExtraResponse> resolverExtra(
            @PathVariable Long id, @RequestBody com.example.backend.farmacia.dto.CajasQuirofanoDtos.ResolverExtraRequest request,
            Authentication authentication) {
        return ResponseEntity.ok(servicio.resolverExtra(id, request, authentication.getName()));
    }

    @PostMapping("/cajas/{codigo}/entregar")
    public ResponseEntity<CajaResponse> entregar(@PathVariable String codigo, @RequestBody EntregarRequest request,
                                                 Authentication authentication) {
        return ResponseEntity.ok(servicio.entregar(codigo, request, authentication.getName()));
    }

    @PostMapping(path = "/cajas/{codigo}/recibir", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<CajaResponse> recibir(@PathVariable String codigo,
                                                @RequestPart("datos") RecibirRequest datos,
                                                Authentication authentication) {
        return ResponseEntity.ok(servicio.recibir(codigo, datos, authentication.getName()));
    }

    // Médicos de Intelisis (anestesiólogos primero) para el vale.
    @GetMapping("/medicos")
    public ResponseEntity<List<com.example.backend.farmacia.dto.CajasQuirofanoDtos.MedicoResponse>> medicos(@RequestParam String nombre) {
        return ResponseEntity.ok(servicio.medicos(nombre));
    }

    // Lista para elegir al anestesiólogo que recibe la caja (sin escribir).
    @GetMapping("/anestesiologos")
    public ResponseEntity<List<com.example.backend.farmacia.dto.CajasQuirofanoDtos.MedicoResponse>> anestesiologos() {
        return ResponseEntity.ok(servicio.anestesiologos());
    }

    // Pacientes registrados en otras cajas en las últimas 24 h (primero los de la misma sala), para sugerirlos al recibir.
    @GetMapping("/pacientes-recientes")
    public ResponseEntity<List<ServicioCajasQuirofano.PacienteReciente>> pacientesRecientes(@RequestParam(required = false) String sala) {
        return ResponseEntity.ok(servicio.pacientesRecientes(sala));
    }

    // Piezas dentro de las cajas por lote (siguen siendo de Farmacia).
    @GetMapping("/en-cajas")
    public ResponseEntity<List<ServicioCajasQuirofano.PiezasEnCaja>> enCajas() {
        return ResponseEntity.ok(servicio.enCajas());
    }

    // Código de barras de un medicamento (para reconocerlo al armar la caja).
    @GetMapping("/codigo")
    public ResponseEntity<CodigoResponse> codigo(@RequestParam String codigo) {
        return ResponseEntity.ok(servicio.codigo(codigo));
    }

    @GetMapping("/vales/{id}/indicacion")
    public ResponseEntity<byte[]> indicacion(@PathVariable Long id, @RequestParam String expediente) {
        ServicioCajasQuirofano.Indicacion indicacion = servicio.indicacion(id, expediente);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline()
                        .filename(indicacion.nombre(), StandardCharsets.UTF_8).build().toString())
                .body(indicacion.contenido());
    }
}
