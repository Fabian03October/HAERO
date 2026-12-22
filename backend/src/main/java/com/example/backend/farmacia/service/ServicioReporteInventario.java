package com.example.backend.farmacia.service;

import com.example.backend.farmacia.repository.ConteoInicialRenglonRepository;
import com.example.backend.intelisis.config.ConexionIntelisis;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Reporte "Inventario" del conteo inicial (HU54): cada renglón como quedó (con sus correcciones), quién lo contó,
 * la fuente de financiamiento del lote y su importe. La fuente es la entrada más reciente del lote en Intelisis:
 * Donación FONSABI (con su subfondo) o Entrada UNOPS (lógica de ServicioFinanciamientoIntelisis); si no, Compra del
 * hospital, Traspaso IMSS u Otra donación por el movimiento de entrada; si no se encuentra, "Sin fuente identificada".
 */
@Service
public class ServicioReporteInventario {

    private static final Logger log = LoggerFactory.getLogger(ServicioReporteInventario.class);
    static final String SIN_FUENTE = "Sin fuente identificada";
    static final java.time.Duration LIMITE_CONSULTAS = java.time.Duration.ofSeconds(90);
    // La fuente de un lote no cambia: se recuerda entre reportes.
    // shortcut: se olvida al reiniciar el backend (cada actualización); si se necesita ver un cambio en Intelisis antes, reiniciar.
    private static final Map<String, String> FUENTES = new java.util.concurrent.ConcurrentHashMap<>();

    public record Renglon(String estante, String clave, String descripcion, String lote, LocalDate caducidad, int cantidad,
                          String contadoPor, String fuente, BigDecimal precio, BigDecimal importe) {
    }

    public record Reporte(String area, LocalDateTime generado, boolean cerrado, List<String> contaron, List<Renglon> renglones,
                          Map<String, String> folios) {
    }

    private final ConteoInicialRenglonRepository renglones;
    private final ServicioConteoInicial conteo;
    private final ServicioFinanciamientoIntelisis financiamiento;
    private final ServicioHojasCarrito hojas;
    private final ConexionIntelisis conexion;
    private final ServicioFolioEstante folios;

    public ServicioReporteInventario(ConteoInicialRenglonRepository renglones, ServicioConteoInicial conteo,
                                     ServicioFinanciamientoIntelisis financiamiento, ServicioHojasCarrito hojas, ConexionIntelisis conexion,
                                     ServicioFolioEstante folios) {
        this.folios = folios;
        this.renglones = renglones;
        this.conteo = conteo;
        this.financiamiento = financiamiento;
        this.hojas = hojas;
        this.conexion = conexion;
    }

