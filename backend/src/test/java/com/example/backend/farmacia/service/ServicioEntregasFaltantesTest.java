package com.example.backend.farmacia.service;

import com.example.backend.almacen.entity.Medicamento;
import com.example.backend.farmacia.dto.CajaEntregaRequest;
import com.example.backend.farmacia.dto.ClaveRecetaRequest;
import com.example.backend.farmacia.dto.RegistrarEntregaRequest;
import com.example.backend.farmacia.dto.PacienteRequest;
import com.example.backend.farmacia.entity.ClaveReceta;
import com.example.backend.farmacia.entity.LoteFarmacia;
import com.example.backend.farmacia.entity.Receta;
import com.example.backend.farmacia.entity.RecetaFaltante;
import com.example.backend.farmacia.repository.EntregaRepository;
import com.example.backend.farmacia.repository.LoteFarmaciaRepository;
import com.example.backend.farmacia.repository.PartidaEntregaRepository;
import com.example.backend.farmacia.repository.RecetaFaltanteRepository;
import com.example.backend.farmacia.repository.RecetaRepository;
import com.example.backend.farmacia.repository.ResurtimientoRepository;
import com.example.backend.usuarios.entity.Usuario;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Historial de lo que no se le entregó al paciente: queda con motivo, quién y cuándo, y no se borra. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ServicioEntregasFaltantesTest {

    private static final String CLAVE = "010.000.0101.00";

    @Mock private RecetaRepository recetas;
    @Mock private EntregaRepository entregas;
    @Mock private LoteFarmaciaRepository lotes;
    @Mock private ServicioInventarioFarmacia inventario;
    @Mock private PartidaEntregaRepository partidas;
    @Mock private ResurtimientoRepository resurtimientos;
    @Mock private RecetaFaltanteRepository faltantes;
    @Mock private ServicioRecetasIntelisis recetasIntelisis;

    private ServicioEntregas servicio;
    private Usuario usuario;
    private Receta receta;
    private ClaveReceta clave;

    @BeforeEach
    void configurar() {
        servicio = new ServicioEntregas(recetas, entregas, lotes, inventario, 30, partidas, resurtimientos, faltantes, recetasIntelisis,
                org.mockito.Mockito.mock(FoliosAnuales.class), org.mockito.Mockito.mock(ServicioCambioFecha.class),
                org.mockito.Mockito.mock(com.example.backend.farmacia.repository.ClaveQuitadaRepository.class));
        usuario = new Usuario();
        usuario.setNombreCompleto("Juan Pérez");
        when(inventario.usuario("juan")).thenReturn(usuario);

        Medicamento medicamento = new Medicamento();
        medicamento.setClave(CLAVE);
        receta = new Receta();
        receta.setId(1L);
        receta.setFolio("R-100");
        receta.setPacienteNombre("Paciente");
        receta.setEstado(Receta.PARCIAL);
        receta.setUsuario(usuario);
        clave = new ClaveReceta();
        clave.setReceta(receta);
        clave.setMedicamento(medicamento);
        clave.setPiezasIndicadas(10);
        receta.getClaves().add(clave);
        when(recetas.findByFolioIgnoreCase("R-100")).thenReturn(Optional.of(receta));
    }

    @Test
    void alMarcarNoDispensada_quedaEnElHistorialConPiezasMotivoYQuien() {
        when(lotes.findByMedicamentoClave(CLAVE)).thenReturn(List.of());

        servicio.registrar(pedido(true, null), "juan");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RecetaFaltante>> captor = ArgumentCaptor.forClass(List.class);
        verify(faltantes).saveAll(captor.capture());
        RecetaFaltante f = captor.getValue().get(0);
        assertThat(f.getTipo()).isEqualTo(RecetaFaltante.NO_DISPENSADA);
        assertThat(f.getPiezas()).isEqualTo(10);
        assertThat(f.getMotivo()).isEqualTo(ServicioEntregas.SIN_EXISTENCIA);
        assertThat(f.getUsuario()).isSameAs(usuario);
        assertThat(f.getFecha()).isNotNull();
        assertThat(f.getEntrega()).isNull();
    }

    @Test
    void alEntregarDespues_laMarcaSeQuitaPeroElHistorialNoSeBorra() {
        clave.setNoDispensada(true);
        clave.setMotivo("Sin existencia");
        LoteFarmacia lote = new LoteFarmacia();
        lote.setId(7L);
        lote.setMedicamento(clave.getMedicamento());
        lote.setNumeroLote("A1");
        lote.setCaducidad(LocalDate.now().plusMonths(6));
        lote.setPiezas(50);
        when(lotes.findByMedicamentoClave(CLAVE)).thenReturn(List.of(lote));

        RegistrarEntregaRequest pedido = pedido(false, null);
        pedido.setClaves(List.of());
        CajaEntregaRequest caja = new CajaEntregaRequest();
        caja.setClave(CLAVE);
        caja.setPiezas(10);
        pedido.setCajas(List.of(caja));
        servicio.registrar(pedido, "juan");

        assertThat(clave.isNoDispensada()).isFalse();
        verify(faltantes, never()).saveAll(anyIterable());
        verify(faltantes, never()).delete(any());
        verify(faltantes, never()).deleteAll(anyIterable());
        verify(faltantes, never()).deleteAll();
    }

    @Test
    void entregaParcialConMotivo_quedaEnElHistorialConLasPiezasQueFaltaron() {
        when(lotes.findByMedicamentoClave(CLAVE)).thenReturn(List.of(lote(50)));

        servicio.registrar(conCaja(pedido(false, "El paciente no lo quiso"), 6), "juan");

        RecetaFaltante f = guardado();
        assertThat(f.getTipo()).isEqualTo(RecetaFaltante.PARCIAL);
        assertThat(f.getPiezas()).isEqualTo(4);
        assertThat(f.getMotivo()).isEqualTo("El paciente no lo quiso");
        assertThat(f.getUsuario()).isSameAs(usuario);
    }

    @Test
    void entregaParcialSinMotivo_yYaNoQuedaExistencia_elMotivoEsSinExistenciaSuficiente() {
        when(lotes.findByMedicamentoClave(CLAVE)).thenReturn(List.of(lote(6)));

        servicio.registrar(conCaja(pedido(false, null), 6), "juan");

        assertThat(guardado().getMotivo()).isEqualTo(ServicioEntregas.SIN_EXISTENCIA_SUFICIENTE);
    }

    @Test
    void entregaParcialSinMotivo_conExistencia_pideElMotivo() {
        when(lotes.findByMedicamentoClave(CLAVE)).thenReturn(List.of(lote(50)));

        assertThatThrownBy(() -> servicio.registrar(conCaja(pedido(false, null), 6), "juan"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("escribe por qué no se entrega completa");
    }

    @Test
    void claveQueSeQuedaSinCajasNiMarca_noSeDejaPasar() {
        Medicamento otro = new Medicamento();
        otro.setClave("010.000.0202.00");
        ClaveReceta segunda = new ClaveReceta();
        segunda.setReceta(receta);
        segunda.setMedicamento(otro);
        segunda.setPiezasIndicadas(5);
        receta.getClaves().add(segunda);
        when(lotes.findByMedicamentoClave(CLAVE)).thenReturn(List.of(lote(50)));

        RegistrarEntregaRequest pedido = conCaja(pedido(false, null), 10);
        pedido.setClaves(List.of());

        assertThatThrownBy(() -> servicio.registrar(pedido, "juan"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("010.000.0202.00 se queda sin entregar");
    }

    @Test
    void recetaCancelada_noSeSurteSinReabrirla_yAlReabrirlaSeEntrega() {
        // El químico capturó 59 de 60, devolvió marcando "la receta se canceló" y luego quiso surtirla bien.
        receta.setEstado(Receta.CANCELADA);
        when(lotes.findByMedicamentoClave(CLAVE)).thenReturn(List.of(lote(50)));

        assertThatThrownBy(() -> servicio.registrar(conCaja(pedido(false, null), 10), "juan"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining(ServicioEntregas.RECETA_CANCELADA);

        RegistrarEntregaRequest reabrir = conCaja(pedido(false, null), 10);
        reabrir.setReabrirCancelada(true);
        servicio.registrar(reabrir, "juan");
        assertThat(receta.getEstado()).isEqualTo(Receta.SURTIDA);
    }

    @Test
    void recetaNueva_guardaElMedicoComoVieneEnIntelisis() {
        when(recetas.findByFolioIgnoreCase("R-200")).thenReturn(Optional.empty());
        when(inventario.medicamento(CLAVE)).thenReturn(clave.getMedicamento());
        when(lotes.findByMedicamentoClave(CLAVE)).thenReturn(List.of(lote(50)));
        when(recetasIntelisis.medicoDe("R-200")).thenReturn(Optional.of(
                new ServicioRecetasIntelisis.MedicoReceta("74525", "Dra. Ana López", "Dr. Luis Ruiz")));

        servicio.registrar(recetaNueva(), "juan");

        ArgumentCaptor<Receta> captor = ArgumentCaptor.forClass(Receta.class);
        verify(recetas).save(captor.capture());
        assertThat(captor.getValue().getMedico()).isEqualTo("Dra. Ana López");
        assertThat(captor.getValue().getMedicoAdscrito()).isEqualTo("Dr. Luis Ruiz");
        assertThat(captor.getValue().getIdRecetaIntelisis()).isEqualTo("74525");
    }

    @Test
    void recetaNueva_sinIntelisis_seGuardaSinMedico() {
        when(recetas.findByFolioIgnoreCase("R-200")).thenReturn(Optional.empty());
        when(inventario.medicamento(CLAVE)).thenReturn(clave.getMedicamento());
        when(lotes.findByMedicamentoClave(CLAVE)).thenReturn(List.of(lote(50)));
        when(recetasIntelisis.medicoDe("R-200")).thenReturn(Optional.empty());

        servicio.registrar(recetaNueva(), "juan");

        ArgumentCaptor<Receta> captor = ArgumentCaptor.forClass(Receta.class);
        verify(recetas).save(captor.capture());
        assertThat(captor.getValue().getMedico()).isNull();
    }

    private RegistrarEntregaRequest recetaNueva() {
        ClaveRecetaRequest c = new ClaveRecetaRequest();
        c.setClave(CLAVE);
        c.setPiezasIndicadas(10);
        PacienteRequest paciente = new PacienteRequest();
        paciente.setNombre("Paciente Nuevo");
        RegistrarEntregaRequest pedido = new RegistrarEntregaRequest();
        pedido.setFolioReceta("R-200");
        pedido.setPaciente(paciente);
        pedido.setClaves(List.of(c));
        return conCaja(pedido, 10);
    }

    @Test
    void noDispensadaPorSinExistencia_conPiezasEnElEstante_noSeAcepta() {
        when(lotes.findByMedicamentoClave(CLAVE)).thenReturn(List.of(lote(50)));

        assertThatThrownBy(() -> servicio.registrar(pedido(true, "sin existencias"), "juan"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Hay 50 piezas")
                .hasMessageContaining("no se puede poner");
    }

    @Test
    void noDispensadaConOtroMotivo_conPiezasEnElEstante_siSeAcepta() {
        when(lotes.findByMedicamentoClave(CLAVE)).thenReturn(List.of(lote(50)));

        servicio.registrar(pedido(true, "El paciente no lo quiso"), "juan");

        assertThat(guardado().getMotivo()).isEqualTo("El paciente no lo quiso");
    }

    @Test
    void parcialPorSinExistenciaSuficiente_siTodaviaQueda_noSeAcepta() {
        when(lotes.findByMedicamentoClave(CLAVE)).thenReturn(List.of(lote(50)));

        assertThatThrownBy(() -> servicio.registrar(conCaja(pedido(false, "Sin existencia suficiente"), 6), "juan"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Todavía quedan 44 piezas");
    }

    @Test
    void reconoceLasFormasDeEscribirSinExistencia() {
        assertThat(ServicioEntregas.diceSinExistencia("SIN EXISTENCIA")).isTrue();
        assertThat(ServicioEntregas.diceSinExistencia("  sin   existencias en farmacia")).isTrue();
        assertThat(ServicioEntregas.diceSinExistencia("No hay existencia")).isTrue();
        assertThat(ServicioEntregas.diceSinExistencia("El paciente no lo quiso")).isFalse();
    }

    @Test
    void porPeriodos_conExistenciaEnElEstante_siSeAceptaYQuedaEnElHistorial() {
        when(lotes.findByMedicamentoClave(CLAVE)).thenReturn(List.of(lote(50)));

        servicio.registrar(conCaja(pedido(false, ServicioEntregas.POR_PERIODOS), 5), "juan");

        RecetaFaltante f = guardado();
        assertThat(f.getTipo()).isEqualTo(RecetaFaltante.PARCIAL);
        assertThat(f.getPiezas()).isEqualTo(5);
        assertThat(f.getMotivo()).isEqualTo(ServicioEntregas.POR_PERIODOS);
    }

    @Test
    void porPeriodos_laRecetaValeUnAnioYNoTreintaDias() {
        clave.setPiezasEntregadas(5);
        receta.setFecha(java.time.LocalDateTime.now().minusDays(240)); // 8 meses: sigue vigente si es por periodos
        when(resurtimientos.findFirstByRecetaIdOrderByFechaDesc(1L)).thenReturn(Optional.empty());
        when(faltantes.findByClaveRecetaRecetaIdOrderByFechaAsc(1L)).thenReturn(List.of(faltante("Sin existencia suficiente")));
        assertThat(servicio.vencida(receta)).isTrue();

        when(faltantes.findByClaveRecetaRecetaIdOrderByFechaAsc(1L)).thenReturn(List.of(faltante(ServicioEntregas.POR_PERIODOS)));
        assertThat(servicio.vencida(receta)).isFalse();

        receta.setFecha(java.time.LocalDateTime.now().minusDays(400));
        assertThat(servicio.vencida(receta)).isTrue();
    }

    @Test
    void porPeriodos_noCuentaEnClavesPendientes() {
        clave.setPiezasEntregadas(5);
        clave.getMedicamento().setNombreGenerico("Carvedilol");
        when(recetas.findByEstadoInAndFolioNotLikeOrderByFechaDesc(any(), any())).thenReturn(List.of(receta));
        when(faltantes.findByClaveRecetaRecetaIdOrderByFechaAsc(1L)).thenReturn(List.of(faltante(ServicioEntregas.POR_PERIODOS)));
        assertThat(servicio.clavesPendientes()).isEmpty();

        when(faltantes.findByClaveRecetaRecetaIdOrderByFechaAsc(1L)).thenReturn(List.of(faltante("El paciente no lo quiso")));
        assertThat(servicio.clavesPendientes()).hasSize(1);
    }

    @Test
    void reconoceLasFormasDeEscribirPorPeriodos() {
        assertThat(ServicioEntregas.esPorPeriodos(ServicioEntregas.POR_PERIODOS)).isTrue();
        assertThat(ServicioEntregas.esPorPeriodos("  POR PERÍODOS cada 2 meses")).isTrue();
        assertThat(ServicioEntregas.esPorPeriodos("Sin existencia suficiente")).isFalse();
        assertThat(ServicioEntregas.esPorPeriodos(null)).isFalse();
    }

    private RecetaFaltante faltante(String motivo) {
        RecetaFaltante f = new RecetaFaltante();
        f.setClaveReceta(clave);
        f.setTipo(RecetaFaltante.PARCIAL);
        f.setPiezas(5);
        f.setMotivo(motivo);
        return f;
    }

    private RecetaFaltante guardado() {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RecetaFaltante>> captor = ArgumentCaptor.forClass(List.class);
        verify(faltantes).saveAll(captor.capture());
        return captor.getValue().get(0);
    }

    private LoteFarmacia lote(int piezas) {
        LoteFarmacia lote = new LoteFarmacia();
        lote.setId(7L);
        lote.setMedicamento(clave.getMedicamento());
        lote.setNumeroLote("A1");
        lote.setCaducidad(LocalDate.now().plusMonths(6));
        lote.setPiezas(piezas);
        return lote;
    }

    private static RegistrarEntregaRequest conCaja(RegistrarEntregaRequest pedido, int piezas) {
        CajaEntregaRequest caja = new CajaEntregaRequest();
        caja.setClave(CLAVE);
        caja.setPiezas(piezas);
        pedido.setCajas(List.of(caja));
        return pedido;
    }

    private RegistrarEntregaRequest pedido(boolean noDispensada, String motivo) {
        ClaveRecetaRequest c = new ClaveRecetaRequest();
        c.setClave(CLAVE);
        c.setNoDispensada(noDispensada);
        c.setMotivo(motivo);
        RegistrarEntregaRequest pedido = new RegistrarEntregaRequest();
        pedido.setFolioReceta("R-100");
        pedido.setClaves(List.of(c));
        pedido.setCajas(List.of());
        return pedido;
    }
}
