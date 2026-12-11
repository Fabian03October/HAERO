package com.example.backend.farmacia.service;

import com.example.backend.almacen.entity.CodigoBarras;
import com.example.backend.almacen.entity.Medicamento;
import com.example.backend.almacen.repository.MedicamentoRepository;
import com.example.backend.farmacia.dto.CajaEntregaRequest;
import com.example.backend.farmacia.dto.CamaCarrito;
import com.example.backend.farmacia.dto.CandidatoCarrito;
import com.example.backend.farmacia.dto.CarritoResponse;
import com.example.backend.farmacia.dto.EntregaResponse;
import com.example.backend.farmacia.dto.EscanearCarritoRequest;
import com.example.backend.farmacia.dto.EscaneoCarritoResponse;
import com.example.backend.farmacia.dto.HistorialCamaResponse;
import com.example.backend.farmacia.dto.LineaCarrito;
import com.example.backend.farmacia.dto.PartidaDevueltaRequest;
import com.example.backend.farmacia.dto.QuitarCarritoRequest;
import com.example.backend.farmacia.dto.RegistrarDevolucionRequest;
import com.example.backend.farmacia.dto.RegistrarEntregaRequest;
import com.example.backend.farmacia.dto.SurtidoCarritoResponse;
import com.example.backend.farmacia.dto.SurtirCarritoRequest;
import com.example.backend.farmacia.entity.ClaveReceta;
import com.example.backend.farmacia.entity.Entrega;
import com.example.backend.farmacia.entity.PartidaEntrega;
import com.example.backend.farmacia.entity.Receta;
import com.example.backend.farmacia.repository.EntregaRepository;
import com.example.backend.farmacia.repository.RecetaRepository;
import com.example.backend.hospitalizacion.service.ServicioHospitalizacion;
import com.example.backend.hospitalizacion.service.ServicioSincronizacionHospitalizacion;
import com.example.backend.farmacia.entity.FarmaciaCarritoCierre;
import com.example.backend.farmacia.repository.FarmaciaCarritoCierreRepository;
import com.example.backend.usuarios.entity.Usuario;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Carrito del día de Hospitalización (reglas acordadas con Farmacia):
 *  - Hoy se surte TODO lo activo (la dosis del día), aunque se haya indicado otro día (cambio del
 *    2026-11-30: antes solo lo nuevo). En el historial, los días anteriores siguen con la regla de solo lo nuevo.
 *  - Más lo pendiente de ayer: lo indicado ayer que no se surtió (por ejemplo, lo de después de la
 *    1:00 p.m.).
 *  - Lo indicado hoy después de la hora de corte (1:00 p.m.) sale aparte: se surte si urge; si no,
 *    mañana sale como pendiente de ayer.
 *  - La cantidad la captura el despachador (como en ventanilla); la dosis es solo referencia.
 *  - Lo que se canceló después de meterlo al carrito se avisa y se puede sacar (regresa al inventario).
 *
 * Cada surtido es una entrega normal de Farmacia (receta "HOSP-AAAAMMDD-ingreso"): descuenta el
 * inventario por lote (GS1 o FEFO), entra al resumen del día, a la trazabilidad y a la hoja de baja.
 */
@Service
public class ServicioCarrito {

    static final String PREFIJO_FOLIO = "HOSP-";
    private static final DateTimeFormatter DIA = DateTimeFormatter.BASIC_ISO_DATE;

    private final JdbcTemplate haero;
    private final FarmaciaCarritoCierreRepository cierres;
    private final RecetaRepository recetaRepository;
    private final EntregaRepository entregaRepository;
    private final MedicamentoRepository medicamentoRepository;
    private final ServicioEntregas servicioEntregas;
    private final ServicioDevoluciones servicioDevoluciones;
    private final ServicioInventarioFarmacia inventario;
    // Hasta esta hora Farmacia surte el carrito; lo indicado después sale aparte.
    private final LocalTime horaCorte;

    public ServicioCarrito(JdbcTemplate haero,
                           FarmaciaCarritoCierreRepository cierres,
                           RecetaRepository recetaRepository,
                           EntregaRepository entregaRepository,
                           MedicamentoRepository medicamentoRepository,
                           ServicioEntregas servicioEntregas,
                           ServicioDevoluciones servicioDevoluciones,
                           ServicioInventarioFarmacia inventario,
                           @Value("${hospitalizacion.carrito.hora-corte:13:00}") String horaCorte) {
        this.haero = haero;
        this.cierres = cierres;
        this.recetaRepository = recetaRepository;
        this.entregaRepository = entregaRepository;
        this.medicamentoRepository = medicamentoRepository;
        this.servicioEntregas = servicioEntregas;
        this.servicioDevoluciones = servicioDevoluciones;
        this.inventario = inventario;
        this.horaCorte = LocalTime.parse(horaCorte);
    }

    // ---------- Lista del carrito ----------

    public CarritoResponse carrito(String central) {
        LocalDate hoy = LocalDate.now();
        Cierre cierreHoy = cierre(central, hoy);
        List<CamaCarrito> camas = new ArrayList<>();
        for (Internado internado : internados(central)) {
            List<LineaCarrito> lineas = lineas(internado.idIngreso, hoy);
            if (!lineas.isEmpty()) {
                camas.add(new CamaCarrito(internado.espacio, internado.idIngreso, internado.paciente, internado.expediente, lineas, false, null));
            }
        }
        for (Map<String, Object> egresado : egresadosConSurtido(central, hoy)) {
            int idIngreso = ((Number) egresado.get("id_ingreso")).intValue();
            camas.add(new CamaCarrito((String) egresado.get("espacio"), idIngreso, (String) egresado.get("paciente"),
                    (String) egresado.get("expediente"), lineas(idIngreso, hoy), true, (String) egresado.get("motivo")));
        }
        // Lo que no está en el catálogo (sin clave) no lo surte Farmacia: no cuenta para el avance.
        int lineas = camas.stream().mapToInt(c -> (int) c.getLineas().stream()
                .filter(l -> !"SUSPENDIDO".equals(l.getEstado()) && l.isEnCatalogo()).count()).sum();
        int surtidas = camas.stream().mapToInt(c -> (int) c.getLineas().stream().filter(l -> "SURTIDO".equals(l.getEstado())).count()).sum();
        return new CarritoResponse(central, hoy, horaCorte.toString(), lineas, surtidas, cierreHoy == null ? null : cierreHoy.en,
                cierreHoy == null ? null : cierreHoy.por, camas);
    }

