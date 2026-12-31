package com.example.backend.farmacia.service;

import com.example.backend.intelisis.service.NombrePaciente;

import com.example.backend.farmacia.dto.CarritoResponse;
import com.example.backend.farmacia.dto.HojaBajaResponse;
import com.example.backend.farmacia.dto.HojaIndicacionesResponse;
import com.example.backend.farmacia.dto.LineaCarrito;
import com.example.backend.farmacia.dto.MedicamentoHojaResponse;
import com.example.backend.farmacia.dto.MedicoHojaResponse;
import com.example.backend.farmacia.dto.PartidaBajaResponse;
import com.example.backend.farmacia.entity.Entrega;
import com.example.backend.farmacia.entity.FarmaciaBajaVolumen;
import com.example.backend.farmacia.entity.FarmaciaHojaBaja;
import com.example.backend.farmacia.entity.Receta;
import com.example.backend.farmacia.repository.EntregaRepository;
import com.example.backend.farmacia.repository.FarmaciaBajaVolumenRepository;
import com.example.backend.farmacia.repository.FarmaciaHojaBajaRepository;
import com.example.backend.farmacia.repository.RecetaRepository;
import com.example.backend.hospitalizacion.service.ServicioSincronizacionHospitalizacion;
import com.example.backend.usuarios.entity.Usuario;
import com.example.backend.intelisis.config.ConexionIntelisis;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Period;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Lo que se imprime del carrito de Hospitalización:
 *  - Antes de armarlo: "Indicaciones médicas activas", igual a la de Intelisis (una por paciente).
 *    Indicaciones generales, dieta, médicos, sexo y fecha de nacimiento se LEEN de Intelisis en
 *    ese momento y no se guardan; los medicamentos salen de lo que SICOMED ya guarda.
 *  - Al terminarlo: la hoja de baja propia de SICOMED (mismo acomodo que "Consumo Farmacia"), una
 *    por paciente y día, con folio consecutivo de SICOMED. Precio y unidad se leen de Intelisis.
 *
 * Validado (2026-10-28): el precio es ArtCosto.CostoPromedio de Farmacia (empresa NBR, sucursal 0),
 * el mismo con que se captura el "Consumo Farmacia"; los médicos salen de Usuario + Personal.
 */
@Service
public class ServicioHojasCarrito {

    private static final Logger log = LoggerFactory.getLogger(ServicioHojasCarrito.class);
    private static final DateTimeFormatter INICIA = DateTimeFormatter.ofPattern("dd/MMM/yy HH:mm", Locale.forLanguageTag("es-MX"));
    private static final DateTimeFormatter OBSERVACIONES = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final JdbcTemplate haero;
    private final ConexionIntelisis conexion;
    private final ServicioCarrito carrito;
    private final ServicioInventarioFarmacia inventario;
    private final RecetaRepository recetas;
    private final EntregaRepository entregas;
    private final FarmaciaHojaBajaRepository hojasBaja;
    private final FarmaciaBajaVolumenRepository bajasVolumen;
    // Empresa y sucursal de Farmacia en Intelisis: su ArtCosto es el que usa el "Consumo Farmacia".
    private final String empresa;
    private final int sucursal;

    private final FoliosAnuales folios;

    public ServicioHojasCarrito(JdbcTemplate haero, ConexionIntelisis conexion, ServicioCarrito carrito, ServicioInventarioFarmacia inventario,
                                RecetaRepository recetas, EntregaRepository entregas, FarmaciaHojaBajaRepository hojasBaja,
                                FarmaciaBajaVolumenRepository bajasVolumen,
                                @org.springframework.beans.factory.annotation.Value("${intelisis.empresa:NBR}") String empresa,
                                @org.springframework.beans.factory.annotation.Value("${intelisis.sucursal:0}") int sucursal,
                                FoliosAnuales folios) {
        this.folios = folios;
        this.haero = haero;
        this.conexion = conexion;
        this.carrito = carrito;
        this.inventario = inventario;
        this.recetas = recetas;
        this.entregas = entregas;
        this.hojasBaja = hojasBaja;
        this.bajasVolumen = bajasVolumen;
        this.empresa = empresa;
        this.sucursal = sucursal;
    }

    // ---------- Indicaciones médicas activas ----------

