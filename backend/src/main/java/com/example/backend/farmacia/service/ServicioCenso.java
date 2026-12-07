package com.example.backend.farmacia.service;

import com.example.backend.intelisis.config.ConexionIntelisis;
import com.example.backend.intelisis.service.NombrePaciente;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Censo de folios internos de Farmacia (formato de los químicos): apellido paterno, apellido materno, nombre,
 * fecha de nacimiento, diagnóstico y folio. Ventanilla y Quimio, un renglón por receta surtida; Hospitalización,
 * uno por hoja de paciente y día. Nombre y nacimiento salen de Intelisis (Cte); el diagnóstico, de la receta
 * (Ventanilla), del ingreso (Hospitalización) o de la solicitud (Quimio).
 */
@Service
public class ServicioCenso {

    private static final Logger log = LoggerFactory.getLogger(ServicioCenso.class);

    // dia: el día del surtido (en Hospitalización, el de la hoja), para el censo de cada día.
    public record RenglonCenso(String area, String folio, LocalDate dia, LocalDateTime fecha, String expediente, String apellidoPaterno,
                               String apellidoMaterno, String nombre, LocalDate nacimiento, String diagnostico) {
    }

    private final JdbcTemplate haero;
    private final ConexionIntelisis conexion;

    public ServicioCenso(JdbcTemplate haero, ConexionIntelisis conexion) {
        this.haero = haero;
        this.conexion = conexion;
    }

    private record Base(String area, int folio, String turno, LocalDate dia, LocalDateTime fecha, String receta, String paciente, String expediente, String diagnostico) {
    }

    public List<RenglonCenso> censo(LocalDate desde, LocalDate hasta, String area) {
        Timestamp de = Timestamp.valueOf(desde.atStartOfDay());
        Timestamp a = Timestamp.valueOf(hasta.plusDays(1).atStartOfDay());
        List<Base> base = new ArrayList<>();
        // Ventanilla y Quimio: la entrega con folio; el diagnóstico de Quimio, de su solicitud.
        haero.query("""
                SELECT e.folio_anual, e.fecha, r.folio, r.paciente_nombre, r.paciente_expediente, s.diagnostico, e.folio_turno
                FROM farmacia_entrega e JOIN farmacia_receta r ON r.id = e.receta_id
                LEFT JOIN quimio_preparacion p ON p.entrega_id = e.id
                LEFT JOIN quimio_solicitud s ON CAST(s.folio AS VARCHAR(30)) = p.folio_solicitud
                WHERE e.folio_anual IS NOT NULL AND e.fecha >= ? AND e.fecha < ?
                """, rs -> {
            base.add(new Base(ServicioHojasCarrito.areaDeReceta(rs.getString(3)), rs.getInt(1), rs.getString(7), rs.getTimestamp(2).toLocalDateTime().toLocalDate(), rs.getTimestamp(2).toLocalDateTime(),
                    rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6)));
        }, de, a);
        // Hospitalización: la hoja del paciente y día con folio.
        haero.query("""
                SELECT h.folio_anual, h.fecha, r.folio, r.paciente_nombre, r.paciente_expediente, h.folio_turno, h.dia
                FROM farmacia_hoja_baja h JOIN farmacia_receta r ON r.id = h.receta_id
                WHERE h.folio_anual IS NOT NULL AND h.dia >= ? AND h.dia < ?
                """, rs -> {
            base.add(new Base("HOSPITALIZACION", rs.getInt(1), rs.getString(6), rs.getDate(7).toLocalDate(), rs.getTimestamp(2).toLocalDateTime(), rs.getString(3), rs.getString(4),
                    rs.getString(5), null));
        }, java.sql.Date.valueOf(desde), java.sql.Date.valueOf(hasta.plusDays(1)));
        List<Base> elegidos = base.stream().filter(b -> area == null || area.isBlank() || b.area().equals(area))
                // Por área, luego turno (mañana, tarde, diurno) y número.
                .sorted(Comparator.comparing(Base::area).thenComparingInt(b -> "MVD".indexOf(b.turno() == null ? "M" : b.turno()))
                        .thenComparingInt(Base::folio)).toList();

