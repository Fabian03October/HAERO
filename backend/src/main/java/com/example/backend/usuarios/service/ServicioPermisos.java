package com.example.backend.usuarios.service;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Permisos especiales (subroles) que el Administrador da a un usuario además de su rol: así la jefa de Almacén
 * ve el CPM y los reportes de jefatura y el resto de Almacén no. Cada cambio queda en la bitácora de usuarios.
 */
@Service
public class ServicioPermisos {

    public static final String CPM = "CPM";
    public static final String REPORTES_ALMACEN = "REPORTES_ALMACEN";

    /** Catálogo: código y qué deja ver. */
    public static final Map<String, String> CATALOGO = new LinkedHashMap<>();
    static {
        CATALOGO.put(CPM, "Ver el CPM por clave (Almacén)");
        CATALOGO.put(REPORTES_ALMACEN, "Reportes de jefatura de Almacén: sin movimiento, desabasto, sobreabasto, CPM, caducidades y pedidos");
    }

    private final JdbcTemplate haero;

    public ServicioPermisos(JdbcTemplate haero) {
        this.haero = haero;
    }

    public List<String> deUsuario(long usuarioId) {
        return haero.queryForList("SELECT permiso FROM usuario_permiso WHERE usuario_id = ? ORDER BY permiso", String.class, usuarioId);
    }

    public List<String> deNombre(String nombreUsuario) {
        return haero.queryForList("""
                SELECT p.permiso FROM usuario_permiso p JOIN usuario u ON u.id = p.usuario_id
                WHERE u.nombre_usuario = ? ORDER BY p.permiso""", String.class, nombreUsuario);
    }

    /** Deja al usuario exactamente con estos permisos y lo anota en la bitácora (quién, cuándo, qué). */
    @Transactional
    public List<String> asignar(long usuarioId, List<String> permisos, String realizadoPor) {
        TreeSet<String> nuevos = new TreeSet<>(permisos == null ? List.of() : permisos);
        for (String p : nuevos) {
            if (!CATALOGO.containsKey(p)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Permiso desconocido: " + p);
        }
        Integer existe = haero.queryForObject("SELECT COUNT(*) FROM usuario WHERE id = ?", Integer.class, usuarioId);
        if (existe == null || existe == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Usuario no encontrado");
        TreeSet<String> antes = new TreeSet<>(deUsuario(usuarioId));
        if (antes.equals(nuevos)) return List.copyOf(nuevos);
        haero.update("DELETE FROM usuario_permiso WHERE usuario_id = ?", usuarioId);
        for (String p : nuevos) haero.update("INSERT INTO usuario_permiso (usuario_id, permiso) VALUES (?, ?)", usuarioId, p);
        haero.update("INSERT INTO bitacora_usuario (fecha, realizado_por, usuario_id, accion, detalle) VALUES (?, ?, ?, 'PERMISOS', ?)",
                Timestamp.valueOf(LocalDateTime.now()), realizadoPor, usuarioId,
                "Permisos especiales: " + (antes.isEmpty() ? "ninguno" : String.join(", ", antes)) + " → "
                        + (nuevos.isEmpty() ? "ninguno" : String.join(", ", nuevos)));
        return List.copyOf(nuevos);
    }
}
