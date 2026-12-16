package com.example.backend.farmacia.service;

import com.example.backend.intelisis.service.NombrePaciente;

import com.example.backend.usuarios.entity.Usuario;
import com.example.backend.farmacia.dto.DevolucionResponse;
import com.example.backend.farmacia.dto.EntregaEncontradaResponse;
import com.example.backend.farmacia.dto.PartidaDevueltaRequest;
import com.example.backend.farmacia.dto.RegistrarDevolucionRequest;
import com.example.backend.farmacia.entity.BajaFarmacia;
import com.example.backend.farmacia.entity.Devolucion;
import com.example.backend.farmacia.entity.Entrega;
import com.example.backend.farmacia.entity.Receta;
import com.example.backend.farmacia.entity.MovimientoFarmacia;
import com.example.backend.farmacia.entity.PartidaDevolucion;
import com.example.backend.farmacia.entity.PartidaEntrega;
import com.example.backend.farmacia.repository.CorteFarmaciaRepository;
import com.example.backend.farmacia.repository.DevolucionRepository;
import com.example.backend.farmacia.repository.EntregaRepository;
import com.example.backend.farmacia.repository.LoteFarmaciaRepository;
import com.example.backend.farmacia.repository.PartidaEntregaRepository;
import com.example.backend.farmacia.repository.RecetaRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * HU34: medicamento que regresa un paciente o servicio. Se liga a su entrega; lo que
 * regresa en buen estado vuelve al mismo lote de Farmacia y lo dañado se registra como
 * merma (HU35). Se refleja en el resumen del día para la baja en Intelisis (HU31).
 */
@Service
public class ServicioDevoluciones {

    private static final Pattern FOLIO_ENTREGA = Pattern.compile("^(?:E-?)?0*(\\d{1,12})$", Pattern.CASE_INSENSITIVE);
    private static final int MAXIMO_ENTREGAS = 20;

    private final EntregaRepository entregaRepository;
    private final RecetaRepository recetaRepository;
    private final PartidaEntregaRepository partidaEntregaRepository;
    private final LoteFarmaciaRepository loteFarmaciaRepository;
    private final DevolucionRepository devolucionRepository;
    private final CorteFarmaciaRepository corteRepository;
    private final ServicioInventarioFarmacia inventario;
    private final FoliosAnuales folios;
    private final com.example.backend.farmacia.repository.FarmaciaHojaBajaRepository hojasBaja;

    public ServicioDevoluciones(EntregaRepository entregaRepository,
                                RecetaRepository recetaRepository,
                                PartidaEntregaRepository partidaEntregaRepository,
                                LoteFarmaciaRepository loteFarmaciaRepository,
                                DevolucionRepository devolucionRepository,
                                CorteFarmaciaRepository corteRepository,
                                ServicioInventarioFarmacia inventario,
                                FoliosAnuales folios,
                                com.example.backend.farmacia.repository.FarmaciaHojaBajaRepository hojasBaja) {
        this.folios = folios;
        this.hojasBaja = hojasBaja;
        this.entregaRepository = entregaRepository;
        this.recetaRepository = recetaRepository;
        this.partidaEntregaRepository = partidaEntregaRepository;
        this.loteFarmaciaRepository = loteFarmaciaRepository;
        this.devolucionRepository = devolucionRepository;
        this.corteRepository = corteRepository;
        this.inventario = inventario;
    }

