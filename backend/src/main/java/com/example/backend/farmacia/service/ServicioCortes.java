package com.example.backend.farmacia.service;

import com.example.backend.usuarios.entity.Usuario;
import com.example.backend.farmacia.dto.CorteDiaResponse;
import com.example.backend.farmacia.dto.RenglonBajaResponse;
import com.example.backend.farmacia.dto.RenglonResumenResponse;
import com.example.backend.farmacia.dto.ResumenAreaResponse;
import com.example.backend.farmacia.dto.RenglonVerificacionResponse;
import com.example.backend.farmacia.dto.VerificacionResponse;
import com.example.backend.farmacia.entity.BajaFarmacia;
import com.example.backend.farmacia.entity.CorteFarmacia;
import com.example.backend.farmacia.entity.Devolucion;
import com.example.backend.farmacia.entity.Entrega;
import com.example.backend.farmacia.entity.LoteFarmacia;
import com.example.backend.farmacia.entity.PartidaDevolucion;
import com.example.backend.farmacia.entity.PartidaEntrega;
import com.example.backend.farmacia.entity.Receta;
import com.example.backend.farmacia.repository.BajaFarmaciaRepository;
import com.example.backend.farmacia.repository.CorteFarmaciaRepository;
import com.example.backend.farmacia.repository.DevolucionRepository;
import com.example.backend.farmacia.repository.EntregaRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * HU31: resumen del día para dar una sola baja por volumen en Intelisis ("Consumo Farmacia"),
 * y HU32: verificación contra lo que se capturó en Intelisis.
 *
 * SICOMED no escribe en Intelisis: la baja la captura una persona con este resumen y la marca
 * aquí. La verificación lee el espejo que llena la sincronización (intelisis_mov_farmacia_lote).
 */
@Service
public class ServicioCortes {

    // En Intelisis la clave de Farmacia (en piezas) termina en "-1".
    static final String SUFIJO_FARMACIA = "-1";

    private final EntregaRepository entregaRepository;
    private final DevolucionRepository devolucionRepository;
    private final BajaFarmaciaRepository bajaRepository;
    private final CorteFarmaciaRepository corteRepository;
    private final ServicioInventarioFarmacia inventario;
    private final JdbcTemplate haero;
    private final List<String> movimientosConsumo;

    public ServicioCortes(EntregaRepository entregaRepository,
                          DevolucionRepository devolucionRepository,
                          BajaFarmaciaRepository bajaRepository,
                          CorteFarmaciaRepository corteRepository,
                          ServicioInventarioFarmacia inventario,
                          JdbcTemplate haero,
                          @Value("${intelisis.farmacia.movimientos-consumo:Consumo Farmacia}") String movimientosConsumo) {
        this.entregaRepository = entregaRepository;
        this.devolucionRepository = devolucionRepository;
        this.bajaRepository = bajaRepository;
        this.corteRepository = corteRepository;
        this.inventario = inventario;
        this.haero = haero;
        this.movimientosConsumo = Arrays.stream(movimientosConsumo.split(",")).map(String::trim).filter(m -> !m.isEmpty()).toList();
    }

    // ---------- HU31: resumen del día ----------

    public CorteDiaResponse resumen(LocalDate dia) {
        return resumen(dia, dia);
    }

    /** Días del periodo (los dos incluidos); se valida que no sea al revés ni demasiado largo. */
    static List<LocalDate> dias(LocalDate dia, LocalDate ultimo) {
        if (ultimo.isBefore(dia)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El periodo termina antes de empezar");
        }
        if (dia.plusDays(92).isBefore(ultimo)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El periodo puede ser de hasta 3 meses");
        }
        return dia.datesUntil(ultimo.plusDays(1)).toList();
    }

