package com.example.backend.farmacia.service;

import com.example.backend.almacen.entity.Medicamento;
import com.example.backend.farmacia.entity.ConteoInicialRenglon;
import com.example.backend.farmacia.repository.ConteoInicialRenglonRepository;
import com.example.backend.intelisis.config.ConexionIntelisis;
import com.example.backend.usuarios.entity.Usuario;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** El reporte de inventario no debe consultar Intelisis al dar clic si las fuentes ya se prepararon (nginx corta a los 120 s). */
class ServicioReporteInventarioTest {

    private final ConteoInicialRenglonRepository renglones = mock(ConteoInicialRenglonRepository.class);
    private final ServicioConteoInicial conteo = mock(ServicioConteoInicial.class);
    private final ServicioFinanciamientoIntelisis financiamiento = mock(ServicioFinanciamientoIntelisis.class);
    private final ServicioHojasCarrito hojas = mock(ServicioHojasCarrito.class);
    private final ConexionIntelisis conexion = mock(ConexionIntelisis.class);
    private final ServicioFolioEstante folios = org.mockito.Mockito.mock(ServicioFolioEstante.class);
    // La tabla lote_fuente, en memoria.
    private final Map<String, String> tabla = new java.util.HashMap<>();
    private final List<String[]> lotes = new java.util.ArrayList<>();
    private final ServicioFuentesLote guardadas = new ServicioFuentesLote(null) {
        @Override public Map<String, String> todas() { return new java.util.HashMap<>(tabla); }
        @Override public void guardar(String clave, String lote, String fuente, String cartaCanje) { tabla.put(llave(clave, lote), fuente); }
        @Override public List<String[]> lotesConocidos() { return lotes; }
    };
    private final ServicioReporteInventario servicio = new ServicioReporteInventario(renglones, conteo, financiamiento, hojas, conexion, folios, guardadas);

    @Test
    void lasFuentesPreparadasNoSeVuelvenAConsultarAlDarClic() {
        String lote = "PRUEBA-1";
        lotes.add(new String[]{"010.000.4431.00", lote});
        when(renglones.findByAreaOrderByUbicacionAscMedicamentoClaveAscLoteAsc(anyString())).thenReturn(List.of());
        when(renglones.findByAreaOrderByUbicacionAscMedicamentoClaveAscLoteAsc(ServicioConteoInicial.FARMACIA))
                .thenReturn(List.of(renglon("010.000.4431.00", lote, 10), renglon("010.000.4431.00", lote, 5)));
        when(financiamiento.entradasDelLote(lote, "010.000.4431.00")).thenReturn(new ServicioFinanciamientoIntelisis.Resultado(
                List.of(entrada(lote, "Donacion FONSABI 12", "SAEAC")), Map.of(), null));
        when(conexion.plantilla()).thenReturn(Optional.empty());
        when(hojas.precios(anyList())).thenReturn(Map.of("010.000.4431.00-1", new BigDecimal("2.50")));
        when(conteo.estado(any())).thenReturn(new ServicioConteoInicial.Estado("FARMACIA", true, null, null, 2, 0, List.of(), false));

        servicio.prepararFuentes();
        var reporte = servicio.reporte(ServicioConteoInicial.FARMACIA);

        // Una sola consulta (al preparar), aunque el lote esté en dos estantes y luego se pida el reporte.
        verify(financiamiento, times(1)).entradasDelLote(lote, "010.000.4431.00");
        verify(financiamiento, never()).delLote(anyString(), anyString());
        assertThat(reporte.renglones()).extracting(ServicioReporteInventario.Renglon::fuente).containsOnly("FONSABI · SAEAC");
        assertThat(reporte.renglones()).extracting(ServicioReporteInventario.Renglon::importe)
                .containsExactlyInAnyOrder(new BigDecimal("25.00"), new BigDecimal("12.50"));
    }

    private static ConteoInicialRenglon renglon(String clave, String lote, int cantidad) {
        Medicamento m = new Medicamento();
        m.setClave(clave);
        m.setNombreGenerico("CARBOPLATINO");
        Usuario u = new Usuario();
        u.setNombreCompleto("Química de prueba");
        ConteoInicialRenglon r = new ConteoInicialRenglon();
        r.setArea(ServicioConteoInicial.FARMACIA);
        r.setMedicamento(m);
        r.setLote(lote);
        r.setCaducidad(LocalDate.of(2028, 3, 31));
        r.setCantidad(cantidad);
        r.setUbicacion("A" + cantidad);
        r.setRegistradoPor(u);
        return r;
    }

    private static ServicioFinanciamientoIntelisis.Entrada entrada(String lote, String movimiento, String fuente) {
        return new ServicioFinanciamientoIntelisis.Entrada("010.000.4431.00-1", lote, 1L, movimiento, null, LocalDate.of(2026, 12, 1),
                BigDecimal.TEN, 1, 10, LocalDate.of(2028, 3, 31), fuente, null, null, null, null, null, null, null, null, false,
                null, null, null, null, null);
    }
}