    /** CA1: busca la entrega por su folio (E-000123), el folio de la receta, el expediente o el lote. */
    public List<EntregaEncontradaResponse> buscar(String texto) {
        String busqueda = ServicioInventarioFarmacia.texto(texto);
        if (busqueda == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Escribe el folio de la entrega, el expediente o el lote");
        }
        Map<Long, Entrega> encontradas = new LinkedHashMap<>();
        Matcher folio = FOLIO_ENTREGA.matcher(busqueda);
        if (folio.matches()) {
            entregaRepository.findById(Long.parseLong(folio.group(1))).ifPresent(e -> encontradas.put(e.getId(), e));
        }
        Object[] anual = FoliosAnuales.leer(busqueda);
        if (anual != null) {
            // El folio consecutivo del área y turno en el año (12 o 00012-M; sin turno, el de todos los turnos).
            entregaRepository.conFolioAnual(java.time.LocalDate.now().getYear(), (int) anual[0], (String) anual[1]).forEach(e -> encontradas.put(e.getId(), e));
        }
        recetaRepository.findByFolioIgnoreCase(busqueda)
                .ifPresent(r -> entregaRepository.findByRecetaIdOrderByFechaAsc(r.getId()).forEach(e -> encontradas.put(e.getId(), e)));
        entregaRepository.findTop20ByRecetaPacienteExpedienteOrderByFechaDesc(busqueda).forEach(e -> encontradas.put(e.getId(), e));
        // También por CURP o por nombre del paciente (solo letras, para no confundirlo con un lote).
        if (busqueda.length() == 18) {
            entregaRepository.findTop20ByRecetaPacienteCurpIgnoreCaseOrderByFechaDesc(busqueda).forEach(e -> encontradas.putIfAbsent(e.getId(), e));
        }
        if (busqueda.matches("[\\p{L} ]{4,}")) {
            // En cualquier orden de nombre y apellidos, o guardado con menos palabras: por pares y luego contiene().
            for (String[] par : NombrePaciente.pares(busqueda)) {
                entregaRepository.conPalabrasEnElNombre(par[0], par[1]).stream()
                        .filter(e -> NombrePaciente.contiene(e.getReceta().getPacienteNombre(), busqueda))
                        .forEach(e -> encontradas.putIfAbsent(e.getId(), e));
            }
        }
        List<Long> lotes = loteFarmaciaRepository.findByNumeroLoteIgnoreCase(busqueda).stream().map(l -> l.getId()).toList();
        if (!lotes.isEmpty()) {
            partidaEntregaRepository.findByLoteIdIn(lotes).stream()
                    .map(PartidaEntrega::getEntrega)
                    .sorted(Comparator.comparing(Entrega::getFecha).reversed())
                    .forEach(e -> encontradas.putIfAbsent(e.getId(), e));
        }
        return encontradas.values().stream()
                .sorted(Comparator.comparing(Entrega::getFecha).reversed())
                .limit(MAXIMO_ENTREGAS)
                .map(ServicioDevoluciones::aRespuesta)
                .toList();
    }