    /** HU31 por periodo: lo mismo que el del día, sumando todos los días del periodo. */
    public CorteDiaResponse resumen(LocalDate dia, LocalDate ultimo) {
        dias(dia, ultimo);
        LocalDateTime desde = dia.atStartOfDay();
        LocalDateTime hasta = ultimo.plusDays(1).atStartOfDay();
        List<Entrega> entregas = entregaRepository.findByFechaBetweenOrderByFechaAsc(desde, hasta);
        List<Devolucion> devoluciones = devolucionRepository.findByDiaResumenBetween(dia, ultimo);
        List<BajaFarmacia> bajas = bajaRepository.findByFechaBetweenOrderByFechaAsc(desde, hasta);

        // Hospitalización, Quimioterapia y Quirófano tienen su propia baja por volumen: van aparte para
        // que no se capturen dos veces en Intelisis. Aquí queda solo lo de ventanilla.
        Map<String, AcumuladoArea> porArea = new LinkedHashMap<>();
        AREAS.forEach((prefijo, nombre) -> porArea.put(prefijo, new AcumuladoArea(nombre)));
        List<Entrega> deVentanilla = new ArrayList<>();
        for (Entrega entrega : entregas) {
            String prefijo = prefijoArea(entrega.getReceta());
            if (prefijo == null) {
                deVentanilla.add(entrega);
                continue;
            }
            AcumuladoArea area = porArea.get(prefijo);
            area.pacientes.add(paciente(entrega.getReceta()));
            if (entrega.getBajaVolumenFolio() == null) {
                area.sinBaja++;
            } else {
                area.folios.add(entrega.getBajaVolumenFolio());
            }
            for (PartidaEntrega partida : entrega.getPartidas()) {
                area.piezas += partida.getPiezas();
                area.claves.add(partida.getLote().getMedicamento().getClave());
            }
        }
        entregas = deVentanilla;
        devoluciones = devoluciones.stream().filter(d -> {
            String prefijo = prefijoArea(d.getEntrega().getReceta());
            if (prefijo != null && Devolucion.RESTA.equals(d.getEnResumen())) {
                d.getPartidas().forEach(p -> porArea.get(prefijo).piezas -= p.getPiezas());
            }
            return prefijo == null;
        }).toList();

        // CA1: consumo de pacientes por clave y lote; CA2: ya resta las devoluciones del día.
        Map<String, Acumulado> consumo = new TreeMap<>();
        Set<String> pacientes = new HashSet<>();
        for (Entrega entrega : entregas) {
            String paciente = paciente(entrega.getReceta());
            pacientes.add(paciente);
            for (PartidaEntrega partida : entrega.getPartidas()) {
                Acumulado a = consumo.computeIfAbsent(llave(partida.getLote()), k -> new Acumulado(partida.getLote()));
                a.piezas += partida.getPiezas();
                a.pacientes.add(paciente);
            }
        }
        Map<String, Acumulado> devueltas = new TreeMap<>();
        for (Devolucion devolucion : devoluciones) {
            boolean resta = Devolucion.RESTA.equals(devolucion.getEnResumen());
            for (PartidaDevolucion partida : devolucion.getPartidas()) {
                LoteFarmacia lote = partida.getPartidaEntrega().getLote();
                Map<String, Acumulado> destino = resta ? consumo : devueltas;
                Acumulado a = destino.computeIfAbsent(llave(lote), k -> new Acumulado(lote));
                a.piezas += resta ? -partida.getPiezas() : partida.getPiezas();
                if (!resta) {
                    a.pacientes.add(paciente(devolucion.getEntrega().getReceta()));
                }
            }
        }
        List<RenglonResumenResponse> renglonesConsumo = consumo.values().stream().filter(a -> a.piezas > 0).map(Acumulado::renglon).toList();
        List<RenglonResumenResponse> renglonesDevolucion = devueltas.values().stream().map(Acumulado::renglon).toList();

        // Las bajas van aparte: no son consumo de pacientes.
        Map<String, int[]> porMotivo = new TreeMap<>();
        Map<String, String[]> datosBaja = new LinkedHashMap<>();
        for (BajaFarmacia baja : bajas) {
            String llave = llave(baja.getLote()) + "|" + baja.getMotivo();
            porMotivo.computeIfAbsent(llave, k -> new int[1])[0] += baja.getPiezas();
            datosBaja.putIfAbsent(llave, new String[]{claveIntelisis(baja.getLote()), baja.getLote().getNumeroLote(), baja.getMotivo()});
        }
        List<RenglonBajaResponse> renglonesBaja = new ArrayList<>();
        porMotivo.forEach((llave, piezas) -> {
            String[] datos = datosBaja.get(llave);
            renglonesBaja.add(new RenglonBajaResponse(datos[0], datos[1], piezas[0], datos[2]));
        });

        // Cada movimiento se compara con la marca de SU día; el estado del periodo es el del día más atrasado.
        Map<LocalDate, CorteFarmacia> cortes = new java.util.HashMap<>();
        corteRepository.findAllById(dias(dia, ultimo)).forEach(c -> cortes.put(c.getDia(), c));
        Set<LocalDate> conMovimientos = new java.util.TreeSet<>();
        int cambios = 0;
        for (Entrega e : entregas) {
            cambios += despuesDeMarcar(cortes, e.getFecha().toLocalDate(), e.getFecha(), conMovimientos);
        }
        for (Devolucion d : devoluciones) {
            cambios += despuesDeMarcar(cortes, d.getDiaResumen(), d.getFecha(), conMovimientos);
        }
        for (BajaFarmacia b : bajas) {
            cambios += despuesDeMarcar(cortes, b.getFecha().toLocalDate(), b.getFecha(), conMovimientos);
        }
        List<CorteFarmacia> marcados = (conMovimientos.isEmpty() ? cortes.keySet() : conMovimientos).stream()
                .map(cortes::get).toList();
        CorteFarmacia corte = marcados.isEmpty() || marcados.contains(null) ? null
                : marcados.stream().max(java.util.Comparator.comparing(CorteFarmacia::getMarcadoEn)).orElseThrow();
        String estado = corte == null ? CorteFarmacia.PENDIENTE
                : marcados.stream().allMatch(c -> CorteFarmacia.VERIFICADO.equals(c.getEstado())) ? CorteFarmacia.VERIFICADO : CorteFarmacia.DADO_DE_BAJA;
        String folios = corte == null ? null : String.join(", ", marcados.stream().map(CorteFarmacia::getFolioIntelisis)
                .filter(java.util.Objects::nonNull).distinct().toList());
        Set<String> claves = new HashSet<>();
        renglonesConsumo.forEach(r -> claves.add(r.getClaveIntelisis()));
        List<ResumenAreaResponse> areas = new ArrayList<>();
        porArea.forEach((prefijo, a) -> {
            if (a.piezas > 0 || a.sinBaja > 0) {
                areas.add(new ResumenAreaResponse(prefijo.replace("-", ""), a.nombre, a.piezas, a.claves.size(), a.pacientes.size(), a.sinBaja,
                        String.join(", ", a.folios.stream().sorted().map(f -> String.format("V%06d", f)).toList())));
            }
        });
        return new CorteDiaResponse(dia, ultimo, estado,
                folios == null || folios.isEmpty() ? null : folios, corte == null ? null : corte.getMarcadoEn(),
                corte == null ? null : corte.getMarcadoPor().getNombreCompleto(), cambios,
                renglonesConsumo, renglonesDevolucion, renglonesBaja,
                claves.size(), renglonesConsumo.stream().mapToInt(RenglonResumenResponse::getPiezas).sum(), pacientes.size(),
                diasPendientes(), areas);
    }