    private static final Set<String> UNIDADES_PIEZA = Set.of("TABLETA", "TABLETAS", "CAPSULA", "CAPSULAS", "COMPRIMIDO", "COMPRIMIDOS",
            "AMPOLLETA", "AMPOLLETAS", "AMPULA", "AMPULAS", "PARCHE", "PARCHES", "GRAGEA", "GRAGEAS", "SOBRE", "SOBRES", "SUPOSITORIO", "OVULO");
    private static final Map<String, Double> EN_MG = Map.of("mcg", 0.001, "mg", 1.0, "g", 1000.0);

    /**
     * Piezas que se surten en el día: "2 g cada 12 h" con frascos de 1 g = 2 por dosis × 2 dosis = 4.
     * Si la indicación ya viene en piezas ("2 tabletas cada 8 h") = 2 × 3 = 6. Null si no se puede saber
     * (falta la dosis, el contenido de la pieza o las unidades no se pueden comparar): se usa dosis24h.
     */
    static Integer piezasDelDia(Float dosis, String unidad, Integer dosis24h, Medicamento medicamento) {
        if (dosis == null || dosis <= 0 || dosis24h == null || dosis24h <= 0 || unidad == null) {
            return null;
        }
        String u = LectorNotaQuimio.normalizar(unidad.trim());
        if (u.equals("CAJA") || u.equals("CAJAS")) {
            // Indicación en cajas: se dan cajas completas (dosis × veces al día × piezas de la caja).
            Integer porCaja = medicamento == null ? null : medicamento.getPiezasPorCaja();
            return porCaja == null || porCaja <= 0 ? null : (int) Math.ceil(dosis) * dosis24h * porCaja;
        }
        if (UNIDADES_PIEZA.contains(u)) {
            if (dosis <= 10) {
                return (int) Math.ceil(dosis) * dosis24h;
            }
            // "75 TABLETA" de pregabalina de 75 mg: el médico eligió la pieza como unidad pero escribió los mg.
            u = "MILIGRAMO";
        }
        if (medicamento == null || esLiquidoOral(medicamento)) {
            return null;
        }
        java.math.BigDecimal[] contenido = new java.math.BigDecimal[1];
        String unidadPieza = LectorNotaQuimio.contenido(medicamento.getConcentracion(), contenido);
        if (unidadPieza == null) {
            unidadPieza = LectorNotaQuimio.contenidoDeDescripcion(medicamento.getNombreGenerico(), contenido);
        }
        String unidadDosis = switch (u) {
            case "MILIGRAMO", "MILIGRAMOS", "MG" -> "mg";
            case "GRAMO", "GRAMOS", "G" -> "g";
            case "MICROGRAMO", "MICROGRAMOS", "MCG" -> "mcg";
            // ml y UI no se calculan: la concentración (0.9 g/100 ml, 1000 UI/ml) no dice lo que trae la bolsa o el frasco.
            default -> null;
        };
        if (unidadPieza == null || unidadDosis == null || contenido[0] == null || contenido[0].signum() <= 0) {
            return null;
        }
        double porPieza = contenido[0].doubleValue();
        if (!unidadPieza.equals(unidadDosis)) {
            if (!EN_MG.containsKey(unidadPieza) || !EN_MG.containsKey(unidadDosis)) {
                return null;
            }
            porPieza = porPieza * EN_MG.get(unidadPieza) / EN_MG.get(unidadDosis);
        }
        // Redondeo para que 1000 / 1000.0000001 no dé 2.
        int porDosis = (int) Math.ceil(Math.round(dosis / porPieza * 1e6) / 1e6);
        return porDosis * dosis24h;
    }

    /** Jarabe, suspensión, solución oral, gotas: "250 mg/5 ml" es una medida para tomar, no lo que trae el frasco. */
    private static boolean esLiquidoOral(Medicamento m) {
        String texto = LectorNotaQuimio.normalizar((m.getFormaFarmaceutica() == null ? "" : m.getFormaFarmaceutica()) + " "
                + (m.getNombreGenerico() == null ? "" : m.getNombreGenerico()));
        return texto.contains("JARABE") || texto.contains("SUSPENSION") || texto.contains("ELIXIR") || texto.contains("GOTAS")
                || texto.contains("SOLUCION ORAL") || texto.contains("EMULSION");
    }

    /** Lo mismo para una clave por su nombre (lo usan las hojas de baja para el aviso de "Revisar"). */
    Integer piezasDelDiaDeClave(Float dosis, String unidad, Integer dosis24h, String clave) {
        return piezasDelDia(dosis, unidad, dosis24h, clave == null ? null : medicamentoRepository.findById(clave).orElse(null));
    }

    // claveIndicada: la que escribió el médico (null si no trae); clave: la que se surte.
    private record Indicado(String clave, String claveIndicada, String nombre, String posologia, Integer dosis24h, LocalDateTime indicado, Float dosis, String unidad,
                            boolean solucion) {
    }

    /** Llave con que se recuerda la clave elegida: la clave de Intelisis (FCB-18) o, si no trae, el nombre escrito. */
    static String origenSinClave(String clave, String medicamento) {
        String origen = clave != null ? clave.trim() : medicamento == null ? "" : medicamento.trim().replaceAll("\\s+", " ").toUpperCase(java.util.Locale.ROOT);
        return origen.length() > 300 ? origen.substring(0, 300) : origen;
    }

