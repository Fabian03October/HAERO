package com.example.backend.farmacia.controller;

import com.example.backend.farmacia.dto.LoteTrazableResponse;
import com.example.backend.farmacia.dto.TrazabilidadResponse;
import com.example.backend.farmacia.service.ServicioTrazabilidad;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

/** HU33: trazabilidad de lote a paciente (y de paciente a lotes). */
@RestController
@RequestMapping("/api/farmacia/trazabilidad")
public class TrazabilidadController {

    private final ServicioTrazabilidad servicio;

    public TrazabilidadController(ServicioTrazabilidad servicio) {
        this.servicio = servicio;
    }

    @GetMapping
    public ResponseEntity<TrazabilidadResponse> consultar(@RequestParam(required = false) String lote,
                                                          @RequestParam(required = false) String clave,
                                                          @RequestParam(required = false) String expediente,
                                                          @RequestParam(required = false) String paciente,
                                                          @RequestParam(required = false) String receta,
                                                          @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
                                                          @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
                                                          Authentication authentication) {
        // Almacén ve el recorrido del medicamento, no a los pacientes (solo Farmacia y Supervisión).
        boolean soloAlmacen = authentication.getAuthorities().stream().anyMatch(a -> "ROLE_ALMACEN".equals(a.getAuthority()));
        if (soloAlmacen) {
            boolean porPaciente = (receta != null && !receta.isBlank()) || (paciente != null && !paciente.isBlank())
                    || (expediente != null && !expediente.isBlank());
            if (porPaciente) {
                throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN,
                        "Almacén consulta por lote, clave u orden de suministro; los pacientes solo los ven Farmacia y Supervisión");
            }
            return ResponseEntity.ok(sinPacientes(servicio.porLote(lote, clave, desde, hasta, authentication.getName())));
        }
        if (receta != null && !receta.isBlank()) {
            return ResponseEntity.ok(servicio.porReceta(receta, authentication.getName()));
        }
        if (paciente != null && !paciente.isBlank()) {
            return ResponseEntity.ok(servicio.porPaciente(paciente, desde, hasta, authentication.getName()));
        }
        if (expediente != null && !expediente.isBlank()) {
            return ResponseEntity.ok(servicio.porExpediente(expediente, desde, hasta, authentication.getName()));
        }
        return ResponseEntity.ok(servicio.porLote(lote, clave, desde, hasta, authentication.getName()));
    }

    // Lotes de un medicamento (clave o nombre) o de un número de lote, en SICOMED y en Intelisis.
    @GetMapping("/lotes")
    public ResponseEntity<List<LoteTrazableResponse>> lotes(@RequestParam String q) {
        return ResponseEntity.ok(servicio.buscarLotes(q));
    }

    /** Las entregas sin nombre ni expediente del paciente; lo demás (fecha, área, piezas, folio) se queda. */
    static TrazabilidadResponse sinPacientes(TrazabilidadResponse r) {
        TrazabilidadResponse copia = new TrazabilidadResponse(r.getModo(), r.getValor(), r.getRecorrido(), ocultar(r.getEntregas()), r.getAviso(),
                r.getCompras(), r.getExistencias());
        copia.setFinanciamiento(r.getFinanciamiento());
        copia.setConsumosIntelisis(ocultar(r.getConsumosIntelisis()));
        return copia;
    }

    private static List<com.example.backend.farmacia.dto.EntregaPacienteResponse> ocultar(List<com.example.backend.farmacia.dto.EntregaPacienteResponse> entregas) {
        return entregas == null ? List.of() : entregas.stream().map(e -> new com.example.backend.farmacia.dto.EntregaPacienteResponse(e.getFecha(), e.getFolio(),
                "Paciente (solo Farmacia)", null, e.getClave(), e.getLote(), e.getPiezas(), e.getDespachador(), e.getFuente(),
                null, e.getFinanciamiento(), e.getArea())).toList();
    }
}
