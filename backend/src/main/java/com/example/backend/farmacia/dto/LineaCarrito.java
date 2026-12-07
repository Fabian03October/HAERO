package com.example.backend.farmacia.dto;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.LocalDateTime;

/** Un medicamento indicado del paciente (agrupado por clave) en el carrito del día. */
@Getter
@AllArgsConstructor
public class LineaCarrito {
    private String clave;
    private String medicamento;
    // Clave del catálogo de SICOMED; si no, solo se muestra (no se puede surtir por escaneo).
    private boolean enCatalogo;
    // Referencia para el despachador (la cantidad la captura él): "1 GRAMO INTRAVENOSA c/8 horas".
    private String posologia;
    private Integer dosis24h;
    private int entregadas;
    // PENDIENTE, SURTIDO o SUSPENDIDO (se canceló después de meterlo al carrito).
    private String estado;
    private LocalDateTime indicadoEn;
    // Lotes entregados hoy: "A123 (3), B456 (1)".
    private String lotes;
    // Se indicó hoy después de la hora de corte (1:00 p.m.): se surte si urge; si no, mañana.
    private boolean despuesDelCierre;
    // Se indicó ayer y no se surtió.
    private boolean pendienteDeAyer;
    // Hoy le cambiaron la dosis, la vía o la frecuencia (solo aviso).
    private boolean modificado;
    // Cuándo y qué médico lo canceló, si se canceló.
    private LocalDateTime canceladoEn;
    private String canceladoPor;
    // Piezas del día: dosis ÷ lo que trae cada pieza × dosis en 24 h (null si no se puede saber; entonces vale dosis24h).
    private Integer piezasDia;
    // Piezas de esta clave ya surtidas hoy en un carrito terminado (otra tanda): solo para avisar, no bloquea.
    private int surtidasAntes;
    // Es una solución (infusión): admite surtir aditivos (ej. cloruro de potasio).
    private boolean solucion;
    // La clave que escribió el médico (null si no trae); si no es igual a "clave", Farmacia la cambió.
    private String claveIndicada;
}
