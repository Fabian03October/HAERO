package com.example.backend.farmacia.integracion;

import com.example.backend.farmacia.dto.BajaResponse;
import com.example.backend.farmacia.dto.RegistrarBajaRequest;
import com.example.backend.farmacia.service.ServicioHojasCarrito;
import com.example.backend.farmacia.service.ServicioInventarioFarmacia;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Baja por stock de un área contra la base real: descuenta y sale una sola hoja con todos sus lotes. Se deshace al terminar. */
@SpringBootTest
@Transactional
class HojaStockTest {

    @Autowired private ServicioInventarioFarmacia inventario;
    @Autowired private ServicioHojasCarrito hojas;
    @Autowired private JdbcTemplate haero;
    @Autowired private jakarta.persistence.EntityManager em;

    @Test
    void variosLotes_unaSolaHojaConSuAreaYFolio() {
        List<Long> lotes = haero.queryForList("SELECT TOP 2 id FROM farmacia_lote WHERE piezas >= 5 AND caducidad > DATEADD(day, 2, GETDATE()) ORDER BY id", Long.class);
        String usuario = haero.queryForObject("SELECT TOP 1 nombre_usuario FROM usuario ORDER BY id", String.class);
        int antes = haero.queryForObject("SELECT piezas FROM farmacia_lote WHERE id = ?", Integer.class, lotes.get(0));

        List<BajaResponse> bajas = inventario.registrarBajas(List.of(baja(lotes.get(0), 2, "Quimioterapia"), baja(lotes.get(1), 3, "Quimioterapia")), usuario);
        BajaResponse otraArea = inventario.registrarBaja(baja(lotes.get(0), 1, "Urgencias"), usuario);
        em.flush();

        assertThat(hojas.hojaDeStock(bajas.stream().map(BajaResponse::getId).toList())).singleElement().satisfies(h -> {
            assertThat(h.getArea()).isEqualTo("STOCK:Quimioterapia");
            assertThat(h.getPaciente()).isNull();
            assertThat(h.getTotalPiezas()).isEqualTo(5);
            assertThat(h.getPartidas()).hasSize(2);
            assertThat(h.getFolioTexto()).isEqualTo("S-" + String.format("%06d", bajas.get(0).getId()));
        });
        assertThat(haero.queryForObject("SELECT piezas FROM farmacia_lote WHERE id = ?", Integer.class, lotes.get(0))).isEqualTo(antes - 3);
        // Lo de otra área no se mezcla en la misma hoja.
        assertThatThrownBy(() -> hojas.hojaDeStock(List.of(bajas.get(0).getId(), otraArea.getId()))).isInstanceOf(ResponseStatusException.class);
    }

    private static RegistrarBajaRequest baja(Long lote, int piezas, String area) {
        RegistrarBajaRequest r = new RegistrarBajaRequest();
        r.setLoteId(lote);
        r.setPiezas(piezas);
        r.setMotivo("STOCK_AREA");
        r.setDetalle(area);
        return r;
    }
}
