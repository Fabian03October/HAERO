package com.example.backend.farmacia.service;

import com.example.backend.almacen.entity.Medicamento;
import com.example.backend.farmacia.dto.CajaEntregaRequest;
import com.example.backend.farmacia.dto.ClaveNoGuardadaResponse;
import com.example.backend.farmacia.dto.ClaveQuitadaRequest;
import com.example.backend.farmacia.dto.ClaveRecetaRequest;
import com.example.backend.farmacia.dto.PartidaRecetaIntelisis;
import com.example.backend.farmacia.dto.RecetaIntelisisResponse;
import com.example.backend.farmacia.dto.RegistrarEntregaRequest;
import com.example.backend.farmacia.entity.ClaveQuitada;
import com.example.backend.farmacia.entity.ClaveReceta;
import com.example.backend.farmacia.entity.LoteFarmacia;
import com.example.backend.farmacia.entity.Receta;
import com.example.backend.farmacia.repository.ClaveQuitadaRepository;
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
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Ventanilla: una receta a la que le quitaron claves en la primera visita (caso folio 400582). Las que vienen en
 * Intelisis y se quitaron sin motivo se proponen y se pueden agregar; las que se quitaron con motivo ya no salen.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ServicioEntregasClavesQuitadasTest {

    private static final String ESPIRONOLACTONA = "010.000.2304.01";
    private static final String DILTIAZEM = "010.000.2112.00";
    private static final String ACENOCUMAROL = "010.000.0624.01";

    @Mock private RecetaRepository recetas;
    @Mock private EntregaRepository entregas;
    @Mock private LoteFarmaciaRepository lotes;
    @Mock private ServicioInventarioFarmacia inventario;
    @Mock private PartidaEntregaRepository partidas;
    @Mock private ResurtimientoRepository resurtimientos;
    @Mock private RecetaFaltanteRepository faltantes;
    @Mock private ServicioRecetasIntelisis recetasIntelisis;
    @Mock private ClaveQuitadaRepository quitadas;

    private ServicioEntregas servicio;
    private Usuario usuario;
    private Receta receta;
    private ClaveReceta espironolactona;

    @BeforeEach
    void configurar() {
        servicio = new ServicioEntregas(recetas, entregas, lotes, inventario, 30, partidas, resurtimientos, faltantes, recetasIntelisis,
                org.mockito.Mockito.mock(FoliosAnuales.class), org.mockito.Mockito.mock(ServicioCambioFecha.class), quitadas);
        usuario = new Usuario();
        usuario.setNombreCompleto("Juan Pérez");
        when(inventario.usuario("juan")).thenReturn(usuario);

        receta = new Receta();
        receta.setId(1L);
        receta.setFolio("400582");
        receta.setPacienteNombre("Paciente");
        receta.setEstado(Receta.PARCIAL);
        receta.setUsuario(usuario);
        espironolactona = new ClaveReceta();
        espironolactona.setReceta(receta);
        espironolactona.setMedicamento(medicamento(ESPIRONOLACTONA));
        espironolactona.setPiezasIndicadas(180);
        espironolactona.setPiezasEntregadas(60);
        receta.getClaves().add(espironolactona);
        when(recetas.findByFolioIgnoreCase("400582")).thenReturn(Optional.of(receta));
        when(quitadas.findByRecetaId(1L)).thenReturn(List.of());

        // En Intelisis la receta trae 3 claves; en SICOMED solo quedó la Espironolactona.
        when(recetasIntelisis.porFolio("400582")).thenReturn(new RecetaIntelisisResponse("400582", "441053", null, "NOTA EVOLUCION", null, "PARCIAL",
                List.of(partida(ESPIRONOLACTONA, 180), partida(DILTIAZEM, 180), partida(ACENOCUMAROL, 90)), null, null, "FIRMADO"));
        when(inventario.medicamento(DILTIAZEM)).thenReturn(medicamento(DILTIAZEM));
        when(inventario.medicamento(ACENOCUMAROL)).thenReturn(medicamento(ACENOCUMAROL));
    }

    @Test
    void proponeLasClavesDeIntelisisQueNoQuedaronGuardadas() {
        List<ClaveNoGuardadaResponse> propuestas = servicio.clavesNoGuardadas("400582");

        assertThat(propuestas).extracting(ClaveNoGuardadaResponse::clave).containsExactly(DILTIAZEM, ACENOCUMAROL);
        assertThat(propuestas).extracting(ClaveNoGuardadaResponse::piezasIndicadas).containsExactly(180, 90);
    }

    @Test
    void laClaveQuitadaConMotivo_yaNoSePropone() {
        ClaveQuitada q = new ClaveQuitada();
        q.setClave(DILTIAZEM);
        q.setMotivo("El médico se equivocó de clave");
        when(quitadas.findByRecetaId(1L)).thenReturn(List.of(q));

        assertThat(servicio.clavesNoGuardadas("400582")).extracting(ClaveNoGuardadaResponse::clave).containsExactly(ACENOCUMAROL);
    }

    @Test
    void sinIntelisis_noSeProponeNada() {
        when(recetasIntelisis.porFolio("400582")).thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Intelisis no respondió"));

        assertThat(servicio.clavesNoGuardadas("400582")).isEmpty();
    }

    @Test
    void alSurtirLoQueFalta_seAgregaLaClaveElegidaYSeEntrega() {
        when(lotes.findByMedicamentoClave(ESPIRONOLACTONA)).thenReturn(List.of(lote(ESPIRONOLACTONA, 7L)));
        when(lotes.findByMedicamentoClave(DILTIAZEM)).thenReturn(List.of(lote(DILTIAZEM, 8L)));

        RegistrarEntregaRequest pedido = new RegistrarEntregaRequest();
        pedido.setFolioReceta("400582");
        pedido.setClaves(List.of(clave(ESPIRONOLACTONA, null, ServicioEntregas.POR_PERIODOS), clave(DILTIAZEM, 180, ServicioEntregas.POR_PERIODOS)));
        pedido.setCajas(List.of(caja(ESPIRONOLACTONA, 60), caja(DILTIAZEM, 60)));
        // El Acenocumarol no se eligió: no se agrega (lo decide el despachador).
        servicio.registrar(pedido, "juan");

        assertThat(receta.getClaves()).extracting(c -> c.getMedicamento().getClave()).containsExactly(ESPIRONOLACTONA, DILTIAZEM);
        ClaveReceta diltiazem = receta.getClaves().get(1);
        assertThat(diltiazem.getPiezasIndicadas()).isEqualTo(180);
        assertThat(diltiazem.getPiezasEntregadas()).isEqualTo(60);
    }

    @Test
    void unaClaveQueNoVieneEnIntelisis_seSigueRechazando() {
        when(inventario.medicamento("010.000.9999.00")).thenReturn(medicamento("010.000.9999.00"));
        RegistrarEntregaRequest pedido = new RegistrarEntregaRequest();
        pedido.setFolioReceta("400582");
        pedido.setClaves(List.of(clave("010.000.9999.00", 30, null)));
        pedido.setCajas(List.of(caja("010.000.9999.00", 30)));

        assertThatThrownBy(() -> servicio.registrar(pedido, "juan"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("no está en la receta 400582");
    }

    @Test
    void laClaveQuitadaSeGuardaConSuMotivo() {
        when(lotes.findByMedicamentoClave(ESPIRONOLACTONA)).thenReturn(List.of(lote(ESPIRONOLACTONA, 7L)));
        RegistrarEntregaRequest pedido = new RegistrarEntregaRequest();
        pedido.setFolioReceta("400582");
        pedido.setClaves(List.of());
        pedido.setCajas(List.of(caja(ESPIRONOLACTONA, 120)));
        pedido.setQuitadas(List.of(quitada(DILTIAZEM, "El médico se equivocó de clave")));

        servicio.registrar(pedido, "juan");

        ArgumentCaptor<ClaveQuitada> captor = ArgumentCaptor.forClass(ClaveQuitada.class);
        verify(quitadas).save(captor.capture());
        assertThat(captor.getValue().getClave()).isEqualTo(DILTIAZEM);
        assertThat(captor.getValue().getMotivo()).isEqualTo("El médico se equivocó de clave");
        assertThat(captor.getValue().getUsuario()).isSameAs(usuario);
    }

    @Test
    void laClaveQuitadaSinMotivo_noSeAcepta() {
        when(lotes.findByMedicamentoClave(ESPIRONOLACTONA)).thenReturn(List.of(lote(ESPIRONOLACTONA, 7L)));
        RegistrarEntregaRequest pedido = new RegistrarEntregaRequest();
        pedido.setFolioReceta("400582");
        pedido.setClaves(List.of());
        pedido.setCajas(List.of(caja(ESPIRONOLACTONA, 120)));
        pedido.setQuitadas(List.of(quitada(DILTIAZEM, "  ")));

        assertThatThrownBy(() -> servicio.registrar(pedido, "juan"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("por qué se quitó la clave " + DILTIAZEM);
        verify(quitadas, never()).save(any());
    }

    /** Receta surtida: todo lo guardado ya se entregó, pero en Intelisis venía un medicamento que nunca se guardó. */
    private void surtida() {
        espironolactona.setPiezasEntregadas(180);
        receta.setEstado(Receta.SURTIDA);
    }

    @Test
    void recetaSurtida_seSurteElMedicamentoQueNuncaSeGuardo_sinReabrirLoDemas() {
        surtida();
        when(lotes.findByMedicamentoClave(DILTIAZEM)).thenReturn(List.of(lote(DILTIAZEM, 8L)));
        RegistrarEntregaRequest pedido = new RegistrarEntregaRequest();
        pedido.setFolioReceta("400582");
        pedido.setClaves(List.of(clave(DILTIAZEM, 180, null)));
        pedido.setCajas(List.of(caja(DILTIAZEM, 180)));

        servicio.registrar(pedido, "juan");

        assertThat(receta.getClaves()).extracting(c -> c.getMedicamento().getClave()).containsExactly(ESPIRONOLACTONA, DILTIAZEM);
        assertThat(espironolactona.getPiezasIndicadas()).isEqualTo(180);
        assertThat(espironolactona.getPiezasEntregadas()).isEqualTo(180);
        assertThat(receta.getClaves().get(1).getPiezasEntregadas()).isEqualTo(180);
        assertThat(receta.getEstado()).isEqualTo(Receta.SURTIDA);
    }

    @Test
    void recetaSurtida_sinMedicamentoNuevo_sigueBloqueada() {
        surtida();
        RegistrarEntregaRequest pedido = new RegistrarEntregaRequest();
        pedido.setFolioReceta("400582");
        pedido.setClaves(List.of());
        pedido.setCajas(List.of(caja(ESPIRONOLACTONA, 30)));

        assertThatThrownBy(() -> servicio.registrar(pedido, "juan"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("ya se surtió por completo");
    }

    @Test
    void recetaSurtida_unaClaveQueNoVieneEnIntelisis_seRechaza() {
        surtida();
        when(inventario.medicamento("010.000.9999.00")).thenReturn(medicamento("010.000.9999.00"));
        RegistrarEntregaRequest pedido = new RegistrarEntregaRequest();
        pedido.setFolioReceta("400582");
        pedido.setClaves(List.of(clave("010.000.9999.00", 30, null)));
        pedido.setCajas(List.of(caja("010.000.9999.00", 30)));

        assertThatThrownBy(() -> servicio.registrar(pedido, "juan"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("no está en la receta 400582");
    }

    private static Medicamento medicamento(String clave) {
        Medicamento m = new Medicamento();
        m.setClave(clave);
        m.setPiezasPorCaja(30);
        return m;
    }

    private static PartidaRecetaIntelisis partida(String clave, int piezas) {
        return new PartidaRecetaIntelisis(clave, "Medicamento " + clave, 30, piezas, true, clave, null, null);
    }

    private static LoteFarmacia lote(String clave, long id) {
        LoteFarmacia lote = new LoteFarmacia();
        lote.setId(id);
        lote.setMedicamento(medicamento(clave));
        lote.setNumeroLote("L" + id);
        lote.setCaducidad(LocalDate.now().plusMonths(12));
        lote.setPiezas(500);
        return lote;
    }

    private static ClaveRecetaRequest clave(String clave, Integer piezasIndicadas, String motivo) {
        ClaveRecetaRequest c = new ClaveRecetaRequest();
        c.setClave(clave);
        c.setPiezasIndicadas(piezasIndicadas);
        c.setMotivo(motivo);
        return c;
    }

    private static CajaEntregaRequest caja(String clave, int piezas) {
        CajaEntregaRequest caja = new CajaEntregaRequest();
        caja.setClave(clave);
        caja.setPiezas(piezas);
        return caja;
    }

    private static ClaveQuitadaRequest quitada(String clave, String motivo) {
        ClaveQuitadaRequest q = new ClaveQuitadaRequest();
        q.setClave(clave);
        q.setMotivo(motivo);
        return q;
    }
}
