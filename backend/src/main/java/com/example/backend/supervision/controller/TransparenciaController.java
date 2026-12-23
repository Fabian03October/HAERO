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

    @GetMapping("/avance-contratos")
    public List<ServicioTransparencia.AvanceContrato> avanceContratos(
            @RequestParam @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate corte,
            @RequestParam(required = false) String grupo) {
        return servicio.avanceContratos(corte, grupo);
    }

    @GetMapping("/compras-mes")
    public List<ServicioTransparencia.CompraDelMes> comprasDelMes(@RequestParam int anio, @RequestParam int mes,
                                                                  @RequestParam(required = false) String grupo) {
        if (mes < 1 || mes > 12 || anio < 2020 || anio > 2100) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST, "Elige un mes válido");
        }
        return servicio.comprasDelMes(anio, mes, grupo);
    }

    @GetMapping("/inventario")
    public List<ServicioTransparencia.InventarioClave> inventario(@RequestParam(required = false) String clave) {
        return servicio.inventarioGenerico(clave);
    }

    @GetMapping("/inventario/lotes")
    public List<ServicioTransparencia.LoteInventario> lotes(@RequestParam String clave) {
        return servicio.lotesDeClave(clave);
    }
}