    @Transactional
    public List<DevolucionResponse> registrar(RegistrarDevolucionRequest request, String nombreUsuario) {
        // Bloqueada mientras se guarda: otra devolución de la misma entrega espera y revisa con lo ya devuelto.
        Entrega entrega = entregaRepository.bloquear(request.getEntregaId() == null ? -1 : request.getEntregaId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Entrega no encontrada"));
        String motivo = ServicioInventarioFarmacia.texto(request.getMotivo());
        // El motivo es opcional: sin él queda "Sin motivo".
        if (motivo == null) motivo = "Sin motivo";
        List<PartidaDevueltaRequest> devueltas = request.getPartidas() == null ? List.of()
                : request.getPartidas().stream().filter(p -> p.getPiezas() != null && p.getPiezas() > 0).toList();
        if (devueltas.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indica las piezas que se devuelven de al menos un lote");
        }
        Usuario usuario = inventario.usuario(nombreUsuario);

        // Si el día de la entrega ya se dio de baja en Intelisis, la devolución no puede restarse
        // ahí: aparece como "Devolucion Farmacia" en el resumen de hoy, para capturarla así.
        LocalDate diaEntrega = entrega.getFecha().toLocalDate();
        boolean diaYaDadoDeBaja = corteRepository.findById(diaEntrega).isPresent();
        Devolucion devolucion = new Devolucion();
        devolucion.setEntrega(entrega);
        devolucion.setMotivo(motivo);
        devolucion.setUsuario(usuario);
        devolucion.setEnResumen(diaYaDadoDeBaja ? Devolucion.DEVOLUCION : Devolucion.RESTA);
        devolucion.setDiaResumen(diaYaDadoDeBaja ? LocalDate.now() : diaEntrega);

        Set<Long> vistas = new HashSet<>();
        for (PartidaDevueltaRequest devuelta : devueltas) {
            PartidaEntrega partida = entrega.getPartidas().stream()
                    .filter(p -> p.getId().equals(devuelta.getPartidaId())).findFirst()
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ese lote no es de la entrega " + entrega.folio()));
            if (!vistas.add(partida.getId())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Un lote de la entrega viene repetido");
            }
            // CA2: no se devuelve más de lo que se entregó de cada lote.
            int puede = partida.getPiezas() - partida.getPiezasDevueltas();
            if (devuelta.getPiezas() > puede) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Del lote " + partida.getLote().getNumeroLote()
                        + " solo se pueden devolver " + puede + " piezas");
            }
            // El lote de la caja que regresa se comprueba (escaneado o revisado a mano) para que las piezas
            // vuelvan al lote correcto.
            String verificacion = devuelta.getVerificacion() == null ? null : devuelta.getVerificacion().trim().toUpperCase();
            boolean delCarrito = PartidaDevolucion.CARRITO.equals(verificacion)
                    && "Hospitalización".equals(ServicioEntregas.area(entrega.getReceta().getFolio()));
            if (!delCarrito && !PartidaDevolucion.ESCANEO.equals(verificacion) && !PartidaDevolucion.MANUAL.equals(verificacion)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Escanea la caja o revisa el lote impreso: falta comprobar que es del lote "
                        + partida.getLote().getNumeroLote());
            }
            partida.setPiezasDevueltas(partida.getPiezasDevueltas() + devuelta.getPiezas());
            // Lo devuelto vuelve a quedar pendiente en la receta: si se despachó por error, se puede volver a despachar.
            var claveReceta = partida.getClaveReceta();
            claveReceta.setPiezasEntregadas(Math.max(0, claveReceta.getPiezasEntregadas() - devuelta.getPiezas()));
            PartidaDevolucion partidaDevolucion = new PartidaDevolucion();
            partidaDevolucion.setDevolucion(devolucion);
            partidaDevolucion.setPartidaEntrega(partida);
            partidaDevolucion.setPiezas(devuelta.getPiezas());
            partidaDevolucion.setDanado(devuelta.isDanado());
            partidaDevolucion.setVerificacionLote(verificacion);
            devolucion.getPartidas().add(partidaDevolucion);
        }
        devolucionRepository.save(devolucion);

        for (PartidaDevolucion partida : devolucion.getPartidas()) {
            var lote = partida.getPartidaEntrega().getLote();
            if (partida.isDanado()) {
                // CA3: lo dañado no regresa al inventario; queda como merma.
                inventario.guardarBaja(lote, partida.getPiezas(), BajaFarmacia.DANO,
                        "Devolución dañada de la entrega " + entrega.folio() + ": " + motivo, partida, usuario);
            } else {
                inventario.mover(lote, MovimientoFarmacia.DEVOLUCION, partida.getPiezas(), partida.getId(), usuario);
            }
        }
        entrega.getReceta().setEstado(request.isCancelarReceta() || Receta.CANCELADA.equals(entrega.getReceta().getEstado())
                ? Receta.CANCELADA : ServicioEntregas.estado(entrega.getReceta()));
        recetaRepository.save(entrega.getReceta());
        liberarFolioSiSeCancelo(entrega);
        return devolucion.getPartidas().stream().map(p -> aRespuesta(devolucion, p)).toList();
    }

    /**
     * Un surtido devuelto completo es un cancelado: su folio interno queda libre para el siguiente del área
     * (la entrega en Ventanilla y Quimio; la hoja del paciente y día en Hospitalización).
     */
    private void liberarFolioSiSeCancelo(Entrega entrega) {
        if (entrega.getFolioAnual() != null && neto(List.of(entrega)) == 0) {
            folios.liberar(ServicioHojasCarrito.areaDeReceta(entrega.getReceta().getFolio()), entrega.getFolioTurno(), entrega.getFolioAnio(), entrega.getFolioAnual());
            entrega.setFolioAnual(null);
            entrega.setFolioAnio(null);
            entrega.setFolioTurno(null);
        }
        // La hoja de ESE despacho: se libera su folio si todo lo de ese despacho se devolvió (no lo de todo el día).
        Long receta = entrega.getReceta().getId();
        java.time.LocalDateTime cierre = entrega.getCierreCarrito();
        var deDespacho = cierre == null ? java.util.Optional.<com.example.backend.farmacia.entity.FarmaciaHojaBaja>empty()
                : hojasBaja.findByRecetaIdAndCierre(receta, cierre);
        boolean porDespacho = deDespacho.isPresent();
        deDespacho.or(() -> hojasBaja.findByRecetaIdAndCierreIsNull(receta)).filter(h -> h.getFolioAnual() != null).ifPresent(hoja -> {
            List<Entrega> suyas = entregaRepository.findByRecetaIdOrderByFechaAsc(receta).stream()
                    .filter(e -> porDespacho ? cierre.equals(e.getCierreCarrito())
                            : e.getCierreCarrito() == null || !hojasBaja.existsByRecetaIdAndCierre(receta, e.getCierreCarrito()))
                    .toList();
            if (neto(suyas) == 0) {
                folios.liberar("HOSPITALIZACION", hoja.getFolioTurno(), hoja.getFolioAnio(), hoja.getFolioAnual());
                hoja.setFolioAnual(null);
                hoja.setFolioAnio(null);
                hoja.setFolioTurno(null);
            }
        });
    }

    private static int neto(List<Entrega> entregas) {
        return entregas.stream().flatMap(e -> e.getPartidas().stream()).mapToInt(p -> p.getPiezas() - p.getPiezasDevueltas()).sum();
    }

    /** Devoluciones registradas en el día (resumen de la pantalla). */
    public List<DevolucionResponse> delDia(LocalDate dia) {
        return entre(dia, dia);
    }

    /** Devoluciones registradas de un día a otro (los dos incluidos). */
    public List<DevolucionResponse> entre(LocalDate desde, LocalDate hasta) {
        if (hasta.isBefore(desde)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La fecha final es antes de la inicial");
        }
        return devolucionRepository.findByFechaBetweenOrderByFechaAsc(desde.atStartOfDay(), hasta.plusDays(1).atStartOfDay()).stream()
                .flatMap(d -> d.getPartidas().stream().map(p -> aRespuesta(d, p)))
                .toList();
    }

    private static DevolucionResponse aRespuesta(Devolucion devolucion, PartidaDevolucion partida) {
        var lote = partida.getPartidaEntrega().getLote();
        var entrega = devolucion.getEntrega();
        var receta = entrega.getReceta();
        return new DevolucionResponse(partida.getId(), entrega.folio(), lote.getMedicamento().getClave(),
                lote.getNumeroLote(), partida.getPiezas(), partida.isDanado(), devolucion.getFecha(),
                devolucion.getEnResumen(), devolucion.getDiaResumen(),
                receta.getPacienteNombre(), receta.getPacienteExpediente(),
                devolucion.getId(), devolucion.getMotivo(),
                devolucion.getUsuario() == null ? null : devolucion.getUsuario().getNombreCompleto(),
                receta.getFolio(), lote.getMedicamento().getNombreGenerico(), lote.getCaducidad(),
                partida.getVerificacionLote(), entrega.getFecha(),
                entrega.getUsuario() == null ? null : entrega.getUsuario().getNombreCompleto(), receta.getEstado());
    }

    static EntregaEncontradaResponse aRespuesta(Entrega entrega) {
        var receta = entrega.getReceta();
        return new EntregaEncontradaResponse(entrega.getId(), entrega.folio(), receta.getFolio(), receta.getPacienteExpediente(),
                receta.getPacienteNombre(), entrega.getFecha(), entrega.getUsuario().getNombreCompleto(),
                entrega.getPartidas().stream().map(ServicioEntregas::aRespuesta).toList());
    }
}
