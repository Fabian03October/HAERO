package com.example.backend.supervision.controller;

import com.example.backend.almacen.dto.RotacionResponse;
import com.example.backend.almacen.service.ServicioRotacion;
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
    private final ServicioRotacion rotacion;

    public AuditoriaController(ServicioAuditoria servicio, ServicioRotacion rotacion) {
        this.servicio = servicio;
        this.rotacion = rotacion;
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

    @GetMapping("/desabasto")
    public List<ServicioAuditoria.Desabasto> desabasto(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
            @RequestParam(required = false) String area, @RequestParam(required = false) String clave) {
        ServicioAuditoria.validarPeriodo(desde, hasta);
        return servicio.desabasto(desde, hasta, area, clave);
    }

    @GetMapping("/pacientes/desabasto")
    public List<ServicioAuditoria.PacienteDesabasto> pacientesDesabasto(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
            @RequestParam(required = false) String area, @RequestParam String clave) {
        ServicioAuditoria.validarPeriodo(desde, hasta);
        return servicio.pacientesDesabasto(desde, hasta, area, clave);
    }

    /**
     * HU65 CA3: claves de Almacén cuya existencia alcanza para 6 meses o más de su CPM (mismo cálculo que "CPM por
     * clave"), y las que tienen existencia pero ningún consumo.
     */
    @GetMapping("/sobreabasto")
    public List<RotacionResponse> sobreabasto() {
        return rotacion.listar().stream()
                .filter(r -> "SOBREABASTO".equals(r.getEstado()) || ("SIN_CONSUMO".equals(r.getEstado()) && r.getExistenciaActual() > 0))
                .toList();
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
