package com.example.backend.supervision.controller;

import com.example.backend.supervision.service.ServicioCartaCanje;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.util.List;

/**
 * Carta canje (HU70, HU71) para Transparencia. Lo consultan todos los de Supervisión; capturar y avanzar expedientes
 * solo la auxiliar de transparencia y el jefe general (ServicioCartaCanje.PUEDEN_CAPTURAR).
 */
@RestController
@RequestMapping("/api/supervision/transparencia/carta-canje")
public class CartaCanjeController {

    private final ServicioCartaCanje servicio;

    public CartaCanjeController(ServicioCartaCanje servicio) {
        this.servicio = servicio;
    }

    public record ContactoRequest(String correo, String contacto, String telefono, String motivo) {
    }

    public record AbrirRequest(String clave, String lote, String nota) {
    }

    public record AvanzarRequest(String etapa, LocalDate fechaPactada, String nota) {
    }

    @GetMapping("/lotes")
    public List<ServicioCartaCanje.LoteCanje> lotes(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta) {
        return servicio.lotesConCartaCanje(hasta);
    }

    @GetMapping("/proveedores-sin-correo")
    public List<ServicioCartaCanje.ProveedorSinCorreo> proveedoresSinCorreo() {
        return servicio.proveedoresSinCorreo();
    }

    @PutMapping("/proveedores/{proveedor}/contacto")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void capturarContacto(@PathVariable String proveedor, @RequestBody ContactoRequest r, Authentication auth) {
        servicio.capturarContacto(proveedor, r.correo(), r.contacto(), r.telefono(), r.motivo(), auth.getName());
    }

    @GetMapping("/proveedores/{proveedor}/historial")
    public List<ServicioCartaCanje.CambioContacto> historial(@PathVariable String proveedor) {
        return servicio.historialContacto(proveedor);
    }

    @GetMapping("/expedientes")
    public List<ServicioCartaCanje.Expediente> expedientes() {
        return servicio.expedientes(null);
    }

    @PostMapping("/expedientes")
    @ResponseStatus(HttpStatus.CREATED)
    public ServicioCartaCanje.Expediente abrir(@RequestBody AbrirRequest r, Authentication auth) {
        return servicio.abrir(r.clave(), r.lote(), r.nota(), auth.getName());
    }

    @PostMapping("/expedientes/{id}/etapas")
    public ServicioCartaCanje.Expediente avanzar(@PathVariable long id, @RequestBody AvanzarRequest r, Authentication auth) {
        return servicio.avanzar(id, r.etapa(), r.fechaPactada(), r.nota(), auth.getName());
    }

    @PostMapping("/etapas/{etapaId}/documentos")
    public ServicioCartaCanje.Expediente documento(@PathVariable long etapaId, @RequestPart("documento") MultipartFile documento, Authentication auth) {
        return servicio.subirDocumento(etapaId, documento, auth.getName());
    }
}
