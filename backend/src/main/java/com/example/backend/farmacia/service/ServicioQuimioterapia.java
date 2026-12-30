package com.example.backend.farmacia.service;

import com.example.backend.intelisis.service.NombrePaciente;

import com.example.backend.almacen.entity.Medicamento;
import com.example.backend.farmacia.entity.Entrega;
import com.example.backend.farmacia.entity.QuimioConsulta;
import com.example.backend.farmacia.entity.QuimioPreparacion;
import com.example.backend.farmacia.entity.QuimioRenglon;
import com.example.backend.farmacia.repository.QuimioConsultaRepository;
import com.example.backend.farmacia.repository.QuimioPreparacionRepository;
import com.example.backend.farmacia.repository.QuimioRenglonRepository;
import jakarta.persistence.EntityManager;
import com.example.backend.usuarios.entity.Usuario;
import com.example.backend.intelisis.config.ConexionIntelisis;
import com.example.backend.farmacia.dto.CajaEntregaRequest;
import com.example.backend.farmacia.dto.ClaveRecetaRequest;
import com.example.backend.farmacia.dto.EntregaResponse;
import com.example.backend.farmacia.dto.PacienteRequest;
import com.example.backend.farmacia.dto.PacienteResponse;
import com.example.backend.farmacia.dto.PartidaEntregadaResponse;
import com.example.backend.farmacia.dto.QuimioterapiaDtos.CambioNota;
import com.example.backend.farmacia.dto.QuimioterapiaDtos.ClaveSugerida;
import com.example.backend.farmacia.dto.QuimioterapiaDtos.RevisarNotaRequest;
import com.example.backend.farmacia.dto.QuimioterapiaDtos.OtraEntregaQuimio;
import com.example.backend.farmacia.dto.QuimioterapiaDtos.RenglonPorRevisar;
import com.example.backend.farmacia.dto.QuimioterapiaDtos.EstadoQuimio;
import com.example.backend.farmacia.dto.QuimioterapiaDtos.LoteEscaneado;
import com.example.backend.farmacia.dto.QuimioterapiaDtos.LoteVigente;
import com.example.backend.farmacia.dto.QuimioterapiaDtos.ReprogramarQuimioRequest;
import com.example.backend.farmacia.dto.QuimioterapiaDtos.MedicamentoEnNota;
import com.example.backend.farmacia.dto.QuimioterapiaDtos.MedicamentoLista;
import com.example.backend.farmacia.dto.QuimioterapiaDtos.QuimioResponse;
import com.example.backend.farmacia.dto.QuimioterapiaDtos.RegistrarQuimioRequest;
import com.example.backend.farmacia.dto.QuimioterapiaDtos.RenglonQuimioRequest;
import com.example.backend.farmacia.dto.QuimioterapiaDtos.RenglonQuimioResponse;
import com.example.backend.farmacia.dto.QuimioterapiaDtos.ResumenQuimio;
import com.example.backend.farmacia.dto.QuimioterapiaDtos.SesionesSolicitud;
import com.example.backend.farmacia.dto.QuimioterapiaDtos.SolicitudQuimio;
import com.example.backend.farmacia.dto.QuimioterapiaDtos.SolicitudQuimioDetalle;
import com.example.backend.farmacia.dto.RegistrarEntregaRequest;
import com.example.backend.farmacia.entity.Entrega;
import com.example.backend.farmacia.entity.QuimioReprogramacion;
import com.example.backend.farmacia.repository.QuimioReprogramacionRepository;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Quimioterapia. Se parte de la solicitud de procedimiento (folio y expediente), que a veces trae
 * el expediente de otro paciente: el paciente se confirma en Intelisis y, si el nombre no coincide,
 * se corrige el expediente o se justifica. El médico escribe los medicamentos como nota (sin clave,
 * a veces "si no hay A, dar B"): Farmacia los pasa a clave y surte escaneando las cajas. Queda
 * registrado quién surtió (la doble verificación por otra persona se quitó a petición de Farmacia).
 *
 *  - Una solicitud puede cubrir varias sesiones o ciclos: cada surtido es una sesión (1, 2, 3…) y
 *    todas deben ser del mismo paciente.
 *  - La dosis se puede capturar en mg (o la unidad indicada) contra lo que trae cada frasco: SICOMED
 *    calcula lo que sobra y Farmacia dice si se desecha (MERMA) o se guarda (RESGUARDO).
 *  - Si se surte la alternativa habiendo existencia de la principal, se pide el motivo.
 *  - Si Intelisis no responde, se confirma al paciente con el expediente físico y queda justificado.
 *
 * Lo surtido es una entrega normal de Farmacia (receta "QUIM-<folio>-S<sesión>"): descuenta el
 * inventario por lote (FEFO), entra a la baja por volumen de Quimioterapia y a la trazabilidad.
 */
