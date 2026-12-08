package com.example.backend.farmacia.service;

import com.example.backend.almacen.entity.Medicamento;
import com.example.backend.farmacia.dto.AltaInicialRequest;
import com.example.backend.farmacia.entity.ConteoInicialRenglon;
import com.example.backend.farmacia.repository.ConteoInicialRenglonRepository;
import com.example.backend.farmacia.repository.ConteoInicialRepository;
import com.example.backend.farmacia.repository.LoteFarmaciaRepository;
import com.example.backend.usuarios.entity.Usuario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Farmacia guarda por partes: solo lo contado y pendiente pasa a Existencias; lo guardado ya no se edita. */
@ExtendWith(MockitoExtension.class)
class ServicioConteoInicialGuardadoParcialTest {

    @Mock private ConteoInicialRepository cierres;
    @Mock private ConteoInicialRenglonRepository renglones;
    @Mock private LoteFarmaciaRepository lotesFarmacia;
    @Mock private ServicioInventarioFarmacia farmacia;
    @Mock private com.example.backend.almacen.service.ServicioRecepcion recepcion;

    private ServicioConteoInicial servicio() {
        return new ServicioConteoInicial(null, cierres, renglones, lotesFarmacia, null, null, recepcion, null, farmacia, null, null, "Fabian, rubi");
    }

    private static ConteoInicialRenglon renglon(long id, String lote, Integer cantidad, LocalDateTime guardadoEn, Usuario usuario) {
        Medicamento m = new Medicamento();
        m.setClave("010.000.0104.00");
        m.setNombreGenerico("Paracetamol");
        ConteoInicialRenglon r = new ConteoInicialRenglon();
        r.setId(id);
        r.setArea(ServicioConteoInicial.FARMACIA);
        r.setCodigo("750" + id);
        r.setMedicamento(m);
        r.setLote(lote);
        r.setCaducidad(LocalDate.of(2028, 1, 31));
        r.setUbicacion("14-A");
        r.setCantidad(cantidad);
        r.setRegistradoPor(usuario);
        r.setRegistradoEn(LocalDateTime.now());
        r.setGuardadoEn(guardadoEn);
        return r;
    }

    @Test
    void guardaSoloLoContadoPendienteYLoDejaFijo() {
        Usuario usuario = new Usuario();
        usuario.setNombreCompleto("Farmacia");
        ConteoInicialRenglon yaGuardado = renglon(1, "A", 10, LocalDateTime.now().minusHours(1), usuario);
        ConteoInicialRenglon contado = renglon(2, "B", 5, null, usuario);
        ConteoInicialRenglon sinContar = renglon(3, "C", null, null, usuario);
        when(cierres.findById(ServicioConteoInicial.FARMACIA)).thenReturn(Optional.empty());
        when(cierres.findByArea(ServicioConteoInicial.FARMACIA)).thenReturn(Optional.empty());
        when(renglones.findByAreaOrderByUbicacionAscMedicamentoClaveAscLoteAsc(ServicioConteoInicial.FARMACIA))
                .thenReturn(List.of(yaGuardado, contado, sinContar));
        when(renglones.findById(2L)).thenReturn(Optional.of(contado));
        when(renglones.findByIdAndArea(1L, ServicioConteoInicial.FARMACIA)).thenReturn(Optional.of(yaGuardado));
        when(lotesFarmacia.findByMedicamentoClaveAndNumeroLoteIgnoreCase(anyString(), anyString())).thenReturn(Optional.empty());
        when(farmacia.usuario("fabian")).thenReturn(usuario);

        ServicioConteoInicial.Estado estado = servicio().guardarContado(ServicioConteoInicial.FARMACIA, "fabian");

        ArgumentCaptor<AltaInicialRequest> alta = ArgumentCaptor.forClass(AltaInicialRequest.class);
        verify(farmacia).altaInicial(alta.capture(), any());
        assertThat(alta.getValue().getPartidas()).singleElement().satisfies(p -> {
            assertThat(p.getLote()).isEqualTo("B");
            assertThat(p.getPiezas()).isEqualTo(5);
            assertThat(p.getUbicacion()).isEqualTo("14-A");
        });
        assertThat(contado.getGuardadoEn()).isNotNull();
        assertThat(sinContar.getGuardadoEn()).isNull();
        assertThat(estado.cerrado()).isFalse();
        assertThat(estado.sinCantidad()).isEqualTo(1);
        assertThatThrownBy(() -> servicio().capturarCantidad(ServicioConteoInicial.FARMACIA, 1, 3, "farmacia"))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("ya se guardó en Existencias");
        // Escanear y contar, todos; corregir, quitar y guardar, solo los responsables.
        assertThatThrownBy(() -> servicio().quitar(ServicioConteoInicial.FARMACIA, 3, "farmacia"))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Solo los responsables");
        assertThat(servicio().puedeEditar("RUBI")).isTrue();
    }

    @Test
    void almacenTambienGuardaPorPartes_yElLoteYaGuardadoSoloSumaCajas() {
        Usuario usuario = new Usuario();
        usuario.setNombreCompleto("Almacén");
        ConteoInicialRenglon nuevo = renglon(4, "N", 3, null, usuario);
        ConteoInicialRenglon masCajas = renglon(5, "A", 2, null, usuario);
        nuevo.setArea(ServicioConteoInicial.ALMACEN);
        masCajas.setArea(ServicioConteoInicial.ALMACEN);
        when(cierres.findById(ServicioConteoInicial.ALMACEN)).thenReturn(Optional.empty());
        when(cierres.findByArea(ServicioConteoInicial.ALMACEN)).thenReturn(Optional.empty());
        when(renglones.findByAreaOrderByUbicacionAscMedicamentoClaveAscLoteAsc(ServicioConteoInicial.ALMACEN)).thenReturn(List.of(nuevo, masCajas));
        when(renglones.findById(4L)).thenReturn(Optional.of(nuevo));
        when(renglones.findById(5L)).thenReturn(Optional.of(masCajas));
        when(farmacia.usuario("fabian")).thenReturn(usuario);
        when(recepcion.sumarCargaInicial(anyString(), org.mockito.ArgumentMatchers.eq("N"), any(), any())).thenReturn(Optional.empty());
        when(recepcion.sumarCargaInicial(anyString(), org.mockito.ArgumentMatchers.eq("A"), any(), any())).thenReturn(Optional.of(9L));
        com.example.backend.almacen.dto.RegistrarEntradaResponse respuesta = org.mockito.Mockito.mock(com.example.backend.almacen.dto.RegistrarEntradaResponse.class);
        when(respuesta.getLoteId()).thenReturn(10L);
        when(recepcion.registrarEntrada(any(), any(), any())).thenReturn(respuesta);
        when(lotesFarmacia.findByMedicamentoClaveAndNumeroLoteIgnoreCase(anyString(), anyString())).thenReturn(Optional.empty());

        servicio().guardarContado(ServicioConteoInicial.ALMACEN, "fabian");

        // Solo el lote nuevo es un alta; el que ya estaba guardado no se vuelve a dar de alta (chocaría con UX_lote_alta_inicial).
        ArgumentCaptor<com.example.backend.almacen.dto.RegistrarEntradaRequest> alta = ArgumentCaptor.forClass(com.example.backend.almacen.dto.RegistrarEntradaRequest.class);
        verify(recepcion).registrarEntrada(alta.capture(), any(), any());
        assertThat(alta.getValue().getLote()).isEqualTo("N");
        assertThat(nuevo.getGuardadoEn()).isNotNull();
        assertThat(masCajas.getGuardadoEn()).isNotNull();
    }
}
