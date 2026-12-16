package com.example.backend.farmacia.controller;

import com.example.backend.farmacia.service.ServicioActasCaducos;
import com.example.backend.farmacia.service.ServicioActasCaducos.Acta;
import com.example.backend.farmacia.service.ServicioActasCaducos.Pendiente;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Acta de caducados y dañados: Farmacia la crea y consulta; Almacén la consulta y la recibe. */
@RestController
public class ActasCaducosController {

    private final ServicioActasCaducos servicio;

    public ActasCaducosController(ServicioActasCaducos servicio) {
        this.servicio = servicio;
    }

    @GetMapping("/api/farmacia/actas-caducos/pendientes")
    public ResponseEntity<List<Pendiente>> pendientes() {
        return ResponseEntity.ok(servicio.pendientes());
    }

    @GetMapping({"/api/farmacia/actas-caducos", "/api/almacen/actas-caducos"})
    public ResponseEntity<List<Acta>> actas() {
        return ResponseEntity.ok(servicio.actas());
    }

    @GetMapping({"/api/farmacia/actas-caducos/{id}", "/api/almacen/actas-caducos/{id}"})
    public ResponseEntity<Acta> acta(@PathVariable long id) {
        return ResponseEntity.ok(servicio.acta(id));
    }

    @PostMapping("/api/farmacia/actas-caducos")
    public ResponseEntity<Acta> crear(@RequestBody ServicioActasCaducos.CrearActaRequest request, Authentication authentication) {
        return ResponseEntity.status(HttpStatus.CREATED).body(servicio.crear(request, authentication.getName()));
    }

    @PostMapping("/api/almacen/actas-caducos/{id}/recibir")
    public ResponseEntity<Acta> recibir(@PathVariable long id, @RequestBody(required = false) ServicioActasCaducos.RecibirActaRequest request,
                                        Authentication authentication) {
        return ResponseEntity.ok(servicio.recibir(id, request, authentication.getName()));
    }

    // Deshacer un acta mal armada (todo Farmacia, por SecurityConfig; queda quién, cuándo y por qué).
    @PostMapping("/api/farmacia/actas-caducos/{id}/deshacer")
    public ResponseEntity<Acta> deshacer(@PathVariable long id, @RequestBody ServicioActasCaducos.DeshacerActaRequest request,
                                         Authentication authentication) {
        return ResponseEntity.ok(servicio.deshacer(id, request, authentication.getName()));
    }
}