        // Un mismo número puede ser ClaveECE de uno y Cliente de otro: se guardan todos y se elige por el nombre.
        Map<String, List<Object[]>> pacientes = new HashMap<>();
        Map<String, String> dxReceta = new HashMap<>();
        Map<Integer, String> dxIngreso = new HashMap<>();
        Optional<JdbcTemplate> plantilla = conexion.plantilla();
        if (plantilla.isPresent() && !elegidos.isEmpty()) {
            JdbcTemplate intelisis = plantilla.get();
            try {
                List<Object> expedientes = elegidos.stream().map(Base::expediente).filter(e -> e != null && !e.isBlank()).distinct().map(e -> (Object) e).toList();
                if (!expedientes.isEmpty()) {
                    intelisis.query("SELECT " + NombrePaciente.EXPEDIENTE_SQL + ", c.PersonalApellidoPaterno, c.PersonalApellidoMaterno, c.PersonalNombres, c.FechaNacimiento "
                            + "FROM Cte c WITH (NOLOCK) WHERE " + NombrePaciente.EXPEDIENTE_SQL + " IN (" + marcadores(expedientes.size()) + ")", rs -> {
                        Timestamp nac = rs.getTimestamp(5);
                        pacientes.computeIfAbsent(limpio(rs.getString(1)), k -> new ArrayList<>()).add(new Object[]{limpio(rs.getString(2)),
                                limpio(rs.getString(3)), limpio(rs.getString(4)), nac == null ? null : nac.toLocalDateTime().toLocalDate()});
                    }, expedientes.toArray());
                }
                List<Object> recetas = elegidos.stream().filter(b -> "VENTANILLA".equals(b.area())).map(b -> (Object) b.receta()).distinct().toList();
                if (!recetas.isEmpty()) {
                    intelisis.query("SELECT CAST(r.Folio AS VARCHAR(30)), r.DxPrimario FROM vsa_Receta r WITH (NOLOCK) WHERE CAST(r.Folio AS VARCHAR(30)) IN ("
                            + marcadores(recetas.size()) + ")", rs -> {
                        dxReceta.put(limpio(rs.getString(1)), limpio(rs.getString(2)));
                    }, recetas.toArray());
                }
                List<Object> ingresos = elegidos.stream().filter(b -> "HOSPITALIZACION".equals(b.area()))
                        .map(b -> (Object) Integer.valueOf(b.receta().substring(b.receta().lastIndexOf('-') + 1))).distinct().toList();
                if (!ingresos.isEmpty()) {
                    intelisis.query("SELECT i.ID, i.IngresoDx FROM vsa_Ingreso i WITH (NOLOCK) WHERE i.ID IN (" + marcadores(ingresos.size()) + ")", rs -> {
                        dxIngreso.put(rs.getInt(1), limpio(rs.getString(2)));
                    }, ingresos.toArray());
                }
            } catch (RuntimeException e) {
                // Sin Intelisis el censo sale igual, con el nombre como está en SICOMED.
                log.warn("Censo sin datos de Intelisis: {}", e.getMessage());
            }
        }

        List<RenglonCenso> censo = new ArrayList<>();
        for (Base b : elegidos) {
            Object[] p = elegir(b.expediente() == null ? List.of() : pacientes.getOrDefault(b.expediente().trim(), List.of()), b.paciente());
            String[] partes = p != null && p[0] != null ? new String[]{(String) p[0], (String) p[1], (String) p[2]} : partirNombre(b.paciente());
            String dx = switch (b.area()) {
                case "VENTANILLA" -> dxReceta.get(b.receta());
                case "HOSPITALIZACION" -> dxIngreso.get(Integer.valueOf(b.receta().substring(b.receta().lastIndexOf('-') + 1)));
                default -> b.diagnostico();
            };
            censo.add(new RenglonCenso(b.area(), FoliosAnuales.texto(b.folio(), b.turno()), b.dia(), b.fecha(), b.expediente(), partes[0], partes[1], partes[2],
                    p == null ? null : (LocalDate) p[3], dx));
        }
        return censo;
    }

    /** De los pacientes con ese número, el que se llama como en la receta (en cualquier orden); si solo hay uno, ese. */
    static Object[] elegir(List<Object[]> candidatos, String nombreReceta) {
        if (candidatos.size() == 1) return candidatos.get(0);
        return candidatos.stream().filter(c -> {
            String completo = String.join(" ", c[2] == null ? "" : (String) c[2], c[0] == null ? "" : (String) c[0], c[1] == null ? "" : (String) c[1]).trim();
            return nombreReceta != null && (NombrePaciente.contiene(completo, nombreReceta) || NombrePaciente.contiene(nombreReceta, completo));
        }).findFirst().orElse(null);
    }

    /**
     * Sin datos de Intelisis: SICOMED guarda "Nombre(s) Paterno Materno", así que las dos últimas palabras son los
     * apellidos. shortcut: con apellidos compuestos ("DE LA CRUZ") se parte mal; solo pasa si Intelisis no responde.
     */
    static String[] partirNombre(String completo) {
        if (completo == null || completo.isBlank()) return new String[]{null, null, null};
        String[] p = completo.trim().split("\\s+");
        if (p.length < 3) return new String[]{p.length > 1 ? p[1] : null, null, p[0]};
        return new String[]{p[p.length - 2], p[p.length - 1], String.join(" ", java.util.Arrays.copyOf(p, p.length - 2))};
    }

    private static String limpio(String valor) {
        return valor == null || valor.isBlank() ? null : valor.trim();
    }

    private static String marcadores(int n) {
        return String.join(", ", java.util.Collections.nCopies(n, "?"));
    }
}
