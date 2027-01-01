package com.example.backend.farmacia.service;

import com.example.backend.almacen.entity.Medicamento;
import com.example.backend.usuarios.entity.Usuario;
import com.example.backend.farmacia.dto.CajaEntregaRequest;
import com.example.backend.farmacia.repository.ResurtimientoRepository;
import com.example.backend.farmacia.entity.Resurtimiento;
import com.example.backend.farmacia.repository.PartidaEntregaRepository;
import com.example.backend.farmacia.dto.EntregaPreviaResponse;
import com.example.backend.farmacia.dto.ClavePendienteResponse;
import com.example.backend.farmacia.dto.ClaveNoGuardadaResponse;
import com.example.backend.farmacia.dto.ClaveQuitadaRequest;
import com.example.backend.farmacia.entity.ClaveQuitada;
import com.example.backend.farmacia.repository.ClaveQuitadaRepository;
import com.example.backend.farmacia.dto.ClaveRecetaRequest;
import com.example.backend.farmacia.dto.ClaveRecetaResponse;
import com.example.backend.farmacia.dto.EntregaResponse;
import com.example.backend.farmacia.dto.PacienteRequest;
import com.example.backend.farmacia.dto.PartidaEntregadaResponse;
import com.example.backend.farmacia.dto.RecetaResponse;
import com.example.backend.farmacia.dto.RegistrarEntregaRequest;
import com.example.backend.farmacia.entity.ClaveReceta;
import com.example.backend.farmacia.entity.Entrega;
import com.example.backend.farmacia.entity.LoteFarmacia;
import com.example.backend.farmacia.entity.MovimientoFarmacia;
import com.example.backend.farmacia.entity.PartidaEntrega;
import com.example.backend.farmacia.entity.Receta;
import com.example.backend.farmacia.dto.FaltanteResponse;
import com.example.backend.farmacia.dto.EntregaRecetaResponse;
import com.example.backend.farmacia.entity.RecetaFaltante;
import com.example.backend.farmacia.repository.RecetaFaltanteRepository;
import com.example.backend.farmacia.repository.EntregaRepository;
import com.example.backend.farmacia.repository.LoteFarmaciaRepository;
import com.example.backend.farmacia.repository.RecetaRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Entrega de recetas en Farmacia: HU28 (entrega con cajas escaneadas), HU29 (recetas
 * parciales y no dispensadas) y HU30 (regla FEFO al escanear).
 *
 * Una receta se registra una sola vez por su folio. Si queda parcial, se completa con otra
 * entrega con el mismo folio. Las entregas ya no se dan de baja por paciente en Intelisis:
 * se suman en el resumen del día (HU31).
 */
@Service
public class ServicioEntregas {

    static final String SIN_EXISTENCIA = "Sin existencia";
    static final String SIN_EXISTENCIA_SUFICIENTE = "Sin existencia suficiente";
    /**
     * Entrega parcial que no es faltante: el médico indicó surtir por bloques (por ejemplo, 2 cajas cada 2 meses de un
     * total de 4). No pide existencia, no cuenta en "Claves pendientes" y la receta vale hasta 1 año en vez de 30 días:
     * el periodo lo indica el médico y no siempre es el mismo (ej. Leflunomida 4 cajas, 1 cada 48 h = 8 meses).
     */
    static final String POR_PERIODOS = "Por periodos (indicación médica)";
    static final int VIGENCIA_POR_PERIODOS_DIAS = 366;
    private static final int LARGO_MOTIVO = 300;
    private static final int LARGO_CURP = 18;

    private final RecetaRepository recetaRepository;
    private final EntregaRepository entregaRepository;
    private final LoteFarmaciaRepository loteFarmaciaRepository;
    private final ServicioInventarioFarmacia inventario;

    private final int vigenciaDias;
    private final PartidaEntregaRepository partidaEntregaRepository;
    private final ResurtimientoRepository resurtimientos;
    private final RecetaFaltanteRepository faltantes;
    private final ServicioRecetasIntelisis recetasIntelisis;
    private final FoliosAnuales folios;
    private final ServicioCambioFecha cambiosFecha;
    private final ClaveQuitadaRepository quitadas;
    // Días hacia atrás en que se avisa que el paciente ya recibió la misma clave.
    static final int DIAS_ENTREGA_REPETIDA = 7;
    // Ventanilla: receta repetida (misma clave en otro folio) en los últimos seis meses; pide justificación (decisión 4/dic/2026).
    public static final int DIAS_RECETA_REPETIDA_VENTANILLA = 183;

    public ServicioEntregas(RecetaRepository recetaRepository,
                            EntregaRepository entregaRepository,
                            LoteFarmaciaRepository loteFarmaciaRepository,
                            ServicioInventarioFarmacia inventario,
                            @Value("${farmacia.recetas.vigencia-dias:30}") int vigenciaDias,
                            PartidaEntregaRepository partidaEntregaRepository,
                            ResurtimientoRepository resurtimientos,
                            RecetaFaltanteRepository faltantes,
                            ServicioRecetasIntelisis recetasIntelisis,
                            FoliosAnuales folios,
                            ServicioCambioFecha cambiosFecha,
                            ClaveQuitadaRepository quitadas) {
        this.quitadas = quitadas;
        this.cambiosFecha = cambiosFecha;
        this.folios = folios;
        this.faltantes = faltantes;
        this.recetasIntelisis = recetasIntelisis;
        this.vigenciaDias = vigenciaDias;
        this.partidaEntregaRepository = partidaEntregaRepository;
        this.resurtimientos = resurtimientos;
        this.recetaRepository = recetaRepository;
        this.entregaRepository = entregaRepository;
        this.loteFarmaciaRepository = loteFarmaciaRepository;
        this.inventario = inventario;
    }

    // Inicio del mensaje 409 de un lote que caducó después de surtirse: la pantalla pregunta si se registra (lote-caducado-interceptor).
    static final String LOTE_CADUCADO = "LOTE CADUCADO: ";
    // Inicio del mensaje 409 de una receta cancelada: Ventanilla lo reconoce para ofrecer reabrirla.
    public static final String RECETA_CANCELADA = "RECETA CANCELADA: la receta ";

