package com.example.backend.almacen.service;

import com.example.backend.almacen.dto.RegistrarEntradaRequest;
import com.example.backend.almacen.dto.RegistrarEntradaResponse;
import com.example.backend.almacen.dto.RegistroIntelisisResponse;
import com.example.backend.almacen.dto.ResolverCodigoResponse;
import com.example.backend.almacen.dto.UbicacionCantidad;
import com.example.backend.almacen.entity.CodigoBarras;
import com.example.backend.almacen.entity.Existencia;
import com.example.backend.almacen.entity.Lote;
import com.example.backend.almacen.entity.Medicamento;
import com.example.backend.almacen.entity.Movimiento;
import com.example.backend.almacen.entity.Pedido;
import com.example.backend.almacen.repository.CodigoBarrasRepository;
import com.example.backend.almacen.repository.ExistenciaRepository;
import com.example.backend.almacen.repository.LoteRepository;
import com.example.backend.almacen.repository.MedicamentoRepository;
import com.example.backend.almacen.repository.MovimientoRepository;
import com.example.backend.almacen.repository.PedidoDetalleRepository;
import com.example.backend.almacen.repository.PedidoRepository;
import com.example.backend.usuarios.entity.Usuario;
import com.example.backend.usuarios.repository.UsuarioRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;

@Service
public class ServicioRecepcion {

    private final PedidoRepository pedidoRepository;
    private final PedidoDetalleRepository pedidoDetalleRepository;
    private final MedicamentoRepository medicamentoRepository;
    private final CodigoBarrasRepository codigoBarrasRepository;
    private final LoteRepository loteRepository;
    private final ExistenciaRepository existenciaRepository;
    private final MovimientoRepository movimientoRepository;
    private final UsuarioRepository usuarioRepository;
    private final ServicioRegistrosIntelisis servicioRegistrosIntelisis;

    public ServicioRecepcion(PedidoRepository pedidoRepository,
                              PedidoDetalleRepository pedidoDetalleRepository,
                              MedicamentoRepository medicamentoRepository,
                              CodigoBarrasRepository codigoBarrasRepository,
                              LoteRepository loteRepository,
                              ExistenciaRepository existenciaRepository,
                              MovimientoRepository movimientoRepository,
                              UsuarioRepository usuarioRepository,
                              ServicioRegistrosIntelisis servicioRegistrosIntelisis) {
        this.servicioRegistrosIntelisis = servicioRegistrosIntelisis;
        this.pedidoRepository = pedidoRepository;
        this.pedidoDetalleRepository = pedidoDetalleRepository;
        this.medicamentoRepository = medicamentoRepository;
        this.codigoBarrasRepository = codigoBarrasRepository;
        this.loteRepository = loteRepository;
        this.existenciaRepository = existenciaRepository;
        this.movimientoRepository = movimientoRepository;
        this.usuarioRepository = usuarioRepository;
    }

    public ResolverCodigoResponse resolverCodigo(String codigo) {
        CodigoBarras codigoBarras = codigoBarrasRepository.findById(codigo)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Código no registrado; asócialo a su clave al registrar la entrada o el alta inicial"));

        return new ResolverCodigoResponse(
                codigoBarras.getMedicamento().getClave(),
                codigoBarras.getMedicamento().getNombreGenerico(),
                codigoBarras.getProveedor()
        );
    }

    // Ya no hay "asociar código" por separado: un código solo se asocia a su clave al
    // registrar una entrada o un alta inicial, para que ninguna clave quede "dada de alta"
    // sin existencia en SICOMED.

    /** Registros de Intelisis que se pueden elegir para una clave (ENTRADA o ALTA_INICIAL). */
    public List<RegistroIntelisisResponse> registrosIntelisis(String clave, String tipo) {
        return servicioRegistrosIntelisis.listar(clave, tipo);
    }

