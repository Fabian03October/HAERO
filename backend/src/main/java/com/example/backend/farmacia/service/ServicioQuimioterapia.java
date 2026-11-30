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
import com.example.backend.farmacia.dto.QuimioterapiaDtos.ClaveSugerida;
import com.example.backend.farmacia.dto.QuimioterapiaDtos.EstadoQuimio;
import com.example.backend.farmacia.dto.QuimioterapiaDtos.LoteEscaneado;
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
import java.util.Collection;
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
        return conMedicamentos(lista, notas);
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
        int conPendientes = contar(CON_PENDIENTES);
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

    private List<LectorNotaQuimio.Farmaco> farmacos() {
        if (farmacosEnMemoria == null || System.currentTimeMillis() - farmacosLeidosEn > 10 * 60 * 1000) {
            farmacosEnMemoria = haero.query("SELECT clave, nombre_generico FROM medicamento WHERE estatus IS NULL OR estatus <> 'BAJA'",
                    (rs, n) -> new LectorNotaQuimio.Farmaco(rs.getString(1), LectorNotaQuimio.palabrasFarmaco(rs.getString(2))));
            farmacosLeidosEn = System.currentTimeMillis();
            notasLeidas.clear();
        }
        return farmacosEnMemoria;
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
        List<SolicitudQuimio> resultado = new ArrayList<>();
        for (SolicitudQuimio s : lista) {
            String folio = String.valueOf(s.folio());
            Set<String> entregado = entregadas.getOrDefault(folio, Set.of());
            Set<String> pendiente = noSurtidas.getOrDefault(folio, Set.of());
            List<MedicamentoLista> medicamentos = new ArrayList<>();
            int pendientes = 0;
            for (LectorNotaQuimio.Hallazgo h : hallazgos(s.folio(), notas.get(s.folio()))) {
                if (h.soloSiNoHay() || h.solucion()) {
                    continue; // Las alternativas por desabasto y las soluciones no cuentan como medicamento de la lista.
                }
                String estado = h.claves().stream().anyMatch(entregado::contains) ? "ENTREGADO"
                        : h.claves().stream().anyMatch(pendiente::contains) ? "PENDIENTE" : "POR_SURTIR";
                if ("PENDIENTE".equals(estado)) {
                    pendientes++;
                }
                medicamentos.add(new MedicamentoLista(h.farmaco(), estado));
            }
            resultado.add(new SolicitudQuimio(s.folio(), s.fecha(), s.fechaRequerida(), s.estatus(), s.expediente(), s.paciente(),
                    s.servicioSolicita(), s.medico(), s.sesionesSurtidas(), s.ultimaSesion(), medicamentos, pendientes,
                    s.fechaOriginal(), s.motivoReprogramacion()));
        }
        return resultado;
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
        SolicitudQuimioDetalle encontrada = copia.isEmpty() ? deIntelisis(numero) : copia.get(0);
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
        return new SolicitudQuimioDetalle(encontrada.solicitud(), encontrada.diagnostico(), encontrada.notas(),
                medicamentosEnNota(encontrada.notas(), usadasAntes), anterior);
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
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No hay una solicitud de Oncología Médica con el folio " + numero + " en Intelisis");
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
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No hay una solicitud de Oncología Médica con el folio " + folio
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
        haero.query("SELECT clave, nombre_generico, forma_farmaceutica, concentracion FROM medicamento WHERE estatus IS NULL OR estatus <> 'BAJA'",
                rs -> {
                    catalogo.put(rs.getString(1), new Object[]{rs.getString(2), rs.getString(3), rs.getString(4)});
                });
        Map<String, Integer> existencias = new HashMap<>();
        haero.query("SELECT medicamento_clave, SUM(piezas) FROM farmacia_lote WHERE piezas > 0 AND caducidad > ? GROUP BY medicamento_clave",
                rs -> {
                    existencias.put(rs.getString(1), rs.getInt(2));
                }, java.sql.Date.valueOf(LocalDate.now()));
        Map<String, List<String>> proveedores = proveedoresPorClave();
        List<LectorNotaQuimio.Farmaco> farmacos = catalogo.entrySet().stream()
                .map(e -> new LectorNotaQuimio.Farmaco(e.getKey(), LectorNotaQuimio.palabrasFarmaco((String) e.getValue()[0])))
                .toList();

        List<MedicamentoEnNota> resultado = new ArrayList<>();
        for (LectorNotaQuimio.Hallazgo h : LectorNotaQuimio.leer(notas, farmacos)) {
            List<ClaveSugerida> claves = h.claves().stream().map(clave -> {
                Object[] m = catalogo.get(clave);
                BigDecimal[] contenido = new BigDecimal[1];
                String unidad = LectorNotaQuimio.contenido((String) m[2], contenido);
                if (unidad == null) {
                    // Muchas claves solo traen la descripción: "Cada pluma precargada contiene: … 80 mg".
                    unidad = LectorNotaQuimio.contenidoDeDescripcion((String) m[0], contenido);
                }
                return new ClaveSugerida(clave, (String) m[0], (String) m[1], (String) m[2], contenido[0], unidad,
                        existencias.getOrDefault(clave, 0), usadasAntes.contains(clave), proveedores.getOrDefault(clave, List.of()));
            }).sorted(Comparator.comparing((ClaveSugerida c) -> !c.usadaAntes())
                    .thenComparing(c -> c.existencia() <= 0)
                    .thenComparing(c -> c.concentracion() == null)
                    .thenComparing(ClaveSugerida::clave))
                    .limit(MAXIMO_CLAVES_SUGERIDAS).toList();
            resultado.add(new MedicamentoEnNota(h.texto(), h.farmaco(), h.dosisCantidad(), h.dosisUnidad(), claves,
                    h.soloSiNoHay(), h.siNoHayDe(), h.solucion(), h.veces()));
        }
        return resultado;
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

    /**
     * Un medicamento de la nota surtido con varias claves (ej. 100 mg = 70 mg + 30 mg): todas deben ser del mismo
     * laboratorio.
     */
    private void exigirMismoLaboratorio(List<RenglonQuimioRequest> renglones) {
        Map<String, Set<String>> clavesPorMedicamento = new HashMap<>();
        for (RenglonQuimioRequest r : renglones) {
            String texto = ServicioInventarioFarmacia.texto(r.grupo());
            if (texto == null || r.noSurtido()) continue;
            String surtida = r.usarAlternativa() && r.alternativa() != null ? r.alternativa().strip() : r.clave() == null ? "" : r.clave().strip();
            clavesPorMedicamento.computeIfAbsent(texto, k -> new java.util.TreeSet<>()).add(surtida);
        }
        Map<String, List<String>> proveedores = null;
        for (Set<String> claves : clavesPorMedicamento.values()) {
            if (claves.size() < 2) continue;
            if (proveedores == null) proveedores = proveedoresPorClave();
            if (sinLaboratorioComun(claves, proveedores)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Las claves " + String.join(", ", claves)
                        + " son del mismo medicamento pero no del mismo laboratorio: solo se combinan claves del mismo laboratorio");
            }
        }
    }

    /** true si al menos dos claves tienen laboratorio conocido y no comparten ninguno; las que no lo tienen no cuentan (casi ningún código lo trae). */
    static boolean sinLaboratorioComun(Collection<String> claves, Map<String, List<String>> proveedores) {
        Set<String> comunes = null;
        int conocidas = 0;
        for (String clave : claves) {
            Set<String> deEsta = new HashSet<>(proveedores.getOrDefault(clave, List.of()));
            if (deEsta.isEmpty()) continue;
            conocidas++;
            if (comunes == null) comunes = deEsta; else comunes.retainAll(deEsta);
        }
        return conocidas >= 2 && comunes.isEmpty();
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
        exigirMismoLaboratorio(renglones);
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
                if (disponible.compareTo(cantidad) < 0) {
                    int minimo = cantidad.divide(porPieza, 0, RoundingMode.CEILING).intValue();
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Con " + renglon.piezas() + " piezas de " + surtida
                            + " no alcanza la dosis de " + cantidad.stripTrailingZeros().toPlainString() + " " + (unidad == null ? "" : unidad)
                            + ": se necesitan al menos " + minimo);
                }
                if (disponible.compareTo(cantidad) > 0 && !DESTINOS_SOBRANTE.contains(destino)) {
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
        for (String clave : surtidas) {
            if (sinDevolver.getOrDefault(clave, 0) > 0 && !parciales.contains(clave)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "La clave " + clave + " ya se entregó en otra sesión de la solicitud "
                        + folio + " y no se ha devuelto. Si hay que cambiarla, registra primero la devolución");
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
        PacienteRequest datosPaciente = new PacienteRequest();
        datosPaciente.setNombre(paciente.getNombre());
        datosPaciente.setExpediente(paciente.getExpediente());
        datosPaciente.setCurp(paciente.getCurp());
        entrega.setPaciente(datosPaciente);
        List<ClaveRecetaRequest> claves = new ArrayList<>();
        piezasPorClave.forEach((clave, piezas) -> {
            ClaveRecetaRequest c = new ClaveRecetaRequest();
            c.setClave(clave);
            c.setPiezasIndicadas(piezas);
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
        preparacion.setPacienteCurp(paciente.getCurp());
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
        Integer piezas = haero.queryForObject("SELECT COALESCE(SUM(piezas), 0) FROM farmacia_lote WHERE medicamento_clave = ? AND caducidad > ?",
                Integer.class, clave, java.sql.Date.valueOf(LocalDate.now()));
        return piezas == null ? 0 : piezas;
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
