package com.example.backend.almacen.controller;

import com.example.backend.supervision.service.ServicioCartaCanje;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/** HU70 CA3–CA4: los canjes por carta canje que Almacén espera hoy y la factura en 0 que cierra el expediente. */
@RestController
@RequestMapping("/api/almacen/carta-canje")
public class CanjesPorCartaController {

    private final ServicioCartaCanje servicio;

    public CanjesPorCartaController(ServicioCartaCanje servicio) {
        this.servicio = servicio;
    }

    @GetMapping("/por-recibir")
    public List<ServicioCartaCanje.Expediente> porRecibir() {
        return servicio.porRecibirEnAlmacen();
    }

    @PostMapping("/{id}/factura")
    public ServicioCartaCanje.Expediente factura(@PathVariable long id, @RequestPart("documento") MultipartFile documento, Authentication auth) {
        return servicio.facturaEnCero(id, documento, auth.getName());
    }
}
