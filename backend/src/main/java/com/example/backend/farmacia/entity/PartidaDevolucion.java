package com.example.backend.farmacia.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "farmacia_devolucion_partida")
@Getter
@Setter
public class PartidaDevolucion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne
    @JoinColumn(name = "devolucion_id", nullable = false)
    private Devolucion devolucion;

    @ManyToOne
    @JoinColumn(name = "entrega_partida_id", nullable = false)
    private PartidaEntrega partidaEntrega;

    @Column(nullable = false)
    private Integer piezas;

    // Lo dañado no regresa al inventario: se registra como merma (HU35).
    @Column(nullable = false)
    private boolean danado;

    public static final String ESCANEO = "ESCANEO";
    public static final String MANUAL = "MANUAL";
    // Se sacó del carrito de Hospitalización: no salió de Farmacia, no hay caja que revisar.
    public static final String CARRITO = "CARRITO";

    // Cómo se comprobó el lote de la caja: ESCANEO, MANUAL o CARRITO (null en devoluciones anteriores).
    @Column(name = "verificacion_lote", length = 10)
    private String verificacionLote;
}