    @Transactional
    public EntregaResponse registrar(RegistrarEntregaRequest request, String nombreUsuario) {
        String folio = ServicioInventarioFarmacia.texto(request.getFolioReceta());
        if (folio == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Falta el folio de la receta");
        }
        Usuario usuario = inventario.usuario(nombreUsuario);
        List<ClaveRecetaRequest> clavesPedidas = request.getClaves() == null ? List.of() : request.getClaves();
        List<CajaEntregaRequest> cajas = request.getCajas() == null ? List.of() : request.getCajas();

        Receta receta = recetaRepository.findByFolioIgnoreCase(folio).orElse(null);
        if (receta == null) {
            receta = nuevaReceta(folio, request.getPaciente(), clavesPedidas, usuario);
        } else if (Receta.CANCELADA.equals(receta.getEstado()) && !request.isReabrirCancelada()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, RECETA_CANCELADA + receta.getFolio() + " se canceló al devolverla en Devoluciones. "
                    + "Si fue un error al capturar, se puede reabrir y surtir.");
        } else if (Receta.CANCELADA.equals(receta.getEstado())) {
            // Reabierta: vuelve a quedar con lo que le falta; el estado se recalcula al guardar esta entrega.
            receta.setEstado(estado(receta));
        } else if (Receta.SURTIDA.equals(receta.getEstado()) && !traeClavesNuevas(receta, clavesPedidas)) {
            // HU28 CA2: el folio no se registra dos veces; una receta surtida ya no recibe entregas. Excepción: un
            // medicamento de su receta de Intelisis que nunca quedó guardado (el médico lo escribió sin clave o con una
            // que no existe y en la primera visita no se eligió la correcta). agregarClavesDeIntelisis revisa que de
            // verdad venga en la receta de Intelisis; lo demás de la receta no se reabre.
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La receta " + receta.getFolio() + " ya se surtió por completo");
        } else if (vencida(receta)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La receta " + receta.getFolio() + " venció: se surtió por primera vez el "
                    + receta.getFecha().toLocalDate().format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"))
                    + " y lo que faltó solo se entrega durante " + (porPeriodos(receta) ? "1 año (se surte por periodos)" : vigenciaDias + " días")
                    + ". El paciente necesita una receta nueva.");
        }

        Map<String, ClaveReceta> porClave = new LinkedHashMap<>();
        receta.getClaves().forEach(c -> porClave.put(c.getMedicamento().getClave(), c));
        // Receta ya registrada: una clave que viene en su receta de Intelisis pero no quedó guardada (se quitó en una
        // entrega anterior) se puede agregar ahora, si el despachador la eligió. Cualquier otra clave se sigue rechazando.
        if (receta.getId() != null) {
            agregarClavesDeIntelisis(receta, porClave, clavesPedidas);
        }

        // HU29 CA2: claves que se marcan como no dispensadas (o dejan de estarlo).
        Set<String> marcadasAhora = new HashSet<>();
        // Historial (no se borra): cada clave no dispensada en esta visita, con piezas, motivo, quién y cuándo.
        List<RecetaFaltante> faltantesDeLaVisita = new ArrayList<>();
        boolean cambioNoDispensada = false;
        for (ClaveRecetaRequest pedida : clavesPedidas) {
            ClaveReceta clave = porClave.get(ServicioInventarioFarmacia.texto(pedida.getClave()));
            if (clave == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La clave " + pedida.getClave() + " no está en la receta " + receta.getFolio());
            }
            if (pedida.isNoDispensada()) {
                if (clave.pendiente() == 0) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La clave " + pedida.getClave() + " ya se entregó completa");
                }
                clave.setNoDispensada(true);
                clave.setMotivo(motivoNoDispensada(clave, pedida.getMotivo()));
                faltantesDeLaVisita.add(faltante(clave, RecetaFaltante.NO_DISPENSADA, clave.pendiente(), clave.getMotivo(), usuario));
                marcadasAhora.add(clave.getMedicamento().getClave());
                cambioNoDispensada = true;
            }
        }

        if (cajas.isEmpty() && !cambioNoDispensada) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Escanea al menos una caja o marca las claves que no se pueden surtir");
        }

        // Lotes asignados a cada caja. "restante" va descontando lo que toman las cajas de esta
        // misma entrega, para que la regla FEFO y la existencia se revisen con lo que queda.
        Map<String, List<LoteFarmacia>> lotesPorClave = new HashMap<>();
        Map<Long, Integer> restante = new HashMap<>();
        Map<String, Integer> nuevasPorClave = new HashMap<>();
        Map<String, PartidaEntrega> partidas = new LinkedHashMap<>();
        Entrega entrega = new Entrega();
        entrega.setReceta(receta);
        entrega.setUsuario(usuario);
        // Ventanilla: si ya se le entregó alguna de estas claves en los últimos días (otra receta, Quimio u
        // Hospitalización), se entrega solo con una justificación, que queda guardada.
        if (!interna(receta)) {
            List<EntregaPreviaResponse> previas = entregasPrevias(receta.getPacienteExpediente(),
                    cajas.stream().map(c -> ServicioInventarioFarmacia.texto(c.getClave())).filter(java.util.Objects::nonNull).toList(), receta.getFolio(),
                    DIAS_RECETA_REPETIDA_VENTANILLA);
            String justificacion = ServicioInventarioFarmacia.texto(request.getJustificacionRepetida());
            if (!previas.isEmpty() && justificacion == null) {
                EntregaPreviaResponse p = previas.get(0);
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Ya se le entregó " + p.clave() + " el "
                        + p.fecha().toLocalDate().format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy")) + " (" + p.area()
                        + ", receta " + p.receta() + ", " + p.piezas() + " pz). Escribe la justificación para entregarlo otra vez.");
            }
            if (justificacion != null && justificacion.length() > 300) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La justificación no puede pasar de 300 caracteres");
            }
            entrega.setJustificacionRepetida(previas.isEmpty() ? null : justificacion);
            String dosMeses = ServicioInventarioFarmacia.texto(request.getJustificacionDosMeses());
            entrega.setJustificacionDosMeses(dosMeses == null || dosMeses.length() <= 500 ? dosMeses : dosMeses.substring(0, 500));
            String correccion = ServicioInventarioFarmacia.texto(request.getCorreccionIndicada());
            entrega.setCorreccionIndicada(correccion == null || correccion.length() <= 500 ? correccion : correccion.substring(0, 500));
        }

        LocalDate dia = request.getFecha() == null ? LocalDate.now() : request.getFecha();
        // Primero las cajas que dicen su lote y luego las que no (esas toman lo que caduca antes de lo que quede).
        cajas = cajas.stream().sorted(Comparator.comparing(c -> ServicioInventarioFarmacia.texto(c.getLote()) == null)).toList();
        Map<LoteFarmacia, String> conLote = new java.util.LinkedHashMap<>();
        for (CajaEntregaRequest caja : cajas) {
            String clave = ServicioInventarioFarmacia.texto(caja.getClave());
            ClaveReceta claveReceta = porClave.get(clave);
            if (claveReceta == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La caja es de la clave " + clave + ", que no está en la receta");
            }
            if (marcadasAhora.contains(clave)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La clave " + clave + " está marcada como no dispensada y tiene cajas escaneadas");
            }
            if (caja.getPiezas() == null || caja.getPiezas() <= 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indica las piezas de cada caja de la clave " + clave);
            }
            String codigo = ServicioInventarioFarmacia.texto(caja.getCodigo());
            if (codigo != null) {
                // La caja escaneada es de otro medicamento: no se descuenta de esta clave lo que físicamente es otra cosa.
                inventario.buscarCodigo(codigo).map(c -> c.getMedicamento()).filter(m -> !m.getClave().equals(clave)).ifPresent(m -> {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La caja " + codigo + " es de " + m.getClave() + " ("
                            + m.getNombreGenerico() + "), no de la clave " + clave + " de la receta");
                });
            }
            List<LoteFarmacia> lotes = lotesPorClave.computeIfAbsent(clave, loteFarmaciaRepository::findByMedicamentoClave);
            lotes.forEach(l -> restante.putIfAbsent(l.getId(), l.getPiezas()));
            String numeroLote = ServicioInventarioFarmacia.texto(caja.getLote());
            if (numeroLote != null && dia.isBefore(LocalDate.now())) {
                recuperarSiCaducoDespues(numeroLote, caja.getPiezas(), dia, lotes, restante, usuario);
            }
            nuevasPorClave.merge(clave, caja.getPiezas(), Integer::sum);

            if (numeroLote != null) {
                // Caja con lote (GS1): sale de ese lote; que sea el FEFO se revisa al final, con todas las cajas ya contadas.
                LoteFarmacia lote = loteVigente(clave, numeroLote, lotes, dia);
                conLote.put(lote, clave);
                int disponibles = restante.get(lote.getId());
                if (caja.getPiezas() > disponibles) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                            "El lote " + lote.getNumeroLote() + " solo tiene " + disponibles + " piezas disponibles en Farmacia");
                }
                tomar(partidas, entrega, claveReceta, lote, caja.getPiezas(), restante);
                continue;
            }
            // Caja sin lote: las piezas se toman en orden FEFO; si el primer lote no alcanza,
            // el resto sale del siguiente.
            int faltan = caja.getPiezas();
            while (faltan > 0) {
                LoteFarmacia lote;
                try {
                    lote = elegirLote(clave, null, lotes, restante, dia);
                } catch (ResponseStatusException sinExistencia) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No hay existencia suficiente de la clave " + clave
                            + " en Farmacia: faltan " + faltan + " piezas");
                }
                int piezas = Math.min(faltan, restante.get(lote.getId()));
                tomar(partidas, entrega, claveReceta, lote, piezas, restante);
                faltan -= piezas;
            }
        }

        // Así no importa en qué orden se escanearon: 1 del lote B y 1 del A vale si con esa pieza se acaba el A.
        conLote.forEach((lote, clave) -> exigirFefo(lote, lotesPorClave.get(clave), restante, dia));

        // HU28 CA4: no se entrega más de lo indicado.
        for (Map.Entry<String, Integer> nuevas : nuevasPorClave.entrySet()) {
            ClaveReceta clave = porClave.get(nuevas.getKey());
            if (nuevas.getValue() > clave.pendiente()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Se entregarían " + nuevas.getValue() + " piezas de la clave "
                        + nuevas.getKey() + " y la receta solo tiene " + clave.pendiente() + " pendientes");
            }
            clave.setPiezasEntregadas(clave.getPiezasEntregadas() + nuevas.getValue());
            // Si se entrega una clave que había quedado como no dispensada, deja de estarlo.
            clave.setNoDispensada(false);
            clave.setMotivo(null);
        }

        // Ventanilla: toda clave que se queda con piezas pendientes lleva su motivo en el historial. Si se
        // entregó una parte es "Entrega parcial"; si no se entregó nada, se tiene que marcar como no dispensada.
        if (!interna(receta)) {
            Map<String, String> motivosParcial = new HashMap<>();
            for (ClaveRecetaRequest pedida : clavesPedidas) {
                String motivo = ServicioInventarioFarmacia.texto(pedida.getMotivo());
                if (!pedida.isNoDispensada() && motivo != null) {
                    motivosParcial.put(ServicioInventarioFarmacia.texto(pedida.getClave()), motivo);
                }
            }
            for (ClaveReceta clave : receta.getClaves()) {
                String c = clave.getMedicamento().getClave();
                if (clave.pendiente() == 0 || marcadasAhora.contains(c)) {
                    continue;
                }
                if (!nuevasPorClave.containsKey(c)) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La clave " + c
                            + " se queda sin entregar: escanea sus cajas o márcala como no dispensada con su motivo");
                }
                String motivo = motivoParcial(c, motivosParcial.get(c), lotesPorClave.get(c), restante);
                faltantesDeLaVisita.add(faltante(clave, RecetaFaltante.PARCIAL, clave.pendiente(), motivo, usuario));
            }
        }

        receta.setEstado(estado(receta));
        recetaRepository.save(receta);
        guardarQuitadas(receta, request.getQuitadas(), usuario);

        if (!partidas.isEmpty()) {
            entrega.getPartidas().addAll(partidas.values());
            // Ventanilla y Quimioterapia: cada receta surtida lleva el folio consecutivo del área en el año.
            String area = ServicioHojasCarrito.areaDeReceta(receta.getFolio());
            // Lo del día toma el siguiente folio de su turno; con fecha atrasada, "Cambiar fecha" (abajo) le da el lugar que
            // le toca por su fecha y recorre los de ese turno.
            boolean delDia = request.getFecha() == null || request.getFecha().equals(LocalDate.now());
            boolean conFolio = "VENTANILLA".equals(area) || "QUIMIOTERAPIA".equals(area);
            String turno = FoliosAnuales.turnoDe(usuario, java.time.LocalDateTime.now());
            if (conFolio) {
                entrega.setFolioTurno(turno);
                entrega.setFolioAnio(delDia ? LocalDate.now().getYear() : request.getFecha().getYear());
                if (delDia) entrega.setFolioAnual(folios.siguiente(area, turno));
            }
            entregaRepository.save(entrega);
            for (PartidaEntrega partida : entrega.getPartidas()) {
                inventario.mover(partida.getLote(), MovimientoFarmacia.ENTREGA, -partida.getPiezas(), partida.getId(), usuario);
            }
        }
        if (!faltantesDeLaVisita.isEmpty()) {
            // Si en la visita salieron cajas de otras claves, el faltante queda ligado a esa entrega.
            faltantesDeLaVisita.forEach(f -> f.setEntrega(entrega.getId() == null ? null : entrega));
            faltantes.saveAll(faltantesDeLaVisita);
        }
        // Surtido de otro día capturado hoy: se le pone su fecha (misma regla y bitácora que "Cambiar fecha").
        if (request.getFecha() != null && !request.getFecha().equals(LocalDate.now()) && entrega.getId() != null) {
            entregaRepository.flush();
            cambiosFecha.cambiar(List.of(entrega.getId()), request.getFecha(), "Capturado después: se surtió el " + request.getFecha(), nombreUsuario);
            entrega.setFecha(request.getFecha().atTime(entrega.getFecha().toLocalTime()));
            // El folio lo acaba de poner "Cambiar fecha" con SQL: se lee para devolverlo.
            entrega.setFolioAnual(entregaRepository.folioAnualDe(entrega.getId()));
        }
        return new EntregaResponse(entrega.getId(), entrega.folio(), entrega.getFecha(),
                entrega.getPartidas().stream().map(ServicioEntregas::aRespuesta).toList(), aRespuesta(receta));
    }

    /**
     * Claves de la receta de Intelisis que no quedaron en la receta de SICOMED (se quitaron en una entrega anterior
     * sin motivo). No salen las que se quitaron con motivo ni las que se cambiaron con "Cambiar clave" (la receta ya
     * tiene la clave nueva). Si Intelisis no responde, no se propone nada y Ventanilla sigue como siempre.
     */
    @Transactional(readOnly = true)
    public List<ClaveNoGuardadaResponse> clavesNoGuardadas(String folio) {
        Receta receta = recetaRepository.findByFolioIgnoreCase(ServicioInventarioFarmacia.texto(folio))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No hay una receta con el folio " + folio + " en SICOMED"));
        return noGuardadasDeIntelisis(receta);
    }

    private List<ClaveNoGuardadaResponse> noGuardadasDeIntelisis(Receta receta) {
        if (recetasIntelisis == null || interna(receta)) {
            return List.of();
        }
        com.example.backend.farmacia.dto.RecetaIntelisisResponse deIntelisis;
        try {
            deIntelisis = recetasIntelisis.porFolio(receta.getFolio());
        } catch (RuntimeException sinIntelisis) {
            return List.of();
        }
        Set<String> yaEstan = new HashSet<>();
        receta.getClaves().forEach(c -> yaEstan.add(c.getMedicamento().getClave()));
        if (receta.getId() != null) {
            quitadas.findByRecetaId(receta.getId()).forEach(q -> yaEstan.add(q.getClave()));
        }
        Map<String, ClaveNoGuardadaResponse> porClave = new LinkedHashMap<>();
        for (var p : deIntelisis.getPartidas()) {
            if (!p.isEnCatalogo() || p.getClave() == null || yaEstan.contains(p.getClave())) {
                continue;
            }
            ClaveNoGuardadaResponse antes = porClave.get(p.getClave());
            porClave.put(p.getClave(), new ClaveNoGuardadaResponse(p.getClave(), p.getMedicamento(), p.getPiezasPorCaja(),
                    p.getCantidad() + (antes == null ? 0 : antes.piezasIndicadas())));
        }
        return new ArrayList<>(porClave.values());
    }

    /** La entrega trae alguna clave que todavía no está guardada en la receta (se agrega de su receta de Intelisis). */
    private static boolean traeClavesNuevas(Receta receta, List<ClaveRecetaRequest> pedidas) {
        Set<String> yaEstan = new HashSet<>();
        receta.getClaves().forEach(c -> yaEstan.add(c.getMedicamento().getClave()));
        return pedidas.stream().map(p -> ServicioInventarioFarmacia.texto(p.getClave())).anyMatch(c -> c != null && !yaEstan.contains(c));
    }

    private void agregarClavesDeIntelisis(Receta receta, Map<String, ClaveReceta> porClave, List<ClaveRecetaRequest> pedidas) {
        List<ClaveRecetaRequest> nuevas = pedidas.stream().filter(p -> {
            String c = ServicioInventarioFarmacia.texto(p.getClave());
            return c != null && !porClave.containsKey(c);
        }).toList();
        if (nuevas.isEmpty()) {
            return;
        }
        Map<String, ClaveNoGuardadaResponse> deIntelisis = new HashMap<>();
        noGuardadasDeIntelisis(receta).forEach(n -> deIntelisis.put(n.clave(), n));
        for (ClaveRecetaRequest pedida : nuevas) {
            String c = ServicioInventarioFarmacia.texto(pedida.getClave());
            ClaveNoGuardadaResponse deLaReceta = deIntelisis.get(c);
            if (deLaReceta == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La clave " + c + " no está en la receta " + receta.getFolio()
                        + " (ni en su receta de Intelisis)");
            }
            ClaveReceta clave = new ClaveReceta();
            clave.setReceta(receta);
            clave.setMedicamento(inventario.medicamento(c));
            clave.setPiezasIndicadas(pedida.getPiezasIndicadas() != null && pedida.getPiezasIndicadas() > 0
                    ? pedida.getPiezasIndicadas() : deLaReceta.piezasIndicadas());
            receta.getClaves().add(clave);
            porClave.put(c, clave);
        }
    }

    /** Claves que se quitaron a propósito, con su motivo: ya no se vuelven a proponer al surtir lo que falta. */
    private void guardarQuitadas(Receta receta, List<ClaveQuitadaRequest> pedidas, Usuario usuario) {
        if (pedidas == null || pedidas.isEmpty()) {
            return;
        }
        Set<String> yaEstan = new HashSet<>();
        receta.getClaves().forEach(c -> yaEstan.add(c.getMedicamento().getClave()));
        quitadas.findByRecetaId(receta.getId()).forEach(q -> yaEstan.add(q.getClave()));
        for (ClaveQuitadaRequest pedida : pedidas) {
            String clave = ServicioInventarioFarmacia.texto(pedida.getClave());
            if (clave == null || clave.length() > 30 || !yaEstan.add(clave)) {
                continue;
            }
            String motivo = ServicioInventarioFarmacia.texto(pedida.getMotivo());
            if (motivo == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Escribe por qué se quitó la clave " + clave);
            }
            ClaveQuitada q = new ClaveQuitada();
            q.setReceta(receta);
            q.setClave(clave);
            q.setMotivo(recortar(motivo, LARGO_MOTIVO));
            q.setUsuario(usuario);
            quitadas.save(q);
        }
    }

    private static String recortar(String valor, int largo) {
        return valor == null || valor.length() <= largo ? valor : valor.substring(0, largo);
    }

    static RecetaFaltante faltante(ClaveReceta clave, String tipo, int piezas, String motivo, Usuario usuario) {
        RecetaFaltante f = new RecetaFaltante();
        f.setClaveReceta(clave);
        f.setTipo(tipo);
        f.setPiezas(piezas);
        f.setMotivo(motivo);
        f.setUsuario(usuario);
        f.setFecha(LocalDateTime.now());
        return f;
    }

    /** Descuenta del "restante" del lote y lo suma a su partida (una por clave y lote). */
    private static void tomar(Map<String, PartidaEntrega> partidas, Entrega entrega, ClaveReceta claveReceta,
                              LoteFarmacia lote, int piezas, Map<Long, Integer> restante) {
        restante.put(lote.getId(), restante.get(lote.getId()) - piezas);
        PartidaEntrega partida = partidas.computeIfAbsent(claveReceta.getMedicamento().getClave() + "|" + lote.getId(), k -> {
            PartidaEntrega nueva = new PartidaEntrega();
            nueva.setEntrega(entrega);
            nueva.setClaveReceta(claveReceta);
            nueva.setLote(lote);
            nueva.setPiezas(0);
            return nueva;
        });
        partida.setPiezas(partida.getPiezas() + piezas);
    }

    /** La CURP no es obligatoria: si Intelisis la trae incompleta o mal escrita se guarda sin ella y la receta se surte igual. */
    static String curpCompleta(String valor) {
        String curp = ServicioInventarioFarmacia.texto(valor);
        return curp == null || curp.length() != LARGO_CURP ? null : curp.toUpperCase(Locale.ROOT);
    }

    private Receta nuevaReceta(String folio, PacienteRequest paciente, List<ClaveRecetaRequest> claves, Usuario usuario) {
        String nombre = paciente == null ? null : ServicioInventarioFarmacia.texto(paciente.getNombre());
        if (nombre == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Falta el paciente de la receta");
        }
        if (claves.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Agrega al menos una clave de la receta");
        }
        Receta receta = new Receta();
        receta.setFolio(folio);
        receta.setPacienteNombre(nombre);
        receta.setPacienteExpediente(ServicioInventarioFarmacia.texto(paciente.getExpediente()));
        receta.setPacienteCurp(curpCompleta(paciente.getCurp()));
        receta.setEstado(Receta.PARCIAL);
        receta.setUsuario(usuario);
        // Ventanilla: el médico se toma de Intelisis por el folio (nunca de la pantalla). Sin Intelisis queda vacío.
        if (!interna(receta) && recetasIntelisis != null) {
            recetasIntelisis.medicoDe(folio).ifPresent(m -> {
                receta.setIdRecetaIntelisis(recortar(m.idReceta(), 20));
                receta.setMedico(recortar(m.medico(), 150));
                receta.setMedicoAdscrito(recortar(m.medicoAdscrito(), 150));
            });
        }
        Set<String> vistas = new HashSet<>();
        for (ClaveRecetaRequest pedida : claves) {
            Medicamento medicamento = inventario.medicamento(pedida.getClave());
            if (!vistas.add(medicamento.getClave())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La clave " + medicamento.getClave() + " viene dos veces en la receta");
            }
            if (pedida.getPiezasIndicadas() == null || pedida.getPiezasIndicadas() <= 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indica las piezas de la clave " + medicamento.getClave());
            }
            ClaveReceta clave = new ClaveReceta();
            clave.setReceta(receta);
            clave.setMedicamento(medicamento);
            clave.setPiezasIndicadas(pedida.getPiezasIndicadas());
            receta.getClaves().add(clave);
        }
        return receta;
    }

    /** Capturado tarde: el lote ya caducó, pero el día que se surtió estaba vigente. Se registra solo si el despachador lo confirma. */
    private void recuperarSiCaducoDespues(String numeroLote, int piezas, LocalDate dia, List<LoteFarmacia> lotes, Map<Long, Integer> restante, Usuario usuario) {
        LoteFarmacia lote = lotes.stream().filter(l -> l.getNumeroLote().equalsIgnoreCase(numeroLote)).findFirst().orElse(null);
        if (lote == null || !lote.getCaducidad().isBefore(LocalDate.now()) || lote.getCaducidad().isBefore(dia)) return;
        int faltan = piezas - restante.get(lote.getId());
        if (faltan <= 0) return;
        String motivo = ServicioInventarioFarmacia.confirmacionCaducado();
        if (motivo == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, LOTE_CADUCADO + "El lote " + lote.getNumeroLote() + " caducó el "
                    + lote.getCaducidad().format(ServicioInventarioFarmacia.DIA_MES_ANIO) + ", pero estaba vigente el "
                    + dia.format(ServicioInventarioFarmacia.DIA_MES_ANIO) + ", cuando se surtió.");
        }
        inventario.recuperarCaducado(lote, faltan, dia, motivo, usuario);
        restante.merge(lote.getId(), faltan, Integer::sum);
    }

    /**
     * HU30: la caja con lote (código GS1) debe ser del lote que sale primero; sin lote se
     * toma ese lote. Un lote vencido nunca se entrega. A igual caducidad no se bloquea.
     */
    static LoteFarmacia elegirLote(String clave, String numeroLote, List<LoteFarmacia> lotes, Map<Long, Integer> restante) {
        return elegirLote(clave, numeroLote, lotes, restante, LocalDate.now());
    }

    /** dia = cuándo se surtió: la caducidad se revisa contra ese día, y el lote sirve hasta el final de su último día. */
    static LoteFarmacia elegirLote(String clave, String numeroLote, List<LoteFarmacia> lotes, Map<Long, Integer> restante, LocalDate dia) {
        if (numeroLote == null) {
            LoteFarmacia fefo = fefo(lotes, restante, dia);
            if (fefo == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No hay existencia disponible de la clave " + clave + " en Farmacia");
            }
            return fefo;
        }
        LoteFarmacia lote = loteVigente(clave, numeroLote, lotes, dia);
        exigirFefo(lote, lotes, restante, dia);
        return lote;
    }

    private static LoteFarmacia fefo(List<LoteFarmacia> lotes, Map<Long, Integer> restante, LocalDate dia) {
        return lotes.stream()
                .filter(l -> restante.getOrDefault(l.getId(), l.getPiezas()) > 0 && !l.getCaducidad().isBefore(dia))
                .min(Comparator.comparing(LoteFarmacia::getCaducidad).thenComparing(LoteFarmacia::getId))
                .orElse(null);
    }

    private static LoteFarmacia loteVigente(String clave, String numeroLote, List<LoteFarmacia> lotes, LocalDate dia) {
        LoteFarmacia lote = lotes.stream().filter(l -> l.getNumeroLote().equalsIgnoreCase(numeroLote)).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "El lote " + numeroLote + " de la clave " + clave + " no está en el inventario de Farmacia"));
        if (lote.getCaducidad().isBefore(dia)) {
            // HU30 CA4.
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El lote " + lote.getNumeroLote() + " venció el "
                    + lote.getCaducidad() + ". No se puede entregar; apártalo para darlo de baja");
        }
        return lote;
    }

    private static void exigirFefo(LoteFarmacia lote, List<LoteFarmacia> lotes, Map<Long, Integer> restante, LocalDate dia) {
        LoteFarmacia fefo = fefo(lotes, restante, dia);
        if (fefo != null && fefo.getCaducidad().isBefore(lote.getCaducidad())) {
            // HU30 CA2.
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Debe salir primero el lote " + fefo.getNumeroLote()
                    + " (caduca el " + fefo.getCaducidad() + ")");
        }
    }

    /** HU29 CA2: sin motivo escrito y sin existencia de la clave, el motivo es "Sin existencia". */
    private String motivoNoDispensada(ClaveReceta clave, String motivo) {
        String escrito = ServicioInventarioFarmacia.texto(motivo);
        if (escrito != null && escrito.length() > LARGO_MOTIVO) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El motivo no puede pasar de " + LARGO_MOTIVO + " caracteres");
        }
        String c = clave.getMedicamento().getClave();
        LocalDate hoy = LocalDate.now();
        int existencia = loteFarmaciaRepository.findByMedicamentoClave(c).stream()
                .filter(l -> !l.getCaducidad().isBefore(hoy)).mapToInt(LoteFarmacia::getPiezas).sum();
        if (escrito != null && !diceSinExistencia(escrito)) {
            return escrito;
        }
        // "Sin existencia" (escrito o automático) solo se acepta si de verdad no hay piezas vigentes.
        if (existencia > 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, escrito == null
                    ? "Hay " + existencia + " piezas de la clave " + c + " en Farmacia: escribe por qué no se dispensa"
                    : "Hay " + existencia + " piezas de la clave " + c + " en Farmacia: no se puede poner \"" + escrito + "\"");
        }
        return escrito != null ? escrito : SIN_EXISTENCIA;
    }

    /** El motivo dice que no hay existencia ("Sin existencia", "sin existencias", "SIN EXISTENCIA SUFICIENTE"…). */
    static boolean diceSinExistencia(String motivo) {
        String normal = java.text.Normalizer.normalize(motivo, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
        return normal.startsWith("sin existencia") || normal.startsWith("no hay existencia") || normal.startsWith("no hay en existencia");
    }

    /**
     * Motivo de una entrega parcial: el que se escribió o, si ya no queda existencia vigente de la clave
     * después de esta entrega, "Sin existencia suficiente". Si todavía hay, se tiene que escribir el porqué.
     */
    static String motivoParcial(String clave, String escrito, List<LoteFarmacia> lotes, Map<Long, Integer> restante) {
        if (escrito != null && escrito.length() > LARGO_MOTIVO) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El motivo no puede pasar de " + LARGO_MOTIVO + " caracteres");
        }
        if (escrito != null && !diceSinExistencia(escrito)) {
            return escrito;
        }
        // "Sin existencia suficiente" (escrito o automático) solo si ya no queda nada vigente después de esta entrega.
        LocalDate hoy = LocalDate.now();
        int queda = lotes == null ? 0 : lotes.stream().filter(l -> !l.getCaducidad().isBefore(hoy))
                .mapToInt(l -> restante.getOrDefault(l.getId(), l.getPiezas())).sum();
        if (queda > 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, escrito == null
                    ? "Todavía quedan " + queda + " piezas de la clave " + clave + " en Farmacia: escribe por qué no se entrega completa"
                    : "Todavía quedan " + queda + " piezas de la clave " + clave + " en Farmacia: no se puede poner \"" + escrito + "\"");
        }
        return escrito != null ? escrito : SIN_EXISTENCIA_SUFICIENTE;
    }

    static String estado(Receta receta) {
        boolean completa = receta.getClaves().stream().allMatch(c -> c.pendiente() == 0);
        if (completa) {
            return Receta.SURTIDA;
        }
        boolean nadaEntregado = receta.getClaves().stream().allMatch(c -> c.getPiezasEntregadas() == 0);
        boolean pendientesNoDispensadas = receta.getClaves().stream().filter(c -> c.pendiente() > 0).allMatch(ClaveReceta::isNoDispensada);
        return nadaEntregado && pendientesNoDispensadas ? Receta.NO_DISPENSADA : Receta.PARCIAL;
    }

    // ---------- HU29: consulta de recetas ----------

    public List<RecetaResponse> recetas(List<String> estados) {
        return recetaRepository.findByEstadoInAndFolioNotLikeOrderByFechaDesc(estados, ServicioCarrito.PREFIJO_FOLIO + "%").stream().map(this::aRespuesta).toList();
    }

    public RecetaResponse receta(String folio) {
        Receta receta = recetaRepository.findByFolioIgnoreCase(folio)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No hay una receta con el folio " + folio));
        RecetaResponse respuesta = aRespuesta(receta);
        respuesta.setAntesDeHaero(sePuedeCerrarAntesDeHaero(receta) && deAntesDeHaero(receta));
        return respuesta;
    }

    /** Día en que Ventanilla empezó a surtir en HAERO (inventario inicial): lo de antes se anotó solo en la hoja. */
    static final java.time.LocalDate INICIO_VENTANILLA_HAERO = java.time.LocalDate.of(2026, 11, 30);

    /** Receta de Ventanilla a medias, con algo ya entregado en HAERO (se despachó lo demás). */
    private static boolean sePuedeCerrarAntesDeHaero(Receta receta) {
        return !interna(receta) && Receta.PARCIAL.equals(receta.getEstado())
                && receta.getClaves().stream().anyMatch(c -> c.getPiezasEntregadas() > 0);
    }

    /** La receta de Intelisis es de antes de que Ventanilla usara HAERO. Sin Intelisis (o capturada a mano) no se sabe: no. */
    private boolean deAntesDeHaero(Receta receta) {
        return recetasIntelisis != null && recetasIntelisis.fechaDe(receta.getFolio())
                .map(f -> f.toLocalDate().isBefore(INICIO_VENTANILLA_HAERO)).orElse(false);
    }

    /**
     * Cierra una receta de Ventanilla de antes de HAERO a la que, en el sistema, le faltan piezas que en realidad se
     * entregaron antes (anotadas en pluma en la hoja). No mueve inventario: lo que faltaba queda en el historial de la
     * clave como "entregado antes de HAERO", con el motivo, quién y cuándo, y la receta queda surtida.
     */
    @Transactional
    public RecetaResponse cerrarAntesDeHaero(String folio, String motivo, String nombreUsuario) {
        Receta receta = recetaRepository.findByFolioIgnoreCase(ServicioInventarioFarmacia.texto(folio))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No hay una receta con el folio " + folio + " en Farmacia"));
        if (!sePuedeCerrarAntesDeHaero(receta)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Solo se cierra una receta de Ventanilla a medias, con algo ya entregado en Farmacia");
        }
        if (!deAntesDeHaero(receta)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La receta " + receta.getFolio() + " no es de antes del "
                    + INICIO_VENTANILLA_HAERO.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"))
                    + " en Intelisis (o Intelisis no responde): lo que falta se surte normal");
        }
        String elMotivo = ServicioInventarioFarmacia.texto(motivo);
        if (elMotivo == null || elMotivo.length() < 10) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Escribe qué dice la hoja: cuándo y cuánto se entregó antes");
        }
        if (elMotivo.length() > 300) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El motivo no puede pasar de 300 caracteres");
        }
        Usuario usuario = inventario.usuario(nombreUsuario);
        for (ClaveReceta clave : receta.getClaves()) {
            int falta = clave.pendiente();
            if (falta <= 0) continue;
            faltantes.save(faltante(clave, RecetaFaltante.ANTES_HAERO, falta, elMotivo, usuario));
            // Lo indicado queda como lo entregado en HAERO; lo que faltaba se ve en el historial de la clave.
            clave.setPiezasIndicadas(clave.getPiezasEntregadas());
            clave.setNoDispensada(false);
            clave.setMotivo(null);
        }
        receta.setEstado(Receta.SURTIDA);
        recetaRepository.save(receta);
        return aRespuesta(receta);
    }

    /** CA5: claves con más piezas pendientes en recetas parciales o no dispensadas. */
    public List<ClavePendienteResponse> clavesPendientes() {
        Map<String, int[]> totales = new LinkedHashMap<>();
        Map<String, String> nombres = new HashMap<>();
        for (Receta receta : recetaRepository.findByEstadoInAndFolioNotLikeOrderByFechaDesc(List.of(Receta.PARCIAL, Receta.NO_DISPENSADA), ServicioCarrito.PREFIJO_FOLIO + "%")) {
            Map<String, String> motivos = ultimoMotivoPorClave(receta);
            for (ClaveReceta clave : receta.getClaves()) {
                // Lo que queda para el siguiente periodo no es faltante: así lo indicó el médico.
                if (clave.pendiente() > 0 && !esPorPeriodos(motivos.get(clave.getMedicamento().getClave()))) {
                    int[] total = totales.computeIfAbsent(clave.getMedicamento().getClave(), k -> new int[2]);
                    total[0] += clave.pendiente();
                    total[1]++;
                    nombres.put(clave.getMedicamento().getClave(), clave.getMedicamento().getNombreGenerico());
                }
            }
        }
        List<ClavePendienteResponse> lista = new ArrayList<>();
        totales.forEach((clave, t) -> lista.add(new ClavePendienteResponse(clave, nombres.get(clave), t[0], t[1])));
        lista.sort(Comparator.comparingInt(ClavePendienteResponse::getPiezas).reversed());
        return lista;
    }

    /**
     * Una receta de Ventanilla a medias vence a los N días (farmacia.recetas.vigencia-dias, 30 por omisión):
     * el paciente ya no puede regresar meses después por lo que faltó. Las internas (Hospitalización,
     * Quimioterapia, Quirófano) no vencen: son del día.
     */
    boolean vencida(Receta receta) {
        if (interna(receta) || receta.getFecha() == null) {
            return false;
        }
        int dias = porPeriodos(receta) ? Math.max(vigenciaDias, VIGENCIA_POR_PERIODOS_DIAS) : vigenciaDias;
        return inicioDelSurtido(receta).isBefore(LocalDateTime.now().minusDays(dias));
    }

    /** El motivo empieza con "Por periodo(s)": se surte por bloques como lo indicó el médico, no es faltante. */
    static boolean esPorPeriodos(String motivo) {
        if (motivo == null) {
            return false;
        }
        String normal = java.text.Normalizer.normalize(motivo, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
        return normal.startsWith("por periodo");
    }

    /** Lo pendiente de la receta se dejó para el siguiente periodo (el último motivo de alguna clave pendiente). */
    boolean porPeriodos(Receta receta) {
        if (receta.getId() == null) {
            return false;
        }
        Map<String, String> motivos = ultimoMotivoPorClave(receta);
        return receta.getClaves().stream().anyMatch(c -> c.pendiente() > 0 && !c.isNoDispensada()
                && esPorPeriodos(motivos.get(c.getMedicamento().getClave())));
    }

    /** El motivo más reciente del historial de faltantes de cada clave de la receta. */
    private Map<String, String> ultimoMotivoPorClave(Receta receta) {
        Map<String, String> motivos = new HashMap<>();
        if (receta.getId() != null) {
            for (RecetaFaltante f : faltantes.findByClaveRecetaRecetaIdOrderByFechaAsc(receta.getId())) {
                motivos.put(f.getClaveReceta().getMedicamento().getClave(), f.getMotivo());
            }
        }
        return motivos;
    }

    /** Desde cuándo corre la vigencia: la primera entrega o, si se resurtió, el último resurtido. */
    private LocalDateTime inicioDelSurtido(Receta receta) {
        return receta.getId() == null ? receta.getFecha()
                : resurtimientos.findFirstByRecetaIdOrderByFechaDesc(receta.getId()).map(Resurtimiento::getFecha).orElse(receta.getFecha());
    }

    /**
     * Resurtir una receta de Ventanilla ya surtida (paciente crónico que regresa con la misma receta): se
     * reabre con las mismas cantidades del médico y se surte con el flujo normal. Queda registrado el motivo.
     */
    @Transactional
    public RecetaResponse resurtir(String folio, String motivo, String nombreUsuario) {
        Receta receta = recetaRepository.findByFolioIgnoreCase(ServicioInventarioFarmacia.texto(folio))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No hay una receta con el folio " + folio + " en Farmacia"));
        if (interna(receta)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Solo las recetas de Ventanilla se resurten");
        }
        if (!Receta.SURTIDA.equals(receta.getEstado())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La receta " + receta.getFolio() + " todavía tiene piezas pendientes: termina de surtirla");
        }
        String elMotivo = ServicioInventarioFarmacia.texto(motivo);
        if (elMotivo == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Escribe el motivo del resurtido");
        }
        if (elMotivo.length() > 300) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El motivo no puede pasar de 300 caracteres");
        }
        for (ClaveReceta clave : receta.getClaves()) {
            int porSurtido = clave.getPiezasPorSurtido() != null ? clave.getPiezasPorSurtido() : clave.getPiezasIndicadas();
            clave.setPiezasPorSurtido(porSurtido);
            clave.setPiezasIndicadas(clave.getPiezasEntregadas() + porSurtido);
            clave.setNoDispensada(false);
            clave.setMotivo(null);
        }
        receta.setEstado(Receta.PARCIAL);
        recetaRepository.save(receta);
        Resurtimiento r = new Resurtimiento();
        r.setReceta(receta);
        r.setNumero((int) resurtimientos.countByRecetaId(receta.getId()) + 1);
        r.setMotivo(elMotivo);
        r.setUsuario(inventario.usuario(nombreUsuario));
        r.setFecha(LocalDateTime.now());
        resurtimientos.saveAndFlush(r);
        return aRespuesta(receta);
    }

    /** Recetas que arma SICOMED para Hospitalización, Quimioterapia o Quirófano (no son de Ventanilla). */
    static boolean interna(Receta receta) {
        return !"Ventanilla".equals(area(receta.getFolio()));
    }

    static String area(String folioReceta) {
        String folio = folioReceta == null ? "" : folioReceta.toUpperCase();
        if (folio.startsWith(ServicioCarrito.PREFIJO_FOLIO)) return "Hospitalización";
        if (folio.startsWith(ServicioQuimioterapia.PREFIJO_FOLIO)) return "Quimioterapia";
        if (folio.startsWith(ServicioCajasQuirofano.PREFIJO_FOLIO)) return "Quirófano";
        return "Ventanilla";
    }

    /**
     * Lo que se le entregó al paciente de esas claves en los últimos días (7 en Hospitalización, Quimio y Quirófano; seis
     * meses en Ventanilla), en cualquier área, sin contar la receta indicada (la que se está surtiendo). Una línea por
     * entrega y clave, con lo que no se devolvió.
     */
    @Transactional(readOnly = true)
    public List<EntregaPreviaResponse> entregasPrevias(String expediente, java.util.Collection<String> claves, String excluirReceta, int dias) {
        String exp = ServicioInventarioFarmacia.texto(expediente);
        if (exp == null || claves == null || claves.isEmpty()) {
            return List.of();
        }
        Map<String, EntregaPreviaResponse> porEntregaYClave = new LinkedHashMap<>();
        for (PartidaEntrega p : partidaEntregaRepository
                .previasDelPaciente(
                        exp, LocalDateTime.now().minusDays(Math.max(1, Math.min(dias, 366))), claves)) {
            Receta r = p.getEntrega().getReceta();
            int netas = p.getPiezas() - (p.getPiezasDevueltas() == null ? 0 : p.getPiezasDevueltas());
            if (netas <= 0 || (excluirReceta != null && excluirReceta.equalsIgnoreCase(r.getFolio()))) {
                continue;
            }
            Medicamento m = p.getClaveReceta().getMedicamento();
            String llave = p.getEntrega().getId() + "|" + m.getClave();
            EntregaPreviaResponse antes = porEntregaYClave.get(llave);
            porEntregaYClave.put(llave, new EntregaPreviaResponse(p.getEntrega().getFecha(), p.getEntrega().folio(), r.getFolio(),
                    area(r.getFolio()), m.getClave(), m.getNombreGenerico(), netas + (antes == null ? 0 : antes.piezas())));
        }
        return List.copyOf(porEntregaYClave.values());
    }

    private RecetaResponse aRespuesta(Receta receta) {
        List<Entrega> entregas = receta.getId() == null ? List.of() : entregaRepository.findByRecetaIdOrderByFechaAsc(receta.getId());
        String despachador = entregas.isEmpty() ? receta.getUsuario().getNombreCompleto()
                : entregas.get(entregas.size() - 1).getUsuario().getNombreCompleto();
        Map<String, List<FaltanteResponse>> historial = new HashMap<>();
        if (receta.getId() != null) {
            for (RecetaFaltante f : faltantes.findByClaveRecetaRecetaIdOrderByFechaAsc(receta.getId())) {
                historial.computeIfAbsent(f.getClaveReceta().getMedicamento().getClave(), k -> new ArrayList<>())
                        .add(new FaltanteResponse(f.getFecha(), f.getTipo(), f.getPiezas(), f.getMotivo(), f.getUsuario().getNombreCompleto()));
            }
        }
        List<ClaveRecetaResponse> claves = receta.getClaves().stream().map(c -> new ClaveRecetaResponse(
                c.getMedicamento().getClave(), c.getMedicamento().getNombreGenerico(), c.getMedicamento().getPiezasPorCaja(),
                c.getPiezasIndicadas(), c.getPiezasEntregadas(), c.pendiente(), c.isNoDispensada(), c.getMotivo(),
                historial.getOrDefault(c.getMedicamento().getClave(), List.of()))).toList();
        return new RecetaResponse(receta.getFolio(), receta.getPacienteExpediente(), receta.getPacienteNombre(), receta.getPacienteCurp(),
                receta.getFecha(), despachador, receta.getEstado(), claves,
                !Receta.SURTIDA.equals(receta.getEstado()) && vencida(receta),
                receta.getId() == null ? 0 : resurtimientos.countByRecetaId(receta.getId()),
                entregas.isEmpty() ? null : entregas.get(entregas.size() - 1).getFecha(),
                receta.getMedico(), receta.getMedicoAdscrito(), receta.getIdRecetaIntelisis(),
                entregas.stream().flatMap(e -> e.getPartidas().stream().map(p -> new EntregaRecetaResponse(e.getFecha(), e.folio(),
                        p.getLote().getMedicamento().getClave(), p.getLote().getNumeroLote(), p.getPiezas(),
                        p.getPiezasDevueltas() == null ? 0 : p.getPiezasDevueltas(), e.getUsuario().getNombreCompleto()))).toList(), false);
    }

    static PartidaEntregadaResponse aRespuesta(PartidaEntrega partida) {
        LoteFarmacia lote = partida.getLote();
        return new PartidaEntregadaResponse(partida.getId(), lote.getMedicamento().getClave(), lote.getMedicamento().getNombreGenerico(),
                lote.getNumeroLote(), lote.getCaducidad(), partida.getPiezas(), partida.getPiezasDevueltas());
    }
}
