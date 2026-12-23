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
    private final com.example.backend.supervision.service.ServicioCartaCanje captura;

    public TransparenciaController(ServicioTransparencia servicio, com.example.backend.supervision.service.ServicioCartaCanje captura) {
        this.servicio = servicio;
        this.captura = captura;
    }

    public record FabricanteRequest(String clave, String lote, String fabricante, String motivo) {
    }

    /** HU68 CA7: el fabricante del lote lo captura Transparencia (o el jefe general). */
    @org.springframework.web.bind.annotation.PutMapping("/fabricante")
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    public void fabricante(@org.springframework.web.bind.annotation.RequestBody FabricanteRequest r, org.springframework.security.core.Authentication auth) {
        captura.capturarFabricante(r.clave(), r.lote(), r.fabricante(), r.motivo(), auth.getName());
    }

    @GetMapping("/fabricante/historial")
    public List<com.example.backend.supervision.service.ServicioCartaCanje.CambioFabricante> historialFabricante(@RequestParam String clave, @RequestParam String lote) {
        return captura.historialFabricante(clave, lote);
    }

    @GetMapping("/recetas-clave")
    public List<ServicioTransparencia.RecetasClave> recetasClave(
            @RequestParam @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate desde,
            @RequestParam @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate hasta,
            @RequestParam(required = false) String clave) {
        return servicio.recetasPorClave(desde, hasta, clave);
    }

    @GetMapping("/recetas-clave/lotes")
    public List<ServicioTransparencia.LoteEntregado> recetasLotes(
            @RequestParam @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate desde,
            @RequestParam @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate hasta,
            @RequestParam String clave) {
        return servicio.lotesEntregados(desde, hasta, clave);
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
                                                                  @RequestParam(required = false) String grupo, @RequestParam(required = false) String tipoCompra) {
        if (mes < 1 || mes > 12 || anio < 2020 || anio > 2100) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST, "Elige un mes válido");
        }
        return servicio.comprasDelMes(anio, mes, grupo, tipoCompra);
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
