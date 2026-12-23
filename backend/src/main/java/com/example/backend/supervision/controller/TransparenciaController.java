package com.example.backend.supervision.controller;

import com.example.backend.supervision.service.ServicioTransparencia;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Reportes de Transparencia (solo Supervisión, ver SecurityConfig). Sin datos de pacientes. */
@RestController
@RequestMapping("/api/supervision/transparencia")
public class TransparenciaController {

    private final ServicioTransparencia servicio;

    public TransparenciaController(ServicioTransparencia servicio) {
        this.servicio = servicio;
    }

    @GetMapping("/datos-compra")
    public List<ServicioTransparencia.DatosCompraLote> datosCompra(@RequestParam(required = false) String clave) {
        return servicio.datosCompraPorLote(clave);
    }

    @GetMapping("/estado")
    public ServicioTransparencia.Estado estado() {
        return servicio.estado();
    }
}
