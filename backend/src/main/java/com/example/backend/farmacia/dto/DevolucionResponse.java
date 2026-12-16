package com.example.backend.farmacia.dto;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** Una partida devuelta (HU34). */
@Getter
@AllArgsConstructor
public class DevolucionResponse {
    private Long id;
    private String folioEntrega;
    private String clave;
    private String lote;
    private int piezas;
    private boolean danado;
    private LocalDateTime fecha;
    // RESTA (se resta en el día de la entrega) o DEVOLUCION ("Devolucion Farmacia" en el día de hoy).
    private String enResumen;
    private LocalDate diaResumen;
    // Quién devolvió: el paciente de la entrega.
    private String paciente;
    private String expediente;
    // Para ver el detalle de la devolución: a qué devolución pertenece la partida, por qué y quién la registró.
    private Long devolucionId;
    private String motivo;
    private String registro;
    private String receta;
    private String medicamento;
    private LocalDate caducidad;
    // ESCANEO, MANUAL o CARRITO: cómo se comprobó el lote de la caja que regresó.
    private String verificacion;
    private LocalDateTime fechaEntrega;
    private String entrego;
    // Estado actual de la receta (CANCELADA si se cerró y ya no se surte).
    private String estadoReceta;
}
