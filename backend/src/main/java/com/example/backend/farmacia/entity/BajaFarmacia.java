package com.example.backend.farmacia.entity;

import com.example.backend.usuarios.entity.Usuario;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** HU35: baja por caducidad, daño o extravío, o por surtir el stock de un área. No es consumo de pacientes. */
@Entity
@Table(name = "farmacia_baja")
@Getter
@Setter
public class BajaFarmacia {

    public static final String CADUCIDAD = "CADUCIDAD";
    public static final String DANO = "DANO";
    public static final String EXTRAVIO = "EXTRAVIO";
    // Lo que se le dio a un área para su stock (ej. soluciones); el detalle dice a qué área. No es merma.
    public static final String STOCK_AREA = "STOCK_AREA";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne
    @JoinColumn(name = "farmacia_lote_id", nullable = false)
    private LoteFarmacia lote;

    @Column(nullable = false)
    private Integer piezas;

    @Column(nullable = false, length = 12)
    private String motivo;

    @Column(length = 300)
    private String detalle;

    // Si viene de lo dañado de una devolución (HU34), esa partida.
    @ManyToOne
    @JoinColumn(name = "devolucion_partida_id")
    private PartidaDevolucion partidaDevolucion;

    @Column(nullable = false)
    private LocalDateTime fecha = LocalDateTime.now();

    // Cuándo se capturó en SICOMED; "fecha" es cuándo pasó (puede ser un día anterior).
    @Column(name = "registrado_en")
    private LocalDateTime registradoEn = LocalDateTime.now();

    @ManyToOne
    @JoinColumn(name = "usuario_id", nullable = false)
    private Usuario usuario;
}
