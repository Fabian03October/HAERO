package com.example.backend.farmacia.controller;

import com.example.backend.farmacia.dto.HojaBajaResponse;
import com.example.backend.farmacia.service.ServicioAltasFarmacia;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

/** Alta por devolución de stock (lo que regresa a Farmacia, con o sin paciente) y su hoja de alta. */
@RestController
@RequestMapping("/api/farmacia/altas")
public class AltasFarmaciaController {

    private final ServicioAltasFarmacia servicio;

    public AltasFarmaciaController(ServicioAltasFarmacia servicio) {
        this.servicio = servicio;
    }

    @PostMapping
    public ResponseEntity<List<HojaBajaResponse>> registrar(@RequestBody ServicioAltasFarmacia.NuevaAlta alta, Authentication authentication) {
        return ResponseEntity.status(HttpStatus.CREATED).body(servicio.registrar(alta, authentication.getName()));
    }

    @GetMapping
    public ResponseEntity<List<ServicioAltasFarmacia.AltaResumen>> delDia(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dia) {
        return ResponseEntity.ok(servicio.delDia(dia == null ? LocalDate.now() : dia));
    }

    @GetMapping("/{folio}/hoja")
    public ResponseEntity<List<HojaBajaResponse>> hoja(@PathVariable int folio) {
        return ResponseEntity.ok(servicio.hoja(folio));
    }
}