    private static int despuesDeMarcar(Map<LocalDate, CorteFarmacia> cortes, LocalDate dia, LocalDateTime fecha, Set<LocalDate> conMovimientos) {
        conMovimientos.add(dia);
        CorteFarmacia corte = cortes.get(dia);
        return corte != null && fecha.isAfter(corte.getMarcadoEn()) ? 1 : 0;
    }

    // Prefijo del folio de receta → área con baja por volumen propia.
    static final Map<String, String> AREAS = new LinkedHashMap<>();

    static {
        AREAS.put(ServicioCarrito.PREFIJO_FOLIO, "Hospitalización");
        AREAS.put(ServicioQuimioterapia.PREFIJO_FOLIO, "Quimioterapia");
        AREAS.put(ServicioCajasQuirofano.PREFIJO_FOLIO, "Quirófano");
    }

    /** El área de la receta (su prefijo), o null si es de ventanilla. */
    static String prefijoArea(Receta receta) {
        String folio = receta.getFolio() == null ? "" : receta.getFolio().toUpperCase(Locale.ROOT);
        return AREAS.keySet().stream().filter(folio::startsWith).findFirst().orElse(null);
    }

    /** Condición SQL para excluir las recetas de las áreas (alias de farmacia_receta = r). */
    private static String sinAreas() {
        return String.join(" ", AREAS.keySet().stream().map(p -> "AND r.folio NOT LIKE '" + p + "%'").toList());
    }

    private static final class AcumuladoArea {
        private final String nombre;
        private int piezas;
        private int sinBaja;
        private final Set<String> claves = new HashSet<>();
        private final Set<String> pacientes = new HashSet<>();
        private final Set<Integer> folios = new java.util.TreeSet<>();

