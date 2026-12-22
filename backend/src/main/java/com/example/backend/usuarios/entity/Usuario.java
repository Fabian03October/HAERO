package com.example.backend.usuarios.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import java.time.LocalDateTime;

@Entity
@Table(name = "usuario")
@Getter
@Setter
public class Usuario {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "nombre_completo", nullable = false, length = 120)
    private String nombreCompleto;

    @Column(name = "nombre_usuario", nullable = false, unique = true, length = 50)
    private String nombreUsuario;

    @Column(nullable = false, unique = true, length = 120)
    private String correo;

    @Column(name = "contrasena_hash", nullable = false, length = 100)
    private String contrasenaHash;

    // MATUTINO, VESPERTINO o DIURNO; null en los usuarios anteriores hasta que se les asigne.
    @Column(length = 15)
    private String turno;

    @ManyToOne
    @JoinColumn(name = "rol_id", nullable = false)
    private Rol rol;

    // HU56: el rol es el área (qué pantallas ve); el puesto decide qué puede hacer. Ver ServicioPermisos.PUESTOS.
    @Column(nullable = false, length = 30)
    private String puesto = "DESPACHADOR";

    @Column(nullable = false)
    private boolean activo = true;

    @Column(name = "debe_cambiar_contrasena", nullable = false)
    private boolean debeCambiarContrasena = true;

    @Column(name = "fecha_creacion", nullable = false)
    private LocalDateTime fechaCreacion = LocalDateTime.now();

    @Column(name = "ultimo_acceso")
    private LocalDateTime ultimoAcceso;

    @Column(name = "token_valido_desde", nullable = false)
    private LocalDateTime tokenValidoDesde = LocalDateTime.now();

    // Última versión de las políticas de uso y privacidad que aceptó, y cuándo.
    @Column(name = "version_politicas_aceptada", length = 20)
    private String versionPoliticasAceptada;

    @Column(name = "fecha_aceptacion_politicas")
    private LocalDateTime fechaAceptacionPoliticas;

    // Intentos fallidos seguidos de inicio de sesión y hasta cuándo está bloqueado.
    @Column(name = "intentos_fallidos", nullable = false)
    private int intentosFallidos = 0;

    @Column(name = "bloqueado_hasta")
    private LocalDateTime bloqueadoHasta;
}