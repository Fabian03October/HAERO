package com.example.backend.farmacia.service;

import com.example.backend.farmacia.entity.QuirofanoCaja;
import com.example.backend.farmacia.entity.QuirofanoCajaContenido;
import com.example.backend.farmacia.entity.QuirofanoCajaEvento;
import com.example.backend.farmacia.entity.QuirofanoCajaPieza;
import com.example.backend.farmacia.entity.QuirofanoVale;
import com.example.backend.farmacia.entity.QuirofanoValePartida;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.DevueltoRequest;
import com.example.backend.farmacia.entity.BajaFarmacia;
import com.example.backend.farmacia.entity.QuirofanoValeUso;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import com.example.backend.almacen.entity.CodigoBarras;
import com.example.backend.almacen.entity.Medicamento;
import com.example.backend.usuarios.entity.Usuario;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.ArmarRequest;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.CajaDadaDeBaja;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.CajaResponse;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.CodigoResponse;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.ContenidoRequest;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.EntregarRequest;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.EventoCaja;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.ExtraRequest;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.ExtraResponse;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.ResolverExtraRequest;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.GuardarCajaRequest;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.LoteEnCaja;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.MedicoResponse;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.MotivoCajaRequest;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.GuiaReposicion;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.PartidaVale;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.PasoReponerRequest;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.PasoReposicion;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.ReponerRequest;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.SinExistencia;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.RecibirRequest;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.RenglonCaja;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.SacarRequest;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.UsoRequest;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.UsoResponse;
import com.example.backend.farmacia.dto.CajasQuirofanoDtos.ValeResponse;
import com.example.backend.farmacia.entity.ClaveReceta;
import com.example.backend.farmacia.entity.Entrega;
import com.example.backend.farmacia.entity.LoteFarmacia;
import com.example.backend.farmacia.entity.MovimientoFarmacia;
import com.example.backend.farmacia.entity.PartidaEntrega;
import com.example.backend.farmacia.entity.Receta;
import com.example.backend.farmacia.repository.EntregaRepository;
import com.example.backend.farmacia.repository.LoteFarmaciaRepository;
import com.example.backend.farmacia.repository.RecetaRepository;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Cajas de anestesia de quirófano (vales de medicamentos para quirófano).
 *
 *  - Cada caja tiene un código de barras y un listado fijo de claves y piezas. Cambiar el listado
 *    pide justificación y queda en el historial.
 *  - Reponer: la guía dice qué tomar de cada clave, de qué lote (el que caduca primero) y de qué
 *    estante; Farmacia lo mete físicamente y confirma todo junto (movimiento CAJA_QUIROFANO), sin
 *    escanear (las ampolletas y frascos sueltos no traen código). Red fría y vencidos no entran.
 *  - Entregar: abre el vale del turno (sala y médico anestesiólogo). Si le falta algo (por ejemplo, sin
 *    existencia en Farmacia) sale incompleta con su motivo, que queda en el historial.
 *  - Recibir: checklist de lo que regresó (por lote si la caja trae dos lotes de la clave); solo lo
 *    que no regresó se da de baja: lo utilizado por paciente (expediente) con su justificación. Cada paciente
 *    queda como una entrega normal de Farmacia ("QX-…"): entra al resumen del día, a la baja por
 *    volumen y a la trazabilidad. Lo que regresa se queda en la caja para la siguiente salida.
 */
@Service
public class ServicioCajasQuirofano {

    static final String MOVIMIENTO_CAJA = "CAJA_QUIROFANO";
    static final String PREFIJO_FOLIO = "QX-";
    static final Set<String> TURNOS = Set.of("MATUTINO", "VESPERTINO", "NOCTURNO", "FIN_DE_SEMANA");
    private static final int VALES_EN_RESPUESTA = 10;

    private final JdbcTemplate haero;
    private final EntityManager em;
    private final ServicioInventarioFarmacia inventario;
    private final LoteFarmaciaRepository loteFarmaciaRepository;
    private final RecetaRepository recetaRepository;
    private final EntregaRepository entregaRepository;

    public ServicioCajasQuirofano(JdbcTemplate haero, EntityManager em,
                                  ServicioInventarioFarmacia inventario,
                                  LoteFarmaciaRepository loteFarmaciaRepository,
                                  RecetaRepository recetaRepository,
                                  EntregaRepository entregaRepository) {
        this.haero = haero;
        this.em = em;
        this.inventario = inventario;
        this.loteFarmaciaRepository = loteFarmaciaRepository;
        this.recetaRepository = recetaRepository;
        this.entregaRepository = entregaRepository;
    }

    // ---------- Consulta ----------

    public List<CajaResponse> listar() {
        List<String> codigos = haero.queryForList("SELECT codigo FROM quirofano_caja WHERE activa = 1 ORDER BY servicio, nombre", String.class);
        return codigos.stream().map(this::detalle).toList();
    }

    public CajaResponse detalle(String codigo) {
        Caja caja = caja(codigo, false);
        Map<String, Contenido> contenido = contenido(caja.id);
        List<Pieza> piezas = piezas(caja.id);
        List<RenglonCaja> renglones = new ArrayList<>();
        int faltantes = 0;
        for (Contenido c : contenido.values()) {
            List<LoteEnCaja> lotes = piezas.stream().filter(p -> p.clave.equals(c.clave))
                    .map(p -> new LoteEnCaja(p.lote, p.caducidad, p.piezas)).toList();
            int tiene = lotes.stream().mapToInt(LoteEnCaja::piezas).sum();
            // Lo de red fría no se guarda en la caja: no cuenta como faltante.
            int falta = c.aparte ? 0 : Math.max(0, c.cantidad - tiene);
            faltantes += falta;
            renglones.add(new RenglonCaja(c.clave, c.mostrado(), c.cantidad, tiene, falta, lotes, c.aparte, c.descripcion, c.nombre));
        }
        List<ValeResponse> vales = vales(caja.id);
        ValeResponse abierto = vales.stream().filter(v -> v.recibidoEn() == null).findFirst().orElse(null);
        String estado = abierto != null ? "ENTREGADA" : faltantes == 0 ? "COMPLETA" : "INCOMPLETA";
        List<EventoCaja> historial = haero.query("""
                SELECT TOP 50 e.accion, e.detalle, e.fecha, u.nombre_completo FROM quirofano_caja_evento e
                JOIN usuario u ON u.id = e.usuario_id WHERE e.caja_id = ? ORDER BY e.fecha DESC, e.id DESC
                """, (rs, n) -> new EventoCaja(rs.getString(1), rs.getString(2), rs.getTimestamp(3).toLocalDateTime(), rs.getString(4)), caja.id);
        return new CajaResponse(caja.codigo, caja.nombre, caja.servicio, estado, faltantes, renglones, abierto, vales, historial);
    }

    /**
     * Lo que está dentro de las cajas por lote de Farmacia: sigue siendo de Farmacia, así que la
     * pantalla de existencias lo muestra aparte ("en cajas") y entra a los avisos de caducidad.
     */
    public List<PiezasEnCaja> enCajas() {
        Map<Long, PiezasEnCaja> porLote = new LinkedHashMap<>();
        haero.query("""
                SELECT f.id, f.medicamento_clave, m.nombre_generico, f.numero_lote, f.caducidad, c.codigo, c.nombre, p.piezas
                FROM quirofano_caja_pieza p
                JOIN quirofano_caja c ON c.id = p.caja_id
                JOIN farmacia_lote f ON f.id = p.farmacia_lote_id
                JOIN medicamento m ON m.clave = f.medicamento_clave
                WHERE p.piezas > 0 AND c.activa = 1
                ORDER BY f.caducidad, f.medicamento_clave, c.codigo
                """, rs -> {
            long id = rs.getLong(1);
            PiezasEnCaja actual = porLote.get(id);
            String caja = rs.getString(6) + " · " + rs.getString(7) + " (" + rs.getInt(8) + ")";
            if (actual == null) {
                porLote.put(id, new PiezasEnCaja(id, rs.getString(2), rs.getString(3), rs.getString(4), rs.getDate(5).toLocalDate(),
                        rs.getInt(8), new ArrayList<>(List.of(caja))));
            } else {
                actual.cajas().add(caja);
                porLote.put(id, new PiezasEnCaja(id, actual.clave(), actual.medicamento(), actual.lote(), actual.caducidad(),
                        actual.piezas() + rs.getInt(8), actual.cajas()));
            }
        });
        return new ArrayList<>(porLote.values());
    }

    public record PiezasEnCaja(Long loteId, String clave, String medicamento, String lote, LocalDate caducidad, int piezas,
                               List<String> cajas) {
    }