    /** Lo que se surte hoy al paciente, agrupado por clave (ver reglas arriba). */
    List<LineaCarrito> lineas(int idIngreso, LocalDate dia) {
        LocalDateTime inicioDia = dia.atStartOfDay();
        LocalDateTime corte = dia.atTime(horaCorte);
        LocalDateTime inicioAyer = inicioDia.minusDays(1);
        boolean esHoy = dia.equals(LocalDate.now());

        // Claves elegidas por Farmacia: lo que Intelisis manda sin clave del catálogo (FCB-18, o solo el nombre) y las
        // que el médico escribió mal ("Cambiar clave"), para todos o solo para este paciente.
        Map<String, String> equivalentes = equivalentes(idIngreso);
        // Indicaciones activas; por clave, la más reciente (la que manda).
        Map<String, Indicado> activos = new LinkedHashMap<>();
        haero.query("""
                SELECT clave, medicamento, dosis, unidad, via, cada, cada_unidad, dosis_24h, indicado_en, infusion FROM hosp_medicamento
                WHERE id_ingreso = ? AND activo = 1 ORDER BY indicado_en
                """, rs -> {
            String clave = equivalentes.getOrDefault(origenSinClave(rs.getString(1), rs.getString(2)), rs.getString(1));
            String llave = clave != null ? clave : "SIN-CLAVE:" + rs.getString(2);
            float dosis = rs.getFloat(3);
            Float d = rs.wasNull() ? null : dosis;
            int cada = rs.getInt(6);
            Integer c = rs.wasNull() ? null : cada;
            int dosis24 = rs.getInt(8);
            Integer d24 = rs.wasNull() ? null : dosis24;
            Timestamp indicado = rs.getTimestamp(9);
            activos.put(llave, new Indicado(clave, rs.getString(1), rs.getString(2),
                    ServicioSincronizacionHospitalizacion.posologia(d, rs.getString(4), rs.getString(5), c, rs.getString(7)),
                    d24, indicado == null ? null : indicado.toLocalDateTime(), d, rs.getString(4), rs.getBoolean(10)));
        }, idIngreso);

        Map<String, Integer> entregadas = entregadas(folio(dia, idIngreso), false);
        // Hoy, el carrito abierto empieza vacío: lo que ya va en una baja (carrito terminado) no se vuelve a mostrar.
        Map<String, Integer> enCarrito = esHoy ? entregadas(folio(dia, idIngreso), true) : entregadas;
        Map<String, Integer> entregadasAyer = entregadas(folio(dia.minusDays(1), idIngreso), false);
        Map<String, String> lotes = lotesEntregados(folio(dia, idIngreso), esHoy);
        Set<String> modificados = new java.util.HashSet<>(haero.queryForList(
                "SELECT DISTINCT clave FROM hosp_evento WHERE id_ingreso = ? AND tipo = 'MEDICAMENTO_MODIFICADO' AND fecha >= ? AND clave IS NOT NULL",
                String.class, idIngreso, Timestamp.valueOf(inicioDia)));
        Map<String, Medicamento> catalogo = medicamentoRepository.findAllById(activos.keySet()).stream()
                .collect(Collectors.toMap(Medicamento::getClave, x -> x));
        Set<String> enCatalogo = catalogo.keySet();

        List<LineaCarrito> lineas = new ArrayList<>();
        activos.forEach((llave, m) -> {
            int entregado = enCarrito.getOrDefault(llave, 0);
            // Lo surtido hoy en un carrito ya terminado (otra tanda) no cuenta en este: vuelve a salir pendiente y se avisa.
            int surtidasAntes = esHoy ? entregadas.getOrDefault(llave, 0) - entregado : 0;
            LocalDateTime indicado = m.indicado();
            boolean deHoy = indicado != null && !indicado.isBefore(inicioDia);
            boolean despues = deHoy && !indicado.isBefore(corte);
            boolean deAyer = indicado != null && !indicado.isBefore(inicioAyer) && indicado.isBefore(inicioDia)
                    && entregadasAyer.getOrDefault(llave, 0) == 0;
            // Hoy se surte todo lo activo, aunque se haya indicado otro día (la dosis de cada día).
            // Días anteriores (historial): solo lo nuevo de ese día, como se surtía antes.
            if (!esHoy && !deHoy && !deAyer && entregado == 0) {
                return;
            }
            boolean conClave = m.clave() != null;
            lineas.add(new LineaCarrito(m.clave(), m.nombre(), conClave && enCatalogo.contains(m.clave()), m.posologia(), m.dosis24h(),
                    entregado, entregado > 0 ? "SURTIDO" : "PENDIENTE", indicado, lotes.get(llave), despues && entregado == 0,
                    deAyer, conClave && modificados.contains(m.clave()), null, null,
                    piezasDelDia(m.dosis(), m.unidad(), m.dosis24h(), conClave ? catalogo.get(m.clave()) : null), surtidasAntes, m.solucion(),
                    m.claveIndicada()));
        });

        // Aditivos de una solución indicada (ej. potasio para la Hartmann): se surtieron a propósito, no son cancelados.
        Map<String, String> aditivos = new HashMap<>();
        haero.query("SELECT rc.medicamento_clave, rc.aditivo_de FROM farmacia_receta_clave rc JOIN farmacia_receta r ON r.id = rc.receta_id "
                + "WHERE r.folio = ? AND rc.aditivo_de IS NOT NULL", rs -> {
            aditivos.put(rs.getString(1), rs.getString(2));
        }, folio(dia, idIngreso));
        enCarrito.forEach((clave, piezas) -> {
            String solucion = aditivos.get(clave);
            if (!activos.containsKey(clave) && piezas > 0 && solucion != null && activos.containsKey(solucion)) {
                String nombre = medicamentoRepository.findById(clave).map(Medicamento::getNombreGenerico).orElse(clave);
                lineas.add(new LineaCarrito(clave, nombre, true, "Aditivo de " + activos.get(solucion).nombre(), null, piezas, "SURTIDO", null,
                        lotes.get(clave), false, false, false, null, null, null, 0, false, null));
            }
        });

        // Lo que se metió hoy al carrito y después se canceló: avisar para sacarlo. Si ya estaba cancelado cuando se surtió,
        // se surtió a propósito desde el historial: va como surtido, no como "por sacar".
        enCarrito.forEach((clave, piezas) -> {
            String solucion = aditivos.get(clave);
            if (!activos.containsKey(clave) && piezas > 0 && !(solucion != null && activos.containsKey(solucion))) {
                Map<String, Object> cancelacion = cancelacion(idIngreso, clave);
                String nombre = medicamentoRepository.findById(clave).map(Medicamento::getNombreGenerico).orElse(clave);
                LocalDateTime surtido = primeraEntrega(folio(dia, idIngreso), clave);
                if (!(cancelacion.get("en") instanceof Timestamp cancelado) || (surtido != null && !surtido.isBefore(cancelado.toLocalDateTime()))) {
                    lineas.add(new LineaCarrito(clave, nombre, true, "Del historial", null, piezas, "SURTIDO", null, lotes.get(clave),
                            false, false, false, null, null, null, 0, false, null));
                    return;
                }
                lineas.add(new LineaCarrito(clave, nombre, true, null, null, piezas, "SUSPENDIDO", null, lotes.get(clave), false, false, false,
                        cancelacion.get("en") instanceof Timestamp t ? t.toLocalDateTime() : null, (String) cancelacion.get("por"), null, 0, false, null));
            }
        });
        // Primero lo pendiente de ayer, luego lo de hoy y al final lo de después de la 1:00 p.m.
        lineas.sort(Comparator.comparingInt((LineaCarrito l) -> l.isPendienteDeAyer() ? 0 : l.isDespuesDelCierre() ? 2 : 1));
        return lineas;
    }

