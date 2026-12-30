package com.example.backend.farmacia.service;

import com.example.backend.almacen.entity.CodigoBarras;
import com.example.backend.almacen.repository.CodigoBarrasRepository;
import com.example.backend.almacen.entity.Lote;
import com.example.backend.almacen.entity.Medicamento;
import com.example.backend.almacen.repository.LoteRepository;
import com.example.backend.almacen.repository.MedicamentoRepository;
import com.example.backend.usuarios.entity.Usuario;
import com.example.backend.farmacia.dto.AltaInicialRequest;
import com.example.backend.farmacia.dto.AltaInicialResponse;
import com.example.backend.farmacia.dto.BajaResponse;
import com.example.backend.farmacia.dto.LoteFarmaciaResponse;
import com.example.backend.farmacia.dto.PartidaAltaInicial;
import com.example.backend.farmacia.dto.RegistrarBajaRequest;
import com.example.backend.farmacia.entity.BajaFarmacia;
import com.example.backend.farmacia.entity.CambioUbicacionFarmacia;
import com.example.backend.farmacia.entity.LoteFarmacia;
import com.example.backend.farmacia.entity.MovimientoFarmacia;
import com.example.backend.farmacia.entity.PartidaDevolucion;
import com.example.backend.farmacia.repository.BajaFarmaciaRepository;
import com.example.backend.farmacia.repository.LoteFarmaciaRepository;
import com.example.backend.farmacia.repository.MovimientoFarmaciaRepository;
import com.example.backend.usuarios.repository.UsuarioRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Inventario de Farmacia: alta inicial de los estantes (HU25), existencias por lote (HU27),
 * lote que sale primero (HU30) y bajas por caducidad, daño o extravío (HU35).
 *
 * Farmacia cuenta en PIEZAS. Cada cambio de piezas queda en farmacia_movimiento.
 */
@Service
public class ServicioInventarioFarmacia {

    // Igual que en Almacén: un lote está "por caducar" si le quedan 9 meses o menos.
    static final int MESES_POR_CADUCAR = 9;
    static final java.time.format.DateTimeFormatter DIA_MES_ANIO = java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy");
    // A mano solo daño o extravío: lo caducado se da de baja solo.
    private static final Set<String> MOTIVOS_BAJA = Set.of(BajaFarmacia.DANO, BajaFarmacia.EXTRAVIO, BajaFarmacia.STOCK_AREA);
    /** Usuario con el que el sistema registra lo automático (V50; no puede iniciar sesión). */
    public static final String USUARIO_SISTEMA = "sistema";

    private final LoteFarmaciaRepository loteFarmaciaRepository;
    private final MovimientoFarmaciaRepository movimientoFarmaciaRepository;
    private final BajaFarmaciaRepository bajaRepository;
    private final MedicamentoRepository medicamentoRepository;
    private final LoteRepository loteRepository;
    private final UsuarioRepository usuarioRepository;

    private final CodigoBarrasRepository codigoBarrasRepository;
    private final com.example.backend.farmacia.repository.CambioUbicacionFarmaciaRepository cambiosUbicacion;

    public ServicioInventarioFarmacia(LoteFarmaciaRepository loteFarmaciaRepository,
                                      MovimientoFarmaciaRepository movimientoFarmaciaRepository,
                                      BajaFarmaciaRepository bajaRepository,
                                      MedicamentoRepository medicamentoRepository,
                                      LoteRepository loteRepository,
                                      UsuarioRepository usuarioRepository,
                                      CodigoBarrasRepository codigoBarrasRepository,
                                      com.example.backend.farmacia.repository.CambioUbicacionFarmaciaRepository cambiosUbicacion) {
        this.codigoBarrasRepository = codigoBarrasRepository;
        this.cambiosUbicacion = cambiosUbicacion;
        this.loteFarmaciaRepository = loteFarmaciaRepository;
        this.movimientoFarmaciaRepository = movimientoFarmaciaRepository;
        this.bajaRepository = bajaRepository;
        this.medicamentoRepository = medicamentoRepository;
        this.loteRepository = loteRepository;
        this.usuarioRepository = usuarioRepository;
    }

