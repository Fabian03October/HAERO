package com.example.backend.almacen.controller;

import com.example.backend.almacen.dto.CaducadoResponse;
import com.example.backend.almacen.dto.CanjeRequest;
import com.example.backend.almacen.dto.CanjeResponse;
import com.example.backend.almacen.dto.MoverCaducadoRequest;
import com.example.backend.almacen.dto.MovimientoResponse;
import com.example.backend.almacen.service.ServicioMovimientosEspeciales;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Movimientos especiales de Almacen: canjes (HU18), caducados (HU19) y
 * prestamos/transferencias (HU20).
 */
@RestController
@RequestMapping("/api/almacen")
public class MovimientosEspecialesController {

    private final ServicioMovimientosEspeciales servicio;

    public MovimientosEspecialesController(ServicioMovimientosEspeciales servicio) {
        this.servicio = servicio;
    }

    @GetMapping("/canjes")
    public ResponseEntity<List<CanjeResponse>> listarCanjes() {
        return ResponseEntity.ok(servicio.listarCanjes());
    }

    @PostMapping("/canjes")
    public ResponseEntity<CanjeResponse> registrarCanje(@RequestBody CanjeRequest request, Authentication authentication) {
        return ResponseEntity.status(HttpStatus.CREATED).body(servicio.registrarCanje(request, authentication.getName()));
    }

    @GetMapping("/caducados")
    public ResponseEntity<List<CaducadoResponse>> listarCaducados(@RequestParam(defaultValue = "false") boolean pendientes) {
        try {
            servicio.apartarVencidos();
        } catch (org.springframework.dao.OptimisticLockingFailureException yaLoHizoOtro) {
            // A la misma hora lo estaba haciendo la tarea de las 00:00; la lista sale igual.
        }
        return ResponseEntity.ok(servicio.listarCaducados(pendientes));
    }

    @PostMapping("/caducados")
    public ResponseEntity<CaducadoResponse> moverACaducados(@RequestBody MoverCaducadoRequest request, Authentication authentication) {
        return ResponseEntity.ok(servicio.moverACaducados(request.getLoteId(), authentication.getName()));
    }

    // HU36: ajuste por conteo físico, con motivo.
    @PostMapping("/ajustes")
    public ResponseEntity<MovimientoResponse> ajustar(@RequestBody com.example.backend.almacen.dto.AjusteRequest request,
                                                      Authentication authentication) {
        return ResponseEntity.status(HttpStatus.CREATED).body(servicio.ajustar(request, authentication.getName()));
    }

    // HU37: mover cajas de un lote a otra ubicación.
    @PostMapping("/reubicaciones")
    public ResponseEntity<MovimientoResponse> reubicar(@RequestBody com.example.backend.almacen.dto.ReubicacionRequest request,
                                                       Authentication authentication) {
        return ResponseEntity.status(HttpStatus.CREATED).body(servicio.reubicar(request, authentication.getName()));
    }

    @GetMapping("/movimientos-externos")
    public ResponseEntity<List<MovimientoResponse>> listarExternos() {
        return ResponseEntity.ok(servicio.listarExternos());
    }

    // El alta de préstamos y transferencias ahora pide su documento PDF y va por
    // ExpedientesExternosController (POST /api/almacen/expedientes-externos).
}
