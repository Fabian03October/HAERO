package com.example.backend.farmacia.controller;

import com.example.backend.farmacia.service.ServicioCenso;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

/** Censo de folios internos de Farmacia, por área (VENTANILLA, QUIMIOTERAPIA, HOSPITALIZACION) o todas. */
@RestController
@RequestMapping("/api/farmacia/censo")
public class CensoController {

    private final ServicioCenso servicio;

    public CensoController(ServicioCenso servicio) {
        this.servicio = servicio;
    }

    @GetMapping
    public ResponseEntity<List<ServicioCenso.RenglonCenso>> censo(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
                                                                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
                                                                  @RequestParam(required = false) String area) {
        return ResponseEntity.ok(servicio.censo(desde, hasta == null ? desde : hasta, area));
    }
}