    /**
     * Entrada (HU10) o alta inicial (HU21), según el diseño aprobado: se escanea la caja,
     * se elige el registro de Intelisis y Almacén solo pone la ubicación y las cajas que
     * contó. Lote, caducidad, proveedor, pedido y contrato se toman del registro de
     * Intelisis y quedan como "foto" en el lote. Sin registro en Intelisis no se recibe.
     */
    @Transactional
    public RegistrarEntradaResponse registrarEntrada(RegistrarEntradaRequest request, String nombreUsuarioSolicitante) {
        return registrarEntrada(request, nombreUsuarioSolicitante, null);
    }

    /**
     * Igual, pero el conteo inicial puede dar de alta un lote que está en el anaquel y no en Intelisis, con la
     * caducidad que se escribió en la caja. Solo lo usa ServicioConteoInicial (la API de recepción nunca lo manda).
     */
    @Transactional
    public RegistrarEntradaResponse registrarEntrada(RegistrarEntradaRequest request, String nombreUsuarioSolicitante,
                                                     java.time.LocalDate caducidadSinIntelisis) {
        String codigo = recortar(request.getCodigo());
        String clave = recortar(request.getClave());
        if (codigo == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Escanea el código de barras de la caja");
        }
        if (clave == null || request.getOrigen() == null || recortar(request.getLote()) == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Elige el registro de Intelisis que estás recibiendo");
        }
        List<UbicacionCantidad> ubicaciones = request.getUbicaciones() == null ? List.of() : request.getUbicaciones();
        if (ubicaciones.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indica la ubicación y las cajas");
        }
        for (UbicacionCantidad ubicacion : ubicaciones) {
            if (recortar(ubicacion.getUbicacion()) == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indica la ubicación de cada grupo de cajas");
            }
            if (ubicacion.getCajas() == null || ubicacion.getCajas() <= 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La cantidad de cajas debe ser mayor a cero");
            }
            int fria = cajasRedFria(ubicacion, request.getRedFria());
            if (fria < 0 || fria > ubicacion.getCajas()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "En " + ubicacion.getUbicacion().strip()
                        + " las cajas en red fría van de 0 a " + ubicacion.getCajas());
            }
        }

