package com.example.backend.almacen.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "existencia")
@Getter
@Setter
public class Existencia {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne
    @JoinColumn(name = "lote_id", nullable = false)
    private Lote lote;

    @Column(nullable = false, length = 40)
    private String ubicacion;

    @Column(name = "cantidad_cajas", nullable = false)
    private Integer cantidadCajas = 0;

    // Estas cajas están en red fría (V82). Un lote puede tener en el mismo estante un renglón con y otro sin ella.
    @Column(name = "red_fria", nullable = false)
    private boolean redFria;

    // Bloqueo optimista: evita que dos despachos simultáneos pisen las cajas.
    @Version
    private Long version;
}
