package com.example.backend.farmacia.controller;

import com.example.backend.farmacia.dto.AltaInicialRequest;
import com.example.backend.farmacia.dto.AltaInicialResponse;
import com.example.backend.farmacia.dto.PartidaAltaInicial;
import com.example.backend.farmacia.service.ServicioEntradaDirectaFarmacia;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Entrada directa a Farmacia: lo que llega sin despacho de Almacén en SICOMED. */
@RestController
@RequestMapping("/api/farmacia/entrada-directa")
public class EntradaDirectaFarmaciaController {

    private final ServicioEntradaDirectaFarmacia servicio;

    public EntradaDirectaFarmaciaController(ServicioEntradaDirectaFarmacia servicio) {
        this.servicio = servicio;
    }

    public record EntradaDirectaRequest(List<PartidaAltaInicial> partidas, String motivo) {
    }

    @PostMapping
    public ResponseEntity<AltaInicialResponse> registrar(@RequestBody EntradaDirectaRequest body, Authentication authentication) {
        AltaInicialRequest request = new AltaInicialRequest();
        request.setPartidas(body.partidas());
        return ResponseEntity.status(HttpStatus.CREATED).body(servicio.registrar(request, body.motivo(), authentication.getName()));
    }

    @GetMapping
    public List<Map<String, Object>> recientes() {
        return servicio.recientes();
    }

    /** Todas las entradas directas de un periodo, para descargarlas en PDF o Excel. Sin fechas: todas. */
    @GetMapping("/periodo")
    public List<Map<String, Object>> periodo(@RequestParam(required = false) java.time.LocalDate desde,
                                             @RequestParam(required = false) java.time.LocalDate hasta) {
        if (desde == null && hasta == null) {
            desde = java.time.LocalDate.of(2000, 1, 1);
        }
        return servicio.entradas(desde, hasta);
    }
}