    @Transactional(readOnly = true)
    public Reporte reporte(String area) {
        var contados = renglones.findByAreaOrderByUbicacionAscMedicamentoClaveAscLoteAsc(area).stream()
                .filter(r -> r.getCantidad() != null && r.getCantidad() > 0).toList();
        // Una consulta de fuente por lote (aunque esté en varios estantes). Si Intelisis no responde, no se vuelve a
        // intentar con cada lote (serían ~30 s de espera por lote): los que faltan quedan "Sin fuente identificada".
        // nginx corta a los 120 s: después de 90 s ya no se consulta y lo que falte sale sin fuente (el siguiente intento
        // lo completa, porque la fuente de cada lote se recuerda).
        long limite = System.nanoTime() + LIMITE_CONSULTAS.toNanos();
        Map<String, String> fuentes = new HashMap<>();
        boolean[] sinIntelisis = {false};
        contados.forEach(r -> fuentes.computeIfAbsent(r.getMedicamento().getClave() + "|" + r.getLote(), k -> {
            String recordada = FUENTES.get(k);
            if (recordada != null) return recordada;
            if (sinIntelisis[0] || System.nanoTime() > limite) return SIN_FUENTE;
            return consultarYRecordar(r.getMedicamento().getClave(), r.getLote(), sinIntelisis);
        }));
        long faltaron = fuentes.values().stream().filter(SIN_FUENTE::equals).count();
        if (System.nanoTime() > limite) {
            log.warn("Reporte de inventario: se llegó al límite de tiempo; {} lotes quedaron sin fuente (el siguiente intento los completa)", faltaron);
        }
        // Farmacia cuenta piezas (precio del artículo "-1"); Almacén cajas (precio de la clave).
        boolean farmacia = ServicioConteoInicial.FARMACIA.equals(area);
        List<String> articulos = contados.stream().map(r -> articulo(r.getMedicamento().getClave(), farmacia)).distinct().toList();
        Map<String, BigDecimal> precios = hojas.precios(articulos);
        List<Renglon> lista = new ArrayList<>();
        LinkedHashSet<String> contaron = new LinkedHashSet<>();
        for (var r : contados) {
            BigDecimal precio = precios.get(articulo(r.getMedicamento().getClave(), farmacia));
            String quien = r.getContadoPor() != null ? r.getContadoPor().getNombreCompleto() : r.getRegistradoPor().getNombreCompleto();
            contaron.add(quien);
            lista.add(new Renglon(r.getUbicacion(), r.getMedicamento().getClave(), r.getMedicamento().getNombreGenerico(), r.getLote(),
                    r.getCaducidad(), r.getCantidad(), quien, fuentes.get(r.getMedicamento().getClave() + "|" + r.getLote()), precio,
                    precio == null ? null : precio.multiply(BigDecimal.valueOf(r.getCantidad()))));
        }
        lista.sort(Comparator.comparing((Renglon x) -> x.estante() == null ? "" : x.estante()).thenComparing(Renglon::clave).thenComparing(Renglon::lote));
        return new Reporte(area, LocalDateTime.now(), conteo.estado(area).cerrado(), new ArrayList<>(contaron), lista, folios.folios(area));
    }

    private String consultarYRecordar(String clave, String lote, boolean[] sinIntelisis) {
        String fuente = fuente(clave, lote, sinIntelisis);
        if (!sinIntelisis[0]) FUENTES.put(clave + "|" + lote, fuente);
        return fuente;
    }

    /**
     * Deja listas las fuentes de los lotes contados (Farmacia y Almacén), en segundo plano, para que el reporte
     * salga al momento: consultarlas al dar clic tarda minutos (~0.3 s por lote) y nginx corta a los 120 s.
     * Se repite cada 6 h y vuelve a intentar las que salieron sin fuente.
     */
    @Scheduled(initialDelayString = "PT3M", fixedDelayString = "PT6H")
    @Transactional(readOnly = true)
    public void prepararFuentes() {
        boolean[] sinIntelisis = {false};
        int consultadas = 0;
        for (String area : List.of(ServicioConteoInicial.FARMACIA, ServicioConteoInicial.ALMACEN)) {
            for (var r : renglones.findByAreaOrderByUbicacionAscMedicamentoClaveAscLoteAsc(area)) {
                if (sinIntelisis[0]) return;
                if (r.getCantidad() == null || r.getCantidad() <= 0 || r.getLote() == null) continue;
                String clave = r.getMedicamento().getClave();
                String recordada = FUENTES.get(clave + "|" + r.getLote());
                if (recordada != null && !SIN_FUENTE.equals(recordada)) continue;
                consultarYRecordar(clave, r.getLote(), sinIntelisis);
                consultadas++;
            }
        }
        log.info("Reporte de inventario: {} fuentes de lote consultadas en Intelisis ({} recordadas)", consultadas, FUENTES.size());
    }

    private static String articulo(String clave, boolean farmacia) {
        return farmacia ? clave + ServicioCortes.SUFIJO_FARMACIA : clave;
    }

