package com.example.backend.farmacia.controller;

import com.example.backend.farmacia.service.ServicioDocumentosFirmados;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * HU61: documentos firmados. Almacén sube las actas (/api/almacen/...) y Farmacia los vales de despacho (/api/farmacia/...);
 * las dos áreas y Supervisión los consultan y descargan.
 */
@RestController
@RequestMapping({"/api/almacen/documentos-firmados", "/api/farmacia/documentos-firmados"})
public class DocumentosFirmadosController {

    private final ServicioDocumentosFirmados servicio;

    public DocumentosFirmadosController(ServicioDocumentosFirmados servicio) {
        this.servicio = servicio;
    }

    /** referenciaId → documento (el más reciente), de ACTA o DESPACHO. */
    @GetMapping
    public Map<Long, ServicioDocumentosFirmados.Documento> deTipo(@RequestParam String tipo) {
        return servicio.deTipo(tipo);
    }

    @GetMapping("/todos")
    public List<ServicioDocumentosFirmados.Documento> todos() {
        return servicio.lista(null);
    }

    @GetMapping("/pendientes")
    public List<ServicioDocumentosFirmados.Pendiente> pendientes(Authentication authentication) {
        return servicio.pendientes(authentication.getName());
    }

    @PostMapping("/{tipo}/{referenciaId}")
    public ResponseEntity<ServicioDocumentosFirmados.Documento> subir(@PathVariable String tipo, @PathVariable long referenciaId,
                                                                      @RequestPart("documento") MultipartFile documento,
                                                                      HttpServletRequest request, Authentication authentication) {
        // Cada área sube lo suyo: el acta la firma Almacén al recibirla; el vale, Farmacia al recibir el despacho.
        boolean almacen = request.getRequestURI().startsWith("/api/almacen/");
        if ("CANJE".equals(tipo)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Los documentos del canje se suben desde su expediente");
        if (almacen != "ACTA".equals(tipo)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, almacen ? "Almacén sube las actas firmadas" : "Farmacia sube los vales de despacho firmados");
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(servicio.subir(tipo, referenciaId, documento, authentication.getName()));
    }

    @GetMapping("/archivo/{id}")
    public ResponseEntity<byte[]> archivo(@PathVariable long id) {
        ServicioDocumentosFirmados.Archivo a = servicio.archivo(id);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(a.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(a.nombre(), StandardCharsets.UTF_8).build().toString())
                .body(a.contenido());
    }
}
