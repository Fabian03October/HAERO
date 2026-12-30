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

    /** HU60: mis lotes para contar, con los conteos de hoy. */
    @GetMapping("/mi-conteo")
    public List<ServicioResponsables.LoteAContar> miConteo(Authentication authentication) {
        return servicio.miConteo(authentication.getName());
    }

    public record Conteo(long loteId, int numero, int cantidad) {
    }

    @PutMapping("/mi-conteo")
    public ServicioResponsables.LoteAContar contar(@RequestBody Conteo conteo, Authentication authentication) {
        return servicio.contar(authentication.getName(), conteo.loteId(), conteo.numero(), conteo.cantidad());
    }

    public record Respuesta(String respuesta, String motivo) {
    }

    /** Lo que contestó hoy a la pregunta del Inicio (respuesta null = aún nada). */
    @GetMapping("/mi-conteo/respuesta")
    public Respuesta respuestaDeHoy(Authentication authentication) {
        return new Respuesta(servicio.respuestaDeHoy(authentication.getName()), null);
    }

    @PostMapping("/mi-conteo/respuesta")
    public Respuesta responder(@RequestBody Respuesta r, Authentication authentication) {
        servicio.responder(authentication.getName(), r.respuesta(), r.motivo());
        return r;
    }

    @GetMapping("/conteos")
    public List<ServicioResponsables.ConteoRegistrado> conteos(
            @RequestParam(required = false) @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate desde,
            @RequestParam(required = false) @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate hasta) {
        java.time.LocalDate fin = hasta == null ? java.time.LocalDate.now() : hasta;
        return servicio.conteos(desde == null ? fin.minusDays(30) : desde, fin);
    }

    /** usuarioId null = las claves quedan sin responsable. */
    public record Cambio(Long usuarioId, List<String> claves, String motivo) {
    }

    @PutMapping
    public int asignar(@RequestBody Cambio cambio, Authentication authentication) {
        return servicio.asignar(cambio.usuarioId(), cambio.claves(), authentication.getName(), cambio.motivo());
    }
}