    // ---------- HU42: códigos de barras desde Farmacia ----------

    /** El código como lo guarda Almacén: GTIN-14 de GS1 o el EAN-13 normal (con o sin el cero inicial). */
    public Optional<CodigoBarras> buscarCodigo(String codigo) {
        Optional<CodigoBarras> exacto = codigoBarrasRepository.findById(codigo);
        if (exacto.isPresent()) {
            return exacto;
        }
        if (codigo.length() == 14 && codigo.startsWith("0")) {
            return codigoBarrasRepository.findById(codigo.substring(1));
        }
        if (codigo.length() == 13) {
            return codigoBarrasRepository.findById("0" + codigo);
        }
        return Optional.empty();
    }

    /**
     * Liga el código de la caja a su clave la primera vez que Farmacia lo ve, para que desde
     * ahí la caja se reconozca sola. Un código que ya es de otra clave no se reasigna.
     */
    /**
     * Enlaza el código de barras de la caja a una clave que ya tiene existencia en Farmacia pero se dio
     * de alta sin código (desde Existencias). Si el código ya es de otra clave, se avisa.
     */
    @Transactional
    public void enlazarCodigo(String codigo, String clave) {
        String limpio = texto(codigo);
        if (limpio == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Escanea el código de barras de la caja");
        }
        aprenderCodigo(limpio, medicamento(clave));
    }

