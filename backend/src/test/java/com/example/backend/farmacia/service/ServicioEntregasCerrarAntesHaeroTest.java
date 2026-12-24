package com.example.backend.farmacia.service;

import com.example.backend.almacen.entity.Medicamento;
import com.example.backend.farmacia.entity.ClaveReceta;
import com.example.backend.farmacia.entity.Receta;
import com.example.backend.farmacia.entity.RecetaFaltante;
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
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Ventanilla: receta de agosto (antes de HAERO) surtida por partes; lo que el sistema ve como faltante ya se entregó
 * antes, anotado en pluma en la hoja. Se cierra con motivo, sin mover inventario.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ServicioEntregasCerrarAntesHaeroTest {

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
    private ClaveReceta clave;

    @BeforeEach
    void configurar() {
        servicio = new ServicioEntregas(recetas, entregas, lotes, inventario, 30, partidas, resurtimientos, faltantes, recetasIntelisis,
                org.mockito.Mockito.mock(FoliosAnuales.class), org.mockito.Mockito.mock(ServicioCambioFecha.class), quitadas);
        usuario = new Usuario();
        usuario.setNombreCompleto("Juan Pérez");
        when(inventario.usuario("juan")).thenReturn(usuario);

        receta = new Receta();
        receta.setId(1L);
        receta.setFolio("400100");
        receta.setPacienteNombre("Paciente");
        receta.setEstado(Receta.PARCIAL);
        receta.setUsuario(usuario);
        Medicamento m = new Medicamento();
        m.setClave("010.000.2304.01");
        clave = new ClaveReceta();
        clave.setReceta(receta);
        clave.setMedicamento(m);
        // Recetadas 180; en HAERO se dio el último bloque (60). Los otros 120 se dieron en agosto.
        clave.setPiezasIndicadas(180);
        clave.setPiezasEntregadas(60);
        receta.getClaves().add(clave);
        when(recetas.findByFolioIgnoreCase("400100")).thenReturn(Optional.of(receta));
        when(recetasIntelisis.fechaDe("400100")).thenReturn(Optional.of(LocalDateTime.of(2026, 8, 14, 10, 0)));
    }

    @Test
    void recetaDeAntesDeHaero_seCierraYLoQueFaltabaQuedaEnElHistorial() {
        servicio.cerrarAntesDeHaero("400100", "Se dieron 120 pz el 14/08, lote L9", "juan");

        assertThat(receta.getEstado()).isEqualTo(Receta.SURTIDA);
        assertThat(clave.pendiente()).isZero();
        assertThat(clave.getPiezasEntregadas()).isEqualTo(60);
        ArgumentCaptor<RecetaFaltante> captor = ArgumentCaptor.forClass(RecetaFaltante.class);
        verify(faltantes).save(captor.capture());
        assertThat(captor.getValue().getTipo()).isEqualTo(RecetaFaltante.ANTES_HAERO);
        assertThat(captor.getValue().getPiezas()).isEqualTo(120);
        assertThat(captor.getValue().getMotivo()).isEqualTo("Se dieron 120 pz el 14/08, lote L9");
        assertThat(captor.getValue().getUsuario()).isSameAs(usuario);
    }

    @Test
    void alAbrirla_seOfreceCerrarla() {
        assertThat(servicio.receta("400100").isAntesDeHaero()).isTrue();
    }

    @Test
    void recetaNueva_noSePuedeCerrar() {
        when(recetasIntelisis.fechaDe("400100")).thenReturn(Optional.of(LocalDateTime.of(2026, 12, 2, 10, 0)));

        assertThat(servicio.receta("400100").isAntesDeHaero()).isFalse();
        assertThatThrownBy(() -> servicio.cerrarAntesDeHaero("400100", "Se dieron 120 pz el 14/08", "juan"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("no es de antes del 30/11/2026");
        verify(faltantes, never()).save(any());
    }

    @Test
    void sinIntelisis_noSePuedeCerrar() {
        when(recetasIntelisis.fechaDe("400100")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> servicio.cerrarAntesDeHaero("400100", "Se dieron 120 pz el 14/08", "juan"))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(receta.getEstado()).isEqualTo(Receta.PARCIAL);
    }

    @Test
    void sinNadaEntregadoEnHaero_noSePuedeCerrar() {
        clave.setPiezasEntregadas(0);

        assertThat(servicio.receta("400100").isAntesDeHaero()).isFalse();
        assertThatThrownBy(() -> servicio.cerrarAntesDeHaero("400100", "Se dieron 120 pz el 14/08", "juan"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("con algo ya entregado");
    }

    @Test
    void sinMotivo_noSeCierra() {
        assertThatThrownBy(() -> servicio.cerrarAntesDeHaero("400100", "  ", "juan"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("qué dice la hoja");
        assertThat(receta.getEstado()).isEqualTo(Receta.PARCIAL);
    }
}
