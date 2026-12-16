package com.example.backend.farmacia.entity;

import com.example.backend.usuarios.entity.Usuario;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** Cada entrega de una receta: la primera o las que la completan (HU28, HU29). */
@Entity
@Table(name = "farmacia_entrega")
@Getter
@Setter
public class Entrega {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne
    @JoinColumn(name = "receta_id", nullable = false)
    private Receta receta;

    @Column(nullable = false)
    private LocalDateTime fecha = LocalDateTime.now();

    @ManyToOne
    @JoinColumn(name = "usuario_id", nullable = false)
    private Usuario usuario;

    // Baja por volumen del área (Hospitalización, Quimioterapia, Quirófano) en la que ya va. Solo
    // lectura: la asigna "terminar" con SQL.
    @Column(name = "baja_volumen_folio", insertable = false, updatable = false)
    private Integer bajaVolumenFolio;

    // Folio consecutivo del área en el año (Ventanilla y Quimioterapia); null en las demás.
    @Column(name = "folio_anual")
    private Integer folioAnual;

    @Column(name = "folio_anio")
    private Integer folioAnio;

    // M, V o D: el folio es de la serie de ese turno.
    @Column(name = "folio_turno", columnDefinition = "char(1)")
    private String folioTurno;

    // Hospitalización: el cierre de carrito en que entró (para imprimir al finalizar solo lo de ese carrito).
    @Column(name = "cierre_carrito")
    private java.time.LocalDateTime cierreCarrito;
    // Por qué se volvió a entregar una clave que el paciente ya recibió en los últimos días (Ventanilla).
    @org.hibernate.annotations.Nationalized
    @Column(name = "justificacion_repetida", length = 300)
    private String justificacionRepetida;

    // Ventanilla: por qué se entregó más de lo que alcanza para 2 meses según la indicación (V75).
    @org.hibernate.annotations.Nationalized
    @Column(name = "justificacion_dos_meses", length = 500)
    private String justificacionDosMeses;

    // Ventanilla: lo que pedía la receta y a cuánto lo corrigió el despachador, con su motivo (V77).
    @org.hibernate.annotations.Nationalized
    @Column(name = "correccion_indicada", length = 500)
    private String correccionIndicada;

    @OneToMany(mappedBy = "entrega", cascade = CascadeType.ALL)
    @OrderBy("id")
    private List<PartidaEntrega> partidas = new ArrayList<>();

    /** Folio que ve el despachador: el consecutivo del área y turno (00012-M) o, si no lleva, E-000123. */
    public String folio() {
        return folioAnual != null ? com.example.backend.farmacia.service.FoliosAnuales.texto(folioAnual, folioTurno) : folio(id);
    }

    public static String folio(Long id) {
        return id == null ? null : String.format("E-%06d", id);
    }
}
