package com.example.backend.usuarios.service;

import com.example.backend.intelisis.dto.EstadoIntelisisResponse;
import com.example.backend.intelisis.service.ServicioIntelisis;
import com.example.backend.usuarios.dto.BitacoraUsuarioResponse;
import com.example.backend.usuarios.dto.PanelAdminResponse;
import com.example.backend.usuarios.dto.PanelAdminResponse.Sistema;
import com.example.backend.usuarios.dto.PanelAdminResponse.UsuarioPendiente;
import com.example.backend.usuarios.entity.Usuario;
import com.example.backend.usuarios.repository.BitacoraUsuarioRepository;
import com.example.backend.usuarios.repository.UsuarioRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Inicio de Administración: en una sola consulta, cuántos usuarios hay por rol, quién
 * necesita atención (bloqueados, contraseña temporal, sin entrar), la actividad reciente
 * y el estado del sistema (versión instalada e Intelisis).
 */
@Service
public class ServicioPanelAdmin {

    private static final Logger log = LoggerFactory.getLogger(ServicioPanelAdmin.class);
    static final int DIAS_SIN_ENTRAR = 30;
    private static final int ULTIMOS_ACCESOS = 8;
    private static final List<String> ROLES = List.of("ALMACEN", "FARMACIA", "SUPERVISION", "ADMIN");

    private final UsuarioRepository usuarioRepository;
    private final BitacoraUsuarioRepository bitacoraRepository;
    private final ServicioIntelisis servicioIntelisis;
    private final JdbcTemplate jdbc;
    // La escribe la actualización automática del servidor (E:\SICOMED\actualizaciones); el backend corre en E:\SICOMED\backend.
    private final Path archivoVersion;

    public ServicioPanelAdmin(UsuarioRepository usuarioRepository,
                              BitacoraUsuarioRepository bitacoraRepository,
                              ServicioIntelisis servicioIntelisis,
                              JdbcTemplate jdbc,
                              @Value("${sicomed.archivo-version:../actualizaciones/version-instalada.txt}") String archivoVersion) {
        this.usuarioRepository = usuarioRepository;
        this.bitacoraRepository = bitacoraRepository;
        this.servicioIntelisis = servicioIntelisis;
        this.jdbc = jdbc;
        this.archivoVersion = Path.of(archivoVersion);
    }

    public PanelAdminResponse panel() {
        LocalDateTime ahora = LocalDateTime.now();
        LocalDateTime limite = ahora.minusDays(DIAS_SIN_ENTRAR);
        // El usuario "sistema" (lo automático) no se administra.
        List<Usuario> usuarios = usuarioRepository.findAll().stream()
                .filter(u -> !"sistema".equals(u.getNombreUsuario()))
                .toList();
        List<Usuario> activos = usuarios.stream().filter(Usuario::isActivo).toList();

        Map<String, Long> porRol = new LinkedHashMap<>();
        ROLES.forEach(rol -> porRol.put(rol, activos.stream().filter(u -> rol.equals(rol(u))).count()));

        List<UsuarioPendiente> bloqueados = lista(activos,
                u -> u.getBloqueadoHasta() != null && u.getBloqueadoHasta().isAfter(ahora), true);
        List<UsuarioPendiente> temporal = lista(activos, Usuario::isDebeCambiarContrasena, false);
        // Sin entrar: nunca ha entrado y se creó hace más de 30 días, o su último acceso es anterior.
        List<UsuarioPendiente> sinEntrar = lista(activos, u -> !"ADMIN".equals(rol(u))
                && (u.getUltimoAcceso() == null ? u.getFechaCreacion().isBefore(limite) : u.getUltimoAcceso().isBefore(limite)), false);

        List<UsuarioPendiente> ultimosAccesos = usuarios.stream()
                .filter(u -> u.getUltimoAcceso() != null)
                .sorted(Comparator.comparing(Usuario::getUltimoAcceso).reversed())
                .limit(ULTIMOS_ACCESOS)
                .map(u -> pendiente(u, false))
                .toList();

        List<BitacoraUsuarioResponse> actividad = bitacoraRepository.findTop10ByOrderByFechaDesc().stream()
                .map(b -> new BitacoraUsuarioResponse(b.getId(), b.getFecha(), b.getRealizadoPor(), b.getUsuario().getId(),
                        b.getUsuario().getNombreUsuario(), b.getUsuario().getNombreCompleto(), b.getAccion(), b.getDetalle()))
                .toList();

        return new PanelAdminResponse(porRol, activos.size(), usuarios.size() - activos.size(),
                bloqueados, temporal, sinEntrar, DIAS_SIN_ENTRAR, actividad, ultimosAccesos, sistema());
    }

    private Sistema sistema() {
        EstadoIntelisisResponse intelisis = null;
        try {
            intelisis = servicioIntelisis.estado();
        } catch (RuntimeException e) {
            log.warn("Panel de administración: no se pudo leer el estado de Intelisis: {}", e.getMessage());
        }
        LocalDateTime enMarchaDesde = LocalDateTime.ofInstant(
                Instant.ofEpochMilli(ManagementFactory.getRuntimeMXBean().getStartTime()), ZoneId.systemDefault());
        return new Sistema(version(), migracion(), enMarchaDesde,
                intelisis != null && intelisis.isDisponible(),
                intelisis == null ? "No se pudo consultar el estado." : intelisis.getMotivo(),
                intelisis != null && intelisis.isEnCurso(),
                intelisis == null ? null : intelisis.getUltimoEstatus(),
                intelisis == null ? null : intelisis.getUltimoFin(),
                intelisis == null ? null : intelisis.getUltimaDuracionMs(),
                intelisis == null ? null : intelisis.getUltimoError());
    }

    private String version() {
        try {
            if (!Files.isRegularFile(archivoVersion)) return null;
            String texto = Files.readString(archivoVersion, StandardCharsets.UTF_8).replace("\uFEFF", "").trim();
            return texto.isEmpty() ? null : texto;
        } catch (Exception e) {
            return null;
        }
    }

    private Integer migracion() {
        try {
            return jdbc.queryForObject(
                    "SELECT MAX(TRY_CAST(version AS int)) FROM flyway_schema_history WHERE success = 1", Integer.class);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private List<UsuarioPendiente> lista(List<Usuario> usuarios, Predicate<Usuario> condicion, boolean conBloqueo) {
        return usuarios.stream()
                .filter(condicion)
                .sorted(Comparator.comparing(Usuario::getNombreCompleto, String.CASE_INSENSITIVE_ORDER))
                .map(u -> pendiente(u, conBloqueo))
                .toList();
    }

    private static UsuarioPendiente pendiente(Usuario u, boolean conBloqueo) {
        return new UsuarioPendiente(u.getId(), u.getNombreCompleto(), u.getNombreUsuario(), rol(u),
                u.getUltimoAcceso(), conBloqueo ? u.getBloqueadoHasta() : null);
    }

    private static String rol(Usuario u) {
        return u.getRol() == null ? null : u.getRol().getNombre();
    }
}
