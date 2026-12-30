package com.example.backend.farmacia.service;

import com.example.backend.almacen.repository.MedicamentoRepository;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * "Cambiar clave": el médico escribió una clave que no es (la terminación .00/.01/.02, o una que no está en el catálogo).
 * Farmacia elige la correcta (primero las hermanas: misma clave con otra terminación) solo para ese paciente o para todos.
 */
@Service
public class ServicioCambioClave {

    public record ClaveHermana(String clave, String nombre, int existencia) {
    }

    public record CambioClaveRequest(String area, String referencia, String claveOriginal, String medicamento, String claveNueva,
                                     boolean paraTodos, String motivo) {
    }

    private static final Set<String> AREAS = Set.of("HOSPITALIZACION", "VENTANILLA", "QUIMIOTERAPIA");

    private final JdbcTemplate haero;
    private final ServicioInventarioFarmacia inventario;
    private final MedicamentoRepository medicamentos;

    public ServicioCambioClave(JdbcTemplate haero, ServicioInventarioFarmacia inventario, MedicamentoRepository medicamentos) {
        this.haero = haero;
        this.inventario = inventario;
        this.medicamentos = medicamentos;
    }

    /** 010.000.5720.00 → 010.000.5720; null si no tiene la forma de una clave del catálogo. */
    static String base(String clave) {
        if (clave == null) return null;
        String c = clave.trim();
        return c.chars().filter(ch -> ch == '.').count() >= 3 ? c.substring(0, c.lastIndexOf('.')) : null;
    }

    /** La misma clave con todas sus terminaciones que hay en el catálogo, con las piezas vigentes en Farmacia. */
    public List<ClaveHermana> hermanas(String clave) {
        String base = base(clave);
        if (base == null) return List.of();
        return haero.query("""
                SELECT m.clave, m.nombre_generico,
                       COALESCE((SELECT SUM(l.piezas) FROM farmacia_lote l WHERE l.medicamento_clave = m.clave AND l.piezas > 0 AND l.caducidad >= ?), 0)
                FROM medicamento m WHERE m.clave LIKE ? ORDER BY m.clave
                """, (rs, n) -> new ClaveHermana(rs.getString(1), rs.getString(2), rs.getInt(3)), java.sql.Date.valueOf(LocalDate.now()), base + ".%");
    }

    /**
     * Para cada clave que no está en el catálogo o no tiene existencia, la hermana con más piezas (si alguna tiene): el aviso
     * "¿Será la .01?". shortcut: una consulta por clave; si el carrito crece a cientos de claves distintas, juntarlas en una.
     */
    public Map<String, ClaveHermana> sugerencias(List<String> claves) {
        Map<String, ClaveHermana> sugeridas = new LinkedHashMap<>();
        if (claves == null) return sugeridas;
        claves.stream().filter(c -> c != null && !c.isBlank()).map(String::trim).distinct().forEach(clave -> {
            List<ClaveHermana> hermanas = hermanas(clave);
            boolean hay = hermanas.stream().anyMatch(h -> h.clave().equals(clave) && h.existencia() > 0);
            if (!hay) {
                hermanas.stream().filter(h -> !h.clave().equals(clave) && h.existencia() > 0)
                        .max(java.util.Comparator.comparingInt(ClaveHermana::existencia))
                        .ifPresent(h -> sugeridas.put(clave, h));
            }
        });
        return sugeridas;
    }

    @Transactional
    public void cambiar(CambioClaveRequest r, String nombreUsuario) {
        if (r == null || r.area() == null || !AREAS.contains(r.area())) throw malo("Área inválida");
        String referencia = ServicioInventarioFarmacia.texto(r.referencia());
        if (referencia == null || referencia.length() > 60) throw malo("Falta el paciente o la receta");
        String motivo = ServicioInventarioFarmacia.texto(r.motivo());
        // El motivo es opcional: quién y cuándo siempre se guardan.
        if (motivo == null) motivo = "Sin motivo escrito";
        String nueva = ServicioInventarioFarmacia.texto(r.claveNueva());
        if (nueva == null || medicamentos.findById(nueva).isEmpty()) throw malo("Elige una clave del catálogo");
        String origen = ServicioCarrito.origenSinClave(ServicioInventarioFarmacia.texto(r.claveOriginal()), r.medicamento());
        if (origen.isEmpty()) throw malo("Falta el medicamento");
        // "Para todos" solo existe en Hospitalización (y vale solo ese día); Ventanilla y Quimio cambian solo esa receta.
        boolean paraTodos = r.paraTodos() && HOSPITALIZACION.equals(r.area());
        if (origen.equals(nueva)) {
            // Regresar a la clave que indicó el médico: solo si ya se había cambiado por otra (deshacer el cambio). Se guarda
            // como un cambio más (la clave original a sí misma), así queda quién y cuándo, y la equivalencia vigente es la última.
            String vigente = equivalencias(haero, r.area(), referencia).get(origen);
            if (vigente == null || vigente.equals(origen)) throw malo("Es la misma clave que indicó el médico");
            if (motivo.equals("Sin motivo escrito")) motivo = "Regresó a la clave que indicó el médico";
        }

        long usuario = inventario.usuario(nombreUsuario).getId();
        haero.update("""
                INSERT INTO farmacia_cambio_clave (area, referencia, clave_original, clave_nueva, para_todos, motivo, usuario_id, fecha)
                VALUES (?, ?, ?, ?, ?, ?, ?, SYSDATETIME())""",
                r.area(), referencia, origen, nueva, paraTodos, motivo.length() > 300 ? motivo.substring(0, 300) : motivo, usuario);
    }

    private static final String HOSPITALIZACION = "HOSPITALIZACION";

    /**
     * Clave escrita (o nombre, si no trae) → clave que se surte. En Hospitalización, primero los "para todos" de hoy (al día
     * siguiente ya no aplican); encima, la de ese paciente o receta (la última). hosp_clave_equivalente (V65) ya no se usa.
     */
    static Map<String, String> equivalencias(JdbcTemplate haero, String area, String referencia) {
        Map<String, String> equivalentes = new HashMap<>();
        if (HOSPITALIZACION.equals(area)) {
            haero.query("""
                    SELECT clave_original, clave_nueva FROM farmacia_cambio_clave
                    WHERE area = ? AND para_todos = 1 AND CAST(fecha AS DATE) = CAST(SYSDATETIME() AS DATE) ORDER BY id""",
                    rs -> {
                        equivalentes.put(rs.getString(1), rs.getString(2));
                    }, area);
        }
        haero.query("SELECT clave_original, clave_nueva FROM farmacia_cambio_clave WHERE area = ? AND referencia = ? AND para_todos = 0 ORDER BY id",
                rs -> {
                    equivalentes.put(rs.getString(1), rs.getString(2));
                }, area, referencia);
        return equivalentes;
    }

    private static ResponseStatusException malo(String mensaje) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, mensaje);
    }
}