        private AcumuladoArea(String nombre) {
            this.nombre = nombre;
        }
    }

    /**
     * CA5: días con entregas, devoluciones o bajas que falta dar de baja: los anteriores a hoy
     * sin marcar y los marcados que cambiaron después de marcarse.
     */
    public List<LocalDate> diasPendientes() {
        String sql = """
                SELECT x.dia
                FROM (
                    SELECT CAST(e.fecha AS date) AS dia, MAX(e.fecha) AS ultima FROM farmacia_entrega e
                    JOIN farmacia_receta r ON r.id = e.receta_id WHERE 1 = 1 """ + sinAreas() + """
                     GROUP BY CAST(e.fecha AS date)
                    UNION ALL
                    SELECT d.dia_resumen, MAX(d.fecha) FROM farmacia_devolucion d
                    JOIN farmacia_entrega e ON e.id = d.entrega_id JOIN farmacia_receta r ON r.id = e.receta_id
                    WHERE 1 = 1 """ + sinAreas() + """
                     GROUP BY d.dia_resumen
                    UNION ALL
                    SELECT CAST(fecha AS date), MAX(fecha) FROM farmacia_baja GROUP BY CAST(fecha AS date)
                ) x
                LEFT JOIN farmacia_corte c ON c.dia = x.dia
                GROUP BY x.dia, c.marcado_en
                HAVING (c.marcado_en IS NULL AND x.dia < ?) OR MAX(x.ultima) > c.marcado_en
                ORDER BY x.dia
                """;
        // La fecha sale de la aplicación: el SQL Server puede correr en otra zona horaria (UTC).
        return haero.query(sql, (rs, n) -> rs.getDate(1).toLocalDate(), java.sql.Date.valueOf(LocalDate.now()));
    }

    /** CA4: el responsable marca el día como dado de baja en Intelisis (con el folio, opcional). */
    @Transactional
    public CorteDiaResponse marcarDadoDeBaja(LocalDate dia, String folioIntelisis, String nombreUsuario) {
        return marcarDadoDeBaja(dia, dia, folioIntelisis, nombreUsuario);
    }