    /** El código de barras de un medicamento, para reconocerlo al armar la caja (HU42). */
    public CodigoResponse codigo(String codigo) {
        String limpio = ServicioInventarioFarmacia.texto(codigo);
        if (limpio == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Escanea el código del medicamento");
        }
        Medicamento medicamento = inventario.buscarCodigo(limpio).map(CodigoBarras::getMedicamento)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "El código " + limpio + " todavía no está registrado. Elige de qué medicamento es."));
        return new CodigoResponse(medicamento.getClave(), medicamento.getNombreGenerico());
    }

    /** La indicación médica (PDF) de un paciente del vale. */
    public Indicacion indicacion(Long valeId, String expediente) {
        return haero.query("""
                        SELECT documento_nombre, documento FROM quirofano_vale_indicacion WHERE vale_id = ? AND paciente_expediente = ?
                        """, (rs, n) -> new Indicacion(rs.getString(1), rs.getBytes(2)), valeId, expediente == null ? "" : expediente.trim())
                .stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Ese paciente no tiene indicación médica en el vale"));
    }

    /** Médicos de Intelisis guardados en SICOMED, anestesiólogos primero, para elegir quién recibe la caja. */
    public List<MedicoResponse> medicos(String nombre) {
        String texto = ServicioInventarioFarmacia.texto(nombre);
        if (texto == null || texto.length() < 2) {
            return List.of();
        }
        return haero.query("""
                SELECT TOP 15 usuario, nombre, especialidad, cedula FROM hosp_medico
                WHERE nombre LIKE ? OR usuario LIKE ?
                ORDER BY CASE WHEN especialidad LIKE '%ANESTE%' THEN 0 ELSE 1 END, nombre
                """, (rs, n) -> new MedicoResponse(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)),
                "%" + texto + "%", texto + "%");
    }

    /**
     * Lista para elegir quién recibe la caja: los anestesiólogos de Intelisis guardados en SICOMED y, después,
     * los médicos que ya recibieron cajas antes y no están en esa lista (escritos a mano o de otra especialidad).
     */
    public List<MedicoResponse> anestesiologos() {
        List<MedicoResponse> lista = new ArrayList<>(haero.query("""
                SELECT usuario, nombre, especialidad, cedula FROM hosp_medico
                WHERE especialidad LIKE '%ANESTE%' AND nombre IS NOT NULL
                ORDER BY nombre
                """, (rs, n) -> new MedicoResponse(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4))));
        Set<String> vistos = new HashSet<>();
        lista.forEach(m -> vistos.add(normalizarNombre(m.nombre())));
        haero.query("""
                SELECT v.medico, MAX(v.medico_usuario), MAX(h.especialidad), MAX(h.cedula), COUNT(*) FROM quirofano_vale v
                LEFT JOIN hosp_medico h ON h.usuario = v.medico_usuario
                WHERE v.medico IS NOT NULL GROUP BY v.medico ORDER BY COUNT(*) DESC, v.medico
                """, rs -> {
            String nombre = rs.getString(1);
            if (nombre != null && !nombre.isBlank() && vistos.add(normalizarNombre(nombre))) {
                lista.add(new MedicoResponse(rs.getString(2), nombre.trim(), rs.getString(3), rs.getString(4)));
            }
        });
        return lista;
    }

    /** Paciente al que ya se le aplicó algo de una caja en las últimas horas (para sugerirlo al recibir otra). */
    public record PacienteReciente(String expediente, String nombre, String sala, LocalDateTime fecha, String caja) {
    }

    /**
     * Pacientes operados hace poco: los que ya se registraron en otras cajas en las últimas 24 horas. Intelisis no
     * trae la programación de cirugías, así que esto es lo más cercano: primero los de la misma sala, luego los demás.
     */
    @Transactional(readOnly = true)
    public List<PacienteReciente> pacientesRecientes(String sala) {
        String s = sala == null ? "" : sala.trim();
        return haero.query("""
                SELECT TOP 15 u.paciente_expediente, MAX(u.paciente_nombre), MAX(v.sala), MAX(v.recibido_en), MAX(c.codigo)
                FROM quirofano_vale_uso u
                JOIN quirofano_vale v ON v.id = u.vale_id
                JOIN quirofano_caja c ON c.id = v.caja_id
                WHERE v.recibido_en >= DATEADD(HOUR, -24, SYSDATETIME()) AND u.paciente_expediente <> 'NO-IDENTIFICADO'
                GROUP BY u.paciente_expediente
                ORDER BY MAX(CASE WHEN UPPER(LTRIM(RTRIM(v.sala))) = UPPER(?) THEN 1 ELSE 0 END) DESC, MAX(v.recibido_en) DESC
                """, (rs, n) -> new PacienteReciente(rs.getString(1), rs.getString(2), rs.getString(3),
                rs.getTimestamp(4) == null ? null : rs.getTimestamp(4).toLocalDateTime(), rs.getString(5)), s);
    }

    /** Para no repetir a un médico por espacios dobles o mayúsculas. */
    private static String normalizarNombre(String nombre) {
        return nombre == null ? "" : nombre.trim().replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
    }

    public record Indicacion(String nombre, byte[] contenido) {
    }

    // ---------- Catálogo de cajas ----------

    @Transactional
    public CajaResponse crear(GuardarCajaRequest request, String nombreUsuario) {
        Usuario usuario = inventario.usuario(nombreUsuario);
        String nombre = obligatorio(request.nombre(), "Escribe el nombre de la caja");
        String servicio = obligatorio(request.servicio(), "Escribe el servicio o sala de la caja");
        List<Contenido> contenido = validarContenido(request.contenido());
        String codigo = ServicioInventarioFarmacia.texto(request.codigo());
        if (codigo != null) {
            codigo = codigo.toUpperCase(Locale.ROOT);
            if (codigo.length() > 20) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El código de la caja no puede pasar de 20 caracteres");
            }
            if (existeCodigo(codigo)) {
                boolean deBaja = !haero.queryForList("SELECT id FROM quirofano_caja WHERE codigo = ? AND activa = 0", Long.class, codigo).isEmpty();
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Ya hay una caja con el código " + codigo
                        + (deBaja ? " (dada de baja: reactívala en lugar de crear otra)" : ""));
            }
        }
        // Sin código propio se usa CAJA-001…; mientras se sabe el id lleva uno temporal.
        String temporal = codigo != null ? codigo : "T-" + UUID.randomUUID().toString().substring(0, 16);
        QuirofanoCaja nueva = new QuirofanoCaja();
        nueva.setCodigo(temporal);
        nueva.setNombre(nombre);
        nueva.setServicio(servicio);
        nueva.setActiva(true);
        nueva.setCreadaEn(LocalDateTime.now());
        nueva.setUsuario(usuario);
        guardar(nueva);
        Long id = nueva.getId();
        if (codigo == null) {
            codigo = String.format("CAJA-%03d", id);
            nueva.setCodigo(codigo);
            em.flush();
        }
        guardarContenido(id, contenido);
        evento(id, "ALTA", "Listado: " + resumen(contenido), usuario);
        return detalle(codigo);
    }

    @Transactional
    public CajaResponse cambiar(String codigo, GuardarCajaRequest request, String nombreUsuario) {
        Usuario usuario = inventario.usuario(nombreUsuario);
        Caja caja = caja(codigo, true);
        if (valeAbierto(caja.id) != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La caja está en quirófano; cámbiala cuando regrese");
        }
        String nombre = obligatorio(request.nombre(), "Escribe el nombre de la caja");
        String servicio = obligatorio(request.servicio(), "Escribe el servicio o sala de la caja");
        List<Contenido> nuevo = validarContenido(request.contenido());
        Map<String, Contenido> anterior = contenido(caja.id);
        boolean cambioListado = !resumen(new ArrayList<>(anterior.values())).equals(resumen(nuevo));
        String justificacion = ServicioInventarioFarmacia.texto(request.justificacion());
        if (cambioListado && justificacion == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Escribe la justificación del cambio del listado");
        }
        // Una clave que sale del listado no puede tener piezas dentro de la caja.
        Set<String> claves = new HashSet<>();
        nuevo.forEach(c -> claves.add(c.clave));
        for (Pieza pieza : piezas(caja.id)) {
            if (!claves.contains(pieza.clave)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La caja todavía trae " + pieza.piezas + " piezas de " + pieza.clave
                        + " (lote " + pieza.lote + "). Sácalas primero para quitarla del listado");
            }
        }
        // El identificador (código de barras) también se puede cambiar, ej. CAJA-003 → QX-SALA2. Los vales y entregas se
        // ligan por id, así que su historial sigue con la caja; hay que pegarle la etiqueta nueva.
        String codigoNuevo = ServicioInventarioFarmacia.texto(request.codigo());
        codigoNuevo = codigoNuevo == null ? caja.codigo : codigoNuevo.toUpperCase(Locale.ROOT);
        boolean cambioCodigo = !codigoNuevo.equals(caja.codigo);
        if (cambioCodigo) {
            if (codigoNuevo.length() > 20) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El código de la caja no puede pasar de 20 caracteres");
            }
            if (existeCodigo(codigoNuevo)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Ya hay una caja con el código " + codigoNuevo);
            }
        }
        QuirofanoCaja editada = em.find(QuirofanoCaja.class, caja.id);
        editada.setNombre(nombre);
        editada.setServicio(servicio);
        if (cambioCodigo) {
            editada.setCodigo(codigoNuevo);
            evento(caja.id, "CAMBIO_CODIGO", caja.codigo + " → " + codigoNuevo, usuario);
        }
        em.flush();
        if (cambioListado) {
            em.createQuery("DELETE FROM QuirofanoCajaContenido c WHERE c.cajaId = :caja").setParameter("caja", caja.id).executeUpdate();
            guardarContenido(caja.id, nuevo);
            evento(caja.id, "CAMBIO_LISTADO", justificacion + " · antes: " + resumen(new ArrayList<>(anterior.values()))
                    + " · ahora: " + resumen(nuevo), usuario);
        } else {
            if (!nombre.equals(caja.nombre) || !servicio.equals(caja.servicio)) {
                evento(caja.id, "CAMBIO_DATOS", nombre + " · " + servicio, usuario);
            }
            // Solo se reescribieron nombres: no cambia lo que lleva la caja, no pide justificación.
            List<String> renombrados = new ArrayList<>();
            for (Contenido c : nuevo) {
                Contenido antes = anterior.get(c.clave);
                if (antes != null && !Objects.equals(antes.descripcion, c.descripcion)) {
                    em.createQuery("UPDATE QuirofanoCajaContenido c SET c.descripcion = :descripcion WHERE c.cajaId = :caja AND c.medicamentoClave = :clave")
                            .setParameter("descripcion", c.descripcion).setParameter("caja", caja.id).setParameter("clave", c.clave).executeUpdate();
                    renombrados.add(c.clave + ": " + antes.mostrado() + " → " + c.mostrado());
                }
            }
            if (!renombrados.isEmpty()) {
                evento(caja.id, "CAMBIO_NOMBRES", String.join(" · ", renombrados), usuario);
            }
        }
        return detalle(codigoNuevo);
    }

    /**
     * Da de baja la caja (no se borra: su historial de vales, pacientes y entregas sigue siendo la
     * trazabilidad). No puede estar en quirófano; lo que trae regresa al estante de Farmacia por lote
     * y deja de aparecer para armar, entregar y recibir. Su código queda reservado.
     */
    @Transactional
    public void darDeBaja(String codigo, MotivoCajaRequest request, String nombreUsuario) {
        Usuario usuario = inventario.usuario(nombreUsuario);
        Caja caja = caja(codigo, true);
        if (valeAbierto(caja.id) != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La caja " + caja.codigo + " está en quirófano; dala de baja cuando regrese");
        }
        String motivo = motivo(request, "Escribe por qué se da de baja la caja");
        List<String> regresadas = new ArrayList<>();
        for (Pieza pieza : piezas(caja.id)) {
            LoteFarmacia lote = lote(pieza.loteId);
            sumarPieza(caja.id, lote.getId(), -pieza.piezas);
            inventario.mover(lote, MOVIMIENTO_CAJA, pieza.piezas, caja.id, usuario);
            regresadas.add(pieza.clave + " lote " + pieza.lote + " (" + pieza.piezas + ")");
        }
        em.find(QuirofanoCaja.class, caja.id).setActiva(false);
        evento(caja.id, "BAJA", motivo + (regresadas.isEmpty() ? " · estaba vacía"
                : " · regresó al estante: " + String.join(", ", regresadas)), usuario);
    }

    /** Vuelve a usar una caja dada de baja (por ejemplo, si fue por error). Regresa vacía: hay que armarla. */
    @Transactional
    public CajaResponse reactivar(String codigo, MotivoCajaRequest request, String nombreUsuario) {
        Usuario usuario = inventario.usuario(nombreUsuario);
        String limpio = obligatorio(codigo, "Indica el código de la caja").toUpperCase(Locale.ROOT);
        String motivo = motivo(request, "Escribe por qué se vuelve a usar la caja");
        // Candado de la caja: dos personas no la reactivan a la vez.
        QuirofanoCaja deBaja = em.createQuery("SELECT c FROM QuirofanoCaja c WHERE c.codigo = :codigo AND c.activa = false", QuirofanoCaja.class)
                .setParameter("codigo", limpio).setLockMode(LockModeType.PESSIMISTIC_WRITE).getResultList().stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No hay una caja dada de baja con el código " + limpio));
        deBaja.setActiva(true);
        evento(deBaja.getId(), "REACTIVADA", motivo, usuario);
        return detalle(limpio);
    }

    /** Cajas dadas de baja, con quién, cuándo y por qué (la baja más reciente de cada una). */
    public List<CajaDadaDeBaja> dadasDeBaja() {
        return haero.query("""
                SELECT c.codigo, c.nombre, c.servicio, e.fecha, u.nombre_completo, e.detalle
                FROM quirofano_caja c
                OUTER APPLY (SELECT TOP 1 x.fecha, x.detalle, x.usuario_id FROM quirofano_caja_evento x
                             WHERE x.caja_id = c.id AND x.accion = 'BAJA' ORDER BY x.fecha DESC, x.id DESC) e
                LEFT JOIN usuario u ON u.id = e.usuario_id
                WHERE c.activa = 0 ORDER BY e.fecha DESC, c.codigo
                """, (rs, n) -> new CajaDadaDeBaja(rs.getString(1), rs.getString(2), rs.getString(3), fecha(rs.getTimestamp(4)),
                rs.getString(5), rs.getString(6)));
    }

    private static String motivo(MotivoCajaRequest request, String mensaje) {
        String motivo = obligatorio(request == null ? null : request.motivo(), mensaje);
        if (motivo.length() > 500) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El motivo no puede pasar de 500 caracteres");
        }
        return motivo;
    }

    // ---------- Armar ----------

    @Transactional
    public CajaResponse armar(String codigo, ArmarRequest request, String nombreUsuario) {
        Usuario usuario = inventario.usuario(nombreUsuario);
        Caja caja = caja(codigo, true);
        if (valeAbierto(caja.id) != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La caja está en quirófano; se repone cuando regrese");
        }
        String clave = obligatorio(request.clave(), "Elige el medicamento del listado de la caja");
        Contenido renglon = contenido(caja.id).get(clave);
        if (renglon == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La clave " + clave + " no está en el listado de la caja " + caja.codigo);
        }
        if (renglon.aparte || esRedFria(clave)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, clave + " es de red fría: no se guarda en la caja, sale del refrigerador al entregarla");
        }
        int piezas = request.piezas() == null ? 0 : request.piezas();
        int tiene = piezas(caja.id).stream().filter(p -> p.clave.equals(clave)).mapToInt(p -> p.piezas).sum();
        int falta = renglon.cantidad - tiene;
        if (piezas <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Escribe las piezas que metes a la caja");
        }
        if (piezas > falta) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A la caja solo le faltan " + Math.max(0, falta) + " piezas de " + clave);
        }
        // El código escaneado se aprende para la próxima vez (si era nuevo).
        String codigoBarras = ServicioInventarioFarmacia.texto(request.codigo());
        if (codigoBarras != null) {
            inventario.aprenderCodigo(codigoBarras, inventario.medicamento(clave));
        }

        List<String> detalle = tomarDelEstante(caja.id, clave, ServicioInventarioFarmacia.texto(request.lote()), piezas, usuario);
        evento(caja.id, "ARMADO", String.join(", ", detalle), usuario);
        return detalle(caja.codigo);
    }

    /**
     * Guía para reponer la caja sin escanear (las ampolletas y frascos sueltos no traen código): qué tomar de
     * cada clave, de qué lote y de qué estante. Siempre el lote que caduca primero, que es el único que el
     * sistema acepta; si no alcanza, sigue con el siguiente.
     */
    public GuiaReposicion guiaReposicion(String codigo) {
        Caja caja = caja(codigo, false);
        if (valeAbierto(caja.id) != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La caja está en quirófano; se repone cuando regrese");
        }
        List<Pieza> enCaja = piezas(caja.id);
        LocalDate hoy = LocalDate.now();
        List<PasoReposicion> pasos = new ArrayList<>();
        List<SinExistencia> sinExistencia = new ArrayList<>();
        for (Contenido c : contenido(caja.id).values()) {
            if (c.aparte) {
                continue;
            }
            int falta = c.cantidad - enCaja.stream().filter(p -> p.clave.equals(c.clave)).mapToInt(p -> p.piezas).sum();
            if (falta <= 0) {
                continue;
            }
            // Mismo orden que ServicioEntregas.elegirLote: caducidad y, a igual fecha, el lote más antiguo.
            List<LoteFarmacia> vigentes = loteFarmaciaRepository.findByMedicamentoClave(c.clave).stream()
                    .filter(l -> l.getPiezas() > 0 && l.getCaducidad().isAfter(hoy))
                    .sorted(Comparator.comparing(LoteFarmacia::getCaducidad).thenComparing(LoteFarmacia::getId)).toList();
            for (LoteFarmacia lote : vigentes) {
                if (falta == 0) {
                    break;
                }
                int toma = Math.min(falta, lote.getPiezas());
                pasos.add(new PasoReposicion(c.clave, c.mostrado(), toma, lote.getNumeroLote(), lote.getCaducidad(), lote.getUbicacion()));
                falta -= toma;
            }
            if (falta > 0) {
                sinExistencia.add(new SinExistencia(c.clave, c.mostrado(), falta));
            }
        }
        return new GuiaReposicion(pasos, sinExistencia);
    }

    /**
     * Repone la caja con lo que dijo la guía, todo junto. Cada lote se vuelve a revisar: si mientras tanto salió
     * otro lote primero o ya no alcanza, no se registra nada y hay que volver a ver la guía.
     */
    @Transactional
    public CajaResponse reponer(String codigo, ReponerRequest request, String nombreUsuario) {
        Usuario usuario = inventario.usuario(nombreUsuario);
        Caja caja = caja(codigo, true);
        if (valeAbierto(caja.id) != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La caja está en quirófano; se repone cuando regrese");
        }
        List<PasoReponerRequest> pasos = request == null || request.pasos() == null ? List.of() : request.pasos();
        if (pasos.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No hay nada que reponer");
        }
        Map<String, Contenido> contenido = contenido(caja.id);
        Map<String, Integer> faltaPorClave = new LinkedHashMap<>();
        List<Pieza> enCaja = piezas(caja.id);
        contenido.values().forEach(c -> faltaPorClave.put(c.clave,
                c.cantidad - enCaja.stream().filter(p -> p.clave.equals(c.clave)).mapToInt(p -> p.piezas).sum()));
        List<String> detalle = new ArrayList<>();
        for (PasoReponerRequest paso : pasos) {
            String clave = obligatorio(paso.clave(), "Falta la clave de un medicamento de la guía");
            String numeroLote = obligatorio(paso.lote(), "Falta el lote de " + clave);
            Contenido renglon = contenido.get(clave);
            if (renglon == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La clave " + clave + " no está en el listado de la caja " + caja.codigo);
            }
            if (renglon.aparte || esRedFria(clave)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, clave + " es de red fría: no se guarda en la caja, sale del refrigerador al entregarla");
            }
            int piezas = paso.piezas() == null ? 0 : paso.piezas();
            int falta = faltaPorClave.getOrDefault(clave, 0);
            if (piezas <= 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Las piezas de " + clave + " deben ser mayores a cero");
            }
            if (piezas > falta) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "A la caja solo le faltan " + Math.max(0, falta) + " piezas de " + clave
                        + ". Vuelve a cargar la guía");
            }
            faltaPorClave.put(clave, falta - piezas);
            try {
                detalle.addAll(tomarDelEstante(caja.id, clave, numeroLote, piezas, usuario));
            } catch (ResponseStatusException cambio) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, cambio.getReason() + ". El inventario cambió: vuelve a cargar la guía");
            }
        }
        evento(caja.id, "ARMADO", String.join(", ", detalle), usuario);
        return detalle(caja.codigo);
    }

    /** Pasa piezas del estante de Farmacia a la caja: del lote elegido (si es el FEFO) o en orden FEFO. */
    private List<String> tomarDelEstante(Long cajaId, String clave, String numeroLote, int piezas, Usuario usuario) {
        List<LoteFarmacia> lotes = loteFarmaciaRepository.findByMedicamentoClave(clave);
        Map<Long, Integer> restante = new java.util.HashMap<>();
        lotes.forEach(l -> restante.put(l.getId(), l.getPiezas()));
        List<String> detalle = new ArrayList<>();
        int faltan = piezas;
        while (faltan > 0) {
            LoteFarmacia lote;
            if (numeroLote != null) {
                // Lote elegido (escaneado o de la lista): el que sale primero del estante, igual que en ventanilla.
                lote = ServicioEntregas.elegirLote(clave, numeroLote, lotes, restante);
            } else {
                try {
                    lote = ServicioEntregas.elegirLote(clave, null, lotes, restante);
                } catch (ResponseStatusException sinExistencia) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No hay existencia suficiente de " + clave
                            + " en Farmacia: faltan " + faltan + " piezas");
                }
            }
            int disponibles = restante.get(lote.getId());
            int tomadas = Math.min(faltan, disponibles);
            if (numeroLote != null && tomadas < faltan) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El lote " + lote.getNumeroLote() + " solo tiene "
                        + disponibles + " piezas en Farmacia");
            }
            restante.put(lote.getId(), disponibles - tomadas);
            inventario.mover(lote, MOVIMIENTO_CAJA, -tomadas, cajaId, usuario);
            sumarPieza(cajaId, lote.getId(), tomadas);
            detalle.add(clave + " lote " + lote.getNumeroLote() + " (" + tomadas + ")");
            faltan -= tomadas;
        }
        return detalle;
    }

    /** Regresa piezas de la caja al estante de Farmacia (por ejemplo, un lote por caducar o vencido). */
    @Transactional
    public CajaResponse sacar(String codigo, SacarRequest request, String nombreUsuario) {
        Usuario usuario = inventario.usuario(nombreUsuario);
        Caja caja = caja(codigo, true);
        if (valeAbierto(caja.id) != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La caja está en quirófano");
        }
        String clave = obligatorio(request.clave(), "Indica la clave que sacas de la caja");
        String numeroLote = obligatorio(request.lote(), "Indica el lote que sacas de la caja");
        String motivo = obligatorio(request.motivo(), "Escribe por qué sacas las piezas de la caja");
        Pieza pieza = piezas(caja.id).stream()
                .filter(p -> p.clave.equals(clave) && p.lote.equalsIgnoreCase(numeroLote)).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "La caja no trae el lote " + numeroLote + " de " + clave));
        int piezas = request.piezas() == null ? 0 : request.piezas();
        if (piezas <= 0 || piezas > pieza.piezas) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Las piezas deben ser mayores a cero y no más de las " + pieza.piezas + " que trae la caja");
        }
        LoteFarmacia lote = lote(pieza.loteId);
        sumarPieza(caja.id, lote.getId(), -piezas);
        inventario.mover(lote, MOVIMIENTO_CAJA, piezas, caja.id, usuario);
        evento(caja.id, "SACADO", clave + " lote " + lote.getNumeroLote() + " (" + piezas + ") al estante · " + motivo, usuario);
        return detalle(caja.codigo);
    }

    /**
     * Deshace la última vez que se regresaron piezas al estante: las mismas piezas del mismo lote vuelven a la caja
     * (sin la regla de "el que caduca primero", porque es el lote que ya traía). Solo si es lo último que se le hizo.
     */
    @Transactional
    public CajaResponse deshacerSacado(String codigo, SacarRequest request, String nombreUsuario) {
        Usuario usuario = inventario.usuario(nombreUsuario);
        Caja caja = caja(codigo, true);
        if (valeAbierto(caja.id) != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La caja está en quirófano");
        }
        String clave = obligatorio(request.clave(), "Indica la clave");
        String numeroLote = obligatorio(request.lote(), "Indica el lote");
        int piezas = request.piezas() == null ? 0 : request.piezas();
        List<Map<String, Object>> ultimo = haero.queryForList(
                "SELECT TOP 1 accion, detalle FROM quirofano_caja_evento WHERE caja_id = ? ORDER BY fecha DESC, id DESC", caja.id);
        String esperado = clave + " lote ";
        boolean coincide = !ultimo.isEmpty() && "SACADO".equals(ultimo.get(0).get("accion"))
                && String.valueOf(ultimo.get(0).get("detalle")).toUpperCase(Locale.ROOT)
                .startsWith((esperado + numeroLote + " (" + piezas + ")").toUpperCase(Locale.ROOT));
        if (!coincide) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Ya no se puede deshacer: a la caja se le hizo otro movimiento después");
        }
        LoteFarmacia lote = loteFarmaciaRepository.findByMedicamentoClave(clave).stream()
                .filter(l -> l.getNumeroLote().equalsIgnoreCase(numeroLote)).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "El lote " + numeroLote + " ya no está en Farmacia"));
        if (lote.getPiezas() < piezas) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Del lote " + numeroLote + " ya solo quedan " + lote.getPiezas()
                    + " piezas en el estante: se usaron mientras tanto");
        }
        inventario.mover(lote, MOVIMIENTO_CAJA, -piezas, caja.id, usuario);
        sumarPieza(caja.id, lote.getId(), piezas);
        evento(caja.id, "SACADO_DESHECHO", clave + " lote " + lote.getNumeroLote() + " (" + piezas + ") regresó a la caja", usuario);
        return detalle(caja.codigo);
    }

    // ---------- Medicamento temporal (fuera del listado) ----------

    /**
     * La anestesióloga pide algo que la caja no trae (ej. Sugammadex): sale del estante y se pega al vale abierto de
     * esa salida, no a la caja (nunca se repone en ella). Después se justifica con el paciente o regresa al estante.
     */
    @Transactional
    public ExtraResponse agregarExtra(String codigo, ExtraRequest request, String nombreUsuario) {
        Usuario usuario = inventario.usuario(nombreUsuario);
        Caja caja = caja(codigo, true);
        Long valeId = valeAbierto(caja.id);
        if (valeId == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La caja " + caja.codigo
                    + " no está en quirófano: el medicamento temporal se agrega a una caja ya entregada");
        }
        String clave = obligatorio(request == null ? null : request.clave(), "Elige el medicamento que se lleva");
        inventario.medicamento(clave);
        int piezas = request.piezas() == null ? 0 : request.piezas();
        if (piezas <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Las piezas deben ser mayores a cero");
        }
        String pedidoPor = ServicioInventarioFarmacia.texto(request.pedidoPor());
        if (pedidoPor != null && pedidoPor.length() > 200) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Quién lo pidió no puede pasar de 200 caracteres");
        }
        List<LoteFarmacia> lotes = loteFarmaciaRepository.findByMedicamentoClave(clave);
        LoteFarmacia lote = ServicioEntregas.elegirLote(clave, ServicioInventarioFarmacia.texto(request.lote()), lotes, new java.util.HashMap<>());
        if (lote.getPiezas() < piezas) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El lote " + lote.getNumeroLote() + " solo tiene "
                    + lote.getPiezas() + " piezas en Farmacia");
        }
        inventario.mover(lote, MOVIMIENTO_CAJA, -piezas, caja.id, usuario);
        haero.update("""
                INSERT INTO quirofano_vale_extra (vale_id, medicamento_clave, lote_id, piezas, pedido_por, agregado_en, agregado_por)
                VALUES (?, ?, ?, ?, ?, SYSDATETIME(), ?)
                """, valeId, clave, lote.getId(), piezas, pedidoPor, usuario.getId());
        Long id = haero.queryForObject("SELECT MAX(id) FROM quirofano_vale_extra WHERE vale_id = ?", Long.class, valeId);
        evento(caja.id, "EXTRA", clave + " lote " + lote.getNumeroLote() + " (" + piezas + ") temporal, fuera del listado"
                + (pedidoPor == null ? "" : " · pidió " + pedidoPor), usuario);
        return extra(id);
    }

    /**
     * Justifica el temporal (puede ser después de recibir la caja): lo usado se da de baja al paciente como una
     * entrega QX (entra a la baja del día) y lo que no se usó regresa al estante. Se resuelve todo de una vez.
     */
    @Transactional
    public ExtraResponse resolverExtra(Long id, ResolverExtraRequest request, String nombreUsuario) {
        Usuario usuario = inventario.usuario(nombreUsuario);
        ExtraResponse actual = extra(id);
        if (!actual.pendiente()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Este medicamento temporal ya se justificó");
        }
        int usadas = request == null || request.usadas() == null ? 0 : request.usadas();
        int devueltas = request == null || request.devueltas() == null ? 0 : request.devueltas();
        if (usadas < 0 || devueltas < 0 || usadas + devueltas != actual.piezas()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Se llevaron " + actual.piezas()
                    + " piezas: lo usado más lo que regresó tiene que sumar " + actual.piezas());
        }
        String expediente = null;
        String nombre = null;
        String justificacion = null;
        if (usadas > 0) {
            expediente = obligatorio(request.expediente(), "Elige al paciente al que se le aplicó");
            nombre = obligatorio(request.nombre(), "Falta el nombre del paciente");
            justificacion = obligatorio(request.justificacion(), "Escribe la justificación (ej. la receta que hizo el médico)");
            if (expediente.length() > 30 || nombre.length() > 250 || justificacion.length() > 500) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El expediente, el nombre o la justificación es demasiado largo");
            }
        }
        Long loteId = haero.queryForObject("SELECT lote_id FROM quirofano_vale_extra WHERE id = ?", Long.class, id);
        Long cajaId = haero.queryForObject("SELECT v.caja_id FROM quirofano_vale_extra e JOIN quirofano_vale v ON v.id = e.vale_id WHERE e.id = ?",
                Long.class, id);
        LoteFarmacia lote = lote(loteId);
        Long entregaId = null;
        if (usadas > 0) {
            Receta receta = new Receta();
            receta.setFolio(PREFIJO_FOLIO + "V" + actual.valeId() + "-E" + id);
            receta.setPacienteNombre(nombre);
            receta.setPacienteExpediente(expediente);
            receta.setEstado(Receta.SURTIDA);
            receta.setUsuario(usuario);
            Entrega entrega = new Entrega();
            entrega.setReceta(receta);
            entrega.setUsuario(usuario);
            ClaveReceta claveReceta = new ClaveReceta();
            claveReceta.setReceta(receta);
            claveReceta.setMedicamento(inventario.medicamento(actual.clave()));
            claveReceta.setPiezasIndicadas(usadas);
            claveReceta.setPiezasEntregadas(usadas);
            receta.getClaves().add(claveReceta);
            PartidaEntrega partida = new PartidaEntrega();
            partida.setEntrega(entrega);
            partida.setClaveReceta(claveReceta);
            partida.setLote(lote);
            partida.setPiezas(usadas);
            entrega.getPartidas().add(partida);
            recetaRepository.save(receta);
            entregaRepository.saveAndFlush(entrega);
            // Igual que lo de la caja: regresa un momento al lote y se entrega al paciente (la bitácora cuadra).
            inventario.mover(lote, MOVIMIENTO_CAJA, usadas, cajaId, usuario);
            inventario.mover(lote, MovimientoFarmacia.ENTREGA, -usadas, partida.getId(), usuario);
            entregaId = entrega.getId();
        }
        if (devueltas > 0) {
            inventario.mover(lote, MOVIMIENTO_CAJA, devueltas, cajaId, usuario);
        }
        haero.update("""
                UPDATE quirofano_vale_extra SET piezas_usadas = ?, piezas_devueltas = ?, paciente_expediente = ?, paciente_nombre = ?,
                       justificacion = ?, entrega_id = ?, resuelto_en = SYSDATETIME(), resuelto_por = ?
                WHERE id = ?
                """, usadas, devueltas, expediente, nombre, justificacion, entregaId, usuario.getId(), id);
        evento(cajaId, "EXTRA_JUSTIFICADO", actual.clave() + " lote " + actual.lote() + ": "
                + (usadas > 0 ? usadas + " a " + nombre + " (exp. " + expediente + ")" : "")
                + (usadas > 0 && devueltas > 0 ? " · " : "") + (devueltas > 0 ? devueltas + " regresaron al estante" : ""), usuario);
        return extra(id);
    }

    /** Temporales pendientes de justificar (de cualquier caja) y los justificados en las últimas 24 h. */
    @Transactional(readOnly = true)
    public List<ExtraResponse> extras() {
        return haero.query(SQL_EXTRA + """
                WHERE e.resuelto_en IS NULL OR e.resuelto_en >= DATEADD(HOUR, -24, SYSDATETIME())
                ORDER BY CASE WHEN e.resuelto_en IS NULL THEN 0 ELSE 1 END, e.agregado_en DESC
                """, this::filaExtra);
    }

    private ExtraResponse extra(Long id) {
        return haero.query(SQL_EXTRA + " WHERE e.id = ?", this::filaExtra, id).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No existe ese medicamento temporal"));
    }

    private static final String SQL_EXTRA = """
            SELECT e.id, e.vale_id, c.codigo, v.sala, v.medico, CASE WHEN v.recibido_en IS NULL THEN 1 ELSE 0 END AS abierto,
                   e.medicamento_clave, m.nombre_generico, l.numero_lote, l.caducidad, e.piezas, e.pedido_por, e.agregado_en,
                   ua.nombre_completo, e.piezas_usadas, e.piezas_devueltas, e.paciente_expediente, e.paciente_nombre,
                   e.justificacion, e.entrega_id, e.resuelto_en, ur.nombre_completo
            FROM quirofano_vale_extra e
            JOIN quirofano_vale v ON v.id = e.vale_id
            JOIN quirofano_caja c ON c.id = v.caja_id
            JOIN medicamento m ON m.clave = e.medicamento_clave
            JOIN farmacia_lote l ON l.id = e.lote_id
            JOIN usuario ua ON ua.id = e.agregado_por
            LEFT JOIN usuario ur ON ur.id = e.resuelto_por
            """;

    private ExtraResponse filaExtra(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        long entregaId = rs.getLong(20);
        boolean sinEntrega = rs.wasNull();
        Timestamp resuelto = rs.getTimestamp(21);
        return new ExtraResponse(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getInt(6) == 1,
                rs.getString(7), rs.getString(8), rs.getString(9), rs.getDate(10) == null ? null : rs.getDate(10).toLocalDate(),
                rs.getInt(11), rs.getString(12), rs.getTimestamp(13).toLocalDateTime(), rs.getString(14),
                rs.getInt(15), rs.getInt(16), resuelto == null, rs.getString(17), rs.getString(18), rs.getString(19),
                sinEntrega ? null : Entrega.folio(entregaId), resuelto == null ? null : resuelto.toLocalDateTime(), rs.getString(22));
    }

    // ---------- Entregar ----------

    @Transactional
    public CajaResponse entregar(String codigo, EntregarRequest request, String nombreUsuario) {
        Usuario usuario = inventario.usuario(nombreUsuario);
        Caja caja = caja(codigo, true);
        if (valeAbierto(caja.id) != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La caja " + caja.codigo + " ya está en quirófano");
        }
        String turno = request.turno() == null ? null : request.turno().trim().toUpperCase(Locale.ROOT);
        if (!TURNOS.contains(turno)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Elige el turno: matutino, vespertino, nocturno o fin de semana y festivos");
        }
        String sala = obligatorio(request.sala(), "Escribe la sala o quirófano");
        String medico = obligatorio(request.medico(), "Escribe el médico anestesiólogo que recibe la caja");
        CajaResponse actual = detalle(caja.codigo);
        // Puede salir incompleta (por ejemplo, un medicamento sin existencia en Farmacia), pero con su motivo: lo que
        // falta queda en el historial y la columna "Surtido" del vale dice lo que de verdad salió.
        List<String> incompleta = new ArrayList<>();
        Map<String, Integer> redFriaQueSale = new LinkedHashMap<>();
        for (RenglonCaja renglon : actual.renglones()) {
            if (renglon.aparte()) {
                int sale = Math.min(renglon.cantidad(), disponibleEnFarmacia(renglon.clave()));
                redFriaQueSale.put(renglon.clave(), sale);
                if (sale < renglon.cantidad()) {
                    incompleta.add(renglon.clave() + " (faltan " + (renglon.cantidad() - sale) + ", red fría)");
                }
            } else if (renglon.falta() > 0) {
                incompleta.add(renglon.clave() + " (faltan " + renglon.falta() + ")");
            }
        }
        int piezasQueSalen = actual.renglones().stream().filter(r -> !r.aparte()).mapToInt(RenglonCaja::tiene).sum()
                + redFriaQueSale.values().stream().mapToInt(Integer::intValue).sum();
        if (piezasQueSalen == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La caja está vacía: repónla antes de entregarla");
        }
        String motivoIncompleta = ServicioInventarioFarmacia.texto(request.motivoIncompleta());
        if (!incompleta.isEmpty() && motivoIncompleta == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La caja sale incompleta (" + String.join(", ", incompleta)
                    + "): escribe el motivo, por ejemplo \"sin existencia en Farmacia\"");
        }
        if (motivoIncompleta != null && motivoIncompleta.length() > 300) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El motivo no puede pasar de 300 caracteres");
        }
        LocalDate hoy = LocalDate.now();
        for (Pieza pieza : piezas(caja.id)) {
            if (!pieza.caducidad.isAfter(hoy)) { // caduca hoy = ya no sale
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El lote " + pieza.lote + " de " + pieza.clave + " venció el "
                        + pieza.caducidad + ": sácalo de la caja y repón con otro");
            }
        }
        // El médico, de la lista de Intelisis si se eligió de ahí.
        String medicoUsuario = ServicioInventarioFarmacia.texto(request.medicoUsuario());
        if (medicoUsuario != null) {
            List<String> nombre = haero.queryForList("SELECT nombre FROM hosp_medico WHERE usuario = ?", String.class, medicoUsuario);
            if (nombre.isEmpty()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ese médico no está en la lista; escribe su nombre");
            }
            medico = nombre.get(0) != null ? nombre.get(0).trim() : medico;
        }
        // Lo de red fría sale ahora del refrigerador (estante de Farmacia) con la caja: lo que haya.
        List<String> deRedFria = new ArrayList<>();
        for (Map.Entry<String, Integer> redFria : redFriaQueSale.entrySet()) {
            if (redFria.getValue() > 0) {
                deRedFria.addAll(tomarDelEstante(caja.id, redFria.getKey(), null, redFria.getValue(), usuario));
            }
        }
        QuirofanoVale vale = new QuirofanoVale();
        vale.setCaja(em.getReference(QuirofanoCaja.class, caja.id));
        vale.setTurno(turno);
        vale.setSala(sala);
        vale.setMedico(medico);
        vale.setMedicoUsuario(medicoUsuario);
        vale.setEntregadoEn(LocalDateTime.now());
        vale.setEntregadoPor(usuario);
        guardar(vale);
        // Columna "Surtido" del vale: lo que sale ahora en la caja (con lo de red fría).
        int orden = 0;
        for (RenglonCaja renglon : actual.renglones()) {
            QuirofanoValePartida partida = new QuirofanoValePartida();
            partida.setValeId(vale.getId());
            partida.setMedicamentoClave(renglon.clave());
            partida.setSurtido(renglon.aparte() ? redFriaQueSale.getOrDefault(renglon.clave(), 0) : renglon.tiene());
            partida.setOrden(orden++);
            em.persist(partida);
        }
        em.flush();
        evento(caja.id, "ENTREGA", "A " + medico + " · " + sala + " · turno " + turno.toLowerCase(Locale.ROOT).replace('_', ' ')
                + (deRedFria.isEmpty() ? "" : " · red fría aparte: " + String.join(", ", deRedFria))
                + (incompleta.isEmpty() ? "" : " · SALIÓ INCOMPLETA: " + String.join(", ", incompleta) + " (" + motivoIncompleta + ")"), usuario);
        return detalle(caja.codigo);
    }

    /** Piezas vigentes (sin vencer) de la clave en el estante de Farmacia. */
    private int disponibleEnFarmacia(String clave) {
        LocalDate hoy = LocalDate.now();
        return loteFarmaciaRepository.findByMedicamentoClave(clave).stream()
                .filter(l -> l.getPiezas() > 0 && l.getCaducidad().isAfter(hoy)).mapToInt(LoteFarmacia::getPiezas).sum();
    }

    // ---------- Recibir ----------

    /**
     * Lo que se dio de baja con un vale (lo utilizado al recibir la caja y los medicamentos extra), agrupado por
     * paciente: una lista de entregas por paciente, para imprimir una hoja de baja de cada uno.
     */
    @Transactional(readOnly = true)
    public List<List<Long>> entregasDelValePorPaciente(long valeId) {
        Map<String, List<Long>> porPaciente = new LinkedHashMap<>();
        for (Entrega e : entregaRepository.findByRecetaFolioStartingWithOrderByFechaAsc(PREFIJO_FOLIO + "V" + valeId + "-")) {
            Receta r = e.getReceta();
            String paciente = r.getPacienteExpediente() != null ? r.getPacienteExpediente().toUpperCase(Locale.ROOT) : r.getPacienteNombre();
            porPaciente.computeIfAbsent(paciente, k -> new ArrayList<>()).add(e.getId());
        }
        return new ArrayList<>(porPaciente.values());
    }

    @Transactional
    public CajaResponse recibir(String codigo, RecibirRequest request, String nombreUsuario) {
        Usuario usuario = inventario.usuario(nombreUsuario);
        Caja caja = caja(codigo, true);
        Long valeId = valeAbierto(caja.id);
        if (valeId == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La caja " + caja.codigo + " no está en quirófano");
        }
        List<UsoRequest> usos = request == null || request.usos() == null ? List.of() : request.usos();
        Map<String, Contenido> contenido = contenido(caja.id);
        List<Pieza> piezas = piezas(caja.id);

        // Validación: cada uso con paciente, clave del listado y piezas que sí traía la caja.
        Map<String, Integer> usadasPorClave = new LinkedHashMap<>();
        Map<String, Paciente> pacientes = new LinkedHashMap<>();
        for (UsoRequest uso : usos) {
            String expediente = obligatorio(uso.expediente(), "Cada medicamento utilizado necesita el expediente del paciente");
            String nombre = obligatorio(uso.nombre(), "Falta el nombre del paciente del expediente " + expediente);
            String clave = obligatorio(uso.clave(), "Falta la clave de un medicamento utilizado");
            if (!contenido.containsKey(clave)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La clave " + clave + " no está en la caja");
            }
            if (uso.piezas() == null || uso.piezas() <= 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Las piezas utilizadas de " + clave + " deben ser mayores a cero");
            }
            if (expediente.length() > 30 || nombre.length() > 250) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El expediente o el nombre del paciente es demasiado largo");
            }
            usadasPorClave.merge(clave, uso.piezas(), Integer::sum);
            Paciente paciente = pacientes.computeIfAbsent(expediente.toUpperCase(Locale.ROOT), k -> new Paciente(expediente, nombre));
            paciente.piezas.merge(clave, uso.piezas(), Integer::sum);
        }
        for (Map.Entry<String, Integer> usadas : usadasPorClave.entrySet()) {
            int tiene = piezas.stream().filter(p -> p.clave.equals(usadas.getKey())).mapToInt(p -> p.piezas).sum();
            if (usadas.getValue() > tiene) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Se registran " + usadas.getValue() + " piezas utilizadas de "
                        + usadas.getKey() + " y la caja salió con " + tiene);
            }
        }

        // Checklist: lo que NO regresó de cada lote. De ahí sale lo utilizado por paciente y, lo que sobre, es
        // extravío. Sin checklist (petición vieja) todo lo de la caja puede ir a pacientes y nada es extravío.
        boolean conChecklist = request != null && request.devueltos() != null;
        Map<Long, Integer> noRegreso = conChecklist ? noRegresoPorLote(request.devueltos(), contenido, piezas) : new LinkedHashMap<>();
        if (!conChecklist) {
            piezas.forEach(p -> noRegreso.put(p.loteId, p.piezas));
        }
        Map<String, Integer> noRegresoPorClave = new LinkedHashMap<>();
        piezas.forEach(p -> noRegresoPorClave.merge(p.clave, noRegreso.getOrDefault(p.loteId, 0), Integer::sum));
        String motivoFaltante = conChecklist ? ServicioInventarioFarmacia.texto(request.motivoFaltante()) : null;
        for (Contenido c : contenido.values()) {
            int noRegresaron = noRegresoPorClave.getOrDefault(c.clave, 0);
            int usadas = usadasPorClave.getOrDefault(c.clave, 0);
            if (conChecklist && usadas > noRegresaron) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "De " + c.clave + " no regresaron " + noRegresaron
                        + " piezas y se registran " + usadas + " utilizadas: revisa el checklist");
            }
            if (conChecklist && noRegresaron > usadas && motivoFaltante == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No regresaron " + (noRegresaron - usadas) + " piezas de " + c.clave
                        + ": escribe qué pasó (o regístralas como utilizadas con su paciente)");
            }
        }
        if (motivoFaltante != null && motivoFaltante.length() > 300) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El motivo de lo que faltó no puede pasar de 300 caracteres");
        }
        String justificacion = ServicioInventarioFarmacia.texto(request == null ? null : request.justificacion());
        if (!usos.isEmpty()) {
            if (justificacion == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Escribe la justificación de lo utilizado");
            }
            if (justificacion.length() > 500) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La justificación no puede pasar de 500 caracteres");
            }
        }

        // Cada paciente es una entrega de Farmacia; las piezas salen de los lotes de la caja (FEFO).
        int n = 0;
        for (Paciente paciente : pacientes.values()) {
            n++;
            Receta receta = new Receta();
            receta.setFolio(PREFIJO_FOLIO + "V" + valeId + "-" + n);
            receta.setPacienteNombre(paciente.nombre);
            receta.setPacienteExpediente(paciente.expediente);
            receta.setEstado(Receta.SURTIDA);
            receta.setUsuario(usuario);
            Entrega entrega = new Entrega();
            entrega.setReceta(receta);
            entrega.setUsuario(usuario);
            for (Map.Entry<String, Integer> usada : paciente.piezas.entrySet()) {
                ClaveReceta claveReceta = new ClaveReceta();
                claveReceta.setReceta(receta);
                claveReceta.setMedicamento(inventario.medicamento(usada.getKey()));
                claveReceta.setPiezasIndicadas(usada.getValue());
                claveReceta.setPiezasEntregadas(usada.getValue());
                receta.getClaves().add(claveReceta);
                // Sale de los lotes que no regresaron (el checklist dice cuáles), el que caduca primero antes.
                int faltan = usada.getValue();
                for (Pieza pieza : porCaducidad(piezas, usada.getKey())) {
                    int disponibles = noRegreso.getOrDefault(pieza.loteId, 0);
                    if (faltan == 0) {
                        break;
                    }
                    if (disponibles == 0) {
                        continue;
                    }
                    int tomadas = Math.min(faltan, disponibles);
                    noRegreso.put(pieza.loteId, disponibles - tomadas);
                    faltan -= tomadas;
                    PartidaEntrega partida = new PartidaEntrega();
                    partida.setEntrega(entrega);
                    partida.setClaveReceta(claveReceta);
                    partida.setLote(lote(pieza.loteId));
                    partida.setPiezas(tomadas);
                    entrega.getPartidas().add(partida);
                }
            }
            recetaRepository.save(receta);
            entregaRepository.saveAndFlush(entrega);
            for (PartidaEntrega partida : entrega.getPartidas()) {
                // Sale de la caja (regresa un momento al lote) y se entrega al paciente: así la
                // bitácora del lote cuadra y la entrega es igual a las de ventanilla.
                inventario.mover(partida.getLote(), MOVIMIENTO_CAJA, partida.getPiezas(), caja.id, usuario);
                inventario.mover(partida.getLote(), MovimientoFarmacia.ENTREGA, -partida.getPiezas(), partida.getId(), usuario);
                sumarPieza(caja.id, partida.getLote().getId(), -partida.getPiezas());
            }
            for (Map.Entry<String, Integer> usada : paciente.piezas.entrySet()) {
                QuirofanoValeUso uso = new QuirofanoValeUso();
                uso.setVale(em.getReference(QuirofanoVale.class, valeId));
                uso.setPacienteExpediente(paciente.expediente);
                uso.setPacienteNombre(paciente.nombre);
                uso.setMedicamento(em.getReference(Medicamento.class, usada.getKey()));
                uso.setPiezas(usada.getValue());
                uso.setEntrega(entrega);
                guardar(uso);
            }
        }


        // Checklist: lo que regresó de cada medicamento. Lo que debía regresar y no regresó (sin reportarse como
        // utilizado) sale de la caja como extravío, con su motivo, quién y cuándo; la caja queda para reponer.
        List<String> faltaron = new ArrayList<>();
        if (conChecklist) {
            for (Contenido c : contenido.values()) {
                int salio = piezas.stream().filter(p -> p.clave.equals(c.clave)).mapToInt(p -> p.piezas).sum();
                int falta = 0;
                for (Pieza pieza : porCaducidad(piezas, c.clave)) {
                    int sacar = noRegreso.getOrDefault(pieza.loteId, 0);
                    if (sacar == 0) {
                        continue;
                    }
                    falta += sacar;
                    noRegreso.put(pieza.loteId, 0);
                    LoteFarmacia lote = lote(pieza.loteId);
                    sumarPieza(caja.id, lote.getId(), -sacar);
                    // Sale de la caja (regresa un momento al lote) y se da de baja por extravío: la bitácora cuadra.
                    inventario.mover(lote, MOVIMIENTO_CAJA, sacar, caja.id, usuario);
                    BajaFarmacia baja = inventario.guardarBaja(lote, sacar, BajaFarmacia.EXTRAVIO,
                            "No regresó en la caja " + caja.codigo + " (vale " + valeId + "): " + motivoFaltante, null, usuario);
                    inventario.mover(lote, MovimientoFarmacia.BAJA, -sacar, baja.getId(), usuario);
                }
                if (falta > 0) {
                    faltaron.add(c.clave + " (" + falta + ")");
                }
                QuirofanoValePartida partida = em.find(QuirofanoValePartida.class, new QuirofanoValePartida.Llave(valeId, c.clave));
                if (partida != null) {
                    partida.setDevuelto(salio - noRegresoPorClave.getOrDefault(c.clave, 0));
                    partida.setFaltante(falta);
                    partida.setMotivoFaltante(falta > 0 ? motivoFaltante : null);
                }
            }
            em.flush();
        }

        // Lo de red fría que no se usó regresa al refrigerador (estante de Farmacia): no se queda en la caja.
        List<String> regresaron = new ArrayList<>();
        for (Contenido c : contenido.values()) {
            if (!c.aparte) {
                continue;
            }
            for (Pieza pieza : piezas(caja.id).stream().filter(p -> p.clave.equals(c.clave)).toList()) {
                LoteFarmacia lote = lote(pieza.loteId);
                sumarPieza(caja.id, lote.getId(), -pieza.piezas);
                inventario.mover(lote, MOVIMIENTO_CAJA, pieza.piezas, caja.id, usuario);
                regresaron.add(c.clave + " lote " + lote.getNumeroLote() + " (" + pieza.piezas + ")");
            }
        }

        // JPQL directo: no se carga el vale (podría traer un PDF) solo para marcarlo recibido.
        em.createQuery("UPDATE QuirofanoVale v SET v.recibidoEn = :en, v.recibidoPor = :por, v.justificacion = :justificacion WHERE v.id = :id")
                .setParameter("en", LocalDateTime.now()).setParameter("por", usuario).setParameter("justificacion", justificacion)
                .setParameter("id", valeId).executeUpdate();
        int total = usadasPorClave.values().stream().mapToInt(Integer::intValue).sum();
        evento(caja.id, "DEVOLUCION", (total == 0 ? (faltaron.isEmpty() ? "Regresó completa" : "Regresó sin utilizado")
                : "Utilizado: " + total + " piezas en " + pacientes.size() + " paciente(s) · " + justificacion)
                + (regresaron.isEmpty() ? "" : " · red fría al refrigerador: " + String.join(", ", regresaron))
                + (faltaron.isEmpty() ? "" : " · NO REGRESÓ: " + String.join(", ", faltaron) + " (" + ServicioInventarioFarmacia.texto(request.motivoFaltante()) + ")"), usuario);
        return detalle(caja.codigo);
    }

    // ---------- comunes ----------

    private record Caja(Long id, String codigo, String nombre, String servicio) {
    }

    /** nombre = el del catálogo; descripcion = el que escribió Farmacia (o null). Visible al paquete para su prueba. */
    record Contenido(String clave, String nombre, int cantidad, boolean aparte, String descripcion) {
        String mostrado() {
            return descripcion != null ? descripcion : nombre;
        }
    }

    static final class Pieza {
        private final long loteId;
        private final String clave;
        private final String lote;
        private final LocalDate caducidad;
        private int piezas;

        Pieza(long loteId, String clave, String lote, LocalDate caducidad, int piezas) {
            this.loteId = loteId;
            this.clave = clave;
            this.lote = lote;
            this.caducidad = caducidad;
            this.piezas = piezas;
        }
    }

    private static final class Paciente {
        private final String expediente;
        private final String nombre;
        private final Map<String, Integer> piezas = new LinkedHashMap<>();

        private Paciente(String expediente, String nombre) {
            this.expediente = expediente;
            this.nombre = nombre;
        }
    }

    /** La caja por su código. "bloquear" la aparta para que dos personas no la muevan a la vez. */
    private Caja caja(String codigo, boolean bloquear) {
        String limpio = ServicioInventarioFarmacia.texto(codigo);
        if (limpio == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Escanea el código de la caja");
        }
        String sql = "SELECT id, codigo, nombre, servicio FROM quirofano_caja " + (bloquear ? "WITH (UPDLOCK, ROWLOCK) " : "")
                + "WHERE codigo = ? AND activa = 1";
        return haero.query(sql, (rs, n) -> new Caja(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)),
                        limpio.toUpperCase(Locale.ROOT))
                .stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No hay una caja con el código " + limpio));
    }

    private boolean existeCodigo(String codigo) {
        Integer total = haero.queryForObject("SELECT COUNT(*) FROM quirofano_caja WHERE codigo = ?", Integer.class, codigo);
        return total != null && total > 0;
    }

    private Map<String, Contenido> contenido(Long cajaId) {
        Map<String, Contenido> contenido = new LinkedHashMap<>();
        haero.query("""
                SELECT c.medicamento_clave, m.nombre_generico, c.cantidad, c.aparte, c.descripcion FROM quirofano_caja_contenido c
                JOIN medicamento m ON m.clave = c.medicamento_clave WHERE c.caja_id = ? ORDER BY c.orden
                """, rs -> {
            contenido.put(rs.getString(1), new Contenido(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getBoolean(4), rs.getString(5)));
        }, cajaId);
        return contenido;
    }

    private List<Pieza> piezas(Long cajaId) {
        return haero.query("""
                SELECT p.farmacia_lote_id, f.medicamento_clave, f.numero_lote, f.caducidad, p.piezas
                FROM quirofano_caja_pieza p JOIN farmacia_lote f ON f.id = p.farmacia_lote_id
                WHERE p.caja_id = ? AND p.piezas > 0 ORDER BY f.medicamento_clave, f.caducidad, f.id
                """, (rs, n) -> new Pieza(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getDate(4).toLocalDate(), rs.getInt(5)), cajaId);
    }

    /** Los lotes de una clave en la caja, el que caduca primero antes. */
    private static List<Pieza> porCaducidad(List<Pieza> piezas, String clave) {
        return piezas.stream().filter(p -> p.clave.equals(clave) && p.piezas > 0)
                .sorted(Comparator.comparing((Pieza p) -> p.caducidad).thenComparing(p -> p.loteId)).toList();
    }

    /**
     * Del checklist, lo que NO regresó de cada lote (lote → piezas). Cada clave se revisa por lote (si la caja
     * trae dos lotes de la clave, se dice cuál regresó) o completa: entonces lo que regresó se queda en los
     * lotes que caducan después y lo que no regresó sale de los que caducan primero.
     */
    static Map<Long, Integer> noRegresoPorLote(List<DevueltoRequest> devueltos, Map<String, Contenido> contenido, List<Pieza> piezas) {
        Map<String, Integer> porClave = new LinkedHashMap<>();
        Map<Long, Integer> porLote = new LinkedHashMap<>();
        Set<String> clavesPorLote = new HashSet<>();
        for (DevueltoRequest d : devueltos) {
            String clave = obligatorio(d.clave(), "Falta la clave de un medicamento del checklist");
            if (!contenido.containsKey(clave)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La clave " + clave + " no está en la caja");
            }
            if (d.piezas() == null || d.piezas() < 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indica cuántas piezas regresaron de " + clave + " (0 si ninguna)");
            }
            String numeroLote = ServicioInventarioFarmacia.texto(d.lote());
            if (numeroLote == null) {
                if (porClave.put(clave, d.piezas()) != null) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, clave + " viene dos veces en el checklist");
                }
                continue;
            }
            Pieza pieza = piezas.stream().filter(p -> p.clave.equals(clave) && p.lote.equalsIgnoreCase(numeroLote)).findFirst()
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "La caja no salió con el lote " + numeroLote + " de " + clave));
            if (d.piezas() > pieza.piezas) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Del lote " + pieza.lote + " de " + clave + " regresan " + d.piezas()
                        + " piezas y salieron " + pieza.piezas);
            }
            if (porLote.put(pieza.loteId, d.piezas()) != null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El lote " + pieza.lote + " de " + clave + " viene dos veces en el checklist");
            }
            clavesPorLote.add(clave);
        }
        Map<Long, Integer> noRegreso = new LinkedHashMap<>();
        for (Contenido c : contenido.values()) {
            List<Pieza> lotes = porCaducidad(piezas, c.clave);
            int salio = lotes.stream().mapToInt(p -> p.piezas).sum();
            if (clavesPorLote.contains(c.clave)) {
                if (porClave.containsKey(c.clave)) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Revisa " + c.clave + " por lote o completa, no de las dos formas");
                }
                for (Pieza p : lotes) {
                    Integer regreso = porLote.get(p.loteId);
                    if (regreso == null) {
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Falta revisar en el checklist el lote " + p.lote + " de " + c.clave);
                    }
                    noRegreso.put(p.loteId, p.piezas - regreso);
                }
                continue;
            }
            Integer regreso = porClave.get(c.clave);
            if (regreso == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Falta revisar en el checklist " + c.clave + " · " + c.mostrado());
            }
            if (regreso > salio) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "De " + c.clave + " regresan " + regreso + " piezas y en la caja debían quedar "
                        + salio + ": revisa lo utilizado");
            }
            int porRepartir = salio - regreso;
            for (Pieza p : lotes) {
                int n = Math.min(porRepartir, p.piezas);
                noRegreso.put(p.loteId, n);
                porRepartir -= n;
            }
        }
        return noRegreso;
    }

    private void sumarPieza(Long cajaId, Long loteId, int piezas) {
        // Suma atómica en la base (piezas = piezas + n): dos operaciones a la vez no se pisan.
        int cambiadas = em.createQuery("UPDATE QuirofanoCajaPieza p SET p.piezas = p.piezas + :piezas WHERE p.cajaId = :caja AND p.farmaciaLoteId = :lote")
                .setParameter("piezas", piezas).setParameter("caja", cajaId).setParameter("lote", loteId).executeUpdate();
        if (cambiadas == 0) {
            QuirofanoCajaPieza nueva = new QuirofanoCajaPieza();
            nueva.setCajaId(cajaId);
            nueva.setFarmaciaLoteId(loteId);
            nueva.setPiezas(piezas);
            guardar(nueva);
        }
    }

    private Long valeAbierto(Long cajaId) {
        return haero.queryForList("SELECT id FROM quirofano_vale WHERE caja_id = ? AND recibido_en IS NULL", Long.class, cajaId)
                .stream().findFirst().orElse(null);
    }

    private List<ValeResponse> vales(Long cajaId) {
        List<Map<String, Object>> filas = haero.queryForList("""
                SELECT TOP (?) v.id, v.turno, v.sala, v.medico, v.entregado_en, ue.nombre_completo AS entrego,
                       v.recibido_en, ur.nombre_completo AS recibio, v.justificacion
                FROM quirofano_vale v
                JOIN usuario ue ON ue.id = v.entregado_por
                LEFT JOIN usuario ur ON ur.id = v.recibido_por
                WHERE v.caja_id = ? ORDER BY v.entregado_en DESC, v.id DESC
                """, VALES_EN_RESPUESTA, cajaId);
        List<ValeResponse> vales = new ArrayList<>();
        for (Map<String, Object> fila : filas) {
            long id = ((Number) fila.get("id")).longValue();
            List<UsoResponse> usos = haero.query("""
                    SELECT paciente_expediente, paciente_nombre, medicamento_clave, piezas, entrega_id FROM quirofano_vale_uso
                    WHERE vale_id = ? ORDER BY id
                    """, (rs, n) -> {
                long entregaId = rs.getLong(5);
                return new UsoResponse(rs.getString(1), rs.getString(2), rs.getString(3), rs.getInt(4),
                        rs.wasNull() ? null : Entrega.folio(entregaId));
            }, id);
            Map<String, Integer> utilizado = new LinkedHashMap<>();
            usos.forEach(u -> utilizado.merge(u.clave(), u.piezas(), Integer::sum));
            // En el vale sale el nombre que Farmacia le puso en la caja (si lo reescribió).
            List<PartidaVale> partidas = haero.query("""
                    SELECT p.medicamento_clave, COALESCE(cc.descripcion, m.nombre_generico), p.surtido FROM quirofano_vale_partida p
                    JOIN medicamento m ON m.clave = p.medicamento_clave
                    JOIN quirofano_vale v ON v.id = p.vale_id
                    LEFT JOIN quirofano_caja_contenido cc ON cc.caja_id = v.caja_id AND cc.medicamento_clave = p.medicamento_clave
                    WHERE p.vale_id = ? ORDER BY p.orden
                    """, (rs, n) -> new PartidaVale(rs.getString(1), rs.getString(2), rs.getInt(3),
                    utilizado.getOrDefault(rs.getString(1), 0)), id);
            List<String> indicaciones = haero.queryForList(
                    "SELECT paciente_expediente FROM quirofano_vale_indicacion WHERE vale_id = ? ORDER BY paciente_expediente", String.class, id);
            vales.add(new ValeResponse(id, (String) fila.get("turno"), (String) fila.get("sala"), (String) fila.get("medico"),
                    fecha(fila.get("entregado_en")), (String) fila.get("entrego"), fecha(fila.get("recibido_en")),
                    (String) fila.get("recibio"), (String) fila.get("justificacion"), indicaciones, usos, partidas,
                    haero.query(SQL_EXTRA + " WHERE e.vale_id = ? ORDER BY e.id", this::filaExtra, id)));
        }
        return vales;
    }

    private List<Contenido> validarContenido(List<ContenidoRequest> contenido) {
        if (contenido == null || contenido.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Agrega al menos un medicamento al listado de la caja");
        }
        List<Contenido> lista = new ArrayList<>();
        Set<String> vistas = new HashSet<>();
        for (ContenidoRequest item : contenido) {
            Medicamento medicamento = inventario.medicamento(item.clave());
            if (!vistas.add(medicamento.getClave())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La clave " + medicamento.getClave() + " viene dos veces en el listado");
            }
            if (item.cantidad() == null || item.cantidad() <= 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indica las piezas de " + medicamento.getClave() + " en la caja");
            }
            // Lo de red fría sí va en el vale, pero no se guarda en la caja: se entrega aparte al momento.
            boolean aparte = Boolean.TRUE.equals(item.aparte()) || esRedFria(medicamento.getClave());
            // Nombre propio: si viene vacío o igual al del catálogo, se usa el del catálogo.
            String descripcion = ServicioInventarioFarmacia.texto(item.descripcion());
            if (descripcion != null && descripcion.length() > 200) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El nombre de " + medicamento.getClave() + " no puede pasar de 200 caracteres");
            }
            if (descripcion != null && descripcion.equalsIgnoreCase(ServicioInventarioFarmacia.texto(medicamento.getNombreGenerico()))) {
                descripcion = null;
            }
            lista.add(new Contenido(medicamento.getClave(), medicamento.getNombreGenerico(), item.cantidad(), aparte, descripcion));
        }
        return lista;
    }

    private void guardarContenido(Long cajaId, List<Contenido> contenido) {
        int orden = 0;
        for (Contenido item : contenido) {
            QuirofanoCajaContenido renglon = new QuirofanoCajaContenido();
            renglon.setCajaId(cajaId);
            renglon.setMedicamentoClave(item.clave);
            renglon.setCantidad(item.cantidad);
            renglon.setOrden(orden++);
            renglon.setAparte(item.aparte);
            renglon.setDescripcion(item.descripcion);
            em.persist(renglon);
        }
        em.flush();
    }

    private boolean esRedFria(String clave) {
        return haero.queryForList("SELECT red_fria FROM medicamento_seguridad WHERE clave = ?", Boolean.class, clave)
                .stream().anyMatch(Boolean.TRUE::equals);
    }

    private LoteFarmacia lote(long id) {
        return loteFarmaciaRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "El lote ya no está en Farmacia"));
    }

    private void evento(Long cajaId, String accion, String detalle, Usuario usuario) {
        String texto = detalle != null && detalle.length() > 1000 ? detalle.substring(0, 1000) : detalle;
        QuirofanoCajaEvento evento = new QuirofanoCajaEvento();
        evento.setCaja(em.getReference(QuirofanoCaja.class, cajaId));
        evento.setAccion(accion);
        evento.setDetalle(texto);
        evento.setFecha(LocalDateTime.now());
        evento.setUsuario(usuario);
        guardar(evento);
    }

    private static String resumen(List<Contenido> contenido) {
        return String.join(", ", contenido.stream().map(c -> c.clave + " x" + c.cantidad + (c.aparte ? " (red fría, aparte)" : "")).toList());
    }

    private static String obligatorio(String valor, String mensaje) {
        String limpio = ServicioInventarioFarmacia.texto(valor);
        if (limpio == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, mensaje);
        }
        return limpio;
    }

    // La fecha sale de la aplicación: el SQL Server puede correr en otra zona horaria.
    /** Guarda y escribe ya en la base: las lecturas de este servicio son SQL y deben ver lo recién guardado. */
    private void guardar(Object entidad) {
        em.persist(entidad);
        em.flush();
    }


    private static LocalDateTime fecha(Object valor) {
        return valor instanceof Timestamp t ? t.toLocalDateTime() : null;
    }
}
