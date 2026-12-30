package com.example.backend.supervision.controller;

import com.example.backend.supervision.service.ServicioAlertasAuditoria;
import com.example.backend.supervision.service.ServicioBitacora;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

/**
 * Auditoría (solo Supervisión, ver SecurityConfig): bitácoras, responsables, errores por químico y alertas.
 * La bitácora de consultas puede traer nombres de pacientes (lo que se buscó), por eso va bajo /pacientes.
 */
@RestController
@RequestMapping("/api/supervision")
public class BitacoraController {

    private final ServicioBitacora servicio;
    private final ServicioAlertasAuditoria alertas;
    private final com.example.backend.farmacia.service.ServicioResponsables responsables;

    public BitacoraController(ServicioBitacora servicio, ServicioAlertasAuditoria alertas,
                              com.example.backend.farmacia.service.ServicioResponsables responsables) {
        this.responsables = responsables;
        this.servicio = servicio;
        this.alertas = alertas;
    }

    @GetMapping("/bitacora")
    public ServicioBitacora.Resultado movimientos(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
            @RequestParam(required = false) Long usuario, @RequestParam(required = false) String area,
            @RequestParam(required = false) String tipo, @RequestParam(required = false) String clave,
            @RequestParam(required = false) String lote) {
        return servicio.movimientos(desde, hasta, usuario, area, tipo, clave, lote);
    }

    @GetMapping("/bitacora/personas")
    public List<ServicioBitacora.Persona> personas() {
        return servicio.personas();
    }

    @GetMapping("/bitacora/usuarios")
    public List<ServicioBitacora.CambioUsuario> usuarios(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta) {
        return servicio.usuarios(desde, hasta);
    }

    @GetMapping("/pacientes/bitacora-consultas")
    public List<ServicioBitacora.Consulta> consultas(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
            @RequestParam(required = false) Long usuario) {
        return servicio.consultas(desde, hasta, usuario);
    }

    @GetMapping("/responsables")
    public List<ServicioBitacora.Responsable> responsables() {
        return servicio.responsables();
    }

    @GetMapping("/responsables/historial")
    public List<ServicioBitacora.PeriodoResponsable> historialResponsable(@RequestParam String clave) {
        return servicio.historialResponsable(clave);
    }

    /** Quién contó sus claves cada día, quién no y qué contestó. */
    @GetMapping("/responsables/conteo-por-dia")
    public List<com.example.backend.farmacia.service.ServicioResponsables.ConteoDelDia> conteoPorDia(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta) {
        com.example.backend.supervision.service.ServicioAuditoria.validarPeriodo(desde, hasta);
        return responsables.conteoPorDia(desde, hasta);
    }

    @GetMapping("/errores")
    public List<ServicioAlertasAuditoria.ErroresQuimico> errores(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta) {
        return alertas.erroresPorQuimico(desde, hasta);
    }

    @GetMapping("/errores/casos")
    public List<ServicioAlertasAuditoria.Caso> casos(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
            @RequestParam(required = false) Long usuario) {
        return alertas.casos(desde, hasta, usuario);
    }

    @GetMapping("/alertas")
    public List<ServicioAlertasAuditoria.Alerta> alertas() {
        return alertas.alertas();
    }

    public record RevisionRequest(String llave, String resultado, String nota) {
    }

    /** Seguimiento: la auditora (o el jefe general) anota qué se hizo con una alerta. */
    @org.springframework.web.bind.annotation.PostMapping("/alertas/revision")
    public ServicioAlertasAuditoria.Alerta revisar(@org.springframework.web.bind.annotation.RequestBody RevisionRequest r,
                                                   org.springframework.security.core.Authentication auth) {
        return alertas.revisar(r.llave(), r.resultado(), r.nota(), auth.getName());
    }

    @GetMapping("/alertas/revision")
    public List<ServicioAlertasAuditoria.RevisionGuardada> historialRevision(@RequestParam String llave) {
        return alertas.historialRevision(llave);
    }

    @GetMapping("/alertas/revisadas")
    public List<ServicioAlertasAuditoria.RevisionGuardada> revisadas(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta) {
        return alertas.revisadas(desde, hasta);
    }

    @GetMapping("/quimicos/{id}/ficha")
    public ServicioBitacora.Ficha ficha(@org.springframework.web.bind.annotation.PathVariable long id,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta) {
        return servicio.ficha(id, desde, hasta);
    }
}
