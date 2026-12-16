package com.example.backend.farmacia.entity;

import com.example.backend.usuarios.entity.Usuario;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Tabla farmacia_hoja_baja. Hoy ServicioBajaArea, ServicioHojasCarrito la lee y escribe con SQL directo
 * (JdbcTemplate); esta clase documenta sus columnas y relaciones para usarla con JPA.
 * Generada de la estructura real de la base (Flyway); las llaves foráneas viven en las migraciones.
 */
@Entity
@Table(name = "farmacia_hoja_baja")
@Getter
@Setter
public class FarmaciaHojaBaja {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "folio", nullable = false)
    private Integer folio;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "receta_id", nullable = false, foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
    private Receta receta;

    @Column(name = "dia", nullable = false)
    private LocalDate dia;

    @Column(name = "central", nullable = false, length = 10)
    private String central;

    @Column(name = "espacio", length = 10)
    private String espacio;

    @Column(name = "fecha", nullable = false)
    private LocalDateTime fecha;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "usuario_id", nullable = false, foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
    private Usuario usuario;

    // Folio consecutivo de Hospitalización en el año (uno por hoja de paciente y día); null en Quimio y Quirófano.
    @Column(name = "folio_anual")
    private Integer folioAnual;

    @Column(name = "folio_anio")
    private Integer folioAnio;

    // M, V o D: el folio es de la serie de ese turno.
    @Column(name = "folio_turno", columnDefinition = "char(1)")
    private String folioTurno;

    // Hospitalización: el despacho (cierre de carrito) de esta hoja; solo lleva lo de ese despacho. Null: toda la receta
    // (Quimio, Quirófano y las hojas de antes de que existiera el cierre).
    @Column(name = "cierre")
    private java.time.LocalDateTime cierre;
}