    /**
     * Una hoja por paciente del área; con "ingresos" solo los elegidos. Solo lleva las indicaciones
     * de medicamento del día (lo que entra al carrito de hoy: lo nuevo y lo pendiente de ayer), y
     * nunca sale un paciente sin ellas. {@code desdeIngreso}: todas las indicaciones de la estancia (activas y
     * suspendidas, de la más nueva a la más vieja) de los pacientes elegidos, tengan o no algo del día.
     */
    public List<HojaIndicacionesResponse> indicaciones(String central, Collection<Integer> ingresos, LocalDate dia, boolean desdeIngreso) {
        // Un día anterior (de los 7 del historial de la cama) para volver a imprimir su indicación.
        LocalDate hoy = dia != null ? dia : LocalDate.now();
        if (hoy.isAfter(LocalDate.now()) || hoy.isBefore(LocalDate.now().minusDays(ServicioCarrito.DIAS_HISTORIAL - 1))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Solo se imprimen indicaciones de los últimos " + ServicioCarrito.DIAS_HISTORIAL + " días");
        }
        List<ServicioCarrito.Internado> internados = carrito.internados(central).stream()
                .filter(i -> ingresos == null || ingresos.isEmpty() || ingresos.contains(i.idIngreso()))
                .filter(i -> desdeIngreso || carrito.lineas(i.idIngreso(), hoy).stream().anyMatch(l -> !"SUSPENDIDO".equals(l.getEstado())))
                .toList();
        if (internados.isEmpty()) {
            return List.of();
        }
        // Hoy: todos los medicamentos activos, como la hoja de Intelisis (el filtro de arriba solo decide qué pacientes salen).
        // Un día anterior: solo lo que entró al carrito ese día (lo activo de hoy ya no es lo de entonces).
        boolean soloDelDia = !desdeIngreso && hoy.isBefore(LocalDate.now());
        DeIntelisis intelisis = leerDeIntelisis(internados);
        LocalDateTime ahora = LocalDateTime.now();
        List<HojaIndicacionesResponse> hojas = new ArrayList<>();
        for (ServicioCarrito.Internado internado : internados) {
            // Lo del día por clave (o por nombre si no trae clave), con la indicación que manda en el carrito.
            Map<String, LocalDateTime> delDia = new HashMap<>();
            carrito.lineas(internado.idIngreso(), hoy).stream()
                    .filter(l -> !"SUSPENDIDO".equals(l.getEstado()))
                    .forEach(l -> delDia.put(l.getClave() != null ? l.getClave() : "SIN-CLAVE:" + l.getMedicamento(), l.getIndicadoEn()));
            List<MedicamentoHojaResponse> porHorario = new ArrayList<>();
            List<MedicamentoHojaResponse> porInfusion = new ArrayList<>();
            Set<String> yaEnHoja = new HashSet<>();
            haero.query("""
                    SELECT clave, medicamento, dosis, unidad, via, cada, cada_unidad, dosis_24h, unidosis, inicia, indicado_en, nota,
                           externo, folio, infusion, numero_horas, activo
                    FROM hosp_medicamento WHERE id_ingreso = ? AND (activo = 1 OR ? = 1) ORDER BY indicado_en DESC, id DESC
                    """, rs -> {
                String llave = rs.getString(1) != null ? rs.getString(1) : "SIN-CLAVE:" + rs.getString(2);
                Timestamp indicado = rs.getTimestamp(11);
                if (soloDelDia && (!delDia.containsKey(llave) || !Objects.equals(delDia.get(llave), indicado == null ? null : indicado.toLocalDateTime()))) {
                    return;
                }
                // Por clave, la indicación más reciente (la que manda; vienen de la más nueva a la más vieja).
                if (!desdeIngreso && !yaEnHoja.add(llave)) {
                    return;
                }
                boolean infusion = rs.getBoolean(15);
                Timestamp inicia = rs.getTimestamp(10) != null ? rs.getTimestamp(10) : rs.getTimestamp(11);
                StringBuilder texto = new StringBuilder();
                float dosis = rs.getFloat(3);
                if (!rs.wasNull()) {
                    texto.append(dosis % 1 == 0 ? String.valueOf((int) dosis) : String.valueOf(dosis));
                    if (rs.getString(4) != null) texto.append(' ').append(rs.getString(4));
                }
                if (rs.getString(5) != null) texto.append(" Vía ").append(rs.getString(5));
                if (infusion) {
                    int horas = rs.getInt(16);
                    if (!rs.wasNull()) texto.append(" para ").append(horas).append(" horas");
                } else if (rs.getBoolean(9)) {
                    texto.append(" Unidosis");
                } else {
                    int cada = rs.getInt(6);
                    if (!rs.wasNull() && cada > 0) {
                        texto.append(" Cada ").append(cada).append(' ').append(rs.getString(7) != null ? rs.getString(7) : "horas").append(';');
                    }
                    int dosis24 = rs.getInt(8);
                    if (!rs.wasNull()) texto.append(' ').append(dosis24).append(" Dosis para 24 horas;");
                }
                if (inicia != null) texto.append("  Inicia: ").append(inicia.toLocalDateTime().format(INICIA));
                if (!rs.getBoolean(17)) texto.append("  · SUSPENDIDA");
                int folio = rs.getInt(14);
                Integer folioONull = rs.wasNull() ? null : folio;
                MedicamentoHojaResponse m = new MedicamentoHojaResponse(rs.getString(1), rs.getString(2), texto.toString().strip(),
                        rs.getString(12), rs.getBoolean(13), folioONull);
                (infusion ? porInfusion : porHorario).add(m);
            }, internado.idIngreso(), desdeIngreso ? 1 : 0);

            Map<String, Object> paciente = intelisis.pacientes.getOrDefault(internado.expediente(), Map.of());
            Map<String, Object> nota = intelisis.ultimaIndicacion.getOrDefault(internado.idIngreso(), Map.of());
            // La dieta vigente es la que tiene enfermería; si no hay, la de la última indicación.
            String[] dieta = intelisis.dietas.getOrDefault(internado.idIngreso(),
                    new String[]{(String) nota.get("desayuno"), (String) nota.get("comida"), (String) nota.get("cena")});
            LocalDate nacimiento = paciente.get("nacimiento") instanceof Timestamp t ? t.toLocalDateTime().toLocalDate() : null;
            hojas.add(new HojaIndicacionesResponse(internado.idIngreso(), internado.paciente(), (String) paciente.get("sexo"),
                    edad(nacimiento, ahora.toLocalDate()), nacimiento, internado.expediente(), internado.espacio(), central, ahora,
                    intelisis.generales.getOrDefault(internado.idIngreso(), List.of()), porHorario, porInfusion,
                    dieta[0], dieta[1], dieta[2],
                    intelisis.medicos.get((String) nota.get("tratante")), intelisis.medicos.get((String) nota.get("adscrito")),
                    intelisis.disponible));
        }
        return hojas;
    }

    /** "27 Años, 2 Meses, 20 Días", como la hoja de Intelisis. */
    static String edad(LocalDate nacimiento, LocalDate hoy) {
        if (nacimiento == null) {
            return null;
        }
        Period p = Period.between(nacimiento, hoy);
        return p.getYears() + " Años, " + p.getMonths() + " Meses, " + p.getDays() + " Días";
    }

    private static final class DeIntelisis {
        boolean disponible;
        final Map<String, Map<String, Object>> pacientes = new HashMap<>();
        final Map<Integer, List<String>> generales = new HashMap<>();
        final Map<Integer, Map<String, Object>> ultimaIndicacion = new HashMap<>();
        final Map<String, MedicoHojaResponse> medicos = new HashMap<>();
        // Desayuno, comida y cena vigentes (vsa_EnfDieta), por ingreso.
        final Map<Integer, String[]> dietas = new HashMap<>();
    }

