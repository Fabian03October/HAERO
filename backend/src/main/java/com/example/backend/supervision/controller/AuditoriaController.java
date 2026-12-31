package com.example.backend.supervision.controller;

import com.example.backend.supervision.service.ServicioAuditoria;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

/** Reportes de auditoría (solo Supervisión, ver SecurityConfig). Lo que trae pacientes va bajo /api/supervision/pacientes. */
@RestController
@RequestMapping("/api/supervision")
public class AuditoriaController {

    private final ServicioAuditoria servicio;
    private final com.example.backend.supervision.service.ServicioCorteInventario cortes;

    public AuditoriaController(ServicioAuditoria servicio, com.example.backend.supervision.service.ServicioCorteInventario cortes) {
        this.cortes = cortes;
        this.servicio = servicio;
    }

    @GetMapping("/consumo-fuente")
    public List<ServicioAuditoria.ConsumoFuente> consumoPorFuente(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
            @RequestParam(required = false) String area, @RequestParam(required = false) String clave,
            @RequestParam(required = false) String fuente) {
        ServicioAuditoria.validarPeriodo(desde, hasta);
        return servicio.consumoPorFuente(desde, hasta, area, clave, fuente);
    }

    @GetMapping("/entradas-salidas")
    public List<ServicioAuditoria.EntradaSalida> entradasSalidas(
            @RequestParam String area,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
            @RequestParam(required = false) String clave, @RequestParam(required = false) String fuente,
            @RequestParam(required = false) String agrupar) {
        ServicioAuditoria.validarPeriodo(desde, hasta);
        return servicio.entradasSalidas(area, desde, hasta, clave, fuente, agrupar);
    }

    /** Inventario por lote al terminar ese día. */
    @GetMapping("/inventario")
    public List<ServicioAuditoria.LoteInventario> inventarioAl(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dia) {
        if (dia.isAfter(LocalDate.now())) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST, "Elige hoy o un día anterior");
        }
        return servicio.inventarioAl(dia);
    }

    /** Costo por caja y por pieza de cada clave (Intelisis, de hoy), para el inventario con monto. */
    @GetMapping("/inventario/costos")
    public List<ServicioAuditoria.Costo> costosDelInventario() {
        return servicio.costos();
    }

    /** Cortes de año guardados (31 de diciembre, 8:00 p. m.). */
    @GetMapping("/inventario/cortes")
    public List<com.example.backend.supervision.service.ServicioCorteInventario.Corte> cortes() {
        return cortes.cortes();
    }

    @GetMapping("/inventario/cortes/{id}")
    public com.example.backend.supervision.service.ServicioCorteInventario.Detalle corte(@org.springframework.web.bind.annotation.PathVariable long id) {
        return cortes.detalle(id);
    }

    /** Se guarda solo a las 8:00 p. m.; esto es por si no se pudo o hay que repetirlo. Los auxiliares no pueden (solo consultan). */
    @org.springframework.web.bind.annotation.PostMapping("/inventario/cortes")
    public com.example.backend.supervision.service.ServicioCorteInventario.Corte guardarCorte(org.springframework.security.core.Authentication auth) {
        return cortes.guardar(auth.getName());
    }

    /** Censo por estante con su folio; sin clave = todo el inventario. */
    @GetMapping("/inventario-estantes")
    public List<ServicioAuditoria.LoteEnEstante> inventarioPorEstante(@RequestParam(required = false) String clave) {
        return servicio.inventarioPorEstante(clave);
    }

    @GetMapping("/pacientes/desglose")
    public List<ServicioAuditoria.Partida> desglose(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
            @RequestParam(required = false) String area, @RequestParam(required = false) String clave,
            @RequestParam(required = false) String lote, @RequestParam(required = false) String fuente,
            @RequestParam(required = false) String paciente) {
        ServicioAuditoria.validarPeriodo(desde, hasta);
        return servicio.desglose(desde, hasta, area, clave, lote, fuente, paciente);
    }

    @GetMapping("/recetas")
    public List<ServicioAuditoria.ConteoRecetas> conteoRecetas(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta) {
        ServicioAuditoria.validarPeriodo(desde, hasta);
        return servicio.conteoRecetas(desde, hasta);
    }

    @GetMapping("/pacientes/recetas")
    public List<ServicioAuditoria.RecetaDetalle> recetas(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
            @RequestParam(required = false) String area, @RequestParam(required = false) String tipo) {
        ServicioAuditoria.validarPeriodo(desde, hasta);
        return servicio.recetas(desde, hasta, area, tipo);
    }

    /** Análisis situacional: existencia de hoy, consumo y faltas del periodo por clave, fondo, área y servicio. */
    @GetMapping("/situacion")
    public ServicioAuditoria.Situacion situacion(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta) {
        ServicioAuditoria.validarPeriodo(desde, hasta);
        return servicio.situacion(desde, hasta);
    }

    @GetMapping("/recetas-causas")
    public List<ServicioAuditoria.CausaReceta> causasRecetas(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta) {
        ServicioAuditoria.validarPeriodo(desde, hasta);
        return servicio.causasRecetas(desde, hasta);
    }

    @GetMapping("/pacientes/desabasto")
    public List<ServicioAuditoria.PacienteDesabasto> pacientesDesabasto(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
            @RequestParam(required = false) String area, @RequestParam String clave) {
        ServicioAuditoria.validarPeriodo(desde, hasta);
        return servicio.pacientesDesabasto(desde, hasta, area, clave);
    }

    @GetMapping("/caducados")
    public List<ServicioAuditoria.Caducado> caducados(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
            @RequestParam(required = false) String area, @RequestParam(required = false) String clave,
            @RequestParam(required = false) String fuente) {
        ServicioAuditoria.validarPeriodo(desde, hasta);
        return servicio.caducados(desde, hasta, area, clave, fuente);
    }
}
