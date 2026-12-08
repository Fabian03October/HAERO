package com.example.backend.usuarios.dto;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** Inicio de Administración: resumen de usuarios, pendientes, actividad y estado del sistema. */
public record PanelAdminResponse(
        // Usuarios activos por rol (ALMACEN, FARMACIA, SUPERVISION, ADMIN).
        Map<String, Long> activosPorRol,
        long activos,
        long inactivos,
        List<UsuarioPendiente> bloqueados,
        List<UsuarioPendiente> contrasenaTemporal,
        List<UsuarioPendiente> sinEntrar,
        int diasSinEntrar,
        List<BitacoraUsuarioResponse> actividad,
        List<UsuarioPendiente> ultimosAccesos,
        Sistema sistema) {

    /** Un usuario de una de las listas; bloqueadoHasta solo viene en los bloqueados. */
    public record UsuarioPendiente(Long id, String nombreCompleto, String nombreUsuario, String rol,
                                   LocalDateTime ultimoAcceso, LocalDateTime bloqueadoHasta) {
    }

    /**
     * Versión instalada por la actualización automática (null en una computadora de desarrollo),
     * última migración de la base, desde cuándo está corriendo el backend y la última
     * sincronización con Intelisis (null si nunca ha corrido).
     */
    public record Sistema(String version, Integer migracion, LocalDateTime enMarchaDesde,
                          boolean intelisisDisponible, String intelisisMotivo, boolean intelisisEnCurso,
                          String intelisisEstatus, LocalDateTime intelisisFin, Long intelisisDuracionMs,
                          String intelisisError) {
    }
}
