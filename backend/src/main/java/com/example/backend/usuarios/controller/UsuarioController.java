package com.example.backend.usuarios.controller;

import com.example.backend.usuarios.dto.AceptacionPoliticasResponse;
import com.example.backend.usuarios.dto.AceptarPoliticasRequest;
import com.example.backend.usuarios.dto.BitacoraUsuarioResponse;
import com.example.backend.usuarios.dto.CambiarContrasenaRequest;
import com.example.backend.usuarios.dto.CrearUsuarioRequest;
import com.example.backend.usuarios.dto.EditarUsuarioRequest;
import com.example.backend.usuarios.dto.PanelAdminResponse;
import com.example.backend.usuarios.service.ServicioPanelAdmin;
import com.example.backend.usuarios.dto.RestablecerContrasenaRequest;
import com.example.backend.usuarios.dto.UsuarioResponse;
import com.example.backend.usuarios.service.ServicioUsuarios;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/usuarios")
public class UsuarioController {

    private final ServicioUsuarios servicioUsuarios;
    private final ServicioPanelAdmin servicioPanelAdmin;
    private final com.example.backend.usuarios.service.ServicioPermisos permisos;

    public UsuarioController(ServicioUsuarios servicioUsuarios, ServicioPanelAdmin servicioPanelAdmin,
                             com.example.backend.usuarios.service.ServicioPermisos permisos) {
        this.servicioUsuarios = servicioUsuarios;
        this.servicioPanelAdmin = servicioPanelAdmin;
        this.permisos = permisos;
    }

    // Inicio de Administración: resumen de usuarios, pendientes, actividad y estado del sistema.
    @GetMapping("/panel")
    public ResponseEntity<PanelAdminResponse> panel() {
        return ResponseEntity.ok(servicioPanelAdmin.panel());
    }

    @GetMapping
    public ResponseEntity<List<UsuarioResponse>> listar(@RequestParam(required = false) String nombre) {
        return ResponseEntity.ok(servicioUsuarios.listarUsuarios(nombre));
    }

    @GetMapping("/{id}")
    public ResponseEntity<UsuarioResponse> obtener(@PathVariable Long id) {
        return ResponseEntity.ok(servicioUsuarios.obtenerUsuario(id));
    }

    @PostMapping
    public ResponseEntity<UsuarioResponse> crear(@RequestBody CrearUsuarioRequest request, Authentication authentication) {
        UsuarioResponse response = servicioUsuarios.crearUsuario(request, authentication.getName());
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PutMapping("/{id}")
    public ResponseEntity<UsuarioResponse> editar(@PathVariable Long id, @RequestBody EditarUsuarioRequest request,
                                                   Authentication authentication) {
        return ResponseEntity.ok(servicioUsuarios.editarUsuario(id, request, authentication.getName()));
    }

    @PatchMapping("/{id}/desactivar")
    public ResponseEntity<UsuarioResponse> desactivar(@PathVariable Long id, Authentication authentication) {
        return ResponseEntity.ok(servicioUsuarios.desactivarUsuario(id, authentication.getName()));
    }

    @PatchMapping("/{id}/reactivar")
    public ResponseEntity<UsuarioResponse> reactivar(@PathVariable Long id, Authentication authentication) {
        return ResponseEntity.ok(servicioUsuarios.reactivarUsuario(id, authentication.getName()));
    }

    @PatchMapping("/{id}/restablecer-contrasena")
    public ResponseEntity<UsuarioResponse> restablecerContrasena(@PathVariable Long id,
                                                                  @RequestBody RestablecerContrasenaRequest request,
                                                                  Authentication authentication) {
        return ResponseEntity.ok(servicioUsuarios.restablecerContrasena(id, request, authentication.getName()));
    }

    // HU41: quién hizo qué con cada cuenta. Por defecto, los últimos 30 días.
    @GetMapping("/bitacora")
    public ResponseEntity<List<BitacoraUsuarioResponse>> bitacora(
            @RequestParam(required = false) Long usuarioId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta) {
        return ResponseEntity.ok(servicioUsuarios.bitacora(usuarioId, desde, hasta));
    }

    /**
     * ¿Sigue válida mi sesión? 204 si sí; si no, el filtro JWT responde 401 con el motivo.
     * El front lo usa al volver a una pestaña y en "Seguir trabajando" (cuenta como actividad).
     */
    @GetMapping("/me")
    public ResponseEntity<Void> miSesion() {
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/me/contrasena")
    public ResponseEntity<Void> cambiarMiContrasena(@RequestBody CambiarContrasenaRequest request,
                                                     Authentication authentication) {
        servicioUsuarios.cambiarContrasenaPropia(authentication.getName(), request);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/me/politicas")
    public ResponseEntity<AceptacionPoliticasResponse> aceptarPoliticas(@RequestBody AceptarPoliticasRequest request,
                                                                       Authentication authentication) {
        return ResponseEntity.ok(servicioUsuarios.aceptarPoliticas(authentication.getName(), request));
    }

    // ---------- Permisos especiales (subroles) ----------

    /** Los permisos especiales de quien tiene la sesión (para mostrar u ocultar opciones del menú). */
    @GetMapping("/me/permisos")
    public java.util.List<String> misPermisos(org.springframework.security.core.Authentication authentication) {
        return permisos.deNombre(authentication.getName());
    }

    @GetMapping("/permisos")
    public java.util.Map<String, String> catalogoPermisos() {
        return com.example.backend.usuarios.service.ServicioPermisos.CATALOGO;
    }

    @GetMapping("/puestos")
    public java.util.Map<String, Object> catalogoPuestos() {
        return java.util.Map.of("puestos", com.example.backend.usuarios.service.ServicioPermisos.PUESTOS,
                "paquetes", com.example.backend.usuarios.service.ServicioPermisos.PAQUETES);
    }

    @GetMapping("/{id}/permisos")
    public java.util.List<String> permisosDe(@PathVariable Long id) {
        return permisos.deUsuario(id);
    }

    @PutMapping("/{id}/permisos")
    public java.util.List<String> asignarPermisos(@PathVariable Long id, @RequestBody java.util.List<String> lista,
                                                  @RequestParam(required = false) String motivo,
                                                  org.springframework.security.core.Authentication authentication) {
        return permisos.asignar(id, lista, authentication.getName(), motivo);
    }
}
