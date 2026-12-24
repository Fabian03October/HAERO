package com.example.backend.farmacia.entity;

import com.example.backend.usuarios.entity.Usuario;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.Nationalized;

import java.time.LocalDateTime;

/**
 * Tabla farmacia_receta_faltante: lo que no se le entregó al paciente de una clave de la receta,
 * con el motivo, quién y cuándo. Es historial: nunca se borra ni se modifica.
 */
@Entity
@Table(name = "farmacia_receta_faltante")
@Getter
@Setter
public class RecetaFaltante {

    public static final String NO_DISPENSADA = "NO_DISPENSADA";
    public static final String PARCIAL = "PARCIAL";
    // Al cerrar una receta de antes de HAERO: lo que faltaba ya se había entregado (anotado en la hoja), no es faltante.
    public static final String ANTES_HAERO = "ANTES_HAERO";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "receta_clave_id", nullable = false)
    private ClaveReceta claveReceta;

    // La entrega en la que se registró, si en esa visita sí salieron cajas de otras claves.
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "entrega_id")
    private Entrega entrega;

    @Column(nullable = false, length = 15)
    private String tipo;

    @Column(nullable = false)
    private Integer piezas;

    @Nationalized
    @Column(nullable = false, length = 300)
    private String motivo;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "usuario_id", nullable = false)
    private Usuario usuario;

    @Column(nullable = false)
    private LocalDateTime fecha = LocalDateTime.now();
}
