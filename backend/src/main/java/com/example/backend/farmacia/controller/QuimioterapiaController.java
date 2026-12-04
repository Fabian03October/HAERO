package com.example.backend.farmacia.controller;

import com.example.backend.farmacia.dto.QuimioterapiaDtos.ClaveSugerida;
import com.example.backend.farmacia.dto.QuimioterapiaDtos.EstadoQuimio;
import com.example.backend.farmacia.dto.QuimioterapiaDtos.QuimioResponse;
import com.example.backend.farmacia.dto.QuimioterapiaDtos.RegistrarQuimioRequest;
import com.example.backend.farmacia.dto.QuimioterapiaDtos.ReprogramarQuimioRequest;
import com.example.backend.farmacia.dto.QuimioterapiaDtos.RevisarNotaRequest;
import com.example.backend.farmacia.dto.QuimioterapiaDtos.SolicitudQuimio;
import com.example.backend.farmacia.dto.QuimioterapiaDtos.ResumenQuimio;
import com.example.backend.farmacia.dto.QuimioterapiaDtos.SesionesSolicitud;
import com.example.backend.farmacia.dto.QuimioterapiaDtos.SolicitudQuimioDetalle;
import com.example.backend.farmacia.service.ServicioQuimioterapia;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

/**
 * Quimioterapia: las solicitudes de Oncología Médica leídas de Intelisis y su surtido con doble
 * verificación.
 */
@RestController
@RequestMapping("/api/farmacia/quimioterapia")
public class QuimioterapiaController {

    private final ServicioQuimioterapia servicio;

    public QuimioterapiaController(ServicioQuimioterapia servicio) {
        this.servicio = servicio;
    }

    /** Surtidas: sin filtros, las últimas 30; con dia (AAAA-MM-DD) y/o buscar (folio, expediente o nombre). */
    @GetMapping
    public ResponseEntity<List<QuimioResponse>> recientes(@RequestParam(required = false) LocalDate dia,
                                                         @RequestParam(required = false) String buscar) {
        return ResponseEntity.ok(servicio.recientes(dia, buscar));
    }

    // El paciente no puede pasar hoy: nueva fecha que dio Oncología Médica y el motivo.
    @PostMapping("/solicitudes/{folio}/reprogramar")
    public ResponseEntity<SolicitudQuimio> reprogramar(@PathVariable String folio, @RequestBody ReprogramarQuimioRequest request,
                                                       Authentication authentication) {
        return ResponseEntity.ok(servicio.reprogramar(folio, request, authentication.getName()));
    }

    // El médico cambió la nota después de surtir: Farmacia lo revisó (se aplicó, se devolvió…) y el aviso se quita.
    @PostMapping("/solicitudes/{folio}/nota-revisada")
    public ResponseEntity<SolicitudQuimioDetalle> revisarNota(@PathVariable String folio, @RequestBody RevisarNotaRequest request,
                                                              Authentication authentication) {
        return ResponseEntity.ok(servicio.revisarNota(folio, request, authentication.getName()));
    }

    // Sesiones ya surtidas de una solicitud (una solicitud puede cubrir varios ciclos).
    @GetMapping("/solicitudes/{folio}")
    public ResponseEntity<SesionesSolicitud> sesiones(@PathVariable String folio) {
        return ResponseEntity.ok(servicio.sesiones(folio));
    }

    // Solicitudes de Oncología Médica de Intelisis: POR_SURTIR, HOY, CON_PENDIENTES, SURTIDAS o todas;
    // con texto, rango de fechas (AAAA-MM-DD) y médico opcionales.
    @GetMapping("/intelisis")
    public ResponseEntity<List<SolicitudQuimio>> solicitudes(@RequestParam(required = false) String filtro,
                                                             @RequestParam(required = false) String buscar,
                                                             @RequestParam(required = false) LocalDate desde,
                                                             @RequestParam(required = false) LocalDate hasta,
                                                             @RequestParam(required = false) String medico) {
        return ResponseEntity.ok(servicio.solicitudes(filtro, buscar, desde, hasta, medico));
    }

    // Historial de cualquier año, leído de Intelisis: solo consulta y reprogramar (no se surte desde aquí).
    @GetMapping("/historial")
    public ResponseEntity<List<SolicitudQuimio>> historial(@RequestParam(required = false) LocalDate desde,
                                                           @RequestParam(required = false) LocalDate hasta,
                                                           @RequestParam(required = false) String buscar) {
        return ResponseEntity.ok(servicio.historial(desde, hasta, buscar));
    }

    // Números del día (recuadros y pastillas de filtro).
    @GetMapping("/resumen")
    public ResponseEntity<ResumenQuimio> resumen() {
        return ResponseEntity.ok(servicio.resumen());
    }

    // Médicos con solicitudes en los últimos 6 meses (filtro).
    @GetMapping("/medicos")
    public ResponseEntity<List<String>> medicos() {
        return ResponseEntity.ok(servicio.medicos());
    }

    // Datos extra de Intelisis para la hoja impresa con el formato "Solicitud de procedimiento".
    @GetMapping("/intelisis/{folio}/formato")
    public ResponseEntity<java.util.Map<String, String>> formato(@PathVariable String folio) {
        return ResponseEntity.ok(servicio.formatoImpresion(folio));
    }

    // Una solicitud con su nota, las claves sugeridas y el ciclo anterior del paciente.
    @GetMapping("/intelisis/{folio}")
    public ResponseEntity<SolicitudQuimioDetalle> solicitud(@PathVariable String folio, Authentication authentication) {
        return ResponseEntity.ok(servicio.solicitud(folio, authentication.getName()));
    }

    // Una clave con lo que trae cada pieza (para "+ Agregar otro medicamento"); solucion = es para una bolsa (ml).
    @GetMapping("/claves/{clave}")
    public ResponseEntity<ClaveSugerida> clave(@PathVariable String clave, @RequestParam(defaultValue = "false") boolean solucion) {
        return ResponseEntity.ok(servicio.clave(clave, solucion));
    }

    @GetMapping("/estado")
    public ResponseEntity<EstadoQuimio> estado() {
        return ResponseEntity.ok(servicio.estado());
    }

    @PostMapping
    public ResponseEntity<QuimioResponse> registrar(@RequestBody RegistrarQuimioRequest request, Authentication authentication) {
        return ResponseEntity.status(HttpStatus.CREATED).body(servicio.registrar(request, authentication.getName()));
    }
}
