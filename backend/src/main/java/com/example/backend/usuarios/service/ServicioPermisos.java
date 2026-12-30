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
 * Qué puede hacer cada usuario además de lo de su área (HU56): su puesto trae un paquete de permisos y el
 * Administrador puede dar permisos sueltos como excepción. Cada cambio queda en la bitácora de usuarios.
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

    /** Puestos (HU56): código y nombre. */
    public static final Map<String, String> PUESTOS = new LinkedHashMap<>();
    static {
        PUESTOS.put("JEFE_GENERAL", "Jefe general");
        PUESTOS.put("JEFA_AREA", "Jefa de área");
        PUESTOS.put("DESPACHADOR", "Despachador");
        PUESTOS.put("AUXILIAR_AUDITORIA", "Auxiliar-Auditoría");
        PUESTOS.put("AUXILIAR_TRANSPARENCIA", "Auxiliar-Transparencia");
        PUESTOS.put("AUXILIAR_CONTABILIDAD", "Auxiliar-Contabilidad");
    }

    /** Lo que trae cada puesto sin que el Administrador lo marque. Despachador y auxiliares: nada extra. */
    public static final Map<String, List<String>> PAQUETES = Map.of(
            "JEFE_GENERAL", List.of(CPM, REPORTES_ALMACEN),
            "JEFA_AREA", List.of(CPM, REPORTES_ALMACEN));

    public static String validarPuesto(String puesto) {
        if (!PUESTOS.containsKey(puesto)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Puesto inválido: " + puesto);
        return puesto;
    }

    /** Los auxiliares consultan y arman reportes, pero no cambian surtidos, existencias ni lotes (HU56). */
    public static boolean soloConsulta(String puesto) {
        return puesto != null && puesto.startsWith("AUXILIAR_");
    }

    /** Lo único que un auxiliar sí registra: Transparencia lleva la carta canje, los contactos de proveedores (HU70, HU71) y el fabricante del lote (HU68). */
    public static final String RUTA_CARTA_CANJE = "/api/supervision/transparencia/carta-canje/";
    public static final String RUTA_FABRICANTE = "/api/supervision/transparencia/fabricante";
    /** Auditoría anota el seguimiento de sus alertas. */
    public static final String RUTA_REVISION_ALERTAS = "/api/supervision/alertas/revision";

    public static boolean escrituraPropia(String puesto, String uri) {
        return ("AUXILIAR_TRANSPARENCIA".equals(puesto) && (uri.startsWith(RUTA_CARTA_CANJE) || uri.equals(RUTA_FABRICANTE)))
                || ("AUXILIAR_AUDITORIA".equals(puesto) && uri.equals(RUTA_REVISION_ALERTAS));
    }

    /** Consultas con nombres de pacientes: Transparencia y Contabilidad no las ven (HU57, HU64). */
    private static final List<String> RUTAS_CON_PACIENTES = List.of(
            "/api/farmacia/trazabilidad", "/api/farmacia/carrito", "/api/farmacia/entregas", "/api/farmacia/recetas",
            "/api/farmacia/pacientes", "/api/farmacia/devoluciones", "/api/farmacia/quimioterapia", "/api/hospitalizacion",
            // Reportes de Supervisión con pacientes (desglose por paciente, recetas, desabasto).
            "/api/supervision/pacientes");

    public static boolean noVePacientes(String puesto, String uri) {
        return ("AUXILIAR_TRANSPARENCIA".equals(puesto) || "AUXILIAR_CONTABILIDAD".equals(puesto))
                && RUTAS_CON_PACIENTES.stream().anyMatch(uri::startsWith);
    }

    /** Lo propio de cada auxiliar de Supervisión, además de su cuenta. El jefe general y los demás puestos ven todo Supervisión. */
    private static final Map<String, List<String>> RUTAS_DE_AUXILIAR = Map.of(
            "AUXILIAR_AUDITORIA", List.of("/api/supervision", "/api/farmacia/trazabilidad", "/api/farmacia/documentos-firmados",
                    "/api/farmacia/responsables", "/api/almacen/caducados"),
            "AUXILIAR_TRANSPARENCIA", List.of("/api/supervision/transparencia", "/api/supervision/consumo-fuente"),
            // Las pantallas de Contabilidad las hacen otros compañeros: aquí van sus rutas cuando existan.
            "AUXILIAR_CONTABILIDAD", List.of());
    private static final String TRANSPARENCIA = "/api/supervision/transparencia";

    /** Si a ese puesto de Supervisión no le toca esa ruta: Auditoría, Transparencia y Contabilidad van separadas. */
    public static boolean fueraDeSuSeccion(String rol, String puesto, String uri) {
        List<String> suyas = "SUPERVISION".equals(rol) && puesto != null ? RUTAS_DE_AUXILIAR.get(puesto) : null;
        if (suyas == null || bajo(uri, "/api/usuarios/me") || bajo(uri, "/api/auth")) return false;
        // El inventario por clave es el mismo reporte en Auditoría y en Transparencia.
        if ("AUXILIAR_AUDITORIA".equals(puesto) && bajo(uri, TRANSPARENCIA)) return !bajo(uri, TRANSPARENCIA + "/inventario");
        return suyas.stream().noneMatch(r -> bajo(uri, r));
    }

    private static boolean bajo(String uri, String ruta) {
        return uri.equals(ruta) || uri.startsWith(ruta + "/");
    }

    private final JdbcTemplate haero;

    public ServicioPermisos(JdbcTemplate haero) {
        this.haero = haero;
    }

    public List<String> deUsuario(long usuarioId) {
        return haero.queryForList("SELECT permiso FROM usuario_permiso WHERE usuario_id = ? ORDER BY permiso", String.class, usuarioId);
    }

    /** Lo que de verdad puede hacer: el paquete de su puesto más sus permisos sueltos. */
    public List<String> deNombre(String nombreUsuario) {
        TreeSet<String> todos = new TreeSet<>(haero.queryForList("""
                SELECT p.permiso FROM usuario_permiso p JOIN usuario u ON u.id = p.usuario_id
                WHERE u.nombre_usuario = ?""", String.class, nombreUsuario));
        haero.queryForList("SELECT puesto FROM usuario WHERE nombre_usuario = ?", String.class, nombreUsuario)
                .forEach(puesto -> todos.addAll(PAQUETES.getOrDefault(puesto, List.of())));
        return List.copyOf(todos);
    }

    /** Deja al usuario exactamente con estos permisos y lo anota en la bitácora (quién, cuándo, qué). */
    @Transactional
    public List<String> asignar(long usuarioId, List<String> permisos, String realizadoPor, String motivo) {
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
                        + (nuevos.isEmpty() ? "ninguno" : String.join(", ", nuevos))
                        + (motivo == null || motivo.isBlank() ? "" : " · Motivo: " + motivo.trim()));
        return List.copyOf(nuevos);
    }
}
