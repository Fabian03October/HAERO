package com.example.backend.farmacia.controller;

import com.example.backend.farmacia.service.ServicioCambioClave;
import com.example.backend.farmacia.service.ServicioCambioClave.CambioClaveRequest;
import com.example.backend.farmacia.service.ServicioCambioClave.ClaveHermana;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** "Cambiar clave" cuando el médico escribió una clave que no es (Hospitalización, Ventanilla). */
@RestController
@RequestMapping("/api/farmacia/claves")
public class CambioClaveController {

    private final ServicioCambioClave servicio;

    public CambioClaveController(ServicioCambioClave servicio) {
        this.servicio = servicio;
    }

    /** La misma clave con sus otras terminaciones (.00, .01, .02) y sus piezas en Farmacia. */
    @GetMapping("/hermanas")
    public ResponseEntity<List<ClaveHermana>> hermanas(@RequestParam String clave) {
        return ResponseEntity.ok(servicio.hermanas(clave));
    }

    /** Por cada clave sin existencia (o fuera del catálogo), la hermana que sí tiene: "¿Será la .01?". */
    @PostMapping("/sugerencias")
    public ResponseEntity<Map<String, ClaveHermana>> sugerencias(@RequestBody List<String> claves) {
        return ResponseEntity.ok(servicio.sugerencias(claves));
    }

    @PostMapping("/cambiar")
    public ResponseEntity<Void> cambiar(@RequestBody CambioClaveRequest request, Authentication authentication) {
        servicio.cambiar(request, authentication.getName());
        return ResponseEntity.noContent().build();
    }
}