    /** Cuándo se surtió por primera vez esa clave en la receta del día (para saber si fue antes o después de cancelarse). */
    private LocalDateTime primeraEntrega(String folio, String clave) {
        Timestamp t = haero.queryForObject("""
                SELECT MIN(e.fecha) FROM farmacia_entrega e JOIN farmacia_receta r ON r.id = e.receta_id
                JOIN farmacia_entrega_partida p ON p.entrega_id = e.id JOIN farmacia_receta_clave rc ON rc.id = p.receta_clave_id
                WHERE r.folio = ? AND rc.medicamento_clave = ?
                """, Timestamp.class, folio, clave);
        return t == null ? null : t.toLocalDateTime();
    }

    /** Cuándo y qué médico canceló el medicamento (el más reciente de esa clave). */
    private Map<String, Object> cancelacion(int idIngreso, String clave) {
        List<Map<String, Object>> filas = haero.queryForList("""
                SELECT TOP 1 m.suspendido_en AS en, COALESCE(md.nombre, m.suspendio) AS por
                FROM hosp_medicamento m LEFT JOIN hosp_medico md ON md.usuario = m.suspendio
                WHERE m.id_ingreso = ? AND m.clave = ? AND m.activo = 0
                ORDER BY m.suspendido_en DESC
                """, idIngreso, clave);
        return filas.isEmpty() ? Map.of() : filas.get(0);
    }

    /** Piezas por clave de la receta del día; {@code soloCarritoAbierto}: sin lo que ya va en una baja por volumen. */
    private Map<String, Integer> entregadas(String folio, boolean soloCarritoAbierto) {
        Map<String, Integer> entregadas = new LinkedHashMap<>();
        haero.query("""
                SELECT rc.medicamento_clave, SUM(p.piezas - p.piezas_devueltas)
                FROM farmacia_entrega_partida p
                JOIN farmacia_entrega e ON e.id = p.entrega_id
                JOIN farmacia_receta r ON r.id = e.receta_id
                JOIN farmacia_receta_clave rc ON rc.id = p.receta_clave_id
                WHERE r.folio = ? AND (? = 0 OR e.baja_volumen_folio IS NULL)
                GROUP BY rc.medicamento_clave
                """, rs -> {
            entregadas.put(rs.getString(1), rs.getInt(2));
        }, folio, soloCarritoAbierto ? 1 : 0);
        return entregadas;
    }

    /** "A123 (3), B456 (1)" por clave, ya restadas las devoluciones. */
    private Map<String, String> lotesEntregados(String folio, boolean soloCarritoAbierto) {
        Map<String, List<String>> porClave = new LinkedHashMap<>();
        haero.query("""
                SELECT rc.medicamento_clave, fl.numero_lote, SUM(p.piezas - p.piezas_devueltas)
                FROM farmacia_entrega_partida p
                JOIN farmacia_entrega e ON e.id = p.entrega_id
                JOIN farmacia_receta r ON r.id = e.receta_id
                JOIN farmacia_receta_clave rc ON rc.id = p.receta_clave_id
                JOIN farmacia_lote fl ON fl.id = p.farmacia_lote_id
                WHERE r.folio = ? AND (? = 0 OR e.baja_volumen_folio IS NULL)
                GROUP BY rc.medicamento_clave, fl.numero_lote
                HAVING SUM(p.piezas - p.piezas_devueltas) > 0
                """, rs -> {
            porClave.computeIfAbsent(rs.getString(1), k -> new ArrayList<>()).add(rs.getString(2) + " (" + rs.getInt(3) + ")");
        }, folio, soloCarritoAbierto ? 1 : 0);
        Map<String, String> lotes = new HashMap<>();
        porClave.forEach((clave, lista) -> lotes.put(clave, String.join(", ", lista)));
        return lotes;
    }

    /** Dosis en 24 horas según la frecuencia: c/8 h = 3. Sin frecuencia, una. Solo referencia. */
    static int dosisDelDia(Integer cada, String cadaUnidad) {
        if (cada == null || cada <= 0) {
            return 1;
        }
        String unidad = cadaUnidad == null ? "" : cadaUnidad.toLowerCase(Locale.ROOT);
        if (unidad.startsWith("min")) {
            return Math.max(1, (int) Math.ceil(24 * 60.0 / cada));
        }
        if (unidad.startsWith("d") || unidad.startsWith("sem") || unidad.startsWith("mes")) {
            return 1;
        }
        return Math.max(1, (int) Math.ceil(24.0 / cada));
    }

    // ---------- Escaneo ----------

