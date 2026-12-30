package com.example.backend.farmacia.service;

import com.example.backend.almacen.entity.Medicamento;
import com.example.backend.almacen.repository.MedicamentoRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Hospitalización: lo que se entregó de más contra lo que indicó el médico para ese día (Ventanilla no deja entregar más
 * que la receta). Es para revisar, no un error: puede haber sido una urgencia, una pieza rota o un cambio de dosis. Solo
 * sale lo que se puede calcular; sin dosis o sin frecuencia, en ml o UI, aditivos o sin indicación de ese día no se dice nada.
 */
@Service
public class ServicioSurtidoDeMas {

    /** usuario = quien hizo la entrega con la que se pasó de lo indicado. */
    public record DeMas(LocalDateTime fecha, long usuarioId, String usuario, String folio, String paciente, String clave, String descripcion,
                        int indicadas, int entregadas, String posologia) {
        public int deMas() {
            return entregadas - indicadas;
        }
    }

    record Indicacion(String origen, String clave, Float dosis, String unidad, Integer dosis24h, LocalDateTime desde, LocalDateTime hasta, String posologia) {
        boolean vigenteEl(LocalDate dia) {
            return desde != null && desde.isBefore(dia.plusDays(1).atStartOfDay()) && (hasta == null || !hasta.isBefore(dia.atStartOfDay()));
        }
    }

    private record Cambio(String original, String nueva, String referencia, LocalDate dia) {
    }

    private record Entregado(LocalDateTime fecha, long usuarioId, String usuario, int piezas) {
    }

    private record Renglon(String folio, String paciente, String clave) {
    }

    private final JdbcTemplate haero;
    private final MedicamentoRepository medicamentos;

    public ServicioSurtidoDeMas(JdbcTemplate haero, MedicamentoRepository medicamentos) {
        this.haero = haero;
        this.medicamentos = medicamentos;
    }

    /**
     * Piezas que tocaban ese día según sus indicaciones vigentes; null si alguna no se puede calcular. La misma dosis
     * indicada otra vez cuenta una vez; si cambió ese día se suman las dos, porque pudo surtirse antes y después del cambio.
     */
    static Integer indicadasElDia(Collection<Integer> piezasDeCadaIndicacion) {
        if (piezasDeCadaIndicacion.isEmpty() || piezasDeCadaIndicacion.contains(null)) return null;
        return new LinkedHashSet<>(piezasDeCadaIndicacion).stream().mapToInt(Integer::intValue).sum();
    }