        Medicamento medicamento = medicamentoRepository.findById(clave)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "La clave " + clave + " no está en el catálogo de Intelisis; no se puede registrar"));

        RegistroIntelisisResponse registro = servicioRegistrosIntelisis
                .buscar(request.getOrigen(), request.getIdIntelisis(), clave, request.getLote())
                .or(() -> caducidadSinIntelisis == null || !"EXISTENCIA".equals(request.getOrigen()) ? java.util.Optional.empty()
                        : java.util.Optional.of(new RegistroIntelisisResponse("EXISTENCIA", null, "Conteo inicial (lote sin registro en Intelisis)",
                        null, java.time.LocalDate.now(), clave, recortar(request.getLote()), caducidadSinIntelisis,
                        null, null, null, null, null, null, null, null)))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Ese registro no está en Intelisis (o ya no está vigente). Hasta que Intelisis lo tenga capturado no se puede recibir."));
        if (registro.bloqueo() != null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, registro.bloqueo());
        }

        // El conteo inicial no es una llegada: es lo que ya estaba en los anaqueles.
        boolean esLlegada = !"EXISTENCIA".equals(registro.origen());
        java.time.LocalDate hoy = java.time.LocalDate.now();
        java.time.LocalDate llegada = !esLlegada ? null : request.getFechaLlegada() == null ? hoy : request.getFechaLlegada();
        if (llegada != null && (llegada.isAfter(hoy) || llegada.isBefore(hoy.minusYears(1)))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El día que llegó puede ser hoy o un día anterior, hasta hace un año");
        }

        // El código de barras es lo que da de alta la clave en SICOMED.
        CodigoBarras codigoBarras = codigoBarrasRepository.findById(codigo).orElse(null);
        if (codigoBarras != null && !codigoBarras.getMedicamento().getClave().equals(clave)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Ese código ya está asociado a la clave " + codigoBarras.getMedicamento().getClave());
        }
        if (codigoBarras == null) {
            codigoBarras = new CodigoBarras();
            codigoBarras.setCodigo(codigo);
            codigoBarras.setMedicamento(medicamento);
            codigoBarras.setProveedor(recortar(proveedorDe(registro), 120));
            codigoBarrasRepository.save(codigoBarras);
        }

        Usuario usuario = usuarioRepository.findByNombreUsuario(nombreUsuarioSolicitante)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Usuario no encontrado"));

        Pedido pedido = registro.pedidoId() == null ? null : pedidoRepository.findById(registro.pedidoId()).orElse(null);
        int totalCajas = ubicaciones.stream().mapToInt(UbicacionCantidad::getCajas).sum();

        Lote lote = new Lote();
        lote.setMedicamento(medicamento);
        lote.setNumeroLote(recortar(registro.lote(), 40));
        lote.setCaducidad(registro.caducidad());
        lote.setProveedor(recortar(proveedorDe(registro), 120));
        lote.setEstatus("DISPONIBLE");
        lote.setPedido(pedido);
        lote.setOrigenIntelisis(registro.origen());
        lote.setIdIntelisis(registro.idIntelisis());
        lote.setMovimientoIntelisis(recortar(registro.movimiento(), 60));
        lote.setReferenciaIntelisis(recortar(registro.referencia(), 100));
        lote.setLoteIntelisis(recortar(registro.lote(), 50));
        lote.setFechaIntelisis(registro.fecha());
        lote.setPiezasIntelisis(registro.piezas());
        lote.setCajasIntelisis(registro.cajas());
        lote.setCajasConfirmadas(totalCajas);
        lote.setObservaciones(recortar(request.getObservaciones(), 300));
        lote.setContrato(recortar(registro.contrato(), 60));
        lote.setFondo(recortar(request.getFondo(), 12));
        lote.setCartaCanje(recortar(request.getCartaCanje(), 3));
        lote.setOrdenSuministro(recortar(request.getOrdenSuministro(), 50));
        int totalRedFria = ubicaciones.stream().mapToInt(u -> cajasRedFria(u, request.getRedFria())).sum();
        // Si no se dijo nada de red fría (alta inicial), queda en null como antes.
        boolean dicho = request.getRedFria() != null || ubicaciones.stream().anyMatch(u -> u.getCajasRedFria() != null);
        lote.setRedFria(dicho ? totalRedFria > 0 : null);
        lote.setCajasRedFria(dicho ? totalRedFria : null);
        lote.setMotivoRedFria(recortar(request.getMotivoRedFria(), 200));
        lote.setFechaLlegada(llegada);
        lote.setEntregadoPor(esLlegada ? recortar(request.getEntregadoPor(), 150) : null);
        lote = loteRepository.save(lote);

        // El alta inicial no es una entrada nueva: es lo que ya estaba en los anaqueles.
        String tipoMovimiento = "EXISTENCIA".equals(registro.origen()) ? "CARGA_INICIAL" : "ENTRADA";
        List<UbicacionCantidad> existenciasRespuesta = new ArrayList<>();
        for (UbicacionCantidad ubicacionCantidad : ubicaciones) {
            // Un estante puede quedar con dos montones del lote: el de red fría y el de temperatura ambiente.
            int fria = cajasRedFria(ubicacionCantidad, request.getRedFria());
            for (boolean enRedFria : new boolean[]{true, false}) {
                int cajas = enRedFria ? fria : ubicacionCantidad.getCajas() - fria;
                if (cajas == 0) {
                    continue;
                }
                Existencia existencia = new Existencia();
                existencia.setLote(lote);
                existencia.setUbicacion(recortar(ubicacionCantidad.getUbicacion(), 40));
                existencia.setCantidadCajas(cajas);
                existencia.setRedFria(enRedFria);
                existencia = existenciaRepository.save(existencia);

                Movimiento movimiento = new Movimiento();
                movimiento.setExistencia(existencia);
                movimiento.setTipo(tipoMovimiento);
                movimiento.setCantidadCajas(cajas);
                movimiento.setUsuario(usuario);
                movimientoRepository.save(movimiento);
            }

            existenciasRespuesta.add(ubicacionCantidad);
        }

        // Lo recibido físicamente cuenta en la partida del pedido (lo de Intelisis no se toca).
        if (pedido != null) {
            pedidoDetalleRepository.findByPedidoIdAndMedicamentoClave(pedido.getId(), clave).ifPresent(detalle -> {
                detalle.setCantidadRecibida(detalle.getCantidadRecibida() + totalCajas);
                pedidoDetalleRepository.save(detalle);
            });
        }

        return new RegistrarEntradaResponse(lote.getId(), lote.getNumeroLote(), lote.getCaducidad(), existenciasRespuesta,
                lote.getMovimientoIntelisis(), registro.cajas(), totalCajas);
    }

    /**
     * Conteo inicial guardado por partes: si el lote ya se dio de alta en una parte anterior, las cajas nuevas
     * se suman a ese mismo lote (en su ubicación, o en una nueva). Vacío si el lote todavía no existe.
     */
    @Transactional
    public java.util.Optional<Long> sumarCargaInicial(String clave, String numeroLote, List<UbicacionCantidad> ubicaciones,
                                                      String nombreUsuario) {
        Lote lote = loteRepository.findFirstByMedicamentoClaveAndOrigenIntelisisAndLoteIntelisisIgnoreCase(clave, "EXISTENCIA", numeroLote)
                .orElse(null);
        if (lote == null) {
            return java.util.Optional.empty();
        }
        Usuario usuario = usuarioRepository.findByNombreUsuario(nombreUsuario)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Usuario no encontrado"));
        List<Existencia> actuales = new ArrayList<>(existenciaRepository.findByLoteId(lote.getId()));
        int total = 0;
        for (UbicacionCantidad u : ubicaciones) {
            String ubicacion = recortar(u.getUbicacion(), 40);
            // El conteo inicial no distingue red fría: se suma al montón sin ella.
            Existencia existencia = actuales.stream().filter(e -> !e.isRedFria() && e.getUbicacion().equalsIgnoreCase(ubicacion)).findFirst().orElse(null);
            if (existencia == null) {
                existencia = new Existencia();
                existencia.setLote(lote);
                existencia.setUbicacion(ubicacion);
                existencia.setCantidadCajas(0);
                actuales.add(existencia);
            }
            existencia.setCantidadCajas(existencia.getCantidadCajas() + u.getCajas());
            existencia = existenciaRepository.save(existencia);
            Movimiento movimiento = new Movimiento();
            movimiento.setExistencia(existencia);
            movimiento.setTipo("CARGA_INICIAL");
            movimiento.setCantidadCajas(u.getCajas());
            movimiento.setUsuario(usuario);
            movimientoRepository.save(movimiento);
            total += u.getCajas();
        }
        lote.setCajasConfirmadas((lote.getCajasConfirmadas() == null ? 0 : lote.getCajasConfirmadas()) + total);
        loteRepository.save(lote);
        return java.util.Optional.of(lote.getId());
    }

    /** Cajas de ese estante que llegaron en red fría: las que se dijeron o, si no, todas o ninguna según redFria. */
    static int cajasRedFria(UbicacionCantidad u, Boolean redFria) {
        return u.getCajasRedFria() != null ? u.getCajasRedFria() : Boolean.TRUE.equals(redFria) ? u.getCajas() : 0;
    }

    private static String proveedorDe(RegistroIntelisisResponse registro) {
        return registro.proveedor() != null ? registro.proveedor() : "Sin proveedor en Intelisis";
    }

    private static String recortar(String valor) {
        if (valor == null || valor.isBlank()) {
            return null;
        }
        return valor.strip();
    }

    private static String recortar(String valor, int maximo) {
        String limpio = recortar(valor);
        return limpio == null || limpio.length() <= maximo ? limpio : limpio.substring(0, maximo);
    }
}