    /** Reconoce la caja por su código de barras y dice a qué pacientes del área les toca. */
    public EscaneoCarritoResponse escanear(EscanearCarritoRequest request) {
        String codigo = ServicioInventarioFarmacia.texto(request.getCodigo());
        if (codigo == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Escanea el código de la caja");
        }
        Medicamento medicamento = inventario.buscarCodigo(codigo).map(CodigoBarras::getMedicamento).orElse(null);
        String claveElegida = ServicioInventarioFarmacia.texto(request.getClave());
        if (medicamento == null && claveElegida == null) {
            // 404 = código desconocido: la pantalla pide elegir de qué medicamento es (HU42).
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                    "El código " + codigo + " todavía no está registrado. Elige qué medicamento es y queda guardado.");
        }
        boolean codigoNuevo = medicamento == null;
        if (codigoNuevo) {
            medicamento = medicamentoRepository.findById(claveElegida)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "La clave " + claveElegida + " no está en el catálogo"));
        }
        final Medicamento elegido = medicamento;
        LocalDate hoy = LocalDate.now();
        List<CandidatoCarrito> candidatos = new ArrayList<>();
        // Ya surtidos en este carrito: se proponen solo si nadie lo tiene pendiente (segunda tanda del mismo carrito).
        List<CandidatoCarrito> yaSurtidos = new ArrayList<>();
        List<String> cancelados = new ArrayList<>();
        for (Internado internado : internados(request.getCentral())) {
            List<LineaCarrito> lineas = lineas(internado.idIngreso, hoy);
            lineas.stream()
                    .filter(l -> elegido.getClave().equals(l.getClave()) && "SURTIDO".equals(l.getEstado()))
                    .findFirst()
                    .ifPresent(l -> yaSurtidos.add(new CandidatoCarrito(internado.idIngreso, internado.espacio, internado.paciente,
                            l.getPiezasDia() != null ? l.getPiezasDia() : l.getDosis24h() == null ? 0 : l.getDosis24h(), l.getEntregadas(), null, null)));
            lineas.stream()
                    .filter(l -> elegido.getClave().equals(l.getClave()) && "PENDIENTE".equals(l.getEstado()))
                    .findFirst()
                    .ifPresent(l -> candidatos.add(new CandidatoCarrito(internado.idIngreso, internado.espacio, internado.paciente,
                            l.getPiezasDia() != null ? l.getPiezasDia() : l.getDosis24h() == null ? 0 : l.getDosis24h(), l.getEntregadas(), null, null)));
            if (candidatos.stream().noneMatch(c -> c.getIdIngreso() == internado.idIngreso)) {
                Map<String, Object> cancelacion = cancelacion(internado.idIngreso, elegido.getClave());
                if (cancelacion.get("en") instanceof Timestamp t && !t.toLocalDateTime().isBefore(hoy.atStartOfDay())) {
                    cancelados.add("cama " + internado.espacio + " (cancelado " + t.toLocalDateTime().toLocalTime().withNano(0)
                            + (cancelacion.get("por") != null ? " por " + cancelacion.get("por") : "") + ")");
                }
            }
        }
        if (candidatos.isEmpty()) {
            candidatos.addAll(yaSurtidos);
        }
        // Nadie la tiene indicada tal cual: se propone como aditivo a quien tiene una solución activa (ej. potasio para la Hartmann).
        if (candidatos.isEmpty()) {
            for (Internado internado : internados(request.getCentral())) {
                lineas(internado.idIngreso, hoy).stream().filter(l -> l.isSolucion() && l.getClave() != null && !"SUSPENDIDO".equals(l.getEstado()))
                        .forEach(l -> candidatos.add(new CandidatoCarrito(internado.idIngreso, internado.espacio, internado.paciente, 0, 0,
                                l.getClave(), l.getMedicamento())));
            }
        }
        if (candidatos.isEmpty()) {
            if (!cancelados.isEmpty()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, elegido.getClave() + " " + elegido.getNombreGenerico()
                        + " se canceló: " + String.join("; ", cancelados) + ". No lo pongas en el carrito.");
            }
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La caja es de " + elegido.getClave() + " "
                    + elegido.getNombreGenerico() + " y ningún paciente del área la tiene pendiente");
        }
        // Se aprende solo si la clave elegida de verdad está pendiente en el área (HU42).
        if (codigoNuevo) {
            inventario.aprenderCodigo(codigo, elegido);
        }
        return new EscaneoCarritoResponse(elegido.getClave(), elegido.getNombreGenerico(),
                ServicioInventarioFarmacia.texto(request.getLote()), candidatos);
    }

    // ---------- Surtir y sacar del carrito ----------

    /** Mete al carrito lo que el despachador capturó: se descuenta del inventario de Farmacia. */
    @Transactional
    public SurtidoCarritoResponse surtir(SurtirCarritoRequest request, String nombreUsuario) {
        String clave = ServicioInventarioFarmacia.texto(request.getClave());
        if (clave == null || request.getPiezas() == null || request.getPiezas() <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indica la clave y las piezas que se surten");
        }
        Internado internado = internado(request.getIdIngreso());
        LocalDate hoy = LocalDate.now();
        String aditivoDe = ServicioInventarioFarmacia.texto(request.getAditivoDe());
        List<LineaCarrito> delDia = lineas(internado.idIngreso, hoy);
        if (aditivoDe != null && delDia.stream().noneMatch(l -> aditivoDe.equals(l.getClave()) && l.isSolucion() && !"SUSPENDIDO".equals(l.getEstado()))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El paciente de la cama " + internado.espacio + " no tiene activa la solución " + aditivoDe);
        }
        LineaCarrito linea = delDia.stream()
                .filter(l -> clave.equals(l.getClave()) && !"SUSPENDIDO".equals(l.getEstado())).findFirst()
                .or(() -> request.isDesdeHistorial() ? noSurtidoEnHistorial(internado.idIngreso, clave, hoy) : java.util.Optional.empty())
                // Desde el historial se puede surtir cualquier medicamento que se le indicó en la estancia (lo decide Farmacia).
                .or(() -> request.isDesdeHistorial() ? indicadoEnEstancia(internado.idIngreso, clave) : java.util.Optional.empty())
                // Aditivo de una solución: no hace falta que la clave esté indicada (se da de baja la clave que se surte).
                .or(() -> aditivoDe != null ? java.util.Optional.of(new LineaCarrito(clave, null, true, "Aditivo de la solución " + aditivoDe, null, 0,
                        "PENDIENTE", null, null, false, false, false, null, null, null, 0, false, null)) : java.util.Optional.empty())
                .orElseThrow(() -> {
                    Map<String, Object> cancelacion = cancelacion(internado.idIngreso, clave);
                    if (cancelacion.get("en") != null) {
                        return new ResponseStatusException(HttpStatus.CONFLICT, clave + " se canceló para la cama " + internado.espacio
                                + (cancelacion.get("por") != null ? " (" + cancelacion.get("por") + ")" : "") + ". No lo pongas en el carrito.");
                    }
                    return new ResponseStatusException(HttpStatus.BAD_REQUEST,
                            "El paciente de la cama " + internado.espacio + " no tiene " + clave + " por surtir hoy");
                });

        EntregaResponse registrada = registrarEnReceta(internado, hoy, clave, request.getPiezas(), request.getLote(), aditivoDe, nombreUsuario);

        LineaCarrito actualizada = lineas(internado.idIngreso, hoy).stream()
                .filter(l -> clave.equals(l.getClave())).findFirst().orElse(linea);
        return new SurtidoCarritoResponse(registrada.getFolio(), registrada.getPartidas(), actualizada);
    }

    /** Registra el surtido en la receta del paciente de ese día (HOSP-AAAAMMDD-ingreso). */
    private EntregaResponse registrarEnReceta(Internado internado, LocalDate dia, String clave, int piezas, String lote, String aditivoDe,
                                              String nombreUsuario) {
        // La receta del día del paciente; lo "indicado" en SICOMED es lo que el despachador decide surtir.
        String folio = folio(dia, internado.idIngreso);
        Receta receta = recetaRepository.findByFolioIgnoreCase(folio).orElseGet(() -> {
            Receta nueva = new Receta();
            nueva.setFolio(folio);
            nueva.setPacienteNombre(internado.paciente != null ? internado.paciente : "Paciente cama " + internado.espacio);
            nueva.setPacienteExpediente(internado.expediente);
            nueva.setUsuario(inventario.usuario(nombreUsuario));
            return nueva;
        });
        ClaveReceta claveReceta = receta.getClaves().stream().filter(c -> c.getMedicamento().getClave().equals(clave)).findFirst()
                .orElseGet(() -> {
                    ClaveReceta nueva = new ClaveReceta();
                    nueva.setReceta(receta);
                    nueva.setMedicamento(inventario.medicamento(clave));
                    nueva.setPiezasIndicadas(piezas);
                    nueva.setAditivoDe(aditivoDe);
                    receta.getClaves().add(nueva);
                    return nueva;
                });
        claveReceta.setPiezasIndicadas(Math.max(claveReceta.getPiezasIndicadas(), claveReceta.getPiezasEntregadas() + piezas));
        receta.setEstado(Receta.PARCIAL);
        recetaRepository.save(receta);

        RegistrarEntregaRequest entrega = new RegistrarEntregaRequest();
        entrega.setFolioReceta(folio);
        CajaEntregaRequest caja = new CajaEntregaRequest();
        caja.setClave(clave);
        caja.setLote(lote);
        caja.setPiezas(piezas);
        entrega.setCajas(List.of(caja));
        // Otro día: se guarda con esa fecha (sin folio automático y queda en la bitácora de cambios de fecha).
        entrega.setFecha(dia.equals(LocalDate.now()) ? null : dia);
        return servicioEntregas.registrar(entrega, nombreUsuario);
    }

    /**
     * Surtido de un día anterior que no se capturó (se dio el 30/11 y hoy es 03/12): se acepta lo que estaba indicado ese día
     * aunque después se haya cancelado. Toda la estancia, desde el 1 de enero; si el paciente ya salió, también hoy.
     */
    @Transactional
    public EntregaResponse surtirDiaAnterior(int idIngreso, LocalDate dia, String claveSurtida, Integer piezas, String lote, String aditivoDeSolucion,
                                             String nombreUsuario) {
        String clave = ServicioInventarioFarmacia.texto(claveSurtida);
        if (clave == null || piezas == null || piezas <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indica la clave y las piezas que se surtieron");
        }
        // Paciente que ya salió de su cama: no tiene carrito de hoy, así que lo de hoy también se registra aquí.
        boolean hoySinCama = dia != null && dia.equals(LocalDate.now()) && haero.queryForObject(
                "SELECT COUNT(*) FROM hosp_estancia WHERE id_ingreso = ? AND activa = 1", Integer.class, idIngreso) == 0;
        if (dia == null || (!dia.isBefore(LocalDate.now()) && !hoySinCama) || dia.isBefore(LocalDate.now().withDayOfYear(1))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Elige un día anterior a hoy, desde el 1 de enero");
        }
        Internado internado = internadoOEgresado(idIngreso);
        // Aditivo (ej. potasio para la Hartmann): basta con que la solución estuviera indicada ese día; se da de baja la clave del aditivo.
        String aditivoDe = ServicioInventarioFarmacia.texto(aditivoDeSolucion);
        String requerida = aditivoDe != null ? aditivoDe : clave;
        if (!indicadoEseDia(idIngreso, dia, requerida)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El " + dia.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"))
                    + " el paciente de la cama " + internado.espacio + " no tenía indicado " + requerida);
        }
        return registrarEnReceta(internado, dia, clave, piezas, lote, aditivoDe, nombreUsuario);
    }

    /** Estaba indicado ese día: se indicó antes de que terminara y seguía activo o se canceló ese día o después. */
    boolean indicadoEseDia(int idIngreso, LocalDate dia, String clave) {
        Map<String, String> equivalentes = equivalentes(idIngreso);
        return haero.query("""
                SELECT clave, medicamento FROM hosp_medicamento
                WHERE id_ingreso = ? AND indicado_en < ? AND (activo = 1 OR suspendido_en >= ?)
                """, (rs, n) -> equivalentes.getOrDefault(origenSinClave(rs.getString(1), rs.getString(2)), rs.getString(1)),
                idIngreso, Timestamp.valueOf(dia.plusDays(1).atStartOfDay()), Timestamp.valueOf(dia.atStartOfDay()))
                .stream().anyMatch(clave::equals);
    }

    private Map<String, String> equivalentes(int idIngreso) {
        return ServicioCambioClave.equivalencias(haero, "HOSPITALIZACION", String.valueOf(idIngreso));
    }

    // ---------- Historial de la cama ----------

    static final int DIAS_HISTORIAL = 7;

    /**
     * Últimos 7 días de la cama: lo que tocaba surtir cada día (mismas reglas del carrito) y cómo
     * quedó. Lo no surtido se puede surtir desde aquí y entra al carrito (y a la hoja de baja) de hoy.
     */
    public HistorialCamaResponse historial(int idIngreso) {
        Internado internado = internadoOEgresado(idIngreso);
        return new HistorialCamaResponse(internado.idIngreso, internado.espacio, internado.paciente, internado.expediente,
                diasHistorial(idIngreso, LocalDate.now()), indicacionesDeLaEstancia(idIngreso));
    }

    /** Todas las indicaciones de medicamento de la estancia (activas y suspendidas), de la más nueva a la más vieja. */
    private List<HistorialCamaResponse.Indicacion> indicacionesDeLaEstancia(int idIngreso) {
        // Cada entrega por clave en toda la estancia (todas las hojas del carrito de este ingreso): día de su hoja, quién y cuántas.
        Map<String, List<HistorialCamaResponse.Surtido>> surtidos = new HashMap<>();
        haero.query("""
                SELECT rc.medicamento_clave, r.folio, e.fecha, SUM(p.piezas - p.piezas_devueltas), u.nombre_completo
                FROM farmacia_entrega_partida p JOIN farmacia_entrega e ON e.id = p.entrega_id
                JOIN farmacia_receta r ON r.id = e.receta_id JOIN farmacia_receta_clave rc ON rc.id = p.receta_clave_id
                JOIN usuario u ON u.id = e.usuario_id
                WHERE r.folio LIKE ? GROUP BY rc.medicamento_clave, r.folio, e.id, e.fecha, u.nombre_completo
                HAVING SUM(p.piezas - p.piezas_devueltas) > 0
                ORDER BY e.fecha DESC
                """, rs -> {
            String folio = rs.getString(2);
            LocalDate dia = LocalDate.parse(folio.substring(PREFIJO_FOLIO.length(), PREFIJO_FOLIO.length() + 8), DIA);
            surtidos.computeIfAbsent(rs.getString(1), k -> new ArrayList<>()).add(new HistorialCamaResponse.Surtido(dia,
                    rs.getTimestamp(3).toLocalDateTime(), rs.getInt(4), rs.getString(5)));
        }, PREFIJO_FOLIO + "%-" + idIngreso);
        return haero.query("""
                SELECT indicado_en, clave, medicamento, dosis, unidad, via, cada, cada_unidad, activo, suspendido_en, folio
                FROM hosp_medicamento WHERE id_ingreso = ? ORDER BY indicado_en DESC, id DESC
                """, (rs, n) -> {
            float dosis = rs.getFloat(4);
            Float d = rs.wasNull() ? null : dosis;
            int cada = rs.getInt(7);
            Integer c = rs.wasNull() ? null : cada;
            int folio = rs.getInt(11);
            Integer f = rs.wasNull() ? null : folio;
            Timestamp indicado = rs.getTimestamp(1);
            Timestamp suspendido = rs.getTimestamp(10);
            String clave = rs.getString(2);
            return new HistorialCamaResponse.Indicacion(indicado == null ? null : indicado.toLocalDateTime(), clave, rs.getString(3),
                    ServicioSincronizacionHospitalizacion.posologia(d, rs.getString(5), rs.getString(6), c, rs.getString(8)),
                    rs.getBoolean(9), suspendido == null ? null : suspendido.toLocalDateTime(), f,
                    clave == null ? 0 : surtidos.getOrDefault(clave, List.of()).stream().mapToInt(HistorialCamaResponse.Surtido::piezas).sum(),
                    clave == null ? List.of() : surtidos.getOrDefault(clave, List.of()));
        }, idIngreso);
    }


    private List<HistorialCamaResponse.Dia> diasHistorial(int idIngreso, LocalDate hoy) {
        // Claves surtidas cada día (folio del día), para saber qué se surtió después.
        List<Set<String>> surtidasPorDia = new ArrayList<>();
        for (int d = 0; d < DIAS_HISTORIAL; d++) {
            surtidasPorDia.add(entregadas(folio(hoy.minusDays(d), idIngreso), false).entrySet().stream()
                    .filter(e -> e.getValue() > 0).map(Map.Entry::getKey).collect(Collectors.toSet()));
        }
        List<HistorialCamaResponse.Dia> dias = new ArrayList<>();
        for (int d = 0; d < DIAS_HISTORIAL; d++) {
            List<LineaCarrito> lineas = lineas(idIngreso, hoy.minusDays(d));
            if (lineas.isEmpty()) {
                continue;
            }
            Set<String> despues = new java.util.HashSet<>();
            surtidasPorDia.subList(0, d).forEach(despues::addAll);
            dias.add(new HistorialCamaResponse.Dia(hoy.minusDays(d), lineas, despues));
        }
        return dias;
    }

    /** Lo que quedó pendiente en un día anterior (de los últimos 7) y no se surtió después. */
    private java.util.Optional<LineaCarrito> indicadoEnEstancia(int idIngreso, String clave) {
        List<String> nombres = haero.queryForList("SELECT TOP 1 medicamento FROM hosp_medicamento WHERE id_ingreso = ? AND clave = ? ORDER BY indicado_en DESC",
                String.class, idIngreso, clave);
        return nombres.isEmpty() ? java.util.Optional.empty() : java.util.Optional.of(new LineaCarrito(clave, nombres.get(0), true, "Del historial", null, 0,
                "PENDIENTE", null, null, false, false, false, null, null, null, 0, false, null));
    }

    private java.util.Optional<LineaCarrito> noSurtidoEnHistorial(int idIngreso, String clave, LocalDate hoy) {
        return diasHistorial(idIngreso, hoy).stream()
                .filter(dia -> dia.dia().isBefore(hoy) && !dia.surtidasDespues().contains(clave))
                .flatMap(dia -> dia.lineas().stream())
                .filter(l -> clave.equals(l.getClave()) && l.isEnCatalogo() && "PENDIENTE".equals(l.getEstado()))
                .findFirst();
    }

    /**
     * Saca del carrito de hoy lo que se metió de esa clave (por ejemplo, porque el médico lo
     * canceló): se registra como devolución y regresa al mismo lote del inventario de Farmacia.
     */
    @Transactional
    public CarritoResponse quitar(QuitarCarritoRequest request, String nombreUsuario) {
        String clave = ServicioInventarioFarmacia.texto(request.getClave());
        if (request.getIdIngreso() == null || clave == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indica el paciente y la clave que se saca del carrito");
        }
        Receta receta = recetaRepository.findByFolioIgnoreCase(folio(LocalDate.now(), request.getIdIngreso()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ese paciente no tiene nada en el carrito de hoy"));
        String motivo = ServicioInventarioFarmacia.texto(request.getMotivo());
        int sacadas = 0;
        for (Entrega entrega : entregaRepository.findByRecetaIdOrderByFechaAsc(receta.getId())) {
            // Lo de un carrito ya terminado va en su baja: eso se regresa con Devoluciones, no se "saca".
            if (entrega.getBajaVolumenFolio() != null) {
                continue;
            }
            List<PartidaDevueltaRequest> partidas = new ArrayList<>();
            for (PartidaEntrega partida : entrega.getPartidas()) {
                int pendiente = partida.getPiezas() - partida.getPiezasDevueltas();
                if (partida.getClaveReceta().getMedicamento().getClave().equals(clave) && pendiente > 0) {
                    PartidaDevueltaRequest devuelta = new PartidaDevueltaRequest();
                    devuelta.setPartidaId(partida.getId());
                    devuelta.setPiezas(pendiente);
                    // No hay caja que revisar: la pieza nunca salió del carrito, regresa a su mismo lote.
                    devuelta.setVerificacion(com.example.backend.farmacia.entity.PartidaDevolucion.CARRITO);
                    partidas.add(devuelta);
                    sacadas += pendiente;
                }
            }
            if (!partidas.isEmpty()) {
                RegistrarDevolucionRequest devolucion = new RegistrarDevolucionRequest();
                devolucion.setEntregaId(entrega.getId());
                devolucion.setMotivo(motivo != null ? motivo : "Se sacó del carrito");
                devolucion.setPartidas(partidas);
                servicioDevoluciones.registrar(devolucion, nombreUsuario);
            }
        }
        if (sacadas == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No hay " + clave + " en el carrito de ese paciente");
        }
        // Lo entregado de la receta del día baja a lo que realmente va en el carrito.
        receta.getClaves().stream().filter(c -> c.getMedicamento().getClave().equals(clave)).findFirst().ifPresent(c -> {
            c.setPiezasEntregadas(0);
            c.setPiezasIndicadas(Math.max(1, c.getPiezasIndicadas()));
        });
        recetaRepository.save(receta);
        // Su última cama, aunque ya haya egresado (lo surtido a un egresado también se saca).
        String central = haero.queryForObject("SELECT TOP 1 c.central FROM hosp_estancia e JOIN hosp_cama c ON c.espacio = e.espacio "
                + "WHERE e.id_ingreso = ? ORDER BY e.activa DESC, e.fecha_ingreso DESC", String.class, request.getIdIngreso());
        return carrito(central);
    }

    // ---------- Cierre ----------

    record Cierre(LocalDateTime en, String por) {
    }

    Cierre cierre(String central, LocalDate dia) {
        return cierres.findByCentralAndDia(central, dia)
                .map(c -> new Cierre(c.getCerradoEn(), c.getUsuario().getNombreCompleto())).orElse(null);
    }

    /** El cierre del carrito de hoy en el área: si ya se cerró antes (urgencia), se actualiza quién y cuándo. */
    void registrarCierre(String central, Usuario usuario) {
        LocalDate hoy = LocalDate.now();
        FarmaciaCarritoCierre cierre = cierres.findByCentralAndDia(central, hoy).orElseGet(() -> {
            FarmaciaCarritoCierre nuevo = new FarmaciaCarritoCierre();
            nuevo.setCentral(central);
            nuevo.setDia(hoy);
            return nuevo;
        });
        cierre.setCerradoEn(LocalDateTime.now());
        cierre.setUsuario(usuario);
        cierres.save(cierre);
    }

    // ---------- comunes ----------

    /**
     * Pacientes del área que ya no están en ninguna cama pero a los que hoy se les surtió algo
     * (su receta del día existe): su última cama, nombre y el aviso de egreso.
     */
    private List<Map<String, Object>> egresadosConSurtido(String central, LocalDate hoy) {
        String prefijo = PREFIJO_FOLIO + hoy.format(DIA) + "-";
        return haero.queryForList("SELECT h.id_ingreso, h.espacio, h.paciente, h.expediente, "
                + "(SELECT TOP 1 ev.detalle FROM hosp_evento ev WHERE ev.id_ingreso = h.id_ingreso AND ev.tipo = 'EGRESO' "
                + " ORDER BY ev.fecha DESC, ev.id DESC) AS motivo "
                + "FROM farmacia_receta r "
                + "CROSS APPLY (SELECT TOP 1 e.id_ingreso, e.espacio, e.paciente, e.expediente FROM hosp_estancia e "
                + " WHERE r.folio = ? + CAST(e.id_ingreso AS VARCHAR(12)) ORDER BY e.fecha_ingreso DESC) h "
                + "JOIN hosp_cama c ON c.espacio = h.espacio "
                + "WHERE r.folio LIKE ? AND c.central = ? "
                + "AND NOT EXISTS (SELECT 1 FROM " + ServicioHospitalizacion.OCUPANTES + " o WHERE o.id_ingreso = h.id_ingreso)",
                prefijo, prefijo + "%", central);
    }

    record Internado(int idIngreso, String espacio, String paciente, String expediente) {
    }

    /** Internados del área (una persona por cama: la de ingreso más reciente), en orden de cama. */
    List<Internado> internados(String central) {
        String area = ServicioInventarioFarmacia.texto(central);
        if (area == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Elige el área del carrito");
        }
        List<Internado> lista = haero.query("SELECT e.id_ingreso, e.espacio, e.paciente, e.expediente FROM "
                + ServicioHospitalizacion.OCUPANTES + " e JOIN hosp_cama c ON c.espacio = e.espacio WHERE c.central = ?", (rs, n) -> new Internado(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getString(4)), area);
        return lista.stream()
                .sorted((a, b) -> ServicioHospitalizacion.compararNatural(a.espacio, b.espacio))
                .toList();
    }

    Internado internado(int idIngreso) {
        return haero.query("SELECT TOP 1 e.id_ingreso, e.espacio, e.paciente, e.expediente FROM "
                + ServicioHospitalizacion.OCUPANTES + " e JOIN hosp_cama c ON c.espacio = e.espacio WHERE e.id_ingreso = ?", (rs, n) -> new Internado(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getString(4)), idIngreso)
                .stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "El paciente ya no está internado en una cama"));
    }

    /**
     * Como internado(), pero si ya egresó usa su última cama: para ver su historial o registrar lo que consumió
     * en un día anterior (se conserva lo de los días de retención).
     */
    Internado internadoOEgresado(int idIngreso) {
        return haero.query("SELECT TOP 1 e.id_ingreso, e.espacio, e.paciente, e.expediente FROM hosp_estancia e "
                + "JOIN hosp_cama c ON c.espacio = e.espacio WHERE e.id_ingreso = ? ORDER BY e.activa DESC, e.fecha_ingreso DESC",
                        (rs, n) -> new Internado(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getString(4)), idIngreso)
                .stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No se encontró la estancia del paciente"));
    }

    static String folio(LocalDate dia, int idIngreso) {
        return PREFIJO_FOLIO + dia.format(DIA) + "-" + idIngreso;
    }
}
