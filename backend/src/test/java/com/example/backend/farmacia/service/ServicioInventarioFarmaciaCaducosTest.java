package com.example.backend.farmacia.service;

import com.example.backend.almacen.entity.Medicamento;
import com.example.backend.farmacia.dto.RegistrarBajaRequest;
import com.example.backend.farmacia.entity.BajaFarmacia;
import com.example.backend.farmacia.entity.LoteFarmacia;
import com.example.backend.farmacia.entity.MovimientoFarmacia;
import com.example.backend.farmacia.repository.BajaFarmaciaRepository;
import com.example.backend.farmacia.repository.LoteFarmaciaRepository;
import com.example.backend.farmacia.repository.MovimientoFarmaciaRepository;
import com.example.backend.usuarios.entity.Usuario;
import com.example.backend.usuarios.repository.UsuarioRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** El lote sirve hasta el final de su último día; al siguiente pasa solo a Caducados y mermas; a mano solo daño o extravío de lotes vigentes. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ServicioInventarioFarmaciaCaducosTest {

    @Mock private LoteFarmaciaRepository lotes;
    @Mock private MovimientoFarmaciaRepository movimientos;
    @Mock private BajaFarmaciaRepository bajas;
    @Mock private UsuarioRepository usuarios;

    private ServicioInventarioFarmacia servicio;

    @BeforeEach
    void configurar() {
        servicio = new ServicioInventarioFarmacia(lotes, movimientos, bajas, null, null, usuarios, null, null);
        when(usuarios.findByNombreUsuario(any())).thenReturn(Optional.of(new Usuario()));
        when(bajas.save(any())).thenAnswer(i -> i.getArgument(0));
        when(movimientos.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    private static LoteFarmacia lote(LocalDate caducidad, int piezas) {
        Medicamento m = new Medicamento();
        m.setClave("010.000.0104.00");
        m.setNombreGenerico("Paracetamol");
        LoteFarmacia l = new LoteFarmacia();
        l.setId(1L);
        l.setMedicamento(m);
        l.setNumeroLote("L1");
        l.setCaducidad(caducidad);
        l.setPiezas(piezas);
        return l;
    }

    private static RegistrarBajaRequest baja(String motivo) {
        RegistrarBajaRequest r = new RegistrarBajaRequest();
        r.setLoteId(1L);
        r.setPiezas(2);
        r.setMotivo(motivo);
        r.setDetalle("Frasco roto");
        return r;
    }

    @Test
    void loQueYaCaduco_seDaDeBajaSolo_yLoQueCaducaHoyTodaviaNo() {
        LoteFarmacia ayer = lote(LocalDate.now().minusDays(1), 10);
        LoteFarmacia hoy = lote(LocalDate.now(), 5);
        when(lotes.findAllConMedicamento()).thenReturn(List.of(ayer, hoy));

        assertThat(servicio.bajasAutomaticasPorCaducidad()).isEqualTo(1);
        verify(usuarios).findByNombreUsuario(ServicioInventarioFarmacia.USUARIO_SISTEMA);
        verify(movimientos).save(any(MovimientoFarmacia.class));
    }

    @Test
    void aMano_noSeAceptaCaducidad() {
        when(lotes.findById(1L)).thenReturn(Optional.of(lote(LocalDate.now().plusMonths(6), 10)));
        assertThatThrownBy(() -> servicio.registrarBaja(baja(BajaFarmacia.CADUCIDAD), "farmacia1"))
                .hasMessageContaining("Lo caducado se da de baja solo");
        verify(bajas, never()).save(any());
    }

    @Test
    void aMano_noSeDaDeBajaUnLoteQueYaCaduco() {
        when(lotes.findById(1L)).thenReturn(Optional.of(lote(LocalDate.now().minusDays(1), 10)));
        assertThatThrownBy(() -> servicio.registrarBaja(baja(BajaFarmacia.DANO), "farmacia1"))
                .hasMessageContaining("ya caducó");
        verify(bajas, never()).save(any());
    }

    @Test
    void aMano_seGuardaConLaFechaElegidaYCuandoSeCapturo() {
        when(lotes.findById(1L)).thenReturn(Optional.of(lote(LocalDate.now().plusMonths(6), 10)));
        when(lotes.save(any())).thenAnswer(i -> i.getArgument(0));
        RegistrarBajaRequest ayer = baja(BajaFarmacia.DANO);
        ayer.setFecha(LocalDate.now().minusDays(1));
        var respuesta = servicio.registrarBaja(ayer, "farmacia1");
        assertThat(respuesta.getFecha().toLocalDate()).isEqualTo(LocalDate.now().minusDays(1));
        assertThat(respuesta.getRegistradoEn().toLocalDate()).isEqualTo(LocalDate.now());

        RegistrarBajaRequest manana = baja(BajaFarmacia.DANO);
        manana.setFecha(LocalDate.now().plusDays(1));
        assertThatThrownBy(() -> servicio.registrarBaja(manana, "farmacia1")).hasMessageContaining("puede ser de hoy");
    }

    @Test
    void aMano_stockDeUnArea_pideElAreaYDescuenta() {
        LoteFarmacia lote = lote(LocalDate.now().plusMonths(6), 10);
        when(lotes.findById(1L)).thenReturn(Optional.of(lote));
        when(lotes.save(any())).thenAnswer(i -> i.getArgument(0));
        RegistrarBajaRequest stock = baja(BajaFarmacia.STOCK_AREA);
        stock.setDetalle(" ");
        assertThatThrownBy(() -> servicio.registrarBaja(stock, "farmacia1")).hasMessageContaining("a qué área");

        stock.setDetalle("Urgencias");
        var respuesta = servicio.registrarBaja(stock, "farmacia1");
        assertThat(respuesta.getMotivo()).isEqualTo("STOCK_AREA");
        assertThat(respuesta.getDetalle()).isEqualTo("Urgencias");
        assertThat(lote.getPiezas()).isEqualTo(8);
    }

    @Test
    void bajaDeVarias_unLoteUnaSolaVezYSeGuardanTodas() {
        when(lotes.findById(1L)).thenReturn(Optional.of(lote(LocalDate.now().plusMonths(6), 10)));
        when(lotes.save(any())).thenAnswer(i -> i.getArgument(0));
        assertThatThrownBy(() -> servicio.registrarBajas(List.of(baja(BajaFarmacia.DANO), baja(BajaFarmacia.DANO)), "farmacia1"))
                .hasMessageContaining("dos veces");
        assertThat(servicio.registrarBajas(List.of(baja(BajaFarmacia.DANO)), "farmacia1")).hasSize(1);
    }
}