    /** Lo que no se guarda en SICOMED, leído en el momento (solo SELECT). Si falla, la hoja sale sin eso. */
    private DeIntelisis leerDeIntelisis(List<ServicioCarrito.Internado> internados) {
        DeIntelisis datos = new DeIntelisis();
        Optional<JdbcTemplate> plantilla = conexion.plantilla();
        if (plantilla.isEmpty()) {
            return datos;
        }
        JdbcTemplate intelisis = plantilla.get();
        try {
            List<Object> ingresos = internados.stream().map(i -> (Object) i.idIngreso()).toList();
            List<Object> expedientes = internados.stream().map(ServicioCarrito.Internado::expediente).filter(e -> e != null).map(e -> (Object) e).toList();
            if (!expedientes.isEmpty()) {
                // El expediente guardado es ClaveECE (o Cliente si el paciente no tiene ClaveECE).
                intelisis.query("SELECT " + NombrePaciente.EXPEDIENTE_SQL + ", c.Sexo, c.FechaNacimiento FROM Cte c WITH (NOLOCK) WHERE " + NombrePaciente.EXPEDIENTE_SQL + " IN (" + marcadores(expedientes.size()) + ")",
                        rs -> {
                            Map<String, Object> p = new HashMap<>();
                            p.put("sexo", limpio(rs.getString(2)));
                            p.put("nacimiento", rs.getTimestamp(3));
                            datos.pacientes.put(limpio(rs.getString(1)), p);
                        }, expedientes.toArray());
            }
            intelisis.query("""
                    SELECT g.ID_IngHosp, g.Indicacion, g.Instruccion, g.Nota FROM vsa_IndMedicaGeneral g WITH (NOLOCK)
                    WHERE g.ID_IngHosp IN (""" + marcadores(ingresos.size()) + """
                    ) AND ISNULL(g.Suspendida, 0) = 0 ORDER BY g.Fecha, g.ID_IndMedicaGenral
                    """, rs -> {
                StringBuilder texto = new StringBuilder(Optional.ofNullable(limpio(rs.getString(2))).orElse(""));
                if (limpio(rs.getString(3)) != null) texto.append(texto.isEmpty() ? "" : ": ").append(limpio(rs.getString(3)));
                if (limpio(rs.getString(4)) != null) texto.append(" ").append(limpio(rs.getString(4)));
                if (!texto.isEmpty()) {
                    datos.generales.computeIfAbsent(rs.getInt(1), k -> new ArrayList<>()).add(texto.toString().strip());
                }
            }, ingresos.toArray());
            List<String> usuarios = new ArrayList<>();
            intelisis.query("""
                    SELECT ID_IngHosp, DesayunoTipo, ComidaTipo, CenaTipo, Usuario, MedicoAdscrito FROM (
                        SELECT m.*, ROW_NUMBER() OVER (PARTITION BY m.ID_IngHosp ORDER BY m.Fecha DESC, m.ID_IndMedica DESC) AS orden
                        FROM vsa_IndMedica m WITH (NOLOCK) WHERE m.ID_IngHosp IN (""" + marcadores(ingresos.size()) + """
                    )) x WHERE x.orden = 1
                    """, rs -> {
                Map<String, Object> n = new HashMap<>();
                n.put("desayuno", limpio(rs.getString(2)));
                n.put("comida", limpio(rs.getString(3)));
                n.put("cena", limpio(rs.getString(4)));
                n.put("tratante", limpio(rs.getString(5)));
                n.put("adscrito", limpio(rs.getString(6)));
                datos.ultimaIndicacion.put(rs.getInt(1), n);
                if (n.get("tratante") != null) usuarios.add((String) n.get("tratante"));
                if (n.get("adscrito") != null) usuarios.add((String) n.get("adscrito"));
            }, ingresos.toArray());
            // El médico solo escribe la dieta cuando la cambia (DietaMovimiento); la vigente queda en
            // vsa_EnfDieta, una "Activa" por paciente. En ayuno se imprime AYUNO en los tres tiempos.
            intelisis.query("""
                    SELECT ID_IngHosp, DesayunoTipo, ComidaTipo, CenaTipo, Ayuno FROM (
                        SELECT e.*, ROW_NUMBER() OVER (PARTITION BY e.ID_IngHosp ORDER BY e.Fecha DESC, e.ID_EnfDieta DESC) AS orden
                        FROM vsa_EnfDieta e WITH (NOLOCK) WHERE e.ID_IngHosp IN (""" + marcadores(ingresos.size()) + """
                        ) AND e.Estatus = 'Activa' AND ISNULL(e.Suspendida, 0) = 0
                    ) x WHERE x.orden = 1
                    """, rs -> {
                String[] dieta = rs.getBoolean(5)
                        ? new String[]{"AYUNO", "AYUNO", "AYUNO"}
                        : new String[]{limpio(rs.getString(2)), limpio(rs.getString(3)), limpio(rs.getString(4))};
                datos.dietas.put(rs.getInt(1), dieta);
            }, ingresos.toArray());
            if (!usuarios.isEmpty()) {
                intelisis.query(ServicioSincronizacionHospitalizacion.SQL_MEDICOS + "(" + marcadores(usuarios.size()) + ")", rs -> {
                    datos.medicos.put(limpio(rs.getString(1)), new MedicoHojaResponse(limpio(rs.getString(2)), limpio(rs.getString(3)), limpio(rs.getString(4))));
                }, usuarios.toArray());
            }
            datos.disponible = true;
        } catch (Exception e) {
            log.warn("Hoja de indicaciones sin datos de Intelisis: {}", e.getMessage());
            datos.disponible = false;
        }
        return datos;
    }

    // ---------- Terminar carrito y hoja de baja ----------

    /**
     * Termina el carrito del área (el del día o uno de urgencia): si algo que se metió se canceló
     * después o el paciente egresó, pide que se decida; asigna la hoja de cada paciente con algo
     * surtido hoy (detalle en SICOMED) y suma lo surtido desde el último carrito a la baja por volumen
     * del área y día (la que se captura en Intelisis). Regresa esa baja (vacío si no hubo surtidos nuevos).
     */
    @Transactional
    public List<HojaBajaResponse> terminar(String central, boolean confirmarCancelados, String nombreUsuario) {
        CarritoResponse actual = carrito.carrito(central);
        List<String> cancelados = actual.getCamas().stream()
                .flatMap(c -> c.getLineas().stream()
                        // Si el paciente ya egresó (alta, defunción...), todo lo surtido hoy se revisa igual que un cancelado.
                        .filter(l -> "SUSPENDIDO".equals(l.getEstado()) || (c.isEgresado() && l.getEntregadas() > 0))
                        .map(l -> "cama " + c.getEspacio() + ": " + l.getMedicamento() + (c.isEgresado() ? " (el paciente ya egresó)" : "")))
                .toList();
        if (!cancelados.isEmpty() && !confirmarCancelados) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Se cancelaron medicamentos que ya están en el carrito ("
                    + String.join("; ", cancelados) + "). Sácalos del carrito o confirma para terminar así.");
        }
        Usuario usuario = inventario.usuario(nombreUsuario);
        LocalDate hoy = LocalDate.now();
        LocalDateTime ahora = LocalDateTime.now();
        // Las recetas de hoy de los pacientes de ESTE carrito: lo suyo entra a la baja aunque su hoja del día haya quedado
        // en otra área (paciente que cambió de cama/área en el día); si no, se quedaba en el carrito sin folio.
        java.util.Set<Long> recetasDelCarrito = new java.util.HashSet<>(java.util.List.of(-1L));
        Map<Long, String> espacioDeReceta = new HashMap<>();
        for (var cama : actual.getCamas()) {
            boolean conSurtido = cama.getLineas().stream().mapToInt(LineaCarrito::getEntregadas).sum() > 0;
            if (!conSurtido) {
                continue;
            }
            recetas.findByFolioIgnoreCase(ServicioCarrito.folio(hoy, cama.getIdIngreso())).ifPresent(r -> {
                recetasDelCarrito.add(r.getId());
                espacioDeReceta.put(r.getId(), cama.getEspacio());
            });
        }
        carrito.registrarCierre(central, usuario);