    /** Lo surtido de más en las recetas de Hospitalización con entregas en el periodo; lo devuelto ya va restado. */
    public List<DeMas> enPeriodo(LocalDate desde, LocalDate hasta) {
        Object[] periodo = {Date.valueOf(desde), Date.valueOf(hasta.plusDays(1))};
        String recetas = "SELECT e0.receta_id FROM farmacia_entrega e0 JOIN farmacia_receta r0 ON r0.id = e0.receta_id "
                + "WHERE r0.folio LIKE 'HOSP-%' AND e0.fecha >= ? AND e0.fecha < ?";
        Map<Renglon, List<Entregado>> entregas = new LinkedHashMap<>();
        haero.query("""
                SELECT r.folio, r.paciente_nombre, rc.medicamento_clave, e.fecha, e.usuario_id, u.nombre_completo, SUM(p.piezas - p.piezas_devueltas)
                FROM farmacia_entrega_partida p JOIN farmacia_entrega e ON e.id = p.entrega_id JOIN farmacia_receta r ON r.id = e.receta_id
                JOIN farmacia_receta_clave rc ON rc.id = p.receta_clave_id JOIN usuario u ON u.id = e.usuario_id
                WHERE rc.aditivo_de IS NULL AND r.id IN (""" + recetas + """
                ) GROUP BY r.folio, r.paciente_nombre, rc.medicamento_clave, e.id, e.fecha, e.usuario_id, u.nombre_completo
                HAVING SUM(p.piezas - p.piezas_devueltas) > 0 ORDER BY e.fecha, e.id""", rs -> {
            entregas.computeIfAbsent(new Renglon(rs.getString(1), rs.getString(2), rs.getString(3)), k -> new ArrayList<>())
                    .add(new Entregado(rs.getTimestamp(4).toLocalDateTime(), rs.getLong(5), rs.getString(6), rs.getInt(7)));
        }, periodo);
        if (entregas.isEmpty()) return List.of();

        Map<Integer, List<Indicacion>> indicaciones = new HashMap<>();
        // El ingreso es lo que sigue de "HOSP-AAAAMMDD-".
        haero.query("""
                SELECT id_ingreso, clave, medicamento, dosis, unidad, via, cada, cada_unidad, dosis_24h, indicado_en, activo, suspendido_en, actualizado_en
                FROM hosp_medicamento WHERE id_ingreso IN (SELECT TRY_CAST(SUBSTRING(r.folio, 15, 20) AS INT) FROM farmacia_receta r WHERE r.id IN (""" + recetas + "))",
                rs -> {
            float dosis = rs.getFloat(4);
            Float d = rs.wasNull() ? null : dosis;
            int cada = rs.getInt(7);
            Integer c = rs.wasNull() ? null : cada;
            int dosis24 = rs.getInt(9);
            // Sin frecuencia (vacía o 0 en Intelisis) no se sabe cuántas dosis tocaban en el día.
            Integer d24 = rs.wasNull() || c == null || c <= 0 ? null : dosis24;
            Timestamp fin = rs.getBoolean(11) ? null : rs.getTimestamp(12) != null ? rs.getTimestamp(12) : rs.getTimestamp(13);
            indicaciones.computeIfAbsent(rs.getInt(1), k -> new ArrayList<>()).add(new Indicacion(
                    ServicioCarrito.origenSinClave(rs.getString(2), rs.getString(3)), rs.getString(2), d, rs.getString(5), d24, hora(rs.getTimestamp(10)), hora(fin),
                    com.example.backend.hospitalizacion.service.ServicioSincronizacionHospitalizacion.posologia(d, rs.getString(5), rs.getString(6), c, rs.getString(8))));
        }, periodo);
        // "Cambiar clave": el de un paciente vale toda su estancia; el de todos, solo ese día. El más nuevo manda.
        List<Cambio> cambios = haero.query("SELECT clave_original, clave_nueva, referencia, para_todos, fecha FROM farmacia_cambio_clave WHERE area = 'HOSPITALIZACION' ORDER BY para_todos DESC, id",
                (rs, n) -> new Cambio(rs.getString(1), rs.getString(2), rs.getBoolean(4) ? null : rs.getString(3),
                        rs.getBoolean(4) ? rs.getTimestamp(5).toLocalDateTime().toLocalDate() : null));
        Map<String, Medicamento> catalogo = medicamentos.findAllById(entregas.keySet().stream().map(Renglon::clave).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(Medicamento::getClave, m -> m));

        List<DeMas> lista = new ArrayList<>();
        entregas.forEach((r, partes) -> {
            LocalDate dia = LocalDate.parse(r.folio().substring(5, 13), java.time.format.DateTimeFormatter.BASIC_ISO_DATE);
            String ingreso = r.folio().substring(14);
            Map<String, String> claveDe = new HashMap<>();
            cambios.stream().filter(c -> c.dia() == null ? ingreso.equals(c.referencia()) : c.dia().equals(dia)).forEach(c -> claveDe.put(c.original(), c.nueva()));
            Medicamento medicamento = catalogo.get(r.clave());
            List<Indicacion> suyas = indicaciones.getOrDefault(Integer.valueOf(ingreso), List.of()).stream()
                    .filter(i -> i.vigenteEl(dia) && r.clave().equals(claveDe.getOrDefault(i.origen(), i.clave()))).toList();
            Integer indicadas = indicadasElDia(suyas.stream().map(i -> ServicioCarrito.piezasDelDia(i.dosis(), i.unidad(), i.dosis24h(), medicamento))
                    .collect(Collectors.toCollection(ArrayList::new)));
            if (indicadas == null) return;
            int van = 0;
            Entregado sePaso = null;
            for (Entregado e : partes) {
                van += e.piezas();
                if (sePaso == null && van > indicadas) sePaso = e;
            }
            if (sePaso == null) return;
            Set<String> posologias = suyas.stream().map(Indicacion::posologia).filter(java.util.Objects::nonNull).collect(Collectors.toCollection(LinkedHashSet::new));
            lista.add(new DeMas(sePaso.fecha(), sePaso.usuarioId(), sePaso.usuario(), r.folio(), r.paciente(), r.clave(),
                    medicamento == null ? r.clave() : medicamento.getNombreGenerico(), indicadas, van, String.join(" y ", posologias)));
        });
        lista.sort(java.util.Comparator.comparing(DeMas::fecha).reversed());
        return Collections.unmodifiableList(lista);
    }

    private static LocalDateTime hora(Timestamp t) {
        return t == null ? null : t.toLocalDateTime();
    }
}
