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

    public AuditoriaController(ServicioAuditoria servicio) {
        this.servicio = servicio;
    }

    @GetMapping("/consumo-fuente")
    public List<ServicioAuditoria.ConsumoFuente> consumoPorFuente(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
            @RequestParam(required = false) String area, @RequestParam(required = false) String clave,
            @RequestParam(required = false) String fuente) {
        return servicio.consumoPorFuente(desde, hasta, area, clave, fuente);
    }
}