    public void aprenderCodigo(String codigo, Medicamento medicamento) {
        if (codigo == null) {
            return;
        }
        if (codigo.length() > 60) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El código escaneado es demasiado largo; escanea el código de barras de la caja");
        }
        Optional<CodigoBarras> existente = buscarCodigo(codigo);
        if (existente.isPresent()) {
            String clave = existente.get().getMedicamento().getClave();
            if (!clave.equals(medicamento.getClave())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El código " + codigo + " ya es de la clave " + clave
                        + " " + existente.get().getMedicamento().getNombreGenerico() + "; revisa la caja");
            }
            return;
        }
        CodigoBarras nuevo = new CodigoBarras();
        nuevo.setCodigo(codigo);
        nuevo.setMedicamento(medicamento);
        nuevo.setProveedor("Registrado por Farmacia");
        codigoBarrasRepository.save(nuevo);
    }

    // ---------- HU27: existencias ----------

    /** Los lotes con piezas (también los vencidos, que se marcan como no disponibles). */
    public List<LoteFarmaciaResponse> existencias() {
        List<LoteFarmacia> lotes = loteFarmaciaRepository.findAllConMedicamento().stream()
                .filter(l -> l.getPiezas() > 0)
                .toList();
        Map<String, Long> fefo = lotesFefo(lotes);
        Map<String, List<String>> codigos = new HashMap<>();
        for (Object[] fila : codigoBarrasRepository.clavesYCodigos()) {
            codigos.computeIfAbsent((String) fila[0], k -> new java.util.ArrayList<>()).add((String) fila[1]);
        }
        return lotes.stream().map(l -> aRespuesta(l, fefo, codigos.getOrDefault(l.getMedicamento().getClave(), List.of()))).toList();
    }

    /** HU30 CA1: el lote de la clave que debe salir primero, si hay alguno disponible. */
    public Optional<LoteFarmaciaResponse> loteFefo(String clave) {
        List<LoteFarmacia> lotes = loteFarmaciaRepository.findByMedicamentoClave(clave);
        Map<String, Long> fefo = lotesFefo(lotes);
        Long id = fefo.get(clave);
        return lotes.stream().filter(l -> l.getId().equals(id)).findFirst().map(l -> aRespuesta(l, fefo));
    }

    /**
     * El lote que sale primero de cada clave: con piezas, no vencido y que caduca antes
     * (a igual caducidad, el que se dio de alta antes).
     */
    static Map<String, Long> lotesFefo(List<LoteFarmacia> lotes) {
        LocalDate hoy = LocalDate.now();
        Map<String, Long> fefo = new HashMap<>();
        lotes.stream()
                .filter(l -> l.getPiezas() > 0 && !l.getCaducidad().isBefore(hoy))
                .sorted(Comparator.comparing(LoteFarmacia::getCaducidad).thenComparing(LoteFarmacia::getId))
                .forEach(l -> fefo.putIfAbsent(l.getMedicamento().getClave(), l.getId()));
        return fefo;
    }

    LoteFarmaciaResponse aRespuesta(LoteFarmacia lote, Map<String, Long> fefo) {
        return aRespuesta(lote, fefo, List.of());
    }

    LoteFarmaciaResponse aRespuesta(LoteFarmacia lote, Map<String, Long> fefo, List<String> codigos) {
        LocalDate hoy = LocalDate.now();
        Medicamento medicamento = lote.getMedicamento();
        // El lote sirve hasta el final de su último día: el que caduca hoy todavía se entrega hoy.
        boolean vencido = lote.getCaducidad().isBefore(hoy);
        String estado = vencido ? "VENCIDO" : lote.getId().equals(fefo.get(medicamento.getClave())) ? "FEFO" : "ESPERA";
        Integer piezasPorCaja = medicamento.getPiezasPorCaja();
        Integer cajas = piezasPorCaja != null && piezasPorCaja > 0 ? lote.getPiezas() / piezasPorCaja : null;
        boolean porCaducar = !vencido && !lote.getCaducidad().isAfter(hoy.plusMonths(MESES_POR_CADUCAR));
        return new LoteFarmaciaResponse(lote.getId(), medicamento.getClave(), medicamento.getNombreGenerico(),
                piezasPorCaja, lote.getNumeroLote(), lote.getCaducidad(), lote.getPiezas(), cajas, estado, porCaducar,
                lote.getLoteAlmacen() != null ? lote.getLoteAlmacen().getId() : null, codigos, lote.getUbicacion());
    }

    // ---------- Estante de cada lote ----------

    static final String CAMBIO_ALTA_INICIAL = "ALTA_INICIAL";
    static final String CAMBIO_RECEPCION = "RECEPCION";
    static final String CAMBIO_INVENTARIO = "CAMBIO";

    /** Pone el lote en ese estante y deja el rastro (de dónde a dónde, quién y cuándo). Mismo estante: no hace nada. */
    void ubicar(LoteFarmacia lote, String ubicacion, String origen, Usuario usuario) {
        String nueva = texto(ubicacion);
        if (nueva == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indica el estante donde queda el medicamento");
        }
        nueva = nueva.toUpperCase(java.util.Locale.ROOT);
        if (nueva.length() > 40) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El estante puede tener hasta 40 caracteres");
        }
        if (nueva.equals(lote.getUbicacion())) {
            return;
        }
        CambioUbicacionFarmacia cambio = new CambioUbicacionFarmacia();
        cambio.setLote(lote);
        cambio.setAnterior(lote.getUbicacion());
        cambio.setNueva(nueva);
        cambio.setOrigen(origen);
        cambio.setUsuario(usuario);
        cambiosUbicacion.save(cambio);
        lote.setUbicacion(nueva);
    }

    /** Cambiar de estante un lote desde el inventario. */
    @Transactional
    public LoteFarmaciaResponse cambiarUbicacion(Long loteId, String ubicacion, String nombreUsuario) {
        LoteFarmacia lote = loteFarmaciaRepository.findById(loteId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Ese lote no está en Farmacia"));
        ubicar(lote, ubicacion, CAMBIO_INVENTARIO, usuario(nombreUsuario));
        return aRespuesta(lote, lotesFefo(loteFarmaciaRepository.findByMedicamentoClave(lote.getMedicamento().getClave())));
    }

    /** Dónde está ya la clave en Farmacia (para sugerir el mismo estante al recibir); null si no hay. */
    public String ubicacionDe(String clave) {
        return loteFarmaciaRepository.findFirstByMedicamentoClaveAndPiezasGreaterThanAndUbicacionIsNotNullOrderByIdDesc(clave, 0)
                .map(LoteFarmacia::getUbicacion).orElse(null);
    }

    /** Piezas vigentes de la clave en Farmacia. */
    public int existenciaDe(String clave) {
        LocalDate hoy = LocalDate.now();
        return loteFarmaciaRepository.findByMedicamentoClave(clave).stream()
                .filter(l -> !l.getCaducidad().isBefore(hoy)).mapToInt(LoteFarmacia::getPiezas).sum();
    }

    public List<String> estantes() {
        return loteFarmaciaRepository.estantes();
    }

    // ---------- HU25: alta inicial ----------

    @Transactional
    public AltaInicialResponse altaInicial(AltaInicialRequest request, String nombreUsuario) {
        if (request.getPartidas() == null || request.getPartidas().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Agrega al menos un lote a la lista");
        }
        return entrar(request, MovimientoFarmacia.ALTA_INICIAL, null, CAMBIO_ALTA_INICIAL, usuario(nombreUsuario));
    }

    /** Suma a Farmacia los lotes contados (alta inicial) o recibidos sin pasar por Almacén (entrada directa). */
    AltaInicialResponse entrar(AltaInicialRequest request, String tipoMovimiento, Long referenciaId, String cambioUbicacion, Usuario usuario) {
        int piezas = 0;
        Set<Long> lotes = new java.util.HashSet<>();
        for (PartidaAltaInicial partida : request.getPartidas()) {
            String numeroLote = texto(partida.getLote());
            if (numeroLote == null || partida.getCaducidad() == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cada caja necesita su lote y su caducidad");
            }
            if (partida.getPiezas() == null || partida.getPiezas() <= 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Las piezas contadas del lote " + numeroLote + " deben ser mayores a cero");
            }
            Medicamento medicamento = medicamento(partida.getClave());
            aprenderCodigo(texto(partida.getCodigo()), medicamento);
            // CA3: un lote vencido sí se da de alta (queda registrado), pero no estará disponible.
            LoteFarmacia lote = loteParaEntrada(medicamento, numeroLote, partida.getCaducidad(), null);
            if (texto(partida.getUbicacion()) != null) {
                ubicar(lote, partida.getUbicacion(), cambioUbicacion, usuario);
            }
            mover(lote, tipoMovimiento, partida.getPiezas(), referenciaId, usuario);
            piezas += partida.getPiezas();
            lotes.add(lote.getId());
        }
        return new AltaInicialResponse(lotes.size(), piezas);
    }

    /**
     * El lote de Farmacia donde entran piezas: el que ya existe con ese número o uno nuevo.
     * Se liga al lote de Almacén del que viene (o al que tenga ese número, si se conoce) para
     * la trazabilidad (HU33).
     */
    LoteFarmacia loteParaEntrada(Medicamento medicamento, String numeroLote, LocalDate caducidad, Lote loteAlmacen) {
        Optional<LoteFarmacia> existente = loteFarmaciaRepository
                .findByMedicamentoClaveAndNumeroLoteIgnoreCase(medicamento.getClave(), numeroLote);
        if (existente.isPresent()) {
            LoteFarmacia lote = existente.get();
            if (!lote.getCaducidad().equals(caducidad)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El lote " + numeroLote + " ya está en Farmacia con caducidad "
                        + lote.getCaducidad() + "; revisa la caducidad de la caja");
            }
            if (lote.getLoteAlmacen() == null && loteAlmacen != null) {
                lote.setLoteAlmacen(loteAlmacen);
            }
            return lote;
        }
        LoteFarmacia nuevo = new LoteFarmacia();
        nuevo.setMedicamento(medicamento);
        nuevo.setNumeroLote(numeroLote);
        nuevo.setCaducidad(caducidad);
        nuevo.setPiezas(0);
        nuevo.setLoteAlmacen(loteAlmacen != null ? loteAlmacen : loteDeAlmacen(medicamento.getClave(), numeroLote));
        return loteFarmaciaRepository.save(nuevo);
    }

    private Lote loteDeAlmacen(String clave, String numeroLote) {
        return loteRepository.findByMedicamentoClaveAndNumeroLoteIgnoreCaseAndEstatus(clave, numeroLote, "DISPONIBLE").stream()
                .findFirst().orElse(null);
    }

    /** Suma (o resta, con piezas negativas) piezas al lote y lo deja en la bitácora. */
    MovimientoFarmacia mover(LoteFarmacia lote, String tipo, int piezas, Long referenciaId, Usuario usuario) {
        int nuevas = lote.getPiezas() + piezas;
        if (nuevas < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "El lote " + lote.getNumeroLote() + " solo tiene " + lote.getPiezas() + " piezas en Farmacia");
        }
        lote.setPiezas(nuevas);
        loteFarmaciaRepository.save(lote);
        MovimientoFarmacia movimiento = new MovimientoFarmacia();
        movimiento.setLote(lote);
        movimiento.setTipo(tipo);
        movimiento.setPiezas(piezas);
        movimiento.setReferenciaId(referenciaId);
        movimiento.setUsuario(usuario);
        return movimientoFarmaciaRepository.save(movimiento);
    }

    // ---------- HU35: caducados y mermas ----------

    /**
     * Los lotes cuyo último día ya pasó salen solos a Caducados y mermas, a nombre del usuario "sistema" (corre a las
     * 00:00, al arrancar y al abrir la pantalla). Todo movimiento guarda quién y cuándo; el detalle dice que fue automática.
     */
    @Transactional
    public int bajasAutomaticasPorCaducidad() {
        String nombreUsuario = USUARIO_SISTEMA;
        LocalDate hoy = LocalDate.now();
        List<LoteFarmacia> vencidos = loteFarmaciaRepository.findAllConMedicamento().stream()
                .filter(l -> l.getPiezas() > 0 && l.getCaducidad().isBefore(hoy))
                .toList();
        if (vencidos.isEmpty()) return 0;
        Usuario usuario = usuario(nombreUsuario);
        for (LoteFarmacia lote : vencidos) {
            int piezas = lote.getPiezas();
            String detalle = "Baja automática: el lote venció el "
                    + lote.getCaducidad().format(DIA_MES_ANIO);
            BajaFarmacia baja = guardarBaja(lote, piezas, BajaFarmacia.CADUCIDAD, detalle, null, usuario);
            mover(lote, MovimientoFarmacia.BAJA, -piezas, baja.getId(), usuario);
        }
        return vencidos.size();
    }

    /** Motivo que se escribió al confirmar (puede ir vacío); null si la petición no trae la confirmación. */
    static String confirmacionCaducado() {
        // Va en un encabezado para que valga igual en Ventanilla, Quimioterapia y Hospitalización sin cambiar cada solicitud.
        if (!(org.springframework.web.context.request.RequestContextHolder.getRequestAttributes()
                instanceof org.springframework.web.context.request.ServletRequestAttributes peticion)) return null;
        String valor = peticion.getRequest().getHeader("X-Confirma-Caducado");
        if (valor == null) return null;
        try {
            return java.net.URLDecoder.decode(valor, java.nio.charset.StandardCharsets.UTF_8).trim();
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    /**
     * Surtido que se captura tarde: el lote estaba vigente el día que se entregó, pero ya se dio de baja solo por caducidad.
     * Sus piezas dejan de contar como caducadas para registrarlas como surtidas (no se descuentan dos veces). Solo si esa
     * baja no ha ido en un acta a Almacén. Queda quién, cuándo y por qué en las correcciones del lote (Bitácora).
     */
    void recuperarCaducado(LoteFarmacia lote, int piezas, LocalDate dia, String motivo, Usuario usuario) {
        List<BajaFarmacia> bajas = bajaRepository.caducadasSinActa(lote.getId());
        int disponibles = bajas.stream().mapToInt(BajaFarmacia::getPiezas).sum();
        if (disponibles < piezas) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Del lote " + lote.getNumeroLote() + " solo quedan " + disponibles
                    + " piezas caducadas en Farmacia (lo demás ya se surtió o ya fue en un acta a Almacén)");
        }
        String detalle = "Se surtió el " + dia.format(DIA_MES_ANIO) + ", antes de caducar, y se capturó después"
                + (motivo == null || motivo.isBlank() ? "" : ". Motivo: " + motivo);
        bajaRepository.anotarRecuperado(lote.getId(), lote.getNumeroLote(), lote.getCaducidad(), lote.getPiezas(), lote.getPiezas() + piezas,
                detalle.length() > 300 ? detalle.substring(0, 300) : detalle, usuario.getId(), LocalDateTime.now());
        int faltan = piezas;
        for (BajaFarmacia baja : bajas) {
            if (faltan == 0) break;
            int toma = Math.min(faltan, baja.getPiezas());
            // Con la fecha de la baja, para que ese día no aparezca caducado lo que se surtió.
            mover(lote, MovimientoFarmacia.BAJA, toma, baja.getId(), usuario).setFecha(baja.getFecha());
            if (toma == baja.getPiezas()) bajaRepository.delete(baja);
            else baja.setPiezas(baja.getPiezas() - toma);
            faltan -= toma;
        }
    }

    /** Lotes ya caducados que todavía estaban vigentes ese día, con las piezas que se pueden registrar como surtidas. */
    @Transactional(readOnly = true)
    public List<LoteFarmaciaResponse> caducadosVigentesEl(LocalDate dia) {
        Map<Long, LoteFarmaciaResponse> porLote = new java.util.LinkedHashMap<>();
        for (BajaFarmacia baja : bajaRepository.caducadasSinActaVigentesEl(dia, LocalDate.now())) {
            LoteFarmaciaResponse r = porLote.computeIfAbsent(baja.getLote().getId(), id -> aRespuesta(baja.getLote(), Map.of()));
            r.setPiezas(r.getPiezas() + baja.getPiezas());
        }
        return List.copyOf(porLote.values());
    }

    /** CA1: los lotes vencidos con piezas que todavía no se dan de baja (con la baja automática, casi siempre vacío). */
    public List<LoteFarmaciaResponse> sugeridosParaBaja() {
        return existencias().stream().filter(l -> "VENCIDO".equals(l.getEstado())).toList();
    }

    public List<BajaResponse> bajas() {
        return bajaRepository.findAllByOrderByFechaDesc().stream().map(ServicioInventarioFarmacia::aRespuesta).toList();
    }

    @Transactional
    public BajaResponse registrarBaja(RegistrarBajaRequest request, String nombreUsuario) {
        LoteFarmacia lote = loteFarmaciaRepository.findById(request.getLoteId() == null ? -1 : request.getLoteId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Ese lote no está en el inventario de Farmacia"));
        String motivo = request.getMotivo() == null ? null : request.getMotivo().trim().toUpperCase();
        if (BajaFarmacia.CADUCIDAD.equals(motivo)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Lo caducado se da de baja solo (al terminar el día que caduca); a mano solo se da de baja por daño, extravío o stock de un área");
        }
        if (!MOTIVOS_BAJA.contains(motivo)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El motivo debe ser daño, extravío o stock de un área");
        }
        if (lote.getCaducidad().isBefore(LocalDate.now())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El lote " + lote.getNumeroLote()
                    + " ya caducó: pasa solo a Caducados y mermas, no se da de baja a mano");
        }
        String detalle = texto(request.getDetalle());
        // CA3: para daño y extravío se describe qué pasó; para stock, a qué área se le dio.
        if (detalle == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, BajaFarmacia.STOCK_AREA.equals(motivo)
                    ? "Escribe a qué área se le dio el stock" : "Describe el detalle del daño o extravío");
        }
        if (request.getPiezas() == null || request.getPiezas() <= 0 || request.getPiezas() > lote.getPiezas()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Las piezas deben ser mayores a cero y no más de las " + lote.getPiezas() + " que hay en el lote");
        }
        LocalDate dia = request.getFecha() == null ? LocalDate.now() : request.getFecha();
        if (dia.isAfter(LocalDate.now()) || dia.isBefore(LocalDate.now().withDayOfYear(1))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La fecha de la baja puede ser de hoy o de días anteriores desde el 1 de enero");
        }
        // La hora de captura con el día elegido; quién y cuándo se capturó quedan en usuario y registrado_en.
        LocalDateTime fecha = dia.atTime(LocalTime.now());
        Usuario usuario = usuario(nombreUsuario);
        BajaFarmacia baja = guardarBaja(lote, request.getPiezas(), motivo, detalle, null, usuario);
        baja.setFecha(fecha);
        mover(lote, MovimientoFarmacia.BAJA, -request.getPiezas(), baja.getId(), usuario).setFecha(fecha);
        return aRespuesta(baja);
    }

    /**
     * Registra la baja. No descuenta piezas: quien la llama decide (lo dañado de una
     * devolución nunca regresó al inventario, así que no se descuenta).
     */
    /** Varias bajas en una sola transacción (si una no procede, no se guarda ninguna); un lote una sola vez. */
    @Transactional
    public List<BajaResponse> registrarBajas(List<RegistrarBajaRequest> bajas, String nombreUsuario) {
        if (bajas.stream().map(RegistrarBajaRequest::getLoteId).distinct().count() < bajas.size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Un mismo lote viene dos veces: junta sus piezas en un renglón");
        }
        return bajas.stream().map(b -> registrarBaja(b, nombreUsuario)).toList();
    }

    BajaFarmacia guardarBaja(LoteFarmacia lote, int piezas, String motivo, String detalle,
                             PartidaDevolucion partidaDevolucion, Usuario usuario) {
        BajaFarmacia baja = new BajaFarmacia();
        baja.setLote(lote);
        baja.setPiezas(piezas);
        baja.setMotivo(motivo);
        baja.setDetalle(detalle);
        baja.setPartidaDevolucion(partidaDevolucion);
        baja.setUsuario(usuario);
        return bajaRepository.save(baja);
    }

    static BajaResponse aRespuesta(BajaFarmacia baja) {
        LoteFarmacia lote = baja.getLote();
        return new BajaResponse(baja.getId(), lote.getMedicamento().getClave(), lote.getMedicamento().getNombreGenerico(),
                lote.getNumeroLote(), lote.getCaducidad(), baja.getPiezas(), baja.getMotivo(), baja.getDetalle(),
                baja.getFecha(), baja.getUsuario().getNombreCompleto(), baja.getPartidaDevolucion() != null, lote.getUbicacion(),
                baja.getRegistradoEn());
    }

    // ---------- comunes ----------

    Medicamento medicamento(String clave) {
        String limpia = texto(clave);
        if (limpia == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Falta la clave del medicamento");
        }
        return medicamentoRepository.findById(limpia)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "La clave " + limpia + " no está en el catálogo"));
    }

    Usuario usuario(String nombreUsuario) {
        return usuarioRepository.findByNombreUsuario(nombreUsuario)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Usuario no encontrado"));
    }

    static String texto(String valor) {
        return valor == null || valor.isBlank() ? null : valor.trim();
    }
}