    /** Por periodo: se marca cada día del periodo que tiene entregas, devoluciones o bajas (con el mismo folio). */
    @Transactional
    public CorteDiaResponse marcarDadoDeBaja(LocalDate dia, LocalDate ultimo, String folioIntelisis, String nombreUsuario) {
        if (ultimo.isAfter(LocalDate.now())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No se puede dar de baja un día que aún no llega");
        }
        List<LocalDate> conMovimientos = dias(dia, ultimo).stream().filter(d -> {
            CorteDiaResponse r = resumen(d);
            return !r.getConsumo().isEmpty() || !r.getDevoluciones().isEmpty() || !r.getBajas().isEmpty();
        }).toList();
        if (conMovimientos.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    dia.equals(ultimo) ? "Ese día no tiene entregas, devoluciones ni bajas que dar de baja"
                            : "Ese periodo no tiene entregas, devoluciones ni bajas que dar de baja");
        }
        Usuario usuario = inventario.usuario(nombreUsuario);
        LocalDateTime ahora = LocalDateTime.now();
        for (LocalDate d : conMovimientos) {
            CorteFarmacia corte = corteRepository.findById(d).orElseGet(CorteFarmacia::new);
            corte.setDia(d);
            corte.setEstado(CorteFarmacia.DADO_DE_BAJA);
            corte.setFolioIntelisis(ServicioInventarioFarmacia.texto(folioIntelisis));
            corte.setMarcadoEn(ahora);
            corte.setMarcadoPor(usuario);
            corte.setVerificadoEn(null);
            // Se escribe ya: el resumen que se regresa lee los días pendientes con SQL directo.
            corteRepository.saveAndFlush(corte);
        }
        return resumen(dia, ultimo);
    }

    // ---------- HU32: verificación ----------

    @Transactional
    public VerificacionResponse verificar(LocalDate dia) {
        return verificar(dia, dia);
    }

    /** Por periodo: se compara la suma del periodo (lo capturado en Intelisis otro día del mismo periodo también cuadra). */
    @Transactional
    public VerificacionResponse verificar(LocalDate dia, LocalDate ultimo) {
        CorteDiaResponse resumen = resumen(dia, ultimo);
        if (CorteFarmacia.PENDIENTE.equals(resumen.getEstado())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, dia.equals(ultimo)
                    ? "Primero marca el día como dado de baja en Intelisis"
                    : "Primero marca el periodo como dado de baja en Intelisis (hay días sin marcar)");
        }
        List<CorteFarmacia> cortes = corteRepository.findAllById(dias(dia, ultimo));

        // Lo que SICOMED dice que salió ese día: consumo menos las "Devolucion Farmacia" del día.
        Map<String, int[]> haeroPorLote = new TreeMap<>();
        Map<String, String[]> nombres = new LinkedHashMap<>();
        resumen.getConsumo().forEach(r -> sumar(haeroPorLote, nombres, r.getClaveIntelisis(), r.getLote(), r.getPiezas()));
        resumen.getDevoluciones().forEach(r -> sumar(haeroPorLote, nombres, r.getClaveIntelisis(), r.getLote(), -r.getPiezas()));
        // Las bajas de las áreas también se capturan como "Consumo Farmacia" ese día: para comparar
        // contra Intelisis se suman (lo entregado menos lo ya devuelto).
        haero.query("""
                SELECT rc.medicamento_clave, fl.numero_lote, SUM(p.piezas - p.piezas_devueltas)
                FROM farmacia_entrega_partida p
                JOIN farmacia_entrega e ON e.id = p.entrega_id
                JOIN farmacia_receta r ON r.id = e.receta_id
                JOIN farmacia_receta_clave rc ON rc.id = p.receta_clave_id
                JOIN farmacia_lote fl ON fl.id = p.farmacia_lote_id
                LEFT JOIN farmacia_baja_volumen b ON b.folio = e.baja_volumen_folio
                WHERE COALESCE(b.dia, CAST(e.fecha AS date)) BETWEEN ? AND ? AND NOT (1 = 1 """ + sinAreas() + """
                ) GROUP BY rc.medicamento_clave, fl.numero_lote
                """, rs -> {
            sumar(haeroPorLote, nombres, rs.getString(1) + SUFIJO_FARMACIA, rs.getString(2), rs.getInt(3));
        }, java.sql.Date.valueOf(dia), java.sql.Date.valueOf(ultimo));

        // CA1: lo dado de baja en Intelisis, del espejo de la sincronización.
        Map<String, int[]> intelisisPorLote = new TreeMap<>();
        String sql = """
                SELECT articulo, serie_lote, mov, SUM(cantidad) AS cantidad
                FROM intelisis_mov_farmacia_lote
                WHERE fecha_emision BETWEEN ? AND ? AND articulo = clave_base + ?
                GROUP BY articulo, serie_lote, mov
                """;
        haero.query(sql, rs -> {
            String articulo = rs.getString(1).trim();
            String lote = rs.getString(2).trim();
            String mov = rs.getString(3).trim();
            int cantidad = rs.getBigDecimal(4).abs().intValue();
            boolean consumo = movimientosConsumo.stream().anyMatch(m -> m.equalsIgnoreCase(mov));
            sumar(intelisisPorLote, nombres, articulo, lote, consumo ? cantidad : -cantidad);
        }, java.sql.Date.valueOf(dia), java.sql.Date.valueOf(ultimo), SUFIJO_FARMACIA);

        Set<String> llaves = new java.util.TreeSet<>(haeroPorLote.keySet());
        llaves.addAll(intelisisPorLote.keySet());
        List<RenglonVerificacionResponse> renglones = new ArrayList<>();
        for (String llave : llaves) {
            int enHaero = haeroPorLote.getOrDefault(llave, new int[1])[0];
            int enIntelisis = intelisisPorLote.getOrDefault(llave, new int[1])[0];
            int diferencia = enHaero - enIntelisis;
            String resultado = diferencia == 0 ? "CUADRA" : diferencia > 0 ? "FALTA" : "DE_MAS";
            String[] datos = nombres.get(llave);
            renglones.add(new RenglonVerificacionResponse(datos[0], datos[1], enHaero, enIntelisis, diferencia, resultado));
        }

        // CA3: si todo cuadra, el día queda verificado.
        boolean cuadra = !renglones.isEmpty() && renglones.stream().allMatch(r -> "CUADRA".equals(r.getResultado()))
                && resumen.getCambiosDespuesDeLaBaja() == 0;
        String estado = cuadra ? CorteFarmacia.VERIFICADO : CorteFarmacia.DADO_DE_BAJA;
        for (CorteFarmacia corte : cortes) {
            corte.setEstado(estado);
            corte.setVerificadoEn(cuadra ? LocalDateTime.now() : null);
        }
        corteRepository.saveAll(cortes);
        return new VerificacionResponse(dia, estado, ultimaSincronizacion(), renglones);
    }

    /** El resumen en CSV (se abre en Excel) para capturar la baja en Intelisis. */
    public String csv(LocalDate dia) {
        return csv(dia, dia);
    }

    public String csv(LocalDate dia, LocalDate ultimo) {
        CorteDiaResponse resumen = resumen(dia, ultimo);
        StringBuilder csv = new StringBuilder("﻿");
        csv.append("Resumen de Farmacia para Intelisis,").append(dia).append(dia.equals(ultimo) ? "" : " al " + ultimo).append('\n');
        csv.append("Tipo,Clave Intelisis,Medicamento,Lote,Piezas,Pacientes\n");
        resumen.getConsumo().forEach(r -> csv.append(fila("Consumo Farmacia", r)));
        resumen.getDevoluciones().forEach(r -> csv.append(fila("Devolucion Farmacia", r)));
        if (!resumen.getAreas().isEmpty()) {
            csv.append('\n').append("Ya van en la baja por volumen de su área (NO capturar aquí)\n");
            csv.append("Área,Piezas,Claves,Pacientes,Folios de baja,Entregas sin baja\n");
            resumen.getAreas().forEach(a -> csv.append(celda(a.nombre())).append(',').append(a.piezas()).append(',').append(a.claves())
                    .append(',').append(a.pacientes()).append(',').append(celda(a.foliosBaja())).append(',').append(a.entregasSinBaja()).append('\n'));
        }
        csv.append('\n').append("Bajas por caducidad o daño (no son consumo)\n");
        csv.append("Clave Intelisis,Lote,Piezas,Motivo\n");
        resumen.getBajas().forEach(b -> csv.append(celda(b.getClaveIntelisis())).append(',').append(celda(b.getLote())).append(',')
                .append(b.getPiezas()).append(',').append(celda(b.getMotivo())).append('\n'));
        return csv.toString();
    }

    private LocalDateTime ultimaSincronizacion() {
        List<Timestamp> fin = haero.queryForList(
                "SELECT TOP 1 fin FROM intelisis_sincronizacion WHERE estatus = 'OK' ORDER BY id DESC", Timestamp.class);
        return fin.isEmpty() || fin.get(0) == null ? null : fin.get(0).toLocalDateTime();
    }

    private static void sumar(Map<String, int[]> mapa, Map<String, String[]> nombres, String clave, String lote, int piezas) {
        String llave = clave.toUpperCase(Locale.ROOT) + "|" + lote.toUpperCase(Locale.ROOT);
        mapa.computeIfAbsent(llave, k -> new int[1])[0] += piezas;
        nombres.putIfAbsent(llave, new String[]{clave, lote});
    }

    private static String fila(String tipo, RenglonResumenResponse r) {
        return celda(tipo) + "," + celda(r.getClaveIntelisis()) + "," + celda(r.getMedicamento()) + "," + celda(r.getLote())
                + "," + r.getPiezas() + "," + r.getPacientes() + "\n";
    }

    private static String celda(String valor) {
        String texto = valor == null ? "" : valor;
        return "\"" + texto.replace("\"", "\"\"") + "\"";
    }

    static String claveIntelisis(LoteFarmacia lote) {
        return lote.getMedicamento().getClave() + SUFIJO_FARMACIA;
    }

    private static String llave(LoteFarmacia lote) {
        return lote.getMedicamento().getClave() + "|" + lote.getNumeroLote().toUpperCase(Locale.ROOT);
    }

    private static String paciente(Receta receta) {
        return receta.getPacienteExpediente() != null ? "E:" + receta.getPacienteExpediente() : "N:" + receta.getPacienteNombre();
    }

    private static final class Acumulado {
        private final LoteFarmacia lote;
        private int piezas;
        private final Set<String> pacientes = new HashSet<>();

        private Acumulado(LoteFarmacia lote) {
            this.lote = lote;
        }

        private RenglonResumenResponse renglon() {
            return new RenglonResumenResponse(claveIntelisis(lote), lote.getMedicamento().getClave(),
                    lote.getMedicamento().getNombreGenerico(), lote.getNumeroLote(), piezas,
                    lote.getMedicamento().getPiezasPorCaja(), pacientes.size());
        }
    }
}