@Service
public class ServicioQuimioterapia {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ServicioQuimioterapia.class);
    static final String PREFIJO_FOLIO = "QUIM-";
    private static final Set<String> DESTINOS_SOBRANTE = Set.of("MERMA", "RESGUARDO");
    private static final String REMANENTE = "REMANENTE";

    // Filtros de la lista de solicitudes de Oncología.
    static final String POR_SURTIR = "POR_SURTIR";
    static final String PARA_HOY = "HOY";
    static final String SURTIDAS = "SURTIDAS";
    static final String CON_PENDIENTES = "CON_PENDIENTES";
    private static final int MAXIMO_LISTA = 200;
    private static final int MAXIMO_CLAVES_SUGERIDAS = 6;

    private final JdbcTemplate haero;
    private final QuimioConsultaRepository consultas;
    private final QuimioPreparacionRepository preparaciones;
    private final QuimioRenglonRepository renglonesQuimio;
    private final EntityManager em;
    private final ServicioEntregas servicioEntregas;
    private final ServicioPacientesIntelisis pacientesIntelisis;
    private final ServicioInventarioFarmacia inventario;
    private final ConexionIntelisis conexion;
    private final ServicioSincronizacionQuimio sincronizacion;
    private final QuimioReprogramacionRepository reprogramaciones;

    public ServicioQuimioterapia(JdbcTemplate haero, QuimioConsultaRepository consultas, QuimioPreparacionRepository preparaciones,
                                 QuimioRenglonRepository renglonesQuimio, EntityManager em,
                                 ServicioEntregas servicioEntregas,
                                 ServicioPacientesIntelisis pacientesIntelisis,
                                 ServicioInventarioFarmacia inventario,
                                 ConexionIntelisis conexion,
                                 ServicioSincronizacionQuimio sincronizacion,
                                 QuimioReprogramacionRepository reprogramaciones) {
        this.haero = haero;
        this.consultas = consultas;
        this.preparaciones = preparaciones;
        this.renglonesQuimio = renglonesQuimio;
        this.em = em;
        this.servicioEntregas = servicioEntregas;
        this.pacientesIntelisis = pacientesIntelisis;
        this.inventario = inventario;
        this.conexion = conexion;
        this.sincronizacion = sincronizacion;
        this.reprogramaciones = reprogramaciones;
    }

    // ---------- Solicitudes de Oncología (leídas de Intelisis) ----------

    /**
     * Solicitudes de Oncología Médica de la copia de Intelisis. filtro: POR_SURTIR (sin ninguna sesión
     * surtida y con fecha requerida desde hace 7 días), HOY (requeridas hoy) o SURTIDAS; cualquier otro,
     * todas. buscar: folio de la hoja, expediente o parte del nombre.
     */
    public List<SolicitudQuimio> solicitudes(String filtro, String buscar) {
        return solicitudes(filtro, buscar, null, null, null);
    }

    /**
     * Lista de solicitudes con filtros: estado (POR_SURTIR, HOY, CON_PENDIENTES, SURTIDAS o todas),
     * texto (folio, expediente o nombre), rango de fechas (la requerida o, si no tiene, la de la
     * solicitud) y médico. Cada una trae los medicamentos de su nota y si ya se entregaron.
     */
    public List<SolicitudQuimio> solicitudes(String filtro, String buscar, LocalDate desde, LocalDate hasta, String medico) {
        List<Object> parametros = new ArrayList<>();
        StringBuilder where = new StringBuilder("WHERE 1 = 1").append(condicionFiltro(filtro, parametros));
        LocalDate hoy = LocalDate.now();
        String texto = ServicioInventarioFarmacia.texto(buscar);
        if (texto != null) {
            // El nombre en cualquier orden ("jimenez fabian" encuentra "FABIAN JIMENEZ CASTILLEJOS"); se revisa abajo con contiene().
            where.append(" AND (CAST(x.folio AS VARCHAR(12)) = ? OR x.expediente = ? OR ");
            parametros.add(texto);
            parametros.add(texto);
            where.append(NombrePaciente.algunPar("x.paciente", texto, parametros)).append(")");
        }
        if (desde != null) {
            where.append(" AND COALESCE(x.fecha_requerida, x.fecha) >= ?");
            parametros.add(Timestamp.valueOf(desde.atStartOfDay()));
        }
        if (hasta != null) {
            where.append(" AND COALESCE(x.fecha_requerida, x.fecha) < ?");
            parametros.add(Timestamp.valueOf(hasta.plusDays(1).atStartOfDay()));
        }
        String elMedico = ServicioInventarioFarmacia.texto(medico);
        if (elMedico != null) {
            where.append(" AND x.medico = ?");
            parametros.add(elMedico);
        }
        // Las de hoy y las próximas primero; luego las que ya pasaron, de la más reciente a la más vieja.
        String sql = "SELECT TOP (" + MAXIMO_LISTA + ") x.folio, x.fecha, x.fecha_requerida, x.estatus, x.expediente, x.paciente, "
                + "x.servicio_solicita, x.medico, x.sesiones, x.ultima, x.notas, x.fecha_original, x.motivo_reprogramacion FROM ("
                + SOLICITUDES_CON_SESIONES + ") x " + where
                + " ORDER BY CASE WHEN x.fecha_requerida >= ? THEN 0 ELSE 1 END, "
                + "CASE WHEN x.fecha_requerida >= ? THEN x.fecha_requerida END ASC, x.fecha_requerida DESC, x.folio DESC";
        parametros.add(Timestamp.valueOf(hoy.atStartOfDay()));
        parametros.add(Timestamp.valueOf(hoy.atStartOfDay()));
        Map<Integer, String> notas = new HashMap<>();
        List<SolicitudQuimio> lista = haero.query(sql, (rs, n) -> {
            notas.put(rs.getInt(1), rs.getString(11));
            return solicitud(rs);
        }, parametros.toArray());
        if (texto != null) {
            lista = lista.stream().filter(s -> texto.equals(String.valueOf(s.folio())) || texto.equals(s.expediente())
                    || NombrePaciente.contiene(s.paciente(), texto)).toList();
        }
        List<SolicitudQuimio> encontradas = conMedicamentos(lista, notas);
        // Lo capturado a mano (o que ya salió de la copia) no está en quimio_solicitud: también debe salir, al buscar y en las
        // listas de lo ya surtido. En "Por surtir" solo sale si se busca, porque ya se surtió.
        if (elMedico != null || PARA_HOY.equals(filtro) || (texto == null && POR_SURTIR.equals(filtro))) {
            return encontradas;
        }
        List<SolicitudQuimio> todas = new ArrayList<>(surtidasFueraDeLaCopia(texto, desde, hasta));
        if (CON_PENDIENTES.equals(filtro)) {
            todas.removeIf(s -> s.pendientes() == 0);
        }
        if (texto == null && !SURTIDAS.equals(filtro) && !CON_PENDIENTES.equals(filtro)) {
            // En "Todas" van al final: arriba siguen las de hoy y las próximas.
            todas.addAll(0, encontradas);
        } else {
            todas.addAll(encontradas);
        }
        return todas;
    }

    private static final int MAXIMO_FUERA_DE_LA_COPIA = 50;
    /** Sin buscar ni elegir fechas, lo capturado a mano sale de los últimos días (los mismos que guarda la copia). */
    private static final int DIAS_FUERA_DE_LA_COPIA = 60;
    private static final String NO_ESTA_EN_LA_COPIA =
            "NOT EXISTS (SELECT 1 FROM quimio_solicitud s WHERE CAST(s.folio AS VARCHAR(30)) = p.folio_solicitud)";

    /** Solicitudes ya surtidas en SICOMED que no están en la copia de Intelisis, con lo que se surtió de cada una. texto null = todas. */
    private List<SolicitudQuimio> surtidasFueraDeLaCopia(String texto, LocalDate desde, LocalDate hasta) {
        List<Object> parametros = new ArrayList<>();
        StringBuilder sql = new StringBuilder("SELECT p.folio_solicitud, p.paciente_expediente, p.expediente_solicitud, p.paciente_nombre "
                + "FROM quimio_preparacion p WHERE p.sesion = (SELECT MAX(p2.sesion) FROM quimio_preparacion p2 WHERE p2.folio_solicitud = p.folio_solicitud) "
                + "AND " + NO_ESTA_EN_LA_COPIA);
        if (texto != null) {
            parametros.addAll(List.of(texto, texto, texto));
            sql.append(" AND (p.folio_solicitud = ? OR p.paciente_expediente = ? OR p.expediente_solicitud = ? OR ")
                    .append(NombrePaciente.algunPar("p.paciente_nombre", texto, parametros)).append(")");
        } else if (desde == null && hasta == null) {
            sql.append(" AND p.fecha >= ?");
            parametros.add(Timestamp.valueOf(LocalDate.now().minusDays(DIAS_FUERA_DE_LA_COPIA).atStartOfDay()));
        }
        if (desde != null) {
            sql.append(" AND p.fecha >= ?");
            parametros.add(Timestamp.valueOf(desde.atStartOfDay()));
        }
        if (hasta != null) {
            sql.append(" AND p.fecha < ?");
            parametros.add(Timestamp.valueOf(hasta.plusDays(1).atStartOfDay()));
        }
        sql.append(" ORDER BY p.fecha DESC");
        List<String> folios = haero.query(sql.toString(), (rs, n) -> texto == null || texto.equals(rs.getString(1)) || texto.equals(rs.getString(2))
                        || texto.equals(rs.getString(3)) || NombrePaciente.contiene(rs.getString(4), texto) ? rs.getString(1) : null,
                parametros.toArray());
        return folios.stream().filter(f -> f != null && f.matches("[1-9]\\d{0,8}")).limit(MAXIMO_FUERA_DE_LA_COPIA)
                .map(f -> deLoSurtido(sesiones(f)).solicitud()).toList();
    }

    /** La solicitud armada con lo que se surtió en SICOMED (no se pudo leer de Intelisis). */
    static SolicitudQuimioDetalle deLoSurtido(SesionesSolicitud previas) {
        QuimioResponse ultima = previas.sesiones().get(previas.sesiones().size() - 1);
        // Un medicamento queda entregado si en alguna sesión se dio completo.
        Map<String, MedicamentoLista> medicamentos = new LinkedHashMap<>();
        for (QuimioResponse sesion : previas.sesiones()) {
            for (RenglonQuimioResponse r : sesion.renglones()) {
                boolean entregado = !r.noSurtido() && r.motivoParcial() == null;
                MedicamentoLista previo = medicamentos.get(r.claveIndicada());
                if (previo == null || entregado) {
                    medicamentos.put(r.claveIndicada(), new MedicamentoLista(r.nombreIndicada(), entregado ? "ENTREGADO" : "PENDIENTE"));
                }
            }
        }
        int pendientes = (int) medicamentos.values().stream().filter(m -> "PENDIENTE".equals(m.estado())).count();
        SolicitudQuimio s = new SolicitudQuimio(Integer.parseInt(previas.folio()), null, null, "No se leyó de Intelisis",
                ultima.pacienteExpediente(), ultima.pacienteNombre(), null, null, previas.sesiones().size(), ultima.fecha(),
                List.copyOf(medicamentos.values()), pendientes);
        return new SolicitudQuimioDetalle(s, null, ultima.notaMedico(), null, null);
    }

    /**
     * Historial: solicitudes de Oncología Médica de cualquier fecha (también de años pasados), leídas de Intelisis en el
     * momento. Solo se consultan y se pueden reprogramar; no se surten desde aquí. buscar: folio o expediente.
     */
    public List<SolicitudQuimio> historial(LocalDate desde, LocalDate hasta, String buscar) {
        String texto = ServicioInventarioFarmacia.texto(buscar);
        if (texto == null && (desde == null || hasta == null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Escribe el folio o el expediente, o elige el periodo (desde y hasta)");
        }
        JdbcTemplate intelisis = conexion.plantilla().orElseThrow(() -> new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "No hay conexión con Intelisis para leer el historial. " + conexion.motivoNoDisponible()));
        StringBuilder where = new StringBuilder();
        List<Object> parametros = new ArrayList<>();
        if (texto != null) {
            if (texto.matches("\\d{1,9}")) {
                where.append(" AND (s.ID_AuxTxSol = ? OR ").append(NombrePaciente.FILTRO_EXPEDIENTE).append(")");
                parametros.add(Integer.parseInt(texto));
            } else {
                where.append(" AND ").append(NombrePaciente.FILTRO_EXPEDIENTE);
            }
            parametros.add(texto);
            parametros.add(texto);
        }
        if (desde != null) {
            where.append(" AND COALESCE(s.FechaRequerida, s.Fecha) >= ?");
            parametros.add(Timestamp.valueOf(desde.atStartOfDay()));
        }
        if (hasta != null) {
            where.append(" AND COALESCE(s.FechaRequerida, s.Fecha) < ?");
            parametros.add(Timestamp.valueOf(hasta.plusDays(1).atStartOfDay()));
        }
        List<Object[]> filas;
        try {
            filas = intelisis.query(ServicioSincronizacionQuimio.SELECT_SOLICITUD.replaceFirst("SELECT ", "SELECT TOP (" + MAXIMO_LISTA + ") ")
                            + where + " ORDER BY COALESCE(s.FechaRequerida, s.Fecha) DESC",
                    (rs, n) -> ServicioSincronizacionQuimio.fila(rs), parametros.toArray());
        } catch (DataAccessException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Intelisis no respondió; intenta de nuevo en un momento");
        }
        Map<String, Object[]> sesiones = new HashMap<>();
        haero.query("SELECT folio_solicitud, COUNT(*), MAX(fecha) FROM quimio_preparacion GROUP BY folio_solicitud",
                rs -> { sesiones.put(rs.getString(1), new Object[]{rs.getInt(2), rs.getTimestamp(3)}); });
        Map<Integer, Object[]> reprogramadas = new HashMap<>();
        haero.query("SELECT r.folio, r.fecha_nueva, r.motivo FROM quimio_reprogramacion r "
                + "WHERE r.id = (SELECT MAX(r2.id) FROM quimio_reprogramacion r2 WHERE r2.folio = r.folio)",
                rs -> { reprogramadas.put(rs.getInt(1), new Object[]{rs.getDate(2).toLocalDate().atStartOfDay(), rs.getString(3)}); });
        List<SolicitudQuimio> lista = new ArrayList<>();
        for (Object[] f : filas) {
            int folio = (Integer) f[0];
            Object[] ses = sesiones.getOrDefault(String.valueOf(folio), new Object[]{0, null});
            Object[] rep = reprogramadas.get(folio);
            LocalDateTime requerida = fecha((Timestamp) f[2]);
            lista.add(new SolicitudQuimio(folio, fecha((Timestamp) f[1]), rep != null ? (LocalDateTime) rep[0] : requerida, (String) f[3],
                    (String) f[4], (String) f[5], (String) f[6], (String) f[10], (Integer) ses[0],
                    ses[1] == null ? null : ((Timestamp) ses[1]).toLocalDateTime(), List.of(), 0,
                    rep != null ? requerida : null, rep != null ? (String) rep[1] : null));
        }
        return lista;
    }

    /** Condición SQL de cada filtro de estado (alias x = SOLICITUDES_CON_SESIONES). */
    private static String condicionFiltro(String filtro, List<Object> parametros) {
        LocalDate hoy = LocalDate.now();
        if (POR_SURTIR.equals(filtro)) {
            parametros.add(Timestamp.valueOf(hoy.minusDays(7).atStartOfDay()));
            return " AND x.sesiones = 0 AND (x.fecha_requerida IS NULL OR x.fecha_requerida >= ?)";
        }
        if (PARA_HOY.equals(filtro)) {
            parametros.add(Timestamp.valueOf(hoy.atStartOfDay()));
            parametros.add(Timestamp.valueOf(hoy.plusDays(1).atStartOfDay()));
            return " AND x.fecha_requerida >= ? AND x.fecha_requerida < ?";
        }
        if (CON_PENDIENTES.equals(filtro)) {
            return " AND " + CON_PENDIENTE_SQL;
        }
        if (SURTIDAS.equals(filtro)) {
            return " AND x.sesiones > 0";
        }
        return "";
    }

    // Tiene un medicamento que se marcó "no se surte" o se surtió incompleto, y no se ha entregado completo en otra sesión.
    private static final String CON_PENDIENTE_SQL = """
            EXISTS (SELECT 1 FROM quimio_preparacion p JOIN quimio_renglon r ON r.preparacion_id = p.id
                    WHERE p.folio_solicitud = CAST(x.folio AS VARCHAR(30)) AND (r.no_surtido = 1 OR r.motivo_parcial IS NOT NULL)
                      AND NOT EXISTS (SELECT 1 FROM quimio_preparacion p2 JOIN quimio_renglon r2 ON r2.preparacion_id = p2.id
                                      WHERE p2.folio_solicitud = p.folio_solicitud AND r2.no_surtido = 0 AND r2.motivo_parcial IS NULL
                                        AND r2.clave_indicada = r.clave_indicada))""";

    /** Los números del día para los recuadros de arriba y las pastillas de filtro. */
    public ResumenQuimio resumen() {
        int porSurtir = contar(POR_SURTIR);
        int paraHoy = contar(PARA_HOY);
        // También lo capturado a mano que quedó con pendientes: sale en esa lista.
        Integer pendientesAMano = haero.queryForObject("SELECT COUNT(*) FROM (SELECT p.folio_solicitud AS folio FROM quimio_preparacion p WHERE "
                + NO_ESTA_EN_LA_COPIA + " GROUP BY p.folio_solicitud HAVING MAX(p.fecha) >= ?) x WHERE " + CON_PENDIENTE_SQL, Integer.class,
                Timestamp.valueOf(LocalDate.now().minusDays(DIAS_FUERA_DE_LA_COPIA).atStartOfDay()));
        int conPendientes = contar(CON_PENDIENTES) + (pendientesAMano == null ? 0 : pendientesAMano);
        Integer surtidasHoy = haero.queryForObject("SELECT COUNT(*) FROM quimio_preparacion WHERE fecha >= ?", Integer.class,
                Timestamp.valueOf(LocalDate.now().atStartOfDay()));
        return new ResumenQuimio(porSurtir, paraHoy, conPendientes, surtidasHoy == null ? 0 : surtidasHoy);
    }

    private int contar(String filtro) {
        List<Object> parametros = new ArrayList<>();
        String condicion = condicionFiltro(filtro, parametros);
        Integer total = haero.queryForObject("SELECT COUNT(*) FROM (" + SOLICITUDES_CON_SESIONES + ") x WHERE 1 = 1" + condicion,
                Integer.class, parametros.toArray());
        return total == null ? 0 : total;
    }

    /** Médicos que han pedido quimioterapia en los últimos 6 meses (para el filtro). */
    public List<String> medicos() {
        return haero.queryForList("SELECT DISTINCT medico FROM quimio_solicitud WHERE medico IS NOT NULL AND medico <> '' AND fecha >= ? ORDER BY medico",
                String.class, Timestamp.valueOf(LocalDate.now().minusMonths(6).atStartOfDay()));
    }

    // ---------- Medicamentos de cada solicitud en la lista ----------
    // La nota se lee una vez por folio y se guarda en memoria (casi nunca cambia): así la lista sigue rápida.
    private record NotaLeida(int hash, List<LectorNotaQuimio.Hallazgo> hallazgos) {
    }

    private final Map<Integer, NotaLeida> notasLeidas = new java.util.concurrent.ConcurrentHashMap<>();
    private volatile List<LectorNotaQuimio.Farmaco> farmacosEnMemoria;
    private volatile long farmacosLeidosEn;

    private volatile Set<String> clavesOralesEnMemoria = Set.of();

    private List<LectorNotaQuimio.Farmaco> farmacos() {
        if (farmacosEnMemoria == null || System.currentTimeMillis() - farmacosLeidosEn > 10 * 60 * 1000) {
            Set<String> orales = new HashSet<>();
            farmacosEnMemoria = haero.query("SELECT clave, nombre_generico, forma_farmaceutica FROM medicamento WHERE estatus IS NULL OR estatus <> 'BAJA'",
                    (rs, n) -> {
                        if (esOral(rs.getString(2), rs.getString(3))) {
                            orales.add(rs.getString(1));
                        }
                        return new LectorNotaQuimio.Farmaco(rs.getString(1), LectorNotaQuimio.palabrasFarmaco(rs.getString(2)));
                    });
            clavesOralesEnMemoria = orales;
            farmacosLeidosEn = System.currentTimeMillis();
            notasLeidas.clear();
            cambiosCalculados.clear();
        }
        return farmacosEnMemoria;
    }

    // Forma oral sólida: Farmacia no surte tabletas ni cápsulas en Quimioterapia (el paciente las recibe por otro lado).
    private static final java.util.regex.Pattern FORMA_ORAL = java.util.regex.Pattern.compile(
            "\\b(TABLETAS?|CAPSULAS?|GRAGEAS?|COMPRIMIDOS?)\\b");
    // La nota dice que va por boca: "VO", "VIA ORAL", "1 TAB C/12 H".
    private static final java.util.regex.Pattern NOTA_ORAL = java.util.regex.Pattern.compile(
            "\\b(VO|V\\.O|VIA ORAL|ORAL|TABLETAS?|TABS?|CAPSULAS?|CAPS)\\b");

    // Presentaciones que no se ponen por vena ni inyectadas: crema, ungüento, gotas, óvulos, parches, jarabe…
    private static final java.util.regex.Pattern FORMA_NO_INYECTABLE = java.util.regex.Pattern.compile(
            "\\b(CREMA|UNGUENTO|POMADA|GEL|LOCION|PASTA|OVULOS?|SUPOSITORIOS?|GOTAS|COLIRIO|OFTALMICA|OTICA|NASAL|PARCHES?|"
                    + "TRANSDERMICO|AEROSOL|SPRAY|INHALADOR|JARABE|ELIXIR|ENEMA|SHAMPOO|TOPICA|TOPICO|VAGINAL|RECTAL|ORAL)\\b");
    // La nota dice que va inyectado: "VIA INTRAVENOSA", "IV", "SC", "en infusión".
    private static final java.util.regex.Pattern NOTA_INYECTABLE = java.util.regex.Pattern.compile(
            "\\b(IV|I\\.V|INTRAVENOSA|INTRAVENOSO|ENDOVENOSA|ENDOVENOSO|EV|IM|INTRAMUSCULAR|SC|SUBCUTANEA|SUBCUTANEO|"
                    + "INYECTABLE|INFUSION|INFUNDIR|PERFUSION|BOLO)\\b");

    /** La clave es crema, ungüento, gotas, óvulos, parche, jarabe… (no se inyecta). */
    static boolean esNoInyectable(String... textos) {
        StringBuilder sb = new StringBuilder();
        for (String t : textos) {
            sb.append(' ').append(t == null ? "" : t);
        }
        return FORMA_NO_INYECTABLE.matcher(LectorNotaQuimio.normalizar(sb.toString())).find();
    }

    /** El renglón de la nota dice que el medicamento va inyectado (intravenoso, subcutáneo, intramuscular…). */
    static boolean notaInyectable(String texto) {
        return texto != null && NOTA_INYECTABLE.matcher(LectorNotaQuimio.normalizar(texto)).find();
    }

    /** La clave es tableta, cápsula, gragea o comprimido (por su forma farmacéutica o su nombre). */
    static boolean esOral(String nombre, String forma) {
        String texto = LectorNotaQuimio.normalizar((forma == null ? "" : forma) + " " + (nombre == null ? "" : nombre));
        return FORMA_ORAL.matcher(texto).find();
    }

    /**
     * Fármacos que Farmacia no surte en Quimioterapia cuando van en tableta o cápsula (Farmacia lo confirmó: solo la
     * dexametasona en tableta; las demás tabletas, el aprepitant y el netupitant/palonosetrón sí se surten). En
     * presentación inyectable sí se surten. Palabra completa del fármaco o pegado a él ("X/ DEXAMETASONA").
     * Se cambia con quimioterapia.no-se-surten en la configuración.
     */
    @org.springframework.beans.factory.annotation.Value("${quimioterapia.no-se-surten:DEXAMETASONA}")
    private Set<String> noSeSurten = Set.of();

    /** Por qué un medicamento de la nota no se surte en Quimioterapia (null = sí se surte). */
    static String motivoNoSurte(LectorNotaQuimio.Hallazgo h, Set<String> clavesOrales, Set<String> noSeSurten) {
        // Solo cuenta si va en tableta o cápsula: la misma dexametasona inyectable sí se surte.
        if (h.solucion() || !esTableta(h, clavesOrales)) {
            return null;
        }
        String farmaco = LectorNotaQuimio.normalizar(h.farmaco() == null ? "" : h.farmaco());
        Set<String> palabras = Set.of(farmaco.split("[^A-Z0-9]+"));
        String texto = h.texto() == null ? "" : LectorNotaQuimio.normalizar(h.texto());
        for (String excluido : noSeSurten) {
            String w = LectorNotaQuimio.normalizar(excluido.trim());
            if (w.isEmpty()) {
                continue;
            }
            if (palabras.contains(w)) {
                return "En tableta no se surte en Quimioterapia";
            }
            // Combinado en la nota con el fármaco: "NETUPITANT/ PALONOSETRON", "PALONOSETRON + NETUPITANT".
            for (String p : palabras) {
                if (!p.isEmpty() && java.util.regex.Pattern.compile("\\b(" + w + "[^A-Z0-9]{1,4}" + p + "|" + p + "[^A-Z0-9]{1,4}" + w + ")\\b")
                        .matcher(texto).find()) {
                    return "En tableta no se surte en Quimioterapia";
                }
            }
        }
        return null;
    }

    /**
     * El medicamento de la nota va en tableta o cápsula: todas sus claves son orales, o hay claves orales y la nota
     * dice que va por boca. Entonces se sugieren las claves orales; si no, las demás (inyectables, soluciones).
     */

    private boolean noSeSurte(LectorNotaQuimio.Hallazgo h, Set<String> clavesOrales) {
        return motivoNoSurte(h, clavesOrales, noSeSurten) != null;
    }

    static boolean esTableta(LectorNotaQuimio.Hallazgo h, Set<String> clavesOrales) {
        if (h.solucion() || h.claves().isEmpty()) {
            return false;
        }
        long orales = h.claves().stream().filter(clavesOrales::contains).count();
        if (orales == 0) {
            return false;
        }
        return orales == h.claves().size() || (h.texto() != null && NOTA_ORAL.matcher(LectorNotaQuimio.normalizar(h.texto())).find());
    }

    private List<LectorNotaQuimio.Hallazgo> hallazgos(int folio, String nota) {
        if (nota == null || nota.isBlank()) {
            return List.of();
        }
        List<LectorNotaQuimio.Farmaco> catalogo = farmacos();
        NotaLeida leida = notasLeidas.get(folio);
        if (leida == null || leida.hash() != nota.hashCode()) {
            leida = new NotaLeida(nota.hashCode(), LectorNotaQuimio.leer(nota, catalogo));
            notasLeidas.put(folio, leida);
        }
        return leida.hallazgos();
    }

    /** A cada solicitud le pone los medicamentos de su nota: ENTREGADO, PENDIENTE (no se surtió) o POR_SURTIR. */
    private List<SolicitudQuimio> conMedicamentos(List<SolicitudQuimio> lista, Map<Integer, String> notas) {
        if (lista.isEmpty()) {
            return lista;
        }
        Map<String, Set<String>> entregadas = new HashMap<>();
        Map<String, Set<String>> noSurtidas = new HashMap<>();
        List<String> conSesiones = lista.stream().filter(s -> s.sesionesSurtidas() > 0).map(s -> String.valueOf(s.folio())).toList();
        if (!conSesiones.isEmpty()) {
            String marcas = String.join(",", java.util.Collections.nCopies(conSesiones.size(), "?"));
            haero.query("SELECT p.folio_solicitud, r.clave_indicada, r.clave_surtida, r.no_surtido, r.motivo_parcial FROM quimio_preparacion p "
                    + "JOIN quimio_renglon r ON r.preparacion_id = p.id WHERE p.folio_solicitud IN (" + marcas + ")", rs -> {
                String folio = rs.getString(1);
                // No surtido o surtido incompleto: el medicamento sigue pendiente.
                if (rs.getBoolean(4) || rs.getString(5) != null) {
                    noSurtidas.computeIfAbsent(folio, k -> new HashSet<>()).add(rs.getString(2));
                } else {
                    Set<String> claves = entregadas.computeIfAbsent(folio, k -> new HashSet<>());
                    claves.add(rs.getString(2));
                    claves.add(rs.getString(3));
                }
            }, conSesiones.toArray());
        }
        // La nota con la que se surtió la última vez y la que Farmacia ya revisó, para avisar si el médico la cambió.
        Map<String, String> notaSurtida = new HashMap<>();
        Map<String, Set<Integer>> revisadas = new HashMap<>();
        if (!conSesiones.isEmpty()) {
            String marcas = String.join(",", java.util.Collections.nCopies(conSesiones.size(), "?"));
            haero.query("SELECT p.folio_solicitud, p.nota_medico FROM quimio_preparacion p WHERE p.folio_solicitud IN (" + marcas + ") "
                    + "AND p.sesion = (SELECT MAX(p2.sesion) FROM quimio_preparacion p2 WHERE p2.folio_solicitud = p.folio_solicitud)", rs -> {
                notaSurtida.put(rs.getString(1), rs.getString(2));
            }, conSesiones.toArray());
            haero.query("SELECT folio_solicitud, nota_hash FROM quimio_nota_revisada WHERE folio_solicitud IN (" + marcas + ")", rs -> {
                revisadas.computeIfAbsent(rs.getString(1), k -> new HashSet<>()).add(rs.getInt(2));
            }, conSesiones.toArray());
        }
        farmacos(); // carga el catálogo y las claves orales
        Set<String> orales = clavesOralesEnMemoria;
        List<SolicitudQuimio> resultado = new ArrayList<>();
        for (SolicitudQuimio s : lista) {
            String folio = String.valueOf(s.folio());
            Set<String> entregado = entregadas.getOrDefault(folio, Set.of());
            Set<String> pendiente = noSurtidas.getOrDefault(folio, Set.of());
            List<MedicamentoLista> medicamentos = new ArrayList<>();
            int pendientes = 0;
            for (LectorNotaQuimio.Hallazgo h : hallazgos(s.folio(), notas.get(s.folio()))) {
                if (h.soloSiNoHay() || h.solucion() || noSeSurte(h, orales)) {
                    continue; // Alternativas por desabasto, soluciones y lo que no se surte aquí no cuentan en la lista.
                }
                String estado = h.claves().stream().anyMatch(entregado::contains) ? "ENTREGADO"
                        : h.claves().stream().anyMatch(pendiente::contains) ? "PENDIENTE" : "POR_SURTIR";
                if ("PENDIENTE".equals(estado)) {
                    pendientes++;
                }
                medicamentos.add(new MedicamentoLista(h.farmaco(), estado));
            }
            List<String> cambios = cambiosNota(notaSurtida.get(folio), notas.get(s.folio()), revisadas.getOrDefault(folio, Set.of()));
            resultado.add(new SolicitudQuimio(s.folio(), s.fecha(), s.fechaRequerida(), s.estatus(), s.expediente(), s.paciente(),
                    s.servicioSolicita(), s.medico(), s.sesionesSurtidas(), s.ultimaSesion(), medicamentos, pendientes,
                    s.fechaOriginal(), s.motivoReprogramacion(), cambios,
                    notas.get(s.folio()) == null || notas.get(s.folio()).isBlank()));
        }
        return resultado;
    }

    // ---------- La nota cambió después de surtir ----------

    /** Huella de la nota sin importar espacios, acentos ni mayúsculas (un espacio de más no es un cambio). */
    static int huella(String nota) {
        return nota == null ? 0 : LectorNotaQuimio.normalizar(nota).replaceAll("\\s+", " ").trim().hashCode();
    }

    /**
     * Lo que cambió el médico entre la nota con la que se surtió y la actual: medicamentos que quitó, que agregó o
     * a los que les cambió la dosis. Vacío si no cambió nada de medicamentos o si Farmacia ya revisó esta nota.
     */
    private List<String> cambiosNota(String notaSurtida, String notaActual, Set<Integer> revisadas) {
        if (notaSurtida == null || notaSurtida.isBlank() || notaActual == null || notaActual.isBlank()) {
            return List.of();
        }
        int actual = huella(notaActual);
        int surtida = huella(notaSurtida);
        if (actual == surtida || revisadas.contains(actual)) {
            return List.of();
        }
        // Leer una nota cuesta (se compara contra todo el catálogo): cada par de notas se compara una sola vez.
        List<LectorNotaQuimio.Farmaco> catalogo = farmacos();
        return cambiosCalculados.computeIfAbsent(surtida + "|" + actual, k -> cambiosEntreNotas(
                LectorNotaQuimio.leer(notaSurtida, catalogo), LectorNotaQuimio.leer(notaActual, catalogo),
                h -> noSeSurte(h, clavesOralesEnMemoria)));
    }

    private final Map<String, List<String>> cambiosCalculados = new java.util.concurrent.ConcurrentHashMap<>();

    /** Compara los medicamentos de dos notas (sin los que no se surten aquí: tabletas, aprepitant…). */
    static List<String> cambiosEntreNotas(List<LectorNotaQuimio.Hallazgo> antes, List<LectorNotaQuimio.Hallazgo> ahora,
                                          java.util.function.Predicate<LectorNotaQuimio.Hallazgo> noSurte) {
        Map<String, LectorNotaQuimio.Hallazgo> a = porLlave(antes, noSurte);
        Map<String, LectorNotaQuimio.Hallazgo> b = porLlave(ahora, noSurte);
        List<String> cambios = new ArrayList<>();
        a.forEach((llave, h) -> {
            LectorNotaQuimio.Hallazgo nuevo = b.get(llave);
            if (nuevo == null) {
                cambios.add("Se quitó " + describir(h));
            } else if (!mismaDosis(h, nuevo)) {
                cambios.add("Cambió " + h.farmaco() + ": " + dosisTexto(h) + " → " + dosisTexto(nuevo));
            }
        });
        b.forEach((llave, h) -> {
            if (!a.containsKey(llave)) {
                cambios.add("Se agregó " + describir(h));
            }
        });
        return cambios;
    }

    // Las soluciones van por volumen (dos bolsas de distinto volumen son renglones distintos); las alternativas aparte.
    private static Map<String, LectorNotaQuimio.Hallazgo> porLlave(List<LectorNotaQuimio.Hallazgo> hallazgos,
                                                                  java.util.function.Predicate<LectorNotaQuimio.Hallazgo> noSurte) {
        Map<String, LectorNotaQuimio.Hallazgo> mapa = new LinkedHashMap<>();
        for (LectorNotaQuimio.Hallazgo h : hallazgos) {
            if (noSurte.test(h)) {
                continue;
            }
            String llave = h.farmaco() + "|" + (h.soloSiNoHay() ? "A" : "")
                    + (h.solucion() ? "S" + (h.dosisCantidad() == null ? "" : h.dosisCantidad().stripTrailingZeros().toPlainString()) : "");
            mapa.putIfAbsent(llave, h);
        }
        return mapa;
    }

    private static boolean mismaDosis(LectorNotaQuimio.Hallazgo a, LectorNotaQuimio.Hallazgo b) {
        boolean cantidad = a.dosisCantidad() == null ? b.dosisCantidad() == null
                : b.dosisCantidad() != null && a.dosisCantidad().compareTo(b.dosisCantidad()) == 0;
        return cantidad && java.util.Objects.equals(a.dosisUnidad(), b.dosisUnidad()) && (!a.solucion() || a.veces() == b.veces());
    }

    private static String dosisTexto(LectorNotaQuimio.Hallazgo h) {
        String dosis = h.dosisCantidad() == null ? "sin dosis" : h.dosisCantidad().stripTrailingZeros().toPlainString()
                + (h.dosisUnidad() == null ? "" : " " + h.dosisUnidad());
        return h.solucion() ? dosis + " · " + h.veces() + (h.veces() == 1 ? " bolsa" : " bolsas") : dosis;
    }

    private static String describir(LectorNotaQuimio.Hallazgo h) {
        return h.farmaco() + (h.dosisCantidad() == null ? "" : " " + dosisTexto(h)) + (h.soloSiNoHay() ? " (alternativa si no hay)" : "");
    }

    /** El aviso para el detalle de la solicitud: qué cambió y contra qué sesión (null si no cambió o ya se revisó). */
    private CambioNota cambioNota(String folio, String notaActual, SesionesSolicitud previas) {
        if (previas.sesiones().isEmpty()) {
            return null;
        }
        QuimioResponse ultima = previas.sesiones().get(previas.sesiones().size() - 1);
        Set<Integer> revisadas = new HashSet<>(haero.queryForList(
                "SELECT nota_hash FROM quimio_nota_revisada WHERE folio_solicitud = ?", Integer.class, folio));
        farmacos(); // carga las claves orales
        List<String> cambios = cambiosNota(ultima.notaMedico(), notaActual, revisadas);
        return cambios.isEmpty() ? null : new CambioNota(cambios, ultima.sesion(), ultima.folioEntrega(), ultima.fecha());
    }

    /**
     * Farmacia revisó el cambio de la nota (lo entregado ya se aplicó, o regresó y se registró la devolución):
     * el aviso se quita hasta que el médico vuelva a cambiar la nota.
     */
    @Transactional
    public SolicitudQuimioDetalle revisarNota(String folio, RevisarNotaRequest request, String nombreUsuario) {
        int numero = numeroDeFolio(folio);
        String decision = ServicioInventarioFarmacia.texto(request == null ? null : request.decision());
        if (decision == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indica qué se hizo con lo que cambió en la nota");
        }
        if (decision.length() > 300) {
            decision = decision.substring(0, 300);
        }
        List<String> notas = haero.queryForList("SELECT notas FROM quimio_solicitud WHERE folio = ?", String.class, numero);
        String nota = notas.isEmpty() ? null : notas.get(0);
        CambioNota cambio = cambioNota(String.valueOf(numero), nota, sesiones(String.valueOf(numero)));
        if (cambio == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La nota de la solicitud " + numero + " no tiene cambios por revisar");
        }
        String cambios = String.join("; ", cambio.cambios());
        haero.update("INSERT INTO quimio_nota_revisada (folio_solicitud, nota_hash, cambios, decision, usuario_id, fecha) VALUES (?, ?, ?, ?, ?, ?)",
                String.valueOf(numero), huella(nota), cambios.length() > 2000 ? cambios.substring(0, 2000) : cambios, decision,
                inventario.usuario(nombreUsuario).getId(), Timestamp.valueOf(LocalDateTime.now()));
        return solicitud(String.valueOf(numero), nombreUsuario);
    }

    /**
     * Una solicitud con su nota pasada a sugerencias de clave y lo que se surtió al paciente la vez
     * anterior. Si el folio ya salió de la copia (hoja vieja), se lee de Intelisis en ese momento.
     */
    public SolicitudQuimioDetalle solicitud(String folio, String nombreUsuario) {
        int numero = numeroDeFolio(folio);
        Usuario usuario = inventario.usuario(nombreUsuario);
        List<SolicitudQuimioDetalle> copia = haero.query("SELECT x.folio, x.fecha, x.fecha_requerida, x.estatus, x.expediente, x.paciente, "
                        + "x.servicio_solicita, x.medico, x.sesiones, x.ultima, x.diagnostico, x.notas, x.fecha_original, x.motivo_reprogramacion FROM ("
                        + SOLICITUDES_CON_SESIONES
                        + ") x WHERE x.folio = ?",
                (rs, n) -> new SolicitudQuimioDetalle(solicitud(rs), rs.getString(11), rs.getString(12), null, null), numero);
        SolicitudQuimioDetalle encontrada = copia.isEmpty() ? deIntelisisOLoSurtido(numero) : copia.get(0);
        // Quién vio los datos de qué paciente.
        QuimioConsulta consulta = new QuimioConsulta();
        consulta.setUsuario(usuario);
        consulta.setFolio(numero);
        consulta.setFecha(LocalDateTime.now());
        consultas.save(consulta);

        QuimioResponse anterior = cicloAnterior(encontrada.solicitud().expediente());
        Set<String> usadasAntes = new HashSet<>();
        if (anterior != null) {
            anterior.renglones().forEach(r -> {
                usadasAntes.add(r.claveIndicada());
                if (r.claveAlternativa() != null) usadasAntes.add(r.claveAlternativa());
            });
        }
        List<RenglonPorRevisar> porRevisar = LectorNotaQuimio.porRevisar(encontrada.notas(), farmacos()).stream()
                .map(p -> new RenglonPorRevisar(p.texto(), p.motivo())).toList();
        SesionesSolicitud previas = sesiones(String.valueOf(numero));
        List<MedicamentoEnNota> medicamentos = medicamentosEnNota(encontrada.notas(), usadasAntes);
        if (medicamentos.isEmpty() && !previas.sesiones().isEmpty()) {
            // Capturada a mano sin nota: se trabaja igual que las demás, con lo que ya se surtió como lista.
            medicamentos = surtidosComoNota(previas, c -> clave(c, false));
        }
        return new SolicitudQuimioDetalle(encontrada.solicitud(), encontrada.diagnostico(), encontrada.notas(),
                medicamentos, anterior,
                cambioNota(String.valueOf(numero), encontrada.notas(), previas), porRevisar,
                otrasEntregas(numero, encontrada.solicitud().expediente(), encontrada.notas()));
    }

    /** Lo indicado en las sesiones ya surtidas, como si viniera en la nota (un renglón por clave indicada). */
    static List<MedicamentoEnNota> surtidosComoNota(SesionesSolicitud previas, java.util.function.Function<String, ClaveSugerida> ficha) {
        Map<String, List<RenglonQuimioResponse>> porClave = new LinkedHashMap<>();
        previas.sesiones().forEach(s -> s.renglones().forEach(r -> porClave.computeIfAbsent(r.claveIndicada(), k -> new ArrayList<>()).add(r)));
        Set<String> nombres = new HashSet<>();
        List<MedicamentoEnNota> medicamentos = new ArrayList<>();
        porClave.forEach((indicada, renglones) -> {
            RenglonQuimioResponse ultimo = renglones.get(renglones.size() - 1);
            Set<String> claves = new java.util.LinkedHashSet<>(List.of(indicada));
            renglones.forEach(r -> claves.add(r.claveSurtida()));
            String nombre = String.join(" ", LectorNotaQuimio.palabrasFarmaco(ultimo.nombreIndicada()));
            if (nombre.isEmpty()) {
                nombre = ultimo.nombreIndicada();
            }
            // El nombre identifica el renglón en la pantalla: no se puede repetir.
            if (!nombres.add(nombre)) {
                nombre = nombre + " (" + indicada + ")";
            }
            String texto = ultimo.textoMedico() != null ? ultimo.textoMedico() : ultimo.nombreIndicada() + " · dosis " + ultimo.dosis();
            medicamentos.add(new MedicamentoEnNota(texto, nombre, ultimo.dosisCantidad(), ultimo.dosisUnidad(),
                    claves.stream().map(ficha).toList(), false, null, false, 1, false, null));
        });
        return medicamentos;
    }

    // Días hacia atrás en que se avisa si al paciente ya se le surtió quimio con otro folio.
    private static final int DIAS_OTRAS_ENTREGAS = 7;

    /**
     * Quimio entregada al mismo paciente en los últimos días con otro folio de solicitud: Oncología hace un folio
     * por sesión y a veces dos para el mismo día con la misma nota, y sin este aviso se surtiría dos veces.
     */
    private List<OtraEntregaQuimio> otrasEntregas(int folio, String expediente, String nota) {
        String exp = ServicioInventarioFarmacia.texto(expediente);
        if (exp == null) {
            return List.of();
        }
        Timestamp desde = Timestamp.valueOf(LocalDate.now().minusDays(DIAS_OTRAS_ENTREGAS).atStartOfDay());
        Map<Long, Object[]> preparaciones = new LinkedHashMap<>();
        Map<Long, String> folioEntrega = new HashMap<>();
        haero.query("""
                SELECT p.id, p.folio_solicitud, p.sesion, p.fecha, p.nota_medico, p.entrega_id
                FROM quimio_preparacion p
                WHERE (p.paciente_expediente = ? OR p.expediente_solicitud = ?) AND p.folio_solicitud <> ? AND p.fecha >= ?
                ORDER BY p.fecha DESC
                """, rs -> {
            preparaciones.put(rs.getLong(1), new Object[]{rs.getString(2), rs.getInt(3), rs.getTimestamp(4), rs.getString(5)});
            folioEntrega.put(rs.getLong(1), Entrega.folio(rs.getLong(6)));
        }, exp, exp, String.valueOf(folio), desde);
        if (preparaciones.isEmpty()) {
            return List.of();
        }
        Map<Long, List<String>> medicamentos = new HashMap<>();
        String marcas = String.join(",", java.util.Collections.nCopies(preparaciones.size(), "?"));
        haero.query("SELECT r.preparacion_id, r.clave_surtida, COALESCE(m.nombre_generico, ''), r.piezas FROM quimio_renglon r "
                + "LEFT JOIN medicamento m ON m.clave = r.clave_surtida WHERE r.no_surtido = 0 AND r.preparacion_id IN (" + marcas + ")", rs -> {
            String nombre = rs.getString(3);
            medicamentos.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(rs.getString(2) + " "
                    + (nombre.length() > 40 ? nombre.substring(0, 40) + "…" : nombre) + " · " + rs.getInt(4) + " pz");
        }, preparaciones.keySet().toArray());
        int huellaNota = huella(nota);
        List<OtraEntregaQuimio> lista = new ArrayList<>();
        preparaciones.forEach((id, p) -> lista.add(new OtraEntregaQuimio((String) p[0], (Integer) p[1], folioEntrega.get(id),
                ((Timestamp) p[2]).toLocalDateTime(), nota != null && !nota.isBlank() && huella((String) p[3]) == huellaNota,
                medicamentos.getOrDefault(id, List.of()))));
        return lista;
    }

    public EstadoQuimio estado() {
        List<Map<String, Object>> ultima = haero.queryForList(
                "SELECT TOP 1 estatus, error FROM quimio_sincronizacion WHERE estatus <> 'EN_CURSO' ORDER BY id DESC");
        List<Timestamp> fin = haero.queryForList("SELECT TOP 1 fin FROM quimio_sincronizacion WHERE estatus = 'OK' ORDER BY id DESC", Timestamp.class);
        Integer total = haero.queryForObject("SELECT COUNT(*) FROM quimio_solicitud", Integer.class);
        return new EstadoQuimio(conexion.disponible(), sincronizacion.estaEnCurso(),
                fin.isEmpty() || fin.get(0) == null ? null : fin.get(0).toLocalDateTime(),
                ultima.isEmpty() ? null : (String) ultima.get(0).get("estatus"),
                ultima.isEmpty() ? null : (String) ultima.get(0).get("error"), total == null ? 0 : total);
    }

    /** La solicitud con cuántas sesiones se han surtido de ella en SICOMED. */
    // fecha_requerida = la que manda: la última reprogramación (Oncología dio otra fecha) o la de Intelisis.
    private static final String SOLICITUDES_CON_SESIONES = """
            SELECT s.folio, s.fecha, COALESCE(CAST(rp.fecha_nueva AS DATETIME2), s.fecha_requerida) AS fecha_requerida, s.estatus,
                   s.expediente, s.paciente, s.servicio_solicita, s.diagnostico, s.notas, s.medico_usuario, s.medico, s.actualizado_en,
                   CASE WHEN rp.fecha_nueva IS NOT NULL THEN s.fecha_requerida END AS fecha_original, rp.motivo AS motivo_reprogramacion,
                   COALESCE(p.sesiones, 0) AS sesiones, p.ultima
            FROM quimio_solicitud s
            OUTER APPLY (SELECT TOP 1 r.fecha_nueva, r.motivo FROM quimio_reprogramacion r WHERE r.folio = s.folio ORDER BY r.id DESC) rp
            LEFT JOIN (SELECT folio_solicitud, COUNT(*) AS sesiones, MAX(fecha) AS ultima FROM quimio_preparacion GROUP BY folio_solicitud) p
                   ON p.folio_solicitud = CAST(s.folio AS VARCHAR(30))
            """;

    private static SolicitudQuimio solicitud(ResultSet rs) throws SQLException {
        return new SolicitudQuimio(rs.getInt(1), fecha(rs.getTimestamp(2)), fecha(rs.getTimestamp(3)), rs.getString(4), rs.getString(5),
                rs.getString(6), rs.getString(7), rs.getString(8), rs.getInt(9), fecha(rs.getTimestamp(10)), List.of(), 0,
                fecha(rs.getTimestamp("fecha_original")), rs.getString("motivo_reprogramacion"));
    }

    /**
     * El paciente no puede pasar el día programado: Farmacia llama a Oncología Médica y anota la nueva
     * fecha y el motivo. La solicitud sale de "Hoy" y aparece en la nueva fecha; Intelisis no se toca.
     */
    @Transactional
    public SolicitudQuimio reprogramar(String folio, ReprogramarQuimioRequest request, String nombreUsuario) {
        int numero = numeroDeFolio(folio);
        if (request == null || request.fechaNueva() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Elige la nueva fecha que dio Oncología Médica");
        }
        if (request.fechaNueva().isBefore(LocalDate.now())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La nueva fecha no puede ser antes de hoy");
        }
        String motivo = ServicioInventarioFarmacia.texto(request.motivo());
        if (motivo == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Escribe el motivo de la reprogramación");
        }
        if (motivo.length() > 300) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El motivo no puede pasar de 300 caracteres");
        }
        List<SolicitudQuimio> actual = haero.query("SELECT x.folio, x.fecha, x.fecha_requerida, x.estatus, x.expediente, x.paciente, "
                + "x.servicio_solicita, x.medico, x.sesiones, x.ultima, x.fecha_original, x.motivo_reprogramacion FROM ("
                + SOLICITUDES_CON_SESIONES + ") x WHERE x.folio = ?", (rs, n) -> solicitud(rs), numero);
        if (actual.isEmpty()) {
            // Del historial (años pasados): se copia de Intelisis para que aparezca en su nueva fecha.
            boolean copiada;
            try {
                copiada = sincronizacion.copiarSolicitud(numero);
            } catch (IllegalStateException | DataAccessException e) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Intelisis no respondió; no se pudo leer la solicitud " + numero);
            }
            if (!copiada) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No hay una solicitud de Oncología Médica o Reumatología con el folio " + numero + " en Intelisis");
            }
            actual = haero.query("SELECT x.folio, x.fecha, x.fecha_requerida, x.estatus, x.expediente, x.paciente, "
                    + "x.servicio_solicita, x.medico, x.sesiones, x.ultima, x.fecha_original, x.motivo_reprogramacion FROM ("
                    + SOLICITUDES_CON_SESIONES + ") x WHERE x.folio = ?", (rs, n) -> solicitud(rs), numero);
        }
        QuimioReprogramacion r = new QuimioReprogramacion();
        r.setFolio(numero);
        r.setFechaAnterior(actual.get(0).fechaRequerida());
        r.setFechaNueva(request.fechaNueva());
        r.setMotivo(motivo);
        r.setUsuario(inventario.usuario(nombreUsuario));
        r.setFecha(LocalDateTime.now());
        reprogramaciones.saveAndFlush(r);
        return haero.query("SELECT x.folio, x.fecha, x.fecha_requerida, x.estatus, x.expediente, x.paciente, "
                + "x.servicio_solicita, x.medico, x.sesiones, x.ultima, x.fecha_original, x.motivo_reprogramacion FROM ("
                + SOLICITUDES_CON_SESIONES + ") x WHERE x.folio = ?", (rs, n) -> solicitud(rs), numero).get(0);
    }

    /**
     * Datos de la hoja impresa "Solicitud de procedimiento" que no se copian de Intelisis (sexo, nacimiento, CURP, sesiones,
     * prioridad, portátil, procedimiento, cédula). Solo SELECT; si Intelisis no responde, la hoja sale con esos campos en blanco.
     */
    public Map<String, String> formatoImpresion(String folio) {
        int numero = numeroDeFolio(folio);
        Map<String, String> datos = new HashMap<>();
        JdbcTemplate intelisis = conexion.plantilla().orElse(null);
        if (intelisis == null) return datos;
        try {
            List<Map<String, Object>> sol = intelisis.queryForList("SELECT * FROM vsa_AuxTxSol WITH (NOLOCK) WHERE ID_AuxTxSol = ?", numero);
            if (sol.isEmpty()) return datos;
            Map<String, Object> s = sol.get(0);
            // Columnas reales (validadas en Intelisis el 29/11/2026): Prioridad True = urgente, EquipoPortatil 1 = portátil.
            poner(datos, "fechaSugerida", s, "FechaRequerida", "FechaAgendada");
            poner(datos, "prioridad", s, "Prioridad");
            poner(datos, "portatil", s, "EquipoPortatil");
            // Procedimiento y sesiones vienen del detalle de la solicitud (vsa_AuxTxSolD): el servicio pedido y su cantidad.
            List<Map<String, Object>> detalle = intelisis.queryForList("SELECT TOP 1 a.Descripcion1 AS Procedimiento, d.Cantidad AS Sesiones "
                    + "FROM vsa_AuxTxSolD d WITH (NOLOCK) LEFT JOIN Art a WITH (NOLOCK) ON a.Articulo = d.Articulo "
                    + "WHERE d.ID_AuxTxSol = ? AND d.CancelFecha IS NULL ORDER BY d.ID_AuxTxSolD", numero);
            if (!detalle.isEmpty()) {
                poner(datos, "procedimiento", detalle.get(0), "Procedimiento");
                poner(datos, "sesiones", detalle.get(0), "Sesiones");
            }
            poner(datos, "notas", s, "Notas");
            Object expKey = buscar(s, "ExpKey");
            if (expKey != null) {
                List<Map<String, Object>> cte = intelisis.queryForList("SELECT * FROM Cte WITH (NOLOCK) WHERE Cliente = ?", expKey);
                if (!cte.isEmpty()) {
                    poner(datos, "sexo", cte.get(0), "Sexo");
                    poner(datos, "fechaNacimiento", cte.get(0), "FechaNacimiento");
                    poner(datos, "curp", cte.get(0), "CURP");
                }
            }
            Object medico = buscar(s, "MedicoAdscrito");
            if (medico != null) {
                // La cédula y la especialidad están en Personal, ligada al usuario del médico (Usuario.Personal).
                List<Map<String, Object>> p = intelisis.queryForList("SELECT p.vsa_CedulaProfesional AS Cedula, p.vsa_Especialidad AS Especialidad "
                        + "FROM Usuario u WITH (NOLOCK) JOIN Personal p WITH (NOLOCK) ON p.Personal = u.Personal WHERE u.Usuario = ?", medico);
                if (!p.isEmpty()) {
                    poner(datos, "cedula", p.get(0), "Cedula");
                    poner(datos, "especialidad", p.get(0), "Especialidad");
                }
            }
        } catch (DataAccessException e) {
            log.warn("No se pudieron leer de Intelisis los datos de la hoja {}: {}", numero, e.getMostSpecificCause().getMessage());
        }
        return datos;
    }

    private static Object buscar(Map<String, Object> fila, String... columnas) {
        for (String c : columnas) {
            for (Map.Entry<String, Object> e : fila.entrySet()) {
                if (e.getKey().equalsIgnoreCase(c) && e.getValue() != null && !String.valueOf(e.getValue()).isBlank()) return e.getValue();
            }
        }
        return null;
    }

    private static void poner(Map<String, String> datos, String nombre, Map<String, Object> fila, String... columnas) {
        Object valor = buscar(fila, columnas);
        if (valor == null) return;
        String texto = valor instanceof java.util.Date d ? new java.sql.Date(d.getTime()).toLocalDate().toString() : String.valueOf(valor).strip();
        datos.put(nombre, texto);
    }

    /** De Intelisis; si ahí no aparece (o no responde) pero ya se surtió a mano, con lo que se guardó en SICOMED. */
    private SolicitudQuimioDetalle deIntelisisOLoSurtido(int folio) {
        try {
            return deIntelisis(folio);
        } catch (ResponseStatusException e) {
            SesionesSolicitud previas = sesiones(String.valueOf(folio));
            if (previas.sesiones().isEmpty()) {
                throw e;
            }
            return deLoSurtido(previas);
        }
    }

    /** Hoja con un folio que ya no está en la copia: se lee solo esa solicitud de Intelisis. */
    private SolicitudQuimioDetalle deIntelisis(int folio) {
        JdbcTemplate intelisis = conexion.plantilla().orElseThrow(() -> new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "No hay conexión con Intelisis para leer la solicitud " + folio + ". " + conexion.motivoNoDisponible()));
        List<Object[]> filas;
        try {
            filas = intelisis.query(ServicioSincronizacionQuimio.SELECT_SOLICITUD + " AND s.ID_AuxTxSol = ?",
                    (rs, n) -> ServicioSincronizacionQuimio.fila(rs), folio);
        } catch (DataAccessException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Intelisis no respondió; intenta de nuevo en un momento");
        }
        if (filas.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No hay una solicitud de Oncología Médica o Reumatología con el folio " + folio
                    + " en Intelisis (o está cancelada)");
        }
        Object[] f = filas.get(0);
        SesionesSolicitud previas = sesiones(String.valueOf(folio));
        LocalDateTime ultima = previas.sesiones().isEmpty() ? null : previas.sesiones().get(previas.sesiones().size() - 1).fecha();
        SolicitudQuimio s = new SolicitudQuimio(folio, fecha((Timestamp) f[1]), fecha((Timestamp) f[2]), (String) f[3], (String) f[4],
                (String) f[5], (String) f[6], (String) f[10], previas.sesiones().size(), ultima);
        return new SolicitudQuimioDetalle(s, (String) f[7], (String) f[8], null, null);
    }

    /** Lo último que se le surtió de quimioterapia al paciente (de cualquier solicitud). */
    private QuimioResponse cicloAnterior(String expediente) {
        if (expediente == null) {
            return null;
        }
        List<Long> ids = haero.queryForList("SELECT TOP 1 id FROM quimio_preparacion WHERE paciente_expediente = ? ORDER BY fecha DESC",
                Long.class, expediente);
        return ids.isEmpty() ? null : detalle(ids.get(0), null);
    }

    /** Los medicamentos de la nota con sus claves posibles: primero las que ya se usaron con el paciente y las que hay en Farmacia. */
    private List<MedicamentoEnNota> medicamentosEnNota(String notas, Set<String> usadasAntes) {
        if (notas == null || notas.isBlank()) {
            return List.of();
        }
        Map<String, Object[]> catalogo = new LinkedHashMap<>();
        haero.query("SELECT clave, nombre_generico, forma_farmaceutica, concentracion, presentacion, descripcion_completa FROM medicamento "
                        + "WHERE estatus IS NULL OR estatus <> 'BAJA'",
                rs -> {
                    catalogo.put(rs.getString(1), new Object[]{rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6)});
                });
        Map<String, Integer> existencias = new HashMap<>();
        haero.query("SELECT medicamento_clave, SUM(piezas) FROM farmacia_lote WHERE piezas > 0 AND caducidad >= ? GROUP BY medicamento_clave",
                rs -> {
                    existencias.put(rs.getString(1), rs.getInt(2));
                }, java.sql.Date.valueOf(LocalDate.now()));
        Map<String, List<String>> proveedores = proveedoresPorClave();
        Map<String, List<LoteVigente>> lotes = lotesVigentes(null);
        List<LectorNotaQuimio.Farmaco> farmacos = catalogo.entrySet().stream()
                .map(e -> new LectorNotaQuimio.Farmaco(e.getKey(), LectorNotaQuimio.palabrasFarmaco((String) e.getValue()[0])))
                .toList();

        Set<String> orales = new HashSet<>();
        catalogo.forEach((clave, m) -> {
            if (esOral((String) m[0], (String) m[1])) {
                orales.add(clave);
            }
        });

        List<MedicamentoEnNota> resultado = new ArrayList<>();
        for (LectorNotaQuimio.Hallazgo h : LectorNotaQuimio.leer(notas, farmacos)) {
            // Lo de quimioterapia.no-se-surten en tableta (dexametasona) no se surte aquí: se informa sin claves.
            String motivoNoSurte = motivoNoSurte(h, orales, noSeSurten);
            boolean tableta = motivoNoSurte != null;
            // Si va por boca se sugieren solo las tabletas o cápsulas; si no, solo las demás presentaciones.
            boolean oral = esTableta(h, orales);
            // Si la nota dice intravenoso / subcutáneo / inyectable, no se sugieren cremas, gotas, óvulos, parches…
            boolean inyectado = !oral && notaInyectable(h.texto());
            List<ClaveSugerida> claves = tableta ? List.of() : h.claves().stream().filter(clave -> oral == orales.contains(clave))
                    .filter(clave -> !inyectado || catalogo.get(clave) == null || !esNoInyectable(
                            (String) catalogo.get(clave)[0], (String) catalogo.get(clave)[1], (String) catalogo.get(clave)[4]))
                    .map(clave -> claveSugerida(clave, catalogo.get(clave), h.solucion(),
                    existencias.getOrDefault(clave, 0), usadasAntes.contains(clave), proveedores.getOrDefault(clave, List.of()),
                    lotes.getOrDefault(clave, List.of()))
            ).sorted(Comparator.comparing((ClaveSugerida c) -> !c.usadaAntes())
                    .thenComparing(c -> c.existencia() <= 0)
                    .thenComparing(c -> c.concentracion() == null)
                    .thenComparing(ClaveSugerida::clave))
                    .limit(MAXIMO_CLAVES_SUGERIDAS).toList();
            resultado.add(new MedicamentoEnNota(h.texto(), h.farmaco(), h.dosisCantidad(), h.dosisUnidad(), claves,
                    h.soloSiNoHay(), h.siNoHayDe(), h.solucion(), h.veces(), tableta, motivoNoSurte));
        }
        return resultado;
    }

    /**
     * Una clave con lo que trae cada pieza. m = {nombre, forma, concentración, presentación, descripción completa}.
     * En las soluciones (diluyentes y lavados) lo que importa son los ml de la bolsa ("Envase con 500 ml", en la
     * presentación o en la descripción), no los mg de la sal ni el "Cada 100 ml contienen" de la fórmula.
     */
    private static ClaveSugerida claveSugerida(String clave, Object[] m, boolean solucion, int existencia, boolean usadaAntes,
                                               List<String> proveedores, List<LoteVigente> lotes) {
        BigDecimal[] contenido = new BigDecimal[1];
        String unidad = null;
        if (solucion) {
            for (int i : new int[]{3, 0, 4}) {
                unidad = LectorNotaQuimio.volumenDeEnvase((String) m[i], contenido);
                if (unidad != null) {
                    break;
                }
            }
        }
        if (unidad == null && !solucion) {
            unidad = LectorNotaQuimio.contenido((String) m[2], contenido);
        }
        if (unidad == null && !solucion) {
            // Muchas claves solo traen la descripción: "Cada pluma precargada contiene: … 80 mg".
            unidad = LectorNotaQuimio.contenidoDeDescripcion((String) m[0], contenido);
        }
        return new ClaveSugerida(clave, (String) m[0], (String) m[1], (String) m[2], unidad == null ? null : contenido[0], unidad,
                existencia, usadaAntes, proveedores, lotes);
    }

    /**
     * "+ Agregar otro medicamento": la clave buscada por nombre con lo que trae cada pieza, su existencia y su
     * laboratorio, para calcular sola las piezas de lo que falta de la dosis. solucion = es para una bolsa de la nota.
     */
    public ClaveSugerida clave(String clave, boolean solucion) {
        String buscada = clave == null ? "" : clave.trim();
        List<Object[]> filas = haero.query(
                "SELECT nombre_generico, forma_farmaceutica, concentracion, presentacion, descripcion_completa FROM medicamento WHERE clave = ?",
                (rs, i) -> new Object[]{rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5)}, buscada);
        if (filas.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No existe la clave " + buscada);
        }
        Integer existencia = haero.queryForObject(
                "SELECT COALESCE(SUM(piezas), 0) FROM farmacia_lote WHERE medicamento_clave = ? AND piezas > 0 AND caducidad >= ?",
                Integer.class, buscada, java.sql.Date.valueOf(LocalDate.now()));
        return claveSugerida(buscada, filas.get(0), solucion, existencia == null ? 0 : existencia, false,
                proveedoresPorClave().getOrDefault(buscada, List.of()), lotesVigentes(buscada).getOrDefault(buscada, List.of()));
    }

    /**
     * Lotes vigentes en Farmacia (con piezas y sin caducar) de cada clave, del que caduca primero al último: el
     * primero es el que sale (FEFO). clave = null trae los de todas las claves.
     */
    private Map<String, List<LoteVigente>> lotesVigentes(String clave) {
        Map<String, List<LoteVigente>> lotes = new HashMap<>();
        List<Object> parametros = new ArrayList<>();
        parametros.add(java.sql.Date.valueOf(LocalDate.now()));
        String filtro = "";
        if (clave != null) {
            filtro = " AND medicamento_clave = ?";
            parametros.add(clave);
        }
        haero.query("SELECT medicamento_clave, numero_lote, caducidad, piezas FROM farmacia_lote WHERE piezas > 0 AND caducidad >= ?"
                        + filtro + " ORDER BY medicamento_clave, caducidad, numero_lote",
                rs -> {
                    java.sql.Date caducidad = rs.getDate(3);
                    lotes.computeIfAbsent(rs.getString(1), k -> new ArrayList<>()).add(
                            new LoteVigente(rs.getString(2), caducidad == null ? null : caducidad.toLocalDate(), rs.getInt(4)));
                }, parametros.toArray());
        return lotes;
    }

    /** Laboratorio (proveedor) de cada clave, según los códigos de barras dados de alta. */
    private Map<String, List<String>> proveedoresPorClave() {
        Map<String, List<String>> proveedores = new HashMap<>();
        haero.query("SELECT DISTINCT medicamento_clave, UPPER(LTRIM(RTRIM(proveedor))) FROM codigo_barras WHERE NULLIF(LTRIM(proveedor), '') IS NOT NULL",
                rs -> {
                    proveedores.computeIfAbsent(rs.getString(1), k -> new ArrayList<>()).add(rs.getString(2));
                });
        return proveedores;
    }

    private Medicamento medicamento(String clave) {
        return clave == null ? null : em.getReference(Medicamento.class, clave);
    }

    private static int numeroDeFolio(String folio) {
        String limpio = obligatorio(folio, "Escribe el folio de la solicitud");
        if (!limpio.matches("\\d{1,9}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El folio de la solicitud es un número (el que trae la hoja impresa)");
        }
        return Integer.parseInt(limpio);
    }

    private static LocalDateTime fecha(Timestamp t) {
        return t == null ? null : t.toLocalDateTime();
    }

    /** Lo que ya se surtió de una solicitud (vacío si es la primera vez). */
    public SesionesSolicitud sesiones(String folio) {
        String limpio = obligatorio(folio, "Escribe el folio de la solicitud");
        List<Long> ids = haero.queryForList("SELECT id FROM quimio_preparacion WHERE folio_solicitud = ? ORDER BY sesion", Long.class, limpio);
        // Con lo entregado y lo devuelto de cada sesión: lo ya surtido no se vuelve a dar en la misma
        // solicitud, salvo que el paciente lo haya devuelto (Devoluciones, HU34).
        List<QuimioResponse> sesiones = ids.stream().map(id -> detalle(id, partidasDeSesion(id))).toList();
        QuimioResponse primera = sesiones.isEmpty() ? null : sesiones.get(0);
        return new SesionesSolicitud(limpio, primera == null ? null : primera.pacienteExpediente(),
                primera == null ? null : primera.pacienteNombre(), sesiones);
    }

    @Transactional
    public QuimioResponse registrar(RegistrarQuimioRequest request, String nombreUsuario) {
        Usuario surtio = inventario.usuario(nombreUsuario);
        String folio = obligatorio(request.folio(), "Escribe el folio de la solicitud de procedimiento");
        if (folio.length() > 30) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El folio no puede pasar de 30 caracteres");
        }
        String expedienteSolicitud = obligatorio(request.expedienteSolicitud(), "Escribe el expediente que trae la solicitud");

        // 1. El paciente se confirma en Intelisis; se guarda el nombre como está allá. Si Intelisis no
        //    responde, Farmacia lo confirma con el expediente físico y lo justifica.
        if (request.paciente() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Verifica al paciente en Intelisis");
        }
        String expediente = obligatorio(request.paciente().expediente(), "Verifica al paciente en Intelisis");
        String justificacionSinIntelisis = ServicioInventarioFarmacia.texto(request.justificacionSinIntelisis());
        boolean sinIntelisis = false;
        PacienteResponse paciente;
        try {
            paciente = pacientesIntelisis.buscar(expediente, null, null).stream()
                    .filter(p -> expediente.equalsIgnoreCase(p.getExpediente())).findFirst()
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "El expediente " + expediente + " no existe en Intelisis"));
        } catch (ResponseStatusException e) {
            if (e.getStatusCode().value() != HttpStatus.SERVICE_UNAVAILABLE.value()) {
                throw e;
            }
            if (justificacionSinIntelisis == null) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Intelisis no responde. Confirma al paciente con el expediente "
                        + "físico y escribe cómo lo confirmaste para registrar sin Intelisis");
            }
            String nombre = obligatorio(request.paciente().nombre(), "Escribe el nombre del paciente como viene en el expediente físico");
            paciente = new PacienteResponse(nombre, expediente, ServicioInventarioFarmacia.texto(request.paciente().curp()));
            sinIntelisis = true;
        }
        boolean corregido = !expediente.equalsIgnoreCase(expedienteSolicitud);
        String nombreSolicitud = ServicioInventarioFarmacia.texto(request.nombreSolicitud());
        String justificacion = ServicioInventarioFarmacia.texto(request.justificacionPaciente());
        if (!corregido && nombreSolicitud != null && !nombresCoinciden(nombreSolicitud, paciente.getNombre()) && justificacion == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El nombre de la solicitud (" + nombreSolicitud
                    + ") no coincide con el del expediente (" + paciente.getNombre() + "). Busca al paciente correcto o justifica");
        }
        if (sinIntelisis) {
            justificacion = "Sin Intelisis: " + justificacionSinIntelisis + (justificacion != null ? " · " + justificacion : "");
        }
        if (justificacion != null && justificacion.length() > 300) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La justificación no puede pasar de 300 caracteres");
        }

        // 2. Sesión: una solicitud puede surtirse varias veces (ciclos), siempre al mismo paciente.
        SesionesSolicitud anteriores = sesiones(folio);
        if (anteriores.pacienteExpediente() != null && !anteriores.pacienteExpediente().equalsIgnoreCase(paciente.getExpediente())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La solicitud " + folio + " ya se surtió al expediente "
                    + anteriores.pacienteExpediente() + " (" + anteriores.pacienteNombre() + "); no puede ser de otro paciente");
        }
        int sesion = anteriores.sesiones().size() + 1;

        // 3. Lo indicado ya en clave; se surte la principal o la alternativa.
        List<RenglonQuimioRequest> renglones = request.renglones() == null ? List.of() : request.renglones();
        if (renglones.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Pasa a clave al menos un medicamento de la indicación");
        }
        Map<String, Integer> piezasPorClave = new LinkedHashMap<>();
        List<CajaEntregaRequest> cajas = new ArrayList<>();
        List<Object[]> filas = new ArrayList<>();
        Map<String, String> noSurtidas = new LinkedHashMap<>();
        Set<String> surtidas = new java.util.HashSet<>();
        for (RenglonQuimioRequest renglon : renglones) {
            String indicada = inventario.medicamento(renglon.clave()).getClave();
            String alternativa = ServicioInventarioFarmacia.texto(renglon.alternativa()) == null ? null
                    : inventario.medicamento(renglon.alternativa()).getClave();
            if (renglon.usarAlternativa() && alternativa == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La clave " + indicada + " no tiene alternativa indicada");
            }
            String surtida = renglon.usarAlternativa() ? alternativa : indicada;
            String dosis = obligatorio(renglon.dosis(), "Escribe la dosis indicada de " + indicada);
            if (dosis.length() > 100) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La dosis de " + indicada + " no puede pasar de 100 caracteres");
            }
            if (renglon.piezas() == null || renglon.piezas() <= 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indica las piezas a surtir de " + surtida);
            }
            // No se surte (sin existencia, o no se maneja y el paciente lo compra): queda con su motivo y se entrega lo demás.
            boolean noSurtido = renglon.noSurtido();
            String motivoNoSurtido = null;
            if (noSurtido) {
                motivoNoSurtido = obligatorio(renglon.motivoNoSurtido(), "Indica por qué no se surte " + surtida);
                if (motivoNoSurtido.length() > 200) {
                    motivoNoSurtido = motivoNoSurtido.substring(0, 200);
                }
            }
            // Alternativa con existencia de la principal: debe decir por qué.
            String motivoAlternativa = ServicioInventarioFarmacia.texto(renglon.motivoAlternativa());
            if (!noSurtido && renglon.usarAlternativa() && motivoAlternativa == null && existencia(indicada) >= renglon.piezas()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Hay existencia de " + indicada
                        + ": escribe por qué se surte la alternativa " + alternativa);
            }
            if (motivoAlternativa != null && motivoAlternativa.length() > 300) {
                motivoAlternativa = motivoAlternativa.substring(0, 300);
            }
            // Dosis contra lo que trae cada frasco: lo que sobra y qué se hace con ello.
            BigDecimal cantidad = renglon.dosisCantidad();
            BigDecimal porPieza = renglon.contenidoPorPieza();
            String unidad = ServicioInventarioFarmacia.texto(renglon.dosisUnidad());
            String destino = renglon.destinoSobrante() == null ? null : renglon.destinoSobrante().trim().toUpperCase(Locale.ROOT);
            if (cantidad != null && porPieza != null && !noSurtido) {
                if (cantidad.signum() <= 0 || porPieza.signum() <= 0) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La dosis y el contenido por frasco de " + surtida + " deben ser mayores a cero");
                }
                BigDecimal disponible = porPieza.multiply(BigDecimal.valueOf(renglon.piezas()));
                // Lo que falta puede salir de un remanente guardado (REMANENTE); no se lleva la cuenta del remanente.
                if (disponible.compareTo(cantidad) < 0 && !REMANENTE.equals(destino)) {
                    int minimo = cantidad.divide(porPieza, 0, RoundingMode.CEILING).intValue();
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Con " + renglon.piezas() + " piezas de " + surtida
                            + " no alcanza la dosis de " + cantidad.stripTrailingZeros().toPlainString() + " " + (unidad == null ? "" : unidad)
                            + ": se necesitan al menos " + minimo + ", o marca que el resto sale de un remanente guardado");
                }
                // Set.of(...).contains(null) truena: sin destino se pide igual que con uno que no existe.
                if (disponible.compareTo(cantidad) > 0 && (destino == null || !DESTINOS_SOBRANTE.contains(destino))) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Sobra parte de un frasco de " + surtida
                            + ": indica si se desecha (merma) o se guarda (resguardo)");
                }
                if (disponible.compareTo(cantidad) == 0) {
                    destino = null;
                }
            } else {
                destino = null;
            }
            if (unidad != null && unidad.length() > 10) {
                unidad = unidad.substring(0, 10);
            }
            String texto = ServicioInventarioFarmacia.texto(renglon.textoMedico());
            if (texto != null && texto.length() > 300) {
                texto = texto.substring(0, 300);
            }
            piezasPorClave.merge(surtida, renglon.piezas(), Integer::sum);
            String motivoParcial = noSurtido ? null : ServicioInventarioFarmacia.texto(renglon.motivoParcial());
            if (motivoParcial != null && motivoParcial.length() > 200) {
                motivoParcial = motivoParcial.substring(0, 200);
            }
            List<LoteEscaneado> escaneados = renglon.lotes() == null ? List.of() : renglon.lotes();
            if (noSurtido) {
                noSurtidas.put(surtida, motivoNoSurtido);
            } else if (escaneados.isEmpty()) {
                surtidas.add(surtida);
                CajaEntregaRequest caja = new CajaEntregaRequest();
                caja.setClave(surtida);
                caja.setLote(ServicioInventarioFarmacia.texto(renglon.lote()));
                caja.setPiezas(renglon.piezas());
                cajas.add(caja);
            } else {
                surtidas.add(surtida);
                // Escaneo continuo: una caja por lote, con las piezas escaneadas de cada uno.
                int escaneadas = 0;
                for (LoteEscaneado l : escaneados) {
                    if (l.piezas() == null || l.piezas() <= 0) {
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Las piezas escaneadas de " + surtida + " deben ser mayores a cero");
                    }
                    escaneadas += l.piezas();
                    // Un código nuevo queda ligado a la clave (como en las demás pantallas de Farmacia).
                    inventario.aprenderCodigo(ServicioInventarioFarmacia.texto(l.codigo()), inventario.medicamento(surtida));
                    CajaEntregaRequest caja = new CajaEntregaRequest();
                    caja.setClave(surtida);
                    caja.setLote(ServicioInventarioFarmacia.texto(l.lote()));
                    caja.setPiezas(l.piezas());
                    cajas.add(caja);
                }
                // Menos piezas solo como surtido parcial, con su motivo; lo que falta queda pendiente en la receta.
                if (escaneadas > renglon.piezas() || (escaneadas < renglon.piezas() && motivoParcial == null)) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "De " + surtida + " se escanearon " + escaneadas
                            + " piezas y la indicación pide " + renglon.piezas()
                            + (escaneadas < renglon.piezas() ? ": si se surte incompleto, márcalo como parcial y escribe por qué" : ""));
                }
                if (escaneadas == renglon.piezas()) {
                    motivoParcial = null;
                }
            }
            filas.add(new Object[]{texto, indicada, alternativa, surtida, dosis, renglon.piezas(), motivoAlternativa,
                    cantidad, unidad, porPieza, noSurtido ? null : destino, noSurtido, motivoNoSurtido, motivoParcial});
        }
        // Lo ya entregado en otra sesión de la misma solicitud no se vuelve a dar, salvo que el paciente
        // lo haya devuelto (se registra en Devoluciones y entonces se libera).
        Map<String, Integer> sinDevolver = new HashMap<>();
        for (QuimioResponse previa : anteriores.sesiones()) {
            for (PartidaEntregadaResponse p : previa.partidas() == null ? List.<PartidaEntregadaResponse>of() : previa.partidas()) {
                sinDevolver.merge(p.getClave(), p.getEntregada() - p.getDevuelta(), Integer::sum);
            }
        }
        // Lo surtido incompleto en otra sesión sí se puede completar.
        Set<String> parciales = new HashSet<>(haero.queryForList("SELECT DISTINCT r.clave_surtida FROM quimio_preparacion p "
                + "JOIN quimio_renglon r ON r.preparacion_id = p.id WHERE p.folio_solicitud = ? AND r.motivo_parcial IS NOT NULL", String.class, folio));
        // Tratamiento de varios días o por ciclo ("DIA 1, DIA 2 Y 3", "POR 5 DIAS"): el paciente regresa otro día por la
        // misma solicitud. Con "otro día del tratamiento" se vuelve a dar lo entregado en un día anterior; el mismo día no.
        LocalDate diaDelSurtido = request.fecha() != null ? request.fecha() : LocalDate.now();
        Map<String, LocalDate> ultimoDia = ultimoDiaEntregado(folio);
        String justificacionRepetida = ServicioInventarioFarmacia.texto(request.justificacionRepetida());
        if (justificacionRepetida != null && justificacionRepetida.length() > 300) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La justificación para surtir otra vez no puede pasar de 300 caracteres");
        }
        boolean seRepitio = false;
        for (String clave : surtidas) {
            if (sinDevolver.getOrDefault(clave, 0) > 0 && !parciales.contains(clave)) {
                LocalDate ultimo = ultimoDia.get(clave);
                boolean diaAnterior = ultimo != null && ultimo.isBefore(diaDelSurtido);
                if (request.otroDiaDelTratamiento() && diaAnterior) {
                    continue;
                }
                if (justificacionRepetida != null) {
                    seRepitio = true;
                    continue;
                }
                throw new ResponseStatusException(HttpStatus.CONFLICT, "La clave " + clave + " ya se entregó "
                        + (diaAnterior ? "el " + ultimo.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy")) : "este mismo día")
                        + " en otra sesión de la solicitud " + folio + " y no se ha devuelto. "
                        + (diaAnterior ? "Si la indicación es de varios días o por ciclo y hoy toca otra dosis, marca «Es otro día del tratamiento»"
                                : "Si hay que cambiarla, registra primero la devolución")
                        + ", o escribe la justificación y da «Permitir surtir otra vez».");
            }
        }
        for (String clave : noSurtidas.keySet()) {
            if (surtidas.contains(clave)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La clave " + clave
                        + " está en dos renglones, uno surtido y otro no: déjala en uno solo");
            }
        }

        RegistrarEntregaRequest entrega = new RegistrarEntregaRequest();
        entrega.setFolioReceta(PREFIJO_FOLIO + folio + "-S" + sesion);
        entrega.setFecha(request.fecha());
        PacienteRequest datosPaciente = new PacienteRequest();
        datosPaciente.setNombre(paciente.getNombre());
        datosPaciente.setExpediente(paciente.getExpediente());
        datosPaciente.setCurp(paciente.getCurp());
        entrega.setPaciente(datosPaciente);
        List<ClaveRecetaRequest> claves = new ArrayList<>();
        // Quimio no bloquea dar de más (la pantalla avisa que descuadra): lo indicado sube a lo que de verdad se entrega.
        Map<String, Integer> enCajas = new HashMap<>();
        cajas.forEach(caja -> enCajas.merge(caja.getClave(), caja.getPiezas(), Integer::sum));
        piezasPorClave.forEach((clave, piezas) -> {
            ClaveRecetaRequest c = new ClaveRecetaRequest();
            c.setClave(clave);
            c.setPiezasIndicadas(Math.max(piezas, enCajas.getOrDefault(clave, 0)));
            // Como en ventanilla (HU29): la clave queda "no dispensada" con su motivo en la receta.
            if (noSurtidas.containsKey(clave)) {
                c.setNoDispensada(true);
                c.setMotivo(noSurtidas.get(clave));
            }
            claves.add(c);
        });
        entrega.setClaves(claves);
        entrega.setCajas(cajas);
        // Sin piezas surtidas no hay entrega, y la preparación la necesita (entrega_id es obligatorio).
        if (cajas.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Marca al menos un medicamento como surtido para registrar la quimioterapia");
        }
        EntregaResponse registrada = servicioEntregas.registrar(entrega, nombreUsuario);
        // Queda quién, cuándo (los de la entrega) y por qué se volvió a surtir, como en Ventanilla.
        if (seRepitio) {
            haero.update("UPDATE farmacia_entrega SET justificacion_repetida = ? WHERE id = ?", justificacionRepetida, registrada.getId());
        }

        String nota = ServicioInventarioFarmacia.texto(request.notaMedico());
        if (nota != null && nota.length() > 2000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La nota del médico no puede pasar de 2000 caracteres");
        }
        QuimioPreparacion preparacion = new QuimioPreparacion();
        preparacion.setFolioSolicitud(folio);
        preparacion.setSesion(sesion);
        preparacion.setExpedienteSolicitud(expedienteSolicitud);
        preparacion.setNombreSolicitud(nombreSolicitud);
        preparacion.setPacienteExpediente(paciente.getExpediente());
        preparacion.setPacienteNombre(paciente.getNombre());
        preparacion.setPacienteCurp(ServicioEntregas.curpCompleta(paciente.getCurp()));
        preparacion.setExpedienteCorregido(corregido);
        preparacion.setJustificacionPaciente(justificacion);
        preparacion.setSinIntelisis(sinIntelisis);
        preparacion.setNotaMedico(nota);
        preparacion.setEntrega(em.getReference(Entrega.class, registrada.getId()));
        preparacion.setSurtio(surtio);
        preparacion.setFecha(LocalDateTime.now());
        preparaciones.save(preparacion);
        for (Object[] fila : filas) {
            QuimioRenglon r = new QuimioRenglon();
            r.setPreparacion(preparacion);
            r.setTextoMedico((String) fila[0]);
            r.setClaveIndicada(medicamento((String) fila[1]));
            r.setClaveAlternativa(medicamento((String) fila[2]));
            r.setClaveSurtida(medicamento((String) fila[3]));
            r.setDosis((String) fila[4]);
            r.setPiezas((Integer) fila[5]);
            r.setMotivoAlternativa((String) fila[6]);
            r.setDosisCantidad((BigDecimal) fila[7]);
            r.setDosisUnidad((String) fila[8]);
            r.setContenidoPorPieza((BigDecimal) fila[9]);
            r.setDestinoSobrante((String) fila[10]);
            r.setNoSurtido((Boolean) fila[11]);
            r.setMotivoNoSurtido((String) fila[12]);
            r.setMotivoParcial((String) fila[13]);
            renglonesQuimio.save(r);
        }
        // El detalle se arma con SQL: se escribe ya lo guardado para que lo vea.
        renglonesQuimio.flush();
        Long id = preparacion.getId();
        return detalle(id, registrada.getPartidas());
    }

    /**
     * Quimioterapias surtidas, las más recientes primero. dia: solo las de ese día (todas); buscar: folio
     * de la solicitud, expediente o nombre del paciente. Sin filtros, las últimas 30.
     */
    public List<QuimioResponse> recientes(LocalDate dia, String buscar) {
        StringBuilder sql = new StringBuilder("SELECT TOP 200 id, folio_solicitud, paciente_expediente, paciente_nombre FROM quimio_preparacion WHERE 1 = 1");
        List<Object> parametros = new ArrayList<>();
        if (dia != null) {
            sql.append(" AND fecha >= ? AND fecha < ?");
            parametros.add(Timestamp.valueOf(dia.atStartOfDay()));
            parametros.add(Timestamp.valueOf(dia.plusDays(1).atStartOfDay()));
        }
        String texto = ServicioInventarioFarmacia.texto(buscar);
        if (texto != null) {
            sql.append(" AND (folio_solicitud = ? OR paciente_expediente = ? OR ");
            parametros.add(texto);
            parametros.add(texto);
            sql.append(NombrePaciente.algunPar("paciente_nombre", texto, parametros)).append(")");
        }
        sql.append(" ORDER BY fecha DESC");
        List<Long> ids = haero.query(sql.toString(), (rs, n) -> texto == null || texto.equals(rs.getString(2)) || texto.equals(rs.getString(3))
                        || NombrePaciente.contiene(rs.getString(4), texto) ? rs.getLong(1) : null, parametros.toArray())
                .stream().filter(java.util.Objects::nonNull).toList();
        if (dia == null && texto == null && ids.size() > 30) {
            ids = ids.subList(0, 30);
        }
        return ids.stream().map(id -> detalle(id, null)).toList();
    }

    /** Piezas vigentes de la clave en el estante de Farmacia. */
    private int existencia(String clave) {
        Integer piezas = haero.queryForObject("SELECT COALESCE(SUM(piezas), 0) FROM farmacia_lote WHERE medicamento_clave = ? AND caducidad >= ?",
                Integer.class, clave, java.sql.Date.valueOf(LocalDate.now()));
        return piezas == null ? 0 : piezas;
    }

    /**
     * Por clave, el último día en que se entregó (y no se ha devuelto todo) en la solicitud. Es el día de la entrega
     * de Farmacia (el que se eligió como "fecha del surtido"), no el momento en que se capturó.
     */
    private Map<String, LocalDate> ultimoDiaEntregado(String folio) {
        Map<String, LocalDate> dias = new HashMap<>();
        haero.query("""
                SELECT l.medicamento_clave, MAX(CAST(e.fecha AS date))
                FROM quimio_preparacion q
                JOIN farmacia_entrega e ON e.id = q.entrega_id
                JOIN farmacia_entrega_partida p ON p.entrega_id = e.id
                JOIN farmacia_lote l ON l.id = p.farmacia_lote_id
                WHERE q.folio_solicitud = ? AND p.piezas - p.piezas_devueltas > 0
                GROUP BY l.medicamento_clave
                """, rs -> {
            java.sql.Date dia = rs.getDate(2);
            if (dia != null) {
                dias.put(rs.getString(1), dia.toLocalDate());
            }
        }, folio);
        return dias;
    }

    /** Partidas entregadas en una sesión de quimio, con las piezas que el paciente ya devolvió. */
    private List<PartidaEntregadaResponse> partidasDeSesion(Long preparacionId) {
        return haero.query("""
                SELECT p.id, l.medicamento_clave, m.nombre_generico, l.numero_lote, l.caducidad, p.piezas, p.piezas_devueltas
                FROM quimio_preparacion q
                JOIN farmacia_entrega_partida p ON p.entrega_id = q.entrega_id
                JOIN farmacia_lote l ON l.id = p.farmacia_lote_id
                JOIN medicamento m ON m.clave = l.medicamento_clave
                WHERE q.id = ? ORDER BY p.id
                """, (rs, n) -> new PartidaEntregadaResponse(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getDate(5).toLocalDate(), rs.getInt(6), rs.getInt(7)), preparacionId);
    }

    private QuimioResponse detalle(Long id, List<PartidaEntregadaResponse> partidas) {
        List<RenglonQuimioResponse> renglones = haero.query("""
                SELECT r.texto_medico, r.clave_indicada, r.clave_alternativa, r.clave_surtida, m.nombre_generico, r.dosis, r.piezas,
                       r.motivo_alternativa, r.dosis_cantidad, r.dosis_unidad, r.contenido_por_pieza, r.destino_sobrante,
                       mi.nombre_generico, ma.nombre_generico, r.no_surtido, r.motivo_no_surtido, r.motivo_parcial
                FROM quimio_renglon r JOIN medicamento m ON m.clave = r.clave_surtida
                JOIN medicamento mi ON mi.clave = r.clave_indicada
                LEFT JOIN medicamento ma ON ma.clave = r.clave_alternativa
                WHERE r.preparacion_id = ? ORDER BY r.id
                """, (rs, n) -> {
            BigDecimal cantidad = rs.getBigDecimal(9);
            BigDecimal porPieza = rs.getBigDecimal(11);
            BigDecimal sobrante = cantidad != null && porPieza != null
                    ? porPieza.multiply(BigDecimal.valueOf(rs.getInt(7))).subtract(cantidad).stripTrailingZeros() : null;
            return new RenglonQuimioResponse(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                    rs.getString(6), rs.getInt(7), rs.getString(8), cantidad, rs.getString(10), porPieza, sobrante, rs.getString(12),
                    rs.getString(13), rs.getString(14), rs.getBoolean(15), rs.getString(16), rs.getString(17));
        }, id);
        return haero.query("""
                SELECT p.id, p.folio_solicitud, p.sesion, p.expediente_solicitud, p.paciente_nombre, p.paciente_expediente, p.expediente_corregido,
                       p.justificacion_paciente, p.sin_intelisis, p.nota_medico, p.entrega_id, p.fecha, us.nombre_completo, uv.nombre_completo
                FROM quimio_preparacion p JOIN usuario us ON us.id = p.surtio_id LEFT JOIN usuario uv ON uv.id = p.verifico_id
                WHERE p.id = ?
                """, (rs, n) -> new QuimioResponse(rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getString(4), rs.getString(5),
                rs.getString(6), rs.getBoolean(7), rs.getString(8), rs.getBoolean(9), rs.getString(10), Entrega.folio(rs.getLong(11)),
                rs.getTimestamp(12).toLocalDateTime(), rs.getString(13), rs.getString(14), renglones, partidas), id).get(0);
    }

    /** Coinciden si al menos dos palabras (nombre y apellido) están en los dos, sin acentos. */
    static boolean nombresCoinciden(String solicitud, String intelisis) {
        List<String> deSolicitud = palabras(solicitud);
        Set<String> deIntelisis = new HashSet<>(palabras(intelisis));
        long comunes = deSolicitud.stream().filter(deIntelisis::contains).count();
        return comunes >= Math.min(2, deSolicitud.size());
    }

    private static List<String> palabras(String nombre) {
        if (nombre == null) {
            return List.of();
        }
        String limpio = Normalizer.normalize(nombre, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toUpperCase(Locale.ROOT).replaceAll("[^A-Z ]", " ");
        return Arrays.stream(limpio.split("\\s+")).filter(p -> p.length() > 1).toList();
    }

    private static String obligatorio(String valor, String mensaje) {
        String limpio = ServicioInventarioFarmacia.texto(valor);
        if (limpio == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, mensaje);
        }
        return limpio;
    }
}