    /** La entrada más reciente del lote en Intelisis, como categoría del resumen. */
    String fuente(String clave, String lote) {
        return fuente(clave, lote, new boolean[1]);
    }

    /** Igual, y marca sinIntelisis[0] si no se pudo conectar a Intelisis (para no intentarlo con los demás lotes). */
    private String fuente(String clave, String lote, boolean[] sinIntelisis) {
        try {
            var entradas = financiamiento.entradasDelLote(lote, clave).entradas();
            var ultima = entradas.stream().filter(e -> e.fechaLlegada() != null).max(Comparator.comparing(ServicioFinanciamientoIntelisis.Entrada::fechaLlegada))
                    .or(() -> entradas.stream().findFirst());
            if (ultima.isPresent()) {
                String entrada = ultima.get().entrada() == null ? "" : ultima.get().entrada().toUpperCase();
                if (entrada.contains("UNOPS")) return "Entrada UNOPS";
                String subfondo = ultima.get().fuente();
                return "FONSABI · " + (subfondo == null || subfondo.isBlank() ? "sin subfondo" : subfondo.trim().toUpperCase());
            }
            return otraEntrada(clave, lote);
        } catch (RuntimeException e) {
            if (sinConexion(e)) {
                sinIntelisis[0] = true;
                log.warn("Reporte de inventario: Intelisis no responde; los lotes quedan sin fuente identificada ({})", e.getMessage());
            } else {
                log.warn("Sin fuente para {} lote {}: {}", clave, lote, e.getMessage());
            }
            return SIN_FUENTE;
        }
    }

    /** No se pudo conectar a Intelisis (no es que el lote no tenga entradas). */
    private static boolean sinConexion(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof org.springframework.jdbc.CannotGetJdbcConnectionException
                    || (t.getMessage() != null && t.getMessage().contains("JDBC Connection"))) {
                return true;
            }
            if (t.getCause() == t) break;
        }
        return false;
    }

    /** Compra del hospital, Traspaso IMSS u Otra donación: el movimiento de entrada más reciente del lote. */
    private String otraEntrada(String clave, String lote) {
        Optional<JdbcTemplate> plantilla = conexion.plantilla();
        if (plantilla.isEmpty()) return SIN_FUENTE;
        String parecido = lote.replace("[", "[[]").replace("%", "[%]").replace("_", "[_]") + "[ /]%";
        List<String> mov = plantilla.get().queryForList("""
                SELECT TOP 1 x.Mov FROM (
                    SELECT e.Mov, e.FechaEmision FROM SerieLoteMov se WITH (NOLOCK) JOIN Inv e WITH (NOLOCK) ON e.ID = se.ID
                    WHERE se.Modulo = 'INV' AND e.Estatus = 'CONCLUIDO' AND e.Mov IN ('IMSS EntradaTraspaso', 'Donacion Farmacia')
                      AND (se.SerieLote = ? OR se.SerieLote LIKE ?) AND (se.Articulo = ? OR se.Articulo = ?)
                    UNION ALL
                    SELECT c.Mov, c.FechaEmision FROM SerieLoteMov se WITH (NOLOCK) JOIN Compra c WITH (NOLOCK) ON c.ID = se.ID
                    WHERE se.Modulo = 'COMS' AND c.Estatus = 'CONCLUIDO'
                      AND (se.SerieLote = ? OR se.SerieLote LIKE ?) AND (se.Articulo = ? OR se.Articulo = ?)
                ) x ORDER BY x.FechaEmision DESC
                """, String.class, lote, parecido, clave, clave + "-1", lote, parecido, clave, clave + "-1");
        if (mov.isEmpty() || mov.get(0) == null) return SIN_FUENTE;
        String m = mov.get(0).trim();
        if (m.equalsIgnoreCase("IMSS EntradaTraspaso")) return "Traspaso IMSS";
        if (m.equalsIgnoreCase("Donacion Farmacia")) return "Otra donación";
        return "Compra del hospital";
    }
}
