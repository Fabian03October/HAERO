package com.example.backend.farmacia.dto;

import lombok.Getter;
import lombok.Setter;

import java.util.List;

/** HU28: entrega de una receta, o una entrega más que completa una receta parcial (HU29). */
@Getter
@Setter
public class RegistrarEntregaRequest {
    private String folioReceta;
    private PacienteRequest paciente;
    private List<ClaveRecetaRequest> claves;
    private List<CajaEntregaRequest> cajas;
    // Si al paciente ya se le entregó alguna de estas claves en los últimos días: por qué se entrega otra vez.
    private String justificacionRepetida;
    // Ventanilla: por qué se entrega más de lo que alcanza para 2 meses (lo pide la pantalla, se guarda tal cual).
    private String justificacionDosMeses;
    // Ventanilla: claves cuya cantidad indicada corrigió el despachador (Intelisis no dice si son cajas o piezas).
    private String correccionIndicada;
    // Día en que de verdad se surtió (vacío = hoy); si se captura después, queda registrado como cambio de fecha.
    private java.time.LocalDate fecha;
    // La receta se cerró como cancelada en Devoluciones por error (ej. se capturaron 59 y eran 60): se reabre y se surte.
    private boolean reabrirCancelada;
    // Claves de la receta de Intelisis que se quitaron a propósito, con el motivo: ya no se vuelven a proponer.
    private List<ClaveQuitadaRequest> quitadas;
}
