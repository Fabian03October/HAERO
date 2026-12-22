package com.example.backend.farmacia.controller;

import com.example.backend.farmacia.service.ServicioConteoInicial;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/**
 * Conteo del inventario inicial. Misma ruta bajo Almacén y bajo Farmacia, así cada rol solo
 * toca el suyo (SecurityConfig) y Supervisión puede consultarlo para el reporte (GET).
 */
@RestController
@RequestMapping({"/api/almacen/conteo-inicial", "/api/farmacia/conteo-inicial"})
public class ConteoInicialController {

    private final ServicioConteoInicial servicio;

    private final com.example.backend.farmacia.service.ServicioCorreccionLotes correcciones;
    private final com.example.backend.farmacia.service.ServicioReporteInventario reporteInventario;
    private final com.example.backend.farmacia.service.ServicioFolioEstante folios;

    public ConteoInicialController(ServicioConteoInicial servicio, com.example.backend.farmacia.service.ServicioCorreccionLotes correcciones,
                                   com.example.backend.farmacia.service.ServicioReporteInventario reporteInventario,
                                   com.example.backend.farmacia.service.ServicioFolioEstante folios) {
        this.folios = folios;
        this.reporteInventario = reporteInventario;
        this.correcciones = correcciones;
        this.servicio = servicio;
    }

    public record Cantidad(Integer cantidad) {
    }

    @GetMapping
    public ResponseEntity<ServicioConteoInicial.Estado> estado(HttpServletRequest request) {
        return ResponseEntity.ok(servicio.estado(area(request)));
    }

    /** Lotes de una clave que Intelisis tiene en existencia, para elegir lote y caducidad. */
    @GetMapping("/codigos/{codigo}")
    public ResponseEntity<java.util.Map<String, String>> codigo(@PathVariable String codigo) {
        return ResponseEntity.ok(servicio.clavePorCodigo(codigo));
    }

    @GetMapping("/lotes")
    public ResponseEntity<java.util.List<ServicioConteoInicial.LoteIntelisis>> lotes(@RequestParam String clave) {
        return ResponseEntity.ok(servicio.lotesIntelisis(clave));
    }

    /** Almacén: piezas que debería haber de cada lote según Intelisis (menos lo que ya tiene Farmacia), para sugerirlas al contar. */
    @GetMapping("/sugeridas")
    public ResponseEntity<java.util.Map<String, Integer>> sugeridas() {
        return ResponseEntity.ok(servicio.sugeridasAlmacen());
    }

    @PostMapping("/renglones")
    public ResponseEntity<ServicioConteoInicial.Renglon> agregar(@RequestBody ServicioConteoInicial.NuevoRenglon nuevo,
                                                                 HttpServletRequest request, Authentication authentication) {
        return ResponseEntity.status(HttpStatus.CREATED).body(servicio.agregar(area(request), nuevo, authentication.getName()));
    }

    public record CorreccionGuardado(Integer cantidad, String motivo) {
    }

    /** Corregir un renglón ya guardado (piezas en Farmacia, cajas en Almacén); a la existencia solo se le suma o resta la diferencia. */
    @PutMapping("/renglones/{id}/cantidad-guardada")
    public ResponseEntity<?> corregirGuardado(@PathVariable long id, @RequestBody CorreccionGuardado c,
                                              HttpServletRequest request, Authentication authentication) {
        if (!servicio.puedeEditar(authentication.getName())) {
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.FORBIDDEN, "Solo los responsables pueden corregir el inventario inicial");
        }
        if (ServicioConteoInicial.ALMACEN.equals(area(request))) {
            return ResponseEntity.ok(servicio.corregirGuardadoAlmacen(id, c.cantidad(), c.motivo(), authentication.getName()));
        }
        return ResponseEntity.ok(correcciones.corregirConteoGuardado(id, c.cantidad(), c.motivo(), authentication.getName()));
    }

    @PutMapping("/renglones/{id}/cantidad")
    public ResponseEntity<ServicioConteoInicial.Renglon> cantidad(@PathVariable long id, @RequestBody Cantidad cantidad,
                                                                  HttpServletRequest request, Authentication authentication) {
        return ResponseEntity.ok(servicio.capturarCantidad(area(request), id, cantidad.cantidad(), authentication.getName()));
    }

    /** Verificación antes de guardar: corrige clave, lote o caducidad del renglón. */
    @PutMapping("/renglones/{id}")
    public ResponseEntity<ServicioConteoInicial.Renglon> corregir(@PathVariable long id, @RequestBody ServicioConteoInicial.Correccion correccion,
                                                                  HttpServletRequest request, Authentication authentication) {
        return ResponseEntity.ok(servicio.corregir(area(request), id, correccion, authentication.getName()));
    }

    public record Ubicacion(String ubicacion) {
    }

    /** Pasa el renglón a otro estante; si ahí ya estaba el mismo lote, se juntan y se suman las piezas. */
    @PutMapping("/renglones/{id}/ubicacion")
    public ResponseEntity<ServicioConteoInicial.Renglon> mover(@PathVariable long id, @RequestBody Ubicacion ubicacion,
                                                               HttpServletRequest request, Authentication authentication) {
        return ResponseEntity.ok(servicio.mover(area(request), id, ubicacion.ubicacion(), authentication.getName()));
    }

    public record CambioEstante(String actual, String nuevo) {
    }

    /** Cambia el nombre de un estante (todos sus renglones). Body: { actual, nuevo }; "" o null = sin estante. */
    @PutMapping("/estantes")
    public ResponseEntity<ServicioConteoInicial.Estado> renombrarEstante(@RequestBody CambioEstante cambio,
                                                                         HttpServletRequest request, Authentication authentication) {
        return ResponseEntity.ok(servicio.renombrarEstante(area(request), cambio.actual(), cambio.nuevo(), authentication.getName()));
    }

    @DeleteMapping("/renglones/{id}")
    public ResponseEntity<Void> quitar(@PathVariable long id, HttpServletRequest request, Authentication authentication) {
        servicio.quitar(area(request), id, authentication.getName());
        return ResponseEntity.noContent().build();
    }

    /** Farmacia: pasa a Existencias lo ya contado y el conteo sigue abierto. */
    @PostMapping("/guardar-contado")
    public ResponseEntity<ServicioConteoInicial.Estado> guardarContado(HttpServletRequest request, Authentication authentication) {
        return ResponseEntity.ok(servicio.guardarContado(area(request), authentication.getName()));
    }

    /** Reporte "Inventario" del conteo (con sus correcciones, quién contó, fuente e importe). Puede tardar: consulta Intelisis por lote. */
    @GetMapping("/reporte")
    public ResponseEntity<com.example.backend.farmacia.service.ServicioReporteInventario.Reporte> reporte(HttpServletRequest request) {
        return ResponseEntity.ok(reporteInventario.reporte(area(request)));
    }

    @PostMapping("/cerrar")
    public ResponseEntity<ServicioConteoInicial.Estado> cerrar(HttpServletRequest request, Authentication authentication) {
        return ResponseEntity.ok(servicio.cerrar(area(request), authentication.getName()));
    }

    /** HU58: folio de inventario de cada estante (INV-001 = el primero). */
    @GetMapping("/folios-estante")
    public java.util.Map<String, String> foliosEstante(HttpServletRequest request) {
        return folios.folios(area(request));
    }

    private static String area(HttpServletRequest request) {
        return request.getRequestURI().contains("/api/farmacia/") ? ServicioConteoInicial.FARMACIA : ServicioConteoInicial.ALMACEN;
    }
}
