package com.example.backend.farmacia.dto;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/** Historial de la cama (últimos 7 días): lo que tocaba surtir cada día y cómo quedó. */
@Getter
@AllArgsConstructor
public class HistorialCamaResponse {
    private int idIngreso;
    private String espacio;
    private String paciente;
    private String expediente;
    // Del más reciente (hoy) al más antiguo; solo los días con algo indicado.
    private List<Dia> dias;
    // Todas las indicaciones de medicamento desde que ingresó (activas y suspendidas), de la más nueva a la más vieja.
    private List<Indicacion> indicaciones;

    /**
     * Un día: sus renglones como en el carrito de ese día. surtidasDespues = claves que quedaron
     * pendientes ese día pero se surtieron un día posterior (ya no se ofrecen para surtir).
     */
    public record Dia(LocalDate dia, List<LineaCarrito> lineas, Set<String> surtidasDespues) {
    }

    /** Una indicación de Intelisis: cuándo se indicó, si sigue activa y cuántas piezas de esa clave se han surtido en la estancia. */
    public record Indicacion(java.time.LocalDateTime indicado, String clave, String medicamento, String posologia, boolean activo,
                             java.time.LocalDateTime suspendido, Integer folio, int piezasSurtidas, List<Surtido> surtidos,
                             // La que escribió el médico; clave es la que se surte (cambia si se usó "Cambiar clave").
                             String claveIndicada) {
    }

    /** Una entrega de esa clave en la estancia: de qué día es su hoja, cuándo se capturó, piezas (sin lo devuelto) y quién la dio. */
    public record Surtido(LocalDate dia, java.time.LocalDateTime registrado, int piezas, String usuario) {
    }
}
