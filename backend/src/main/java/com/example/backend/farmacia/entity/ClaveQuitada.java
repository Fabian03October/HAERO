package com.example.backend.farmacia.entity;

import com.example.backend.usuarios.entity.Usuario;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.Nationalized;

import java.time.LocalDateTime;

/**
 * Tabla farmacia_receta_clave_quitada: clave de la receta de Intelisis que Farmacia quitó a propósito en Ventanilla
 * (el médico se equivocó, no corresponde…). Con esto ya no se vuelve a proponer al surtir lo que falta.
 */
@Entity
@Table(name = "farmacia_receta_clave_quitada")
@Getter
@Setter
public class ClaveQuitada {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "receta_id", nullable = false)
    private Receta receta;

    @Column(nullable = false, length = 30)
    private String clave;

    @Nationalized
    @Column(nullable = false, length = 300)
    private String motivo;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "usuario_id", nullable = false)
    private Usuario usuario;

    @Column(nullable = false)
    private LocalDateTime fecha = LocalDateTime.now();
}