        if (entregas.sinBajaConHojaDelDia(hoy, central, recetasDelCarrito) == 0) {
            return List.of();
        }
        // Una baja por área y día: lo de urgencia se suma a la del día (mismo folio).
        FarmaciaBajaVolumen baja = bajasVolumen.findFirstByDiaAndCentralOrderByFolio(hoy, central).orElseGet(() -> {
            FarmaciaBajaVolumen nueva = new FarmaciaBajaVolumen();
            nueva.setDia(hoy);
            nueva.setCentral(central);
            return nueva;
        });
        baja.setFecha(ahora);
        baja.setUsuario(usuario);
        bajasVolumen.saveAndFlush(baja);
        int folio = baja.getFolio();
        entregas.asignarBajaVolumenDelDia(folio, hoy, central, ahora, recetasDelCarrito);
        // Una hoja (y un folio) por despacho: lo que salió en ESTE cierre, aunque el paciente ya tenga hoja de la mañana.
        List<Long> conDespacho = haero.queryForList("SELECT DISTINCT receta_id FROM farmacia_entrega WHERE cierre_carrito = ? AND baja_volumen_folio = ? ORDER BY receta_id",
                Long.class, Timestamp.valueOf(ahora), folio);
        for (Long recetaId : conDespacho) {
            String espacio = espacioDeReceta.containsKey(recetaId) ? espacioDeReceta.get(recetaId)
                    : haero.queryForList("SELECT TOP 1 espacio FROM farmacia_hoja_baja WHERE receta_id = ? ORDER BY folio DESC", String.class, recetaId)
                    .stream().findFirst().orElse(null);
            FarmaciaHojaBaja hoja = new FarmaciaHojaBaja();
            hoja.setReceta(recetas.getReferenceById(recetaId));
            hoja.setDia(hoy);
            hoja.setCentral(central);
            hoja.setEspacio(espacio);
            hoja.setFecha(ahora);
            hoja.setCierre(ahora);
            hoja.setUsuario(usuario);
            String turno = FoliosAnuales.turnoDe(usuario, ahora);
            hoja.setFolioAnual(folios.siguiente("HOSPITALIZACION", turno));
            hoja.setFolioAnio(hoy.getYear());
            hoja.setFolioTurno(turno);
            hojasBaja.save(hoja);
        }
        hojasBaja.flush();
        return bajasVolumen(central, hoy, folio);
    }

    /** Lo que regresa el surtido de un día anterior: con esto se abre la hoja del paciente (solo ese surtido). */
    public record SurtidoDiaAnterior(String central, LocalDate dia, int ingreso, LocalDateTime cierre, int bajaVolumen) {
    }

    /**
     * Surtido de un día anterior (Historial de la cama): se registra en la receta de ese día y queda como un despacho propio,
     * con su hoja de paciente (sin folio automático: es de otro día) y dentro de la baja por volumen de ese día.
     * shortcut: si la baja por volumen de ese día ya se capturó en Intelisis, se captura aparte solo lo de esta hoja.
     */
    @Transactional
    public SurtidoDiaAnterior surtirDiaAnterior(int idIngreso, LocalDate dia, String clave, Integer piezas, String lote, LocalDateTime cierre,
                                                String aditivoDe, String nombreUsuario) {
        // Carrito con fecha de otro día: todo lo surtido en esa sesión comparte el cierre (una hoja por paciente, no una por medicamento).
        LocalDateTime ahora = LocalDateTime.now();
        boolean mismaSesion = cierre != null && cierre.toLocalDate().equals(ahora.toLocalDate()) && !cierre.isAfter(ahora);
        return registrarDiaAnterior(idIngreso, dia, clave, piezas, lote, aditivoDe, nombreUsuario, mismaSesion ? cierre : ahora);
    }

    // ahora: el mismo para todos los lotes de un despacho, así salen juntos en su hoja.
    private SurtidoDiaAnterior registrarDiaAnterior(int idIngreso, LocalDate dia, String clave, Integer piezas, String lote, String aditivoDe, String nombreUsuario,
                                                    LocalDateTime ahora) {
        var entrega = carrito.surtirDiaAnterior(idIngreso, dia, clave, piezas, lote, aditivoDe, nombreUsuario);
        Usuario usuario = inventario.usuario(nombreUsuario);
        Receta receta = recetas.findByFolioIgnoreCase(ServicioCarrito.folio(dia, idIngreso)).orElseThrow();
        String espacio = carrito.internadoOEgresado(idIngreso).espacio();
        // La hoja de ESTE despacho (los lotes de una misma sesión comparten el cierre). Si el paciente ya se había surtido
        // ese día, su área se respeta; lo de antes se queda en su propia hoja con su folio.
        Timestamp cierre = Timestamp.valueOf(ahora);
        String central = haero.queryForList("SELECT central FROM farmacia_hoja_baja WHERE receta_id = ? AND cierre = ?", String.class, receta.getId(), cierre)
                .stream().findFirst()
                .orElseGet(() -> {
                    String area = haero.queryForList("SELECT TOP 1 central FROM farmacia_hoja_baja WHERE receta_id = ? ORDER BY folio", String.class, receta.getId())
                            .stream().findFirst()
                            .orElseGet(() -> haero.queryForObject("SELECT central FROM hosp_cama WHERE espacio = ?", String.class, espacio));
                    FarmaciaHojaBaja hoja = new FarmaciaHojaBaja();
                    hoja.setReceta(receta);
                    hoja.setDia(dia);
                    hoja.setCentral(area);
                    hoja.setEspacio(espacio);
                    hoja.setFecha(ahora);
                    hoja.setCierre(ahora);
                    hoja.setUsuario(usuario);
                    hojasBaja.saveAndFlush(hoja);
                    return area;
                });
        FarmaciaBajaVolumen baja = bajasVolumen.findFirstByDiaAndCentralOrderByFolio(dia, central).orElseGet(() -> {
            FarmaciaBajaVolumen nueva = new FarmaciaBajaVolumen();
            nueva.setDia(dia);
            nueva.setCentral(central);
            nueva.setFecha(ahora);
            nueva.setUsuario(usuario);
            return bajasVolumen.saveAndFlush(nueva);
        });
        haero.update("UPDATE farmacia_entrega SET baja_volumen_folio = ?, cierre_carrito = ? WHERE id = ?", baja.getFolio(), Timestamp.valueOf(ahora), entrega.getId());
        // La hoja de ese día toma el folio que le toca por su fecha (los de ese turno se recorren); si ya tenía, se queda.
        hojasBaja.flush();
        haero.queryForList("SELECT folio_turno FROM farmacia_hoja_baja WHERE receta_id = ? AND cierre = ? AND folio_anual IS NULL", receta.getId(), cierre)
                .stream().findFirst().ifPresent(h -> {
                    String turno = h.get("folio_turno") != null ? (String) h.get("folio_turno") : FoliosAnuales.turnoDe(usuario, ahora);
                    haero.update("UPDATE farmacia_hoja_baja SET folio_turno = ?, folio_anio = ? WHERE receta_id = ? AND cierre = ?", turno, dia.getYear(), receta.getId(), cierre);
                    folios.reacomodar("HOSPITALIZACION", turno, dia.getYear(), dia);
                });
        return new SurtidoDiaAnterior(central, dia, idIngreso, ahora, baja.getFolio());
    }

    /**
     * Lo que ya se metió hoy al carrito (todavía sin finalizar) se surtió otro día: sale del carrito de hoy y se registra en
     * ese día, con los mismos lotes, su hoja y la baja por volumen de ese día. Varias claves (toda la cama) van en una sola hoja. Todo o nada.
     */
    @Transactional
    public SurtidoDiaAnterior pasarADiaAnterior(int idIngreso, List<String> claves, LocalDate dia, String nombreUsuario) {
        if (claves == null || claves.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Elige qué medicamentos cambian de fecha");
        }
        LocalDateTime ahora = LocalDateTime.now();
        SurtidoDiaAnterior ultimo = null;
        for (String clave : claves) {
            ultimo = pasarClave(idIngreso, clave, dia, nombreUsuario, ahora);
        }
        return ultimo;
    }

    private SurtidoDiaAnterior pasarClave(int idIngreso, String clave, LocalDate dia, String nombreUsuario, LocalDateTime ahora) {
        Map<String, Integer> porLote = new java.util.LinkedHashMap<>();
        haero.query("""
                SELECT fl.numero_lote, SUM(p.piezas - p.piezas_devueltas)
                FROM farmacia_entrega_partida p JOIN farmacia_entrega e ON e.id = p.entrega_id JOIN farmacia_receta r ON r.id = e.receta_id
                JOIN farmacia_receta_clave rc ON rc.id = p.receta_clave_id JOIN farmacia_lote fl ON fl.id = p.farmacia_lote_id
                WHERE r.folio = ? AND rc.medicamento_clave = ? AND e.baja_volumen_folio IS NULL
                GROUP BY fl.numero_lote HAVING SUM(p.piezas - p.piezas_devueltas) > 0
                """, rs -> {
            porLote.put(rs.getString(1), rs.getInt(2));
        }, ServicioCarrito.folio(LocalDate.now(), idIngreso), clave);
        if (porLote.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No hay " + clave + " en el carrito abierto de ese paciente");
        }
        com.example.backend.farmacia.dto.QuitarCarritoRequest quitar = new com.example.backend.farmacia.dto.QuitarCarritoRequest();
        quitar.setIdIngreso(idIngreso);
        quitar.setClave(clave);
        quitar.setMotivo("Se surtió el " + (dia == null ? "" : dia.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"))) + ": pasa a ese día");
        carrito.quitar(quitar, nombreUsuario);
        SurtidoDiaAnterior ultimo = null;
        for (var lote : porLote.entrySet()) {
            ultimo = registrarDiaAnterior(idIngreso, dia, clave, lote.getValue(), lote.getKey(), null, nombreUsuario, ahora);
        }
        return ultimo;
    }

    /**
     * Baja por volumen del área en el día (o la de un folio): por clave y lote, lo que salió en los
     * carritos terminados (el del día y los de urgencia). Se captura en Intelisis con su folio en "Observaciones".
     * shortcut: lo devuelto después de capturar la baja también se resta aquí; si llega a pasar, conciliar a mano.
     */
    public List<HojaBajaResponse> bajasVolumen(String central, LocalDate dia, Integer folio) {
        List<Object> parametros = new ArrayList<>(List.of(java.sql.Date.valueOf(dia), central));
        String filtro = "";
        if (folio != null) {
            filtro = " AND b.folio = ?";
            parametros.add(folio);
        }
        List<Map<String, Object>> bajas = haero.queryForList("""
                SELECT b.folio, b.dia, b.fecha, b.central, u.nombre_completo
                FROM farmacia_baja_volumen b JOIN usuario u ON u.id = b.usuario_id
                WHERE b.dia = ? AND b.central = ?""" + filtro + " ORDER BY b.folio", parametros.toArray());
        if (bajas.isEmpty()) {
            return List.of();
        }
        Map<Long, List<Object[]>> partidas = new HashMap<>();
        List<Object> folios = bajas.stream().map(b -> b.get("folio")).toList();
        haero.query("""
                SELECT e.baja_volumen_folio, rc.medicamento_clave, fl.numero_lote, fl.caducidad, SUM(p.piezas - p.piezas_devueltas)
                FROM farmacia_entrega_partida p
                JOIN farmacia_entrega e ON e.id = p.entrega_id
                JOIN farmacia_receta_clave rc ON rc.id = p.receta_clave_id
                JOIN farmacia_lote fl ON fl.id = p.farmacia_lote_id
                WHERE e.baja_volumen_folio IN (""" + marcadores(folios.size()) + """
                ) GROUP BY e.baja_volumen_folio, rc.medicamento_clave, fl.numero_lote, fl.caducidad
                HAVING SUM(p.piezas - p.piezas_devueltas) > 0
                ORDER BY rc.medicamento_clave
                """, rs -> {
            partidas.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>())
                    .add(new Object[]{rs.getString(2), rs.getString(3), rs.getDate(4).toLocalDate(), rs.getInt(5)});
        }, folios.toArray());
        // Sin paciente ni cama: es el total del área. "V" para no confundirlo con el folio de una hoja por paciente.
        return armar(bajas, "folio", partidas, "V");
    }

    /**
     * Las hojas de baja del área en el día (o la de un paciente), con lo que realmente salió. {@code cierre}: solo lo que
     * entró en ese cierre de carrito (lo que se imprime al finalizar; una urgencia no repite lo de la mañana).
     */
    public List<HojaBajaResponse> hojasBaja(String central, LocalDate dia, Integer idIngreso, LocalDateTime cierre) {
        List<Object> parametros = new ArrayList<>(List.of(java.sql.Date.valueOf(dia), central));
        String filtro = "";
        if (idIngreso != null) {
            // Por ingreso y no por el folio del día: si se cambió la fecha, la receta conserva el folio de su día original.
            filtro = " AND r.folio LIKE ?";
            parametros.add(ServicioCarrito.PREFIJO_FOLIO + "________-" + idIngreso);
        }
        List<Map<String, Object>> hojas = haero.queryForList("""
                SELECT h.folio, h.folio_anual, h.folio_turno, h.dia, h.fecha, h.espacio, h.central, r.id AS receta, r.folio AS receta_folio, r.paciente_nombre,
                       r.paciente_expediente, u.nombre_completo
                FROM farmacia_hoja_baja h JOIN farmacia_receta r ON r.id = h.receta_id JOIN usuario u ON u.id = h.usuario_id
                WHERE h.dia = ? AND h.central = ?""" + filtro + " ORDER BY h.folio", parametros.toArray());
        if (hojas.isEmpty()) {
            return List.of();
        }

        // Las partidas de cada hoja: solo las de su despacho (ENTREGA_DE_HOJA), no todo lo del paciente en el día.
        Map<Long, List<Object[]>> partidasPorHoja = new HashMap<>();
        List<Object> foliosHoja = hojas.stream().map(h -> h.get("folio")).toList();
        haero.query("""
                SELECT h.folio, rc.medicamento_clave, fl.numero_lote, fl.caducidad, SUM(p.piezas - p.piezas_devueltas)
                FROM farmacia_hoja_baja h
                JOIN farmacia_entrega e ON e.receta_id = h.receta_id AND """ + ENTREGA_DE_HOJA + """
                JOIN farmacia_entrega_partida p ON p.entrega_id = e.id
                JOIN farmacia_receta_clave rc ON rc.id = p.receta_clave_id
                JOIN farmacia_lote fl ON fl.id = p.farmacia_lote_id
                WHERE h.folio IN (""" + marcadores(foliosHoja.size()) + """
                ) """ + (cierre != null ? "AND e.cierre_carrito BETWEEN DATEADD(SECOND, -1, ?) AND DATEADD(SECOND, 1, ?) " : "") + """
                GROUP BY h.folio, rc.medicamento_clave, fl.numero_lote, fl.caducidad
                HAVING SUM(p.piezas - p.piezas_devueltas) > 0
                ORDER BY rc.medicamento_clave
                """, rs -> {
            partidasPorHoja.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>())
                    .add(new Object[]{rs.getString(2), rs.getString(3), rs.getDate(4).toLocalDate(), rs.getInt(5)});
        }, cierre != null ? java.util.stream.Stream.concat(foliosHoja.stream(), java.util.stream.Stream.of((Object) Timestamp.valueOf(cierre), Timestamp.valueOf(cierre))).toArray() : foliosHoja.toArray());
        if (cierre != null) {
            // Solo las hojas con algo en ese cierre.
            hojas = hojas.stream().filter(h -> partidasPorHoja.containsKey(((Number) h.get("folio")).longValue())).toList();
        }
        marcarRevisar(hojas, partidasPorHoja);
        return armar(hojas, "folio", partidasPorHoja, "");
    }

    /**
     * La entrega {@code e} va en la hoja {@code h} (misma receta): la del despacho con su cierre; una hoja sin cierre
     * (Quimio, Quirófano, las de antes) lleva lo de la receta que no esté en una hoja de despacho.
     */
    static final String ENTREGA_DE_HOJA = "(h.cierre = e.cierre_carrito OR (h.cierre IS NULL AND NOT EXISTS "
            + "(SELECT 1 FROM farmacia_hoja_baja hd WHERE hd.receta_id = e.receta_id AND hd.cierre = e.cierre_carrito)))";

    /** Un surtido (entrega) de cualquier área, para reimprimir su hoja de baja desde el historial. */
    /** {@code entregas}: todas las entregas de esa receta en el día (el carrito guarda una por medicamento). */
    public record SurtidoHistorial(long id, String folio, LocalDateTime fecha, String area, String receta, String paciente,
                                   String expediente, int piezas, String despachador, String central, LocalDate diaHoja, Integer ingreso,
                                   List<Long> entregas, LocalDateTime cierre) {
    }

    static String areaDeReceta(String folioReceta) {
        if (folioReceta == null) return "VENTANILLA";
        if (folioReceta.startsWith(ServicioCarrito.PREFIJO_FOLIO)) return "HOSPITALIZACION";
        if (folioReceta.startsWith(ServicioQuimioterapia.PREFIJO_FOLIO)) return "QUIMIOTERAPIA";
        if (folioReceta.startsWith(ServicioCajasQuirofano.PREFIJO_FOLIO)) return "QUIROFANO";
        return "VENTANILLA";
    }

    /**
     * Todos los surtidos entre dos días (de cualquier área o de una), lo más nuevo arriba. {@code buscar}: paciente,
     * expediente, folio de receta o de entrega. Hospitalización trae su hoja por paciente (central, día e ingreso) si ya se terminó.
     */
    public List<SurtidoHistorial> historial(LocalDate desde, LocalDate hasta, String area, String buscar) {
        List<Object> parametros = new ArrayList<>(List.of(Timestamp.valueOf(desde.atStartOfDay()), Timestamp.valueOf(hasta.plusDays(1).atStartOfDay())));
        StringBuilder filtro = new StringBuilder();
        String texto = buscar == null ? "" : buscar.trim();
        if (!texto.isEmpty()) {
            String entrega = texto.toUpperCase(Locale.ROOT).replaceFirst("^E-?0*", "");
            // anual[1] solo puede ser M, V o D (lo valida leer), así que va directo en el SQL.
            Object[] anual = FoliosAnuales.leer(texto);
            filtro.append(" AND (r.paciente_nombre LIKE ? OR r.paciente_expediente LIKE ? OR r.folio LIKE ?")
                    .append(entrega.matches("\\d{1,12}") ? " OR e.id = " + Long.parseLong(entrega) : "")
                    // También por el folio consecutivo del área (41376, 46015…).
                    .append(anual == null ? "" : " OR (e.folio_anual = " + anual[0] + (anual[1] == null ? "" : " AND e.folio_turno = '" + anual[1] + "'")
                            + ") OR (h.folio_anual = " + anual[0] + (anual[1] == null ? "" : " AND h.folio_turno = '" + anual[1] + "'") + ")")
                    .append(')');
            parametros.addAll(List.of("%" + texto + "%", texto + "%", "%" + texto + "%"));
        }
        List<SurtidoHistorial> lista = haero.query("""
                SELECT TOP 500 e.id, e.fecha, r.folio, r.paciente_nombre, r.paciente_expediente, u.nombre_completo,
                       (SELECT COALESCE(SUM(p.piezas - p.piezas_devueltas), 0) FROM farmacia_entrega_partida p WHERE p.entrega_id = e.id),
                       h.central, h.dia, COALESCE(e.folio_anual, h.folio_anual), e.cierre_carrito,
                       CASE WHEN e.folio_anual IS NOT NULL THEN e.folio_turno ELSE h.folio_turno END
                FROM farmacia_entrega e JOIN farmacia_receta r ON r.id = e.receta_id JOIN usuario u ON u.id = e.usuario_id
                LEFT JOIN farmacia_hoja_baja h ON h.receta_id = r.id AND """ + ENTREGA_DE_HOJA + """
                WHERE e.fecha >= ? AND e.fecha < ?""" + filtro + " ORDER BY e.fecha DESC, e.id DESC", (rs, n) -> {
            String receta = rs.getString(3);
            String areaReceta = areaDeReceta(receta);
            Integer ingreso = "HOSPITALIZACION".equals(areaReceta) ? Integer.valueOf(receta.substring(receta.lastIndexOf('-') + 1)) : null;
            int anual = rs.getInt(10);
            String folioVisible = rs.wasNull() ? Entrega.folio(rs.getLong(1)) : FoliosAnuales.texto(anual, rs.getString(12));
            return new SurtidoHistorial(rs.getLong(1), folioVisible, rs.getTimestamp(2).toLocalDateTime(), areaReceta, receta,
                    rs.getString(4), rs.getString(5), rs.getInt(7), rs.getString(6), rs.getString(8),
                    rs.getDate(9) == null ? null : rs.getDate(9).toLocalDate(), ingreso, List.of(rs.getLong(1)),
                    rs.getTimestamp(11) == null ? null : rs.getTimestamp(11).toLocalDateTime());
        }, parametros.toArray());
        // Una fila por receta, día y despacho (cierre de carrito): el carrito guarda una entrega por medicamento, y un
        // paciente se puede surtir varias veces en el día; cada despacho con su propia hoja.
        Map<String, SurtidoHistorial> porReceta = new LinkedHashMap<>();
        for (SurtidoHistorial s : lista) {
            if (area != null && !area.isBlank() && !s.area().equals(area)) continue;
            porReceta.merge(s.receta() + "|" + s.fecha().toLocalDate() + "|" + s.cierre(), s, (a, b) -> {
                List<Long> entregas = new ArrayList<>(a.entregas());
                entregas.addAll(b.entregas());
                return new SurtidoHistorial(a.id(), a.folio(), a.fecha(), a.area(), a.receta(), a.paciente(), a.expediente(),
                        a.piezas() + b.piezas(), a.despachador(), a.central(), a.diaHoja(), a.ingreso(), entregas, a.cierre());
            });
        }
        return new ArrayList<>(porReceta.values());
    }

    /**
     * Hoja de baja de un surtido (entrega) de cualquier área, al terminarlo o desde el historial: no lleva fila en
     * farmacia_hoja_baja, el folio es el de la entrega ("E-000123"), que se escribe en Observaciones al capturar el "Consumo Farmacia" en Intelisis.
     */
    public List<HojaBajaResponse> hojaDeEntrega(List<Long> entregaIds) {
        if (entregaIds == null || entregaIds.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indica la entrega");
        }
        long entregaId = entregaIds.get(0);
        List<Map<String, Object>> hojas = haero.queryForList("""
                SELECT e.id AS folio, e.folio_anual, e.folio_turno, e.id AS entrega, CAST(e.fecha AS date) AS dia, e.fecha, CAST(NULL AS varchar(40)) AS espacio,
                       CAST(NULL AS varchar(20)) AS central, r.folio AS receta_folio, r.paciente_nombre, r.paciente_expediente, u.nombre_completo
                FROM farmacia_entrega e JOIN farmacia_receta r ON r.id = e.receta_id JOIN usuario u ON u.id = e.usuario_id
                WHERE e.id = ?""", entregaId);
        if (hojas.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No existe esa entrega");
        }
        // Todas las entregas juntas en una hoja (las del carrito de un paciente en el día), con el encabezado de la primera.
        Map<Long, List<Object[]>> partidas = new HashMap<>();
        haero.query("""
                SELECT rc.medicamento_clave, fl.numero_lote, fl.caducidad, SUM(p.piezas - p.piezas_devueltas)
                FROM farmacia_entrega_partida p
                JOIN farmacia_receta_clave rc ON rc.id = p.receta_clave_id
                JOIN farmacia_lote fl ON fl.id = p.farmacia_lote_id
                WHERE p.entrega_id IN (""" + marcadores(entregaIds.size()) + """
                ) GROUP BY rc.medicamento_clave, fl.numero_lote, fl.caducidad
                HAVING SUM(p.piezas - p.piezas_devueltas) > 0
                ORDER BY rc.medicamento_clave
                """, rs -> {
            partidas.computeIfAbsent(entregaId, k -> new ArrayList<>())
                    .add(new Object[]{rs.getString(1), rs.getString(2), rs.getDate(3).toLocalDate(), rs.getInt(4)});
        }, entregaIds.toArray());
        hojas.forEach(h -> h.put("central", areaDeReceta((String) h.get("receta_folio"))));
        return armar(hojas, "entrega", partidas, "E-");
    }

    /**
     * Hoja de una baja por stock de un área (ej. soluciones): todos sus lotes en una hoja, sin paciente. El folio es el de
     * la primera baja ("S-000123"). El área va como "STOCK:Quimioterapia" para que la hoja la escriba tal cual.
     */
    public List<HojaBajaResponse> hojaDeStock(List<Long> bajaIds) {
        if (bajaIds == null || bajaIds.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indica la baja");
        }
        List<Long> ids = bajaIds.stream().distinct().sorted().toList();
        List<Map<String, Object>> bajas = haero.queryForList("""
                SELECT b.id AS folio, CAST(NULL AS int) AS folio_anual, CAST(b.fecha AS date) AS dia, b.fecha, b.detalle, b.usuario_id,
                       CONCAT('STOCK:', b.detalle) AS central, u.nombre_completo
                FROM farmacia_baja b JOIN usuario u ON u.id = b.usuario_id
                WHERE b.motivo = 'STOCK_AREA' AND b.id IN (""" + marcadores(ids.size()) + ") ORDER BY b.id", ids.toArray());
        if (bajas.size() != ids.size()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No existe esa baja por stock");
        }
        if (bajas.stream().map(b -> List.of(b.get("detalle"), b.get("dia"), b.get("usuario_id"))).distinct().count() > 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Esas bajas no son de la misma área, día y persona: van en hojas distintas");
        }
        long folio = ids.get(0);
        Map<Long, List<Object[]>> partidas = new HashMap<>();
        haero.query("""
                SELECT fl.medicamento_clave, fl.numero_lote, fl.caducidad, SUM(b.piezas)
                FROM farmacia_baja b JOIN farmacia_lote fl ON fl.id = b.farmacia_lote_id
                WHERE b.id IN (""" + marcadores(ids.size()) + """
                ) GROUP BY fl.medicamento_clave, fl.numero_lote, fl.caducidad
                ORDER BY fl.medicamento_clave, fl.caducidad
                """, rs -> {
            partidas.computeIfAbsent(folio, k -> new ArrayList<>())
                    .add(new Object[]{rs.getString(1), rs.getString(2), rs.getDate(3).toLocalDate(), rs.getInt(4)});
        }, ids.toArray());
        return armar(List.of(bajas.get(0)), "folio", partidas, "S-");
    }

    /**
     * Piezas surtidas distintas a la dosis del día indicada (dosis_24h): la partida se marca para
     * revisarla después, igual que en el carrito. Agrega a cada partida un quinto dato (revisar).
     */
    private void marcarRevisar(List<Map<String, Object>> hojas, Map<Long, List<Object[]>> partidasPorHoja) {
        Map<Integer, Long> recetaDelIngreso = new HashMap<>();
        Map<Long, Long> recetaDeHoja = new HashMap<>();
        for (Map<String, Object> h : hojas) {
            recetaDeHoja.put(((Number) h.get("folio")).longValue(), ((Number) h.get("receta")).longValue());
            String folio = (String) h.get("receta_folio");
            // Las hojas de Quimioterapia y Quirófano no son de una cama: no tienen dosis del día que revisar.
            if (folio == null || !folio.startsWith(ServicioCarrito.PREFIJO_FOLIO)) {
                continue;
            }
            recetaDelIngreso.put(Integer.valueOf(folio.substring(folio.lastIndexOf('-') + 1)), ((Number) h.get("receta")).longValue());
        }
        if (recetaDelIngreso.isEmpty()) {
            return;
        }
        Map<Long, Map<String, Integer>> dosis = new HashMap<>();
        // La indicación más reciente de cada clave manda (mismo criterio que el carrito).
        // Se compara contra las piezas del día (dosis ÷ contenido de la pieza × dosis en 24 h) cuando se pueden calcular.
        haero.query("SELECT id_ingreso, clave, dosis_24h, dosis, unidad FROM hosp_medicamento WHERE dosis_24h IS NOT NULL AND clave IS NOT NULL AND id_ingreso IN ("
                + marcadores(recetaDelIngreso.size()) + ") ORDER BY indicado_en", rs -> {
            float d = rs.getFloat(4);
            Float cantidad = rs.wasNull() ? null : d;
            Integer piezas = carrito.piezasDelDiaDeClave(cantidad, rs.getString(5), rs.getInt(3), rs.getString(2));
            dosis.computeIfAbsent(recetaDelIngreso.get(rs.getInt(1)), k -> new HashMap<>()).put(rs.getString(2), piezas != null ? piezas : rs.getInt(3));
        }, recetaDelIngreso.keySet().toArray());
        partidasPorHoja.forEach((hoja, partidas) -> {
            Map<String, Integer> porClave = new HashMap<>();
            partidas.forEach(p -> porClave.merge((String) p[0], (Integer) p[3], Integer::sum));
            Map<String, Integer> delDia = dosis.getOrDefault(recetaDeHoja.get(hoja), Map.of());
            partidas.replaceAll(p -> new Object[]{p[0], p[1], p[2], p[3],
                    delDia.get(p[0]) != null && !delDia.get(p[0]).equals(porClave.get(p[0]))});
        });
    }

    /**
     * Arma las hojas con descripción, unidad y precio de Intelisis. {@code llave} es la columna de
     * {@code hojas} con que se buscan sus partidas: {clave, lote, caducidad, piezas}.
     */
    List<HojaBajaResponse> armar(List<Map<String, Object>> hojas, String llave, Map<Long, List<Object[]>> partidasPorReceta,
                                         String prefijoFolio) {
        // Descripción y unidad como en Intelisis (clave "-1"), del espejo; precio leído en vivo.
        List<String> articulos = partidasPorReceta.values().stream().flatMap(List::stream)
                .map(p -> p[0] + ServicioCortes.SUFIJO_FARMACIA).distinct().toList();
        Map<String, String[]> descripcion = new HashMap<>();
        if (!articulos.isEmpty()) {
            haero.query("SELECT articulo, descripcion, unidad FROM intelisis_articulo WHERE articulo IN (" + marcadores(articulos.size()) + ")",
                    rs -> {
                        descripcion.put(rs.getString(1), new String[]{rs.getString(2), rs.getString(3)});
                    }, articulos.toArray());
        }
        Map<String, BigDecimal> precios = precios(articulos);

        List<HojaBajaResponse> respuesta = new ArrayList<>();
        for (Map<String, Object> h : hojas) {
            List<PartidaBajaResponse> partidas = new ArrayList<>();
            BigDecimal total = BigDecimal.ZERO;
            int piezas = 0;
            for (Object[] p : partidasPorReceta.getOrDefault(((Number) h.get(llave)).longValue(), List.of())) {
                String articulo = p[0] + ServicioCortes.SUFIJO_FARMACIA;
                int cantidad = (int) p[3];
                BigDecimal precio = precios.get(articulo);
                BigDecimal importe = precio == null ? null : precio.multiply(BigDecimal.valueOf(cantidad)).setScale(2, RoundingMode.HALF_UP);
                String[] d = descripcion.getOrDefault(articulo, new String[]{null, null});
                partidas.add(new PartidaBajaResponse(articulo, d[0] != null ? d[0] : (String) p[0], cantidad, (String) p[1], (LocalDate) p[2],
                        precio, importe, d[1], p.length > 4 && (boolean) p[4]));
                piezas += cantidad;
                if (importe != null) total = total.add(importe);
            }
            LocalDate diaHoja = ((java.sql.Date) h.get("dia")).toLocalDate();
            // El folio consecutivo del área (si lo lleva) es el que se imprime y se escribe en Intelisis.
            Number anual = (Number) h.get("folio_anual");
            int folio = anual != null ? anual.intValue() : ((Number) h.get("folio")).intValue();
            String folioTexto = anual != null ? FoliosAnuales.texto(folio, (String) h.get("folio_turno")) : prefijoFolio + String.format("%06d", folio);
            respuesta.add(new HojaBajaResponse(folio, diaHoja, ((Timestamp) h.get("fecha")).toLocalDateTime(), (String) h.get("paciente_nombre"),
                    (String) h.get("paciente_expediente"), (String) h.get("espacio"), (String) h.get("central"),
                    // Observaciones (lo que se escribe en Intelisis): folio, día y el paciente con su expediente.
                    folioTexto + " " + diaHoja.format(OBSERVACIONES)
                            + (h.get("paciente_nombre") != null ? " · " + h.get("paciente_nombre")
                            + (h.get("paciente_expediente") != null ? " · Exp. " + h.get("paciente_expediente") : "") : ""), partidas, piezas,
                    precios.isEmpty() ? null : total, (String) h.get("nombre_completo"), !precios.isEmpty(),
                    // La receta del carrito es "HOSP-AAAAMMDD-ingreso".
                    h.get("receta_folio") instanceof String f && f.startsWith(ServicioCarrito.PREFIJO_FOLIO)
                            ? Integer.valueOf(f.substring(f.lastIndexOf('-') + 1)) : null, folioTexto));
        }
        return respuesta;
    }

    /**
     * Costo por pieza de Intelisis: ArtCosto.CostoPromedio de la clave "-1" en la empresa y sucursal
     * de Farmacia (validado: es el costo con que se captura el "Consumo Farmacia"). Vacío si no hay conexión.
     */
    public Map<String, BigDecimal> precios(List<String> articulos) {
        Map<String, BigDecimal> precios = new HashMap<>();
        Optional<JdbcTemplate> plantilla = conexion.plantilla();
        if (articulos.isEmpty() || plantilla.isEmpty()) {
            return precios;
        }
        try {
            List<Object> parametros = new ArrayList<>(List.of(empresa, sucursal));
            parametros.addAll(articulos);
            plantilla.get().query("SELECT Articulo, CostoPromedio FROM ArtCosto WITH (NOLOCK) WHERE Empresa = ? AND Sucursal = ? AND Articulo IN ("
                    + marcadores(articulos.size()) + ")", rs -> {
                BigDecimal costo = rs.getBigDecimal(2);
                if (costo != null) precios.put(limpio(rs.getString(1)), costo.setScale(2, RoundingMode.HALF_UP));
            }, parametros.toArray());
        } catch (Exception e) {
            log.warn("Hoja de baja sin precios de Intelisis: {}", e.getMessage());
        }
        return precios;
    }

    private static String marcadores(int cantidad) {
        return String.join(", ", java.util.Collections.nCopies(cantidad, "?"));
    }

    private static String limpio(String valor) {
        return valor == null || valor.isBlank() ? null : valor.strip();
    }
}
