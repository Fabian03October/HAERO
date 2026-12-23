package com.example.backend.supervision;

import com.example.backend.intelisis.service.ServicioSincronizacionCompras;
import com.example.backend.intelisis.service.ServicioSincronizacionCompras.Compra;
import com.example.backend.intelisis.service.ServicioSincronizacionCompras.LoteCompra;
import com.example.backend.intelisis.service.ServicioSincronizacionCompras.Partida;
import com.example.backend.supervision.service.ServicioTransparencia;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** HU67–HU71 contra la base local con compras de Intelisis inventadas; todo se deshace al terminar. */
@SpringBootTest
@Transactional
class TransparenciaTest {

    @Autowired private ServicioSincronizacionCompras compras;
    @Autowired private ServicioTransparencia transparencia;
    @Autowired private JdbcTemplate haero;

    static Compra compra(int id, String mov, String movId, String contratoMovId, String clave, String lote, BigDecimal minimo, BigDecimal maximo,
                         String correo, LocalDate fecha, BigDecimal cantidad, BigDecimal costo) {
        List<LoteCompra> lotes = new ArrayList<>();
        if (lote != null) lotes.add(new LoteCompra(clave + "-1", lote, cantidad));
        return new Compra(id, mov, movId, "CONCLUIDO", fecha, "25301", "P001", "Proveedor de prueba", correo, "F-" + id,
                "LA-12-NEF-PRUEBA", "Licitación", contratoMovId, contratoMovId == null ? null : "HRAEO/LP/" + contratoMovId, "Licitación Pública Nacional",
                "HRAEO", minimo, maximo, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31), "VIGENTE",
                new ArrayList<>(List.of(new Partida(1, clave, cantidad, BigDecimal.ONE, BigDecimal.TEN.multiply(BigDecimal.TEN), costo, "2533-PRUEBA"))), lotes);
    }

    private Map<String, Object> loteFarmacia() {
        var l = haero.queryForList("SELECT TOP 1 medicamento_clave AS clave, numero_lote AS lote FROM farmacia_lote WHERE piezas > 0 ORDER BY id");
        Assumptions.assumeFalse(l.isEmpty(), "La base local no tiene existencias en Farmacia");
        return l.get(0);
    }

    @Test
    void hu67_soloSeReescribeLoQueCambiaYElLoteTraeSusDatosDeCompra() {
        Map<String, Object> l = loteFarmacia();
        String clave = (String) l.get("clave"), lote = (String) l.get("lote");
        haero.update("DELETE FROM intelisis_compra_lote");
        haero.update("DELETE FROM intelisis_compra_partida");
        haero.update("DELETE FROM intelisis_compra");
        Compra entrada = compra(-1, "Ent. Compra Farmacia", "900", "C-1", clave, lote, new BigDecimal("1000"), new BigDecimal("500"), null,
                LocalDate.of(2026, 6, 1), new BigDecimal("50"), new BigDecimal("12.5"));
        Compra contrato = compra(-2, "Contrato Abierto", "C-1", "C-1", clave, null, null, null, "ventas@prueba.mx",
                LocalDate.of(2026, 1, 2), new BigDecimal("100"), new BigDecimal("12.5"));

        assertThat(compras.guardar(List.of(entrada, contrato))).isEqualTo(new ServicioSincronizacionCompras.Resultado(2, 2, 0));
        // Sin cambios no se escribe nada; si una cambia, solo esa; si una ya no viene, se quita.
        assertThat(compras.guardar(List.of(entrada, contrato))).isEqualTo(new ServicioSincronizacionCompras.Resultado(2, 0, 0));
        Compra contratoCambiado = compra(-2, "Contrato Abierto", "C-1", "C-1", clave, null, null, null, "otro@prueba.mx",
                LocalDate.of(2026, 1, 2), new BigDecimal("100"), new BigDecimal("12.5"));
        assertThat(compras.guardar(List.of(entrada, contratoCambiado))).isEqualTo(new ServicioSincronizacionCompras.Resultado(2, 1, 0));
        assertThat(compras.guardar(List.of(entrada))).isEqualTo(new ServicioSincronizacionCompras.Resultado(1, 0, 1));
        assertThat(haero.queryForObject("SELECT COUNT(*) FROM intelisis_compra_partida WHERE compra_id = -2", Integer.class)).isZero();

        var datos = transparencia.datosCompraPorLote(clave);
        assertThat(datos).filteredOn(d -> d.lote().equals(lote)).singleElement().satisfies(d -> {
            assertThat(d.entrada()).isEqualTo("Ent. Compra Farmacia 900");
            assertThat(d.factura()).isEqualTo("F--1");
            assertThat(d.contrato()).isEqualTo("HRAEO/LP/C-1");
            assertThat(d.tipoCompra()).isEqualTo("Del hospital");
            assertThat(d.clavePresupuestal()).isEqualTo("2533-PRUEBA");
            assertThat(d.revisar()).contains("Monto máximo menor que el mínimo").contains("Proveedor sin correo");
        });
    }

    @Test
    void hu68_avanceDelContratoYComprasDelMes() {
        Map<String, Object> l = loteFarmacia();
        String clave = (String) l.get("clave"), lote = (String) l.get("lote");
        haero.update("DELETE FROM intelisis_compra_lote");
        haero.update("DELETE FROM intelisis_compra_partida");
        haero.update("DELETE FROM intelisis_compra");
        // Contrato de 100 (máx.), un pedido de 60 y una entrada de 25 en junio; otra entrada de 10 después del corte.
        Compra contrato = compra(-10, "Contrato Abierto", "C-9", null, clave, null, null, null, "a@prueba.mx", LocalDate.of(2026, 1, 2), new BigDecimal("0"), new BigDecimal("8"));
        Compra pedido = compra(-11, "Pedido Proveedor", "P-1", "C-9", clave, null, null, null, "a@prueba.mx", LocalDate.of(2026, 3, 1), new BigDecimal("60"), new BigDecimal("8"));
        Compra entrada = compra(-12, "Entrada Compra", "E-1", "C-9", clave, lote, null, null, "a@prueba.mx", LocalDate.of(2026, 6, 15), new BigDecimal("25"), new BigDecimal("8"));
        Compra despues = compra(-13, "Entrada Compra", "E-2", "C-9", clave, lote, null, null, "a@prueba.mx", LocalDate.of(2026, 9, 1), new BigDecimal("10"), new BigDecimal("8"));
        compras.guardar(List.of(contrato, pedido, entrada, despues));
        String grupo = clave.substring(0, 3);

        var avance = transparencia.avanceContratos(LocalDate.of(2026, 7, 1), grupo);
        assertThat(avance).singleElement().satisfies(a -> {
            assertThat(a.clave()).isEqualTo(clave);
            assertThat(a.maxima()).isEqualByComparingTo("100");
            assertThat(a.solicitada()).isEqualByComparingTo("60");
            assertThat(a.atendida()).isEqualByComparingTo("25");
            assertThat(a.avance()).isEqualByComparingTo("25.0");
            assertThat(a.estado()).isEqualTo("Vigente");
            assertThat(a.evento()).isEqualTo("LA-12-NEF-PRUEBA");
        });

        var junio = transparencia.comprasDelMes(2026, 6, grupo);
        assertThat(junio).filteredOn(x -> "F--12".equals(x.facturaOContrato())).singleElement().satisfies(x -> {
            assertThat(x.unidad()).isEqualTo("Almacén de medicamentos");
            assertThat(x.mes()).isEqualTo("junio 2026");
            assertThat(x.importe()).isEqualByComparingTo("200");
            assertThat(x.clave()).isEqualTo(clave);
        });
        assertThat(transparencia.comprasDelMes(2026, 6, null)).extracting(ServicioTransparencia.CompraDelMes::clave).allMatch(k -> k.matches("0[1234]0\\..*"));
    }

    @Test
    void hu69_elInventarioGenericoSumaLosLotesDeAlmacenYFarmacia() {
        String clave = (String) loteFarmacia().get("clave");
        long farmacia = haero.queryForObject("SELECT SUM(piezas) FROM farmacia_lote WHERE medicamento_clave = ? AND piezas > 0", Long.class, clave);
        Long almacen = haero.queryForObject("SELECT SUM(e.cantidad_cajas) FROM existencia e JOIN lote l ON l.id = e.lote_id WHERE l.medicamento_clave = ? AND e.cantidad_cajas > 0", Long.class, clave);
        assertThat(transparencia.inventarioGenerico(clave)).singleElement().satisfies(i -> {
            assertThat(i.piezasFarmacia()).isEqualTo(farmacia);
            assertThat(i.cajasAlmacen()).isEqualTo(almacen == null ? 0 : almacen);
        });
        var lotes = transparencia.lotesDeClave(clave);
        assertThat(lotes.stream().mapToLong(ServicioTransparencia.LoteInventario::piezasFarmacia).sum()).isEqualTo(farmacia);
    }
}
