package com.example.backend.farmacia.service;

import com.example.backend.almacen.entity.Medicamento;
import com.example.backend.farmacia.dto.PartidaDevueltaRequest;
import com.example.backend.farmacia.dto.RegistrarDevolucionRequest;
import com.example.backend.farmacia.entity.Devolucion;
import com.example.backend.farmacia.entity.Entrega;
import com.example.backend.farmacia.entity.LoteFarmacia;
import com.example.backend.farmacia.entity.MovimientoFarmacia;
import com.example.backend.farmacia.entity.PartidaDevolucion;
import com.example.backend.farmacia.entity.PartidaEntrega;
import com.example.backend.farmacia.entity.Receta;
import com.example.backend.farmacia.repository.CorteFarmaciaRepository;
import com.example.backend.farmacia.repository.DevolucionRepository;
import com.example.backend.farmacia.repository.EntregaRepository;
import com.example.backend.farmacia.repository.LoteFarmaciaRepository;
import com.example.backend.farmacia.repository.PartidaEntregaRepository;
import com.example.backend.farmacia.repository.RecetaRepository;
import com.example.backend.usuarios.entity.Usuario;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Devoluciones: el lote de la caja que regresa se comprueba (escaneo o revisado a mano) antes de volver al inventario. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ServicioDevolucionesTest {

    @Mock private EntregaRepository entregas;
    @Mock private RecetaRepository recetas;
    @Mock private PartidaEntregaRepository partidas;
    @Mock private LoteFarmaciaRepository lotes;
    @Mock private DevolucionRepository devoluciones;
    @Mock private CorteFarmaciaRepository cortes;
    @Mock private ServicioInventarioFarmacia inventario;

    private ServicioDevoluciones servicio;
    private Entrega entrega;
    private LoteFarmacia lote;

    @BeforeEach
    void configurar() {
        servicio = new ServicioDevoluciones(entregas, recetas, partidas, lotes, devoluciones, cortes, inventario,
                org.mockito.Mockito.mock(FoliosAnuales.class), org.mockito.Mockito.mock(com.example.backend.farmacia.repository.FarmaciaHojaBajaRepository.class));
        when(inventario.usuario("juan")).thenReturn(new Usuario());
        entrega = entregaDe("R-100");
        when(entregas.bloquear(1L)).thenReturn(Optional.of(entrega));
        when(cortes.findById(any())).thenReturn(Optional.empty());
    }

    @Test
    void sinComprobarElLote_noSeRegistra() {
        assertThatThrownBy(() -> servicio.registrar(pedido(null), "juan"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("falta comprobar que es del lote A1");
        verify(inventario, never()).mover(any(), anyString(), anyInt(), any(), any());
    }

    @Test
    void conLoteRevisadoAMano_regresaAlLoteYQuedaComoSeComprobo() {
        servicio.registrar(pedido("MANUAL"), "juan");

        ArgumentCaptor<Devolucion> captor = ArgumentCaptor.forClass(Devolucion.class);
        verify(devoluciones).save(captor.capture());
        assertThat(captor.getValue().getPartidas().get(0).getVerificacionLote()).isEqualTo(PartidaDevolucion.MANUAL);
        verify(inventario).mover(eq(lote), eq(MovimientoFarmacia.DEVOLUCION), eq(4), any(), any());
    }

    @Test
    void loDevueltoVuelveAQuedarPendienteParaDespacharloOtraVez() {
        servicio.registrar(pedido("MANUAL"), "juan");
        ArgumentCaptor<com.example.backend.farmacia.entity.Receta> receta = ArgumentCaptor.forClass(com.example.backend.farmacia.entity.Receta.class);
        verify(recetas).save(receta.capture());
        assertThat(receta.getValue().getClaves().get(0).pendiente()).isEqualTo(4);
        assertThat(receta.getValue().getEstado()).isEqualTo(com.example.backend.farmacia.entity.Receta.PARCIAL);
    }

    @Test
    void siLaRecetaSeCanceloQuedaCerrada() {
        var pedido = pedido("MANUAL");
        pedido.setCancelarReceta(true);
        servicio.registrar(pedido, "juan");
        ArgumentCaptor<com.example.backend.farmacia.entity.Receta> receta = ArgumentCaptor.forClass(com.example.backend.farmacia.entity.Receta.class);
        verify(recetas).save(receta.capture());
        assertThat(receta.getValue().getEstado()).isEqualTo(com.example.backend.farmacia.entity.Receta.CANCELADA);
    }

    @Test
    void laEntregaSePideBloqueada_paraQueDosDevolucionesNoPasenALaVez() {
        servicio.registrar(pedido("ESCANEO"), "juan");

        verify(entregas).bloquear(1L);
        verify(entregas, never()).findById(any());
    }

    @Test
    void loYaDevuelto_seDescuentaDeLoQueSePuedeDevolver() {
        entrega.getPartidas().get(0).setPiezasDevueltas(8);

        assertThatThrownBy(() -> servicio.registrar(pedido("ESCANEO"), "juan"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("solo se pueden devolver 2 piezas");
    }

    @Test
    void laMarcaDeCarrito_soloValeParaHospitalizacion() {
        assertThatThrownBy(() -> servicio.registrar(pedido(PartidaDevolucion.CARRITO), "juan"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("falta comprobar");
    }

    private RegistrarDevolucionRequest pedido(String verificacion) {
        PartidaDevueltaRequest p = new PartidaDevueltaRequest();
        p.setPartidaId(5L);
        p.setPiezas(4);
        p.setVerificacion(verificacion);
        RegistrarDevolucionRequest pedido = new RegistrarDevolucionRequest();
        pedido.setEntregaId(1L);
        pedido.setMotivo("Cambio de tratamiento");
        pedido.setPartidas(List.of(p));
        return pedido;
    }

    private Entrega entregaDe(String folioReceta) {
        Medicamento m = new Medicamento();
        m.setClave("010.000.0101.00");
        lote = new LoteFarmacia();
        lote.setId(7L);
        lote.setMedicamento(m);
        lote.setNumeroLote("A1");
        lote.setCaducidad(LocalDate.now().plusMonths(6));
        lote.setPiezas(20);
        Receta receta = new Receta();
        receta.setFolio(folioReceta);
        receta.setPacienteNombre("Paciente");
        Entrega e = new Entrega();
        e.setId(1L);
        e.setFecha(LocalDateTime.now());
        e.setReceta(receta);
        PartidaEntrega partida = new PartidaEntrega();
        partida.setId(5L);
        partida.setEntrega(e);
        partida.setLote(lote);
        partida.setPiezas(10);
        partida.setPiezasDevueltas(0);
        com.example.backend.farmacia.entity.ClaveReceta clave = new com.example.backend.farmacia.entity.ClaveReceta();
        clave.setMedicamento(m);
        clave.setPiezasIndicadas(10);
        clave.setPiezasEntregadas(10);
        receta.getClaves().add(clave);
        partida.setClaveReceta(clave);
        e.getPartidas().add(partida);
        return e;
    }
}
