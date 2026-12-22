package com.example.backend.farmacia.controller;

import com.example.backend.farmacia.service.ServicioResponsables;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** HU59: químicos responsables por clave. Consultar: Farmacia y Supervisión; asignar: jefa de área o jefe general. */
@RestController
@RequestMapping("/api/farmacia/responsables")
public class ResponsablesController {

    private final ServicioResponsables servicio;

    public ResponsablesController(ServicioResponsables servicio) {
        this.servicio = servicio;
    }

    @GetMapping
    public List<ServicioResponsables.Asignacion> asignaciones() {
        return servicio.asignaciones();
    }

    @GetMapping("/sin-responsable")
    public List<ServicioResponsables.ClaveSinResponsable> sinResponsable() {
        return servicio.sinResponsable();
    }

    @GetMapping("/quimicos")
    public List<ServicioResponsables.Quimico> quimicos() {
        return servicio.quimicos();
    }

    @GetMapping("/mis-por-caducar")
    public List<ServicioResponsables.LotePorCaducar> misPorCaducar(Authentication authentication) {
        return servicio.misPorCaducar(authentication.getName());
    }

    /** usuarioId null = las claves quedan sin responsable. */
    public record Cambio(Long usuarioId, List<String> claves, String motivo) {
    }

    @PutMapping
    public int asignar(@RequestBody Cambio cambio, Authentication authentication) {
        return servicio.asignar(cambio.usuarioId(), cambio.claves(), authentication.getName(), cambio.motivo());
    }
}
