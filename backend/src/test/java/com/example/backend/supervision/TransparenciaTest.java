package com.example.backend.supervision;

import com.example.backend.intelisis.service.ServicioSincronizacionCompras;
import com.example.backend.intelisis.service.ServicioSincronizacionCompras.Compra;
import com.example.backend.intelisis.service.ServicioSincronizacionCompras.LoteCompra;
import com.example.backend.intelisis.service.ServicioSincronizacionCompras.Partida;
import com.example.backend.almacen.dto.CanjeRequest;
import com.example.backend.almacen.dto.UbicacionCantidad;
import com.example.backend.almacen.service.ServicioMovimientosEspeciales;
import com.example.backend.supervision.service.ServicioCartaCanje;
import com.example.backend.supervision.service.ServicioTransparencia;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** HU67–HU71 contra la base local con compras de Intelisis inventadas; todo se deshace al terminar. */
@SpringBootTest
@Transactional
class TransparenciaTest {

    @Autowired private ServicioSincronizacionCompras compras;
    @Autowired private ServicioTransparencia transparencia;
    @Autowired private JdbcTemplate haero;
    @Autowired private ServicioCartaCanje cartaCanje;
    @Autowired private ServicioMovimientosEspeciales especiales;
    @jakarta.persistence.PersistenceContext private jakarta.persistence.EntityManager em;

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
            // El contrato "C-9" no dice el tipo: sale del número de Compranet (LA- = licitación).
            assertThat(a.tipoProcedimiento()).isEqualTo("Licitación pública");
            assertThat(a.tipoCompra()).isEqualTo("Del hospital");
            assertThat(a.fabricante()).isNull();
        });

        // HU68 CA7: el fabricante que captura Transparencia sale en los dos reportes y queda en el historial.
        String transp = usuarioCon("AUXILIAR_TRANSPARENCIA");
        cartaCanje.capturarFabricante(clave, lote, "Laboratorio de prueba", "Viene en la caja", transp);
        assertThat(transparencia.avanceContratos(LocalDate.of(2026, 7, 1), grupo)).singleElement()
                .satisfies(a -> assertThat(a.fabricante()).isEqualTo("Laboratorio de prueba"));
        assertThat(cartaCanje.historialFabricante(clave, lote)).singleElement().satisfies(h -> {
            assertThat(h.fabricante()).isEqualTo("Laboratorio de prueba");
            assertThat(h.motivo()).isEqualTo("Viene en la caja");
        });
        assertThatThrownBy(() -> cartaCanje.capturarFabricante(clave, lote, "X", null, usuarioCon("AUXILIAR_CONTABILIDAD")))
                .isInstanceOf(ResponseStatusException.class);

        var junio = transparencia.comprasDelMes(2026, 6, grupo, null);
        assertThat(junio).filteredOn(x -> "F--12".equals(x.facturaOContrato())).singleElement().satisfies(x -> {
            assertThat(x.unidad()).isEqualTo("Almacén de medicamentos");
            assertThat(x.mes()).isEqualTo("junio 2026");
            assertThat(x.importe()).isEqualByComparingTo("200");
            assertThat(x.clave()).isEqualTo(clave);
            assertThat(x.marca()).isEqualTo("Laboratorio de prueba");
            assertThat(x.tipoCompra()).isEqualTo("Del hospital");
        });
        assertThat(transparencia.comprasDelMes(2026, 6, grupo, "HOSPITAL")).anyMatch(x -> "F--12".equals(x.facturaOContrato()));
        assertThat(transparencia.comprasDelMes(2026, 6, grupo, "CONSOLIDADA")).noneMatch(x -> "F--12".equals(x.facturaOContrato()));
        assertThat(transparencia.comprasDelMes(2026, 6, null, null)).extracting(ServicioTransparencia.CompraDelMes::clave).allMatch(k -> k.matches("0[1234]0\\..*"));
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

    @Test
    void tipoDeProcedimientoSaleDelNumeroDeContrato() {
        assertThat(ServicioTransparencia.tipoProcedimiento("IB-HRAEO-AD-B-C-100-2025", "Licitación Internacional", null)).isEqualTo("Adjudicación directa");
        assertThat(ServicioTransparencia.tipoProcedimiento("IB-HRAEO-I3P-C-B-2025/348", null, null)).isEqualTo("Invitación a cuando menos tres personas");
        assertThat(ServicioTransparencia.tipoProcedimiento("HRAEO-LPI-P-B-2022/99", null, null)).isEqualTo("Licitación pública internacional");
        assertThat(ServicioTransparencia.tipoProcedimiento("IB-HRAEOAD-B-C-495-205", null, null)).isEqualTo("Adjudicación directa");
        // El número no lo dice: Compranet (AA- = adjudicación) y si no, Intelisis.
        assertThat(ServicioTransparencia.tipoProcedimiento("IB-HRAEO-C-B-2025/212", "LA-12-NEF-012NEF001-I-97-2025", null)).isEqualTo("Licitación pública");
        assertThat(ServicioTransparencia.tipoProcedimiento("IB-HRAEO-C-B-2026/059", "Licitación Internacional", "0")).isEqualTo("Licitación pública internacional");
        assertThat(ServicioTransparencia.tipoProcedimiento(null, null, null)).isNull();
        assertThat(ServicioTransparencia.tipoDiferente("IB-HRAEO-AD-B-C-100-2025", "Licitación Internacional", null)).contains("Adjudicación directa");
        assertThat(ServicioTransparencia.tipoDiferente("IB-HRAEO-AD-B-C-014/2025", "Adjudicación Directa", null)).isNull();
    }

    @Test
    void recetasPorClaveSinPacientes() {
        var r = transparencia.recetasPorClave(LocalDate.now().minusYears(1), LocalDate.now(), null);
        r.stream().findFirst().ifPresent(x -> {
            assertThat(x.recetas()).isPositive();
            assertThat(transparencia.lotesEntregados(LocalDate.now().minusYears(1), LocalDate.now(), x.clave())).isNotNull();
        });
    }

    private static final byte[] PDF = "%PDF-1.4 prueba".getBytes();

    /** Un lote de Almacén con existencia que queda con carta canje, entrada de compra sin correo y a 3 meses de caducar. */
    private Map<String, Object> loteAlmacenConCartaCanje() {
        var l = haero.queryForList("SELECT TOP 1 l.id, l.medicamento_clave AS clave, l.numero_lote AS lote FROM lote l JOIN existencia e ON e.lote_id = l.id "
                + "WHERE e.cantidad_cajas > 0 AND l.estatus = 'DISPONIBLE' ORDER BY l.id");
        Assumptions.assumeFalse(l.isEmpty(), "La base local no tiene existencias en Almacén");
        Map<String, Object> lote = l.get(0);
        haero.update("UPDATE lote SET carta_canje = 'CCC', caducidad = ? WHERE id = ?", java.sql.Date.valueOf(LocalDate.now().plusMonths(3)), lote.get("id"));
        haero.update("DELETE FROM intelisis_compra_lote");
        haero.update("DELETE FROM intelisis_compra_partida");
        haero.update("DELETE FROM intelisis_compra");
        compras.guardar(List.of(compra(-20, "Entrada Compra", "E-20", "C-20", (String) lote.get("clave"), (String) lote.get("lote"), null, null, null,
                LocalDate.of(2026, 5, 1), new BigDecimal("10"), new BigDecimal("8"))));
        return lote;
    }

    private String usuarioCon(String puesto) {
        String u = haero.queryForObject("SELECT TOP 1 nombre_usuario FROM usuario ORDER BY id", String.class);
        haero.update("UPDATE usuario SET puesto = ? WHERE nombre_usuario = ?", puesto, u);
        return u;
    }

    @Test
    void hu71_proveedorSinCorreoSeCapturaConSuHistorial() {
        Map<String, Object> l = loteAlmacenConCartaCanje();
        assertThat(cartaCanje.proveedoresSinCorreo()).filteredOn(p -> p.proveedor().equals("P001")).singleElement()
                .satisfies(p -> assertThat(p.lotes()).isEqualTo(1));
        String transp = usuarioCon("AUXILIAR_TRANSPARENCIA");
        assertThatThrownBy(() -> cartaCanje.capturarContacto("P001", "no-es-correo", null, null, null, transp)).isInstanceOf(ResponseStatusException.class);
        cartaCanje.capturarContacto("P001", " ventas@prov.mx ", "Lic. Pérez", "951 000 0000", "Del contrato", transp);
        cartaCanje.capturarContacto("P001", "ventas2@prov.mx", "Lic. Pérez", null, null, transp);
        // La sincronización vuelve a escribir la compra sin correo: lo capturado se queda.
        compras.guardar(List.of(compra(-20, "Entrada Compra", "E-20", "C-21", (String) l.get("clave"), (String) l.get("lote"), null, null, null,
                LocalDate.of(2026, 5, 1), new BigDecimal("10"), new BigDecimal("8"))));
        assertThat(cartaCanje.proveedoresSinCorreo()).filteredOn(p -> p.proveedor().equals("P001")).singleElement()
                .satisfies(p -> assertThat(p.correoCapturado()).isEqualTo("ventas2@prov.mx"));
        assertThat(cartaCanje.lotesConCartaCanje(null)).filteredOn(x -> x.lote().equals(l.get("lote"))).singleElement()
                .satisfies(x -> assertThat(x.correo()).isEqualTo("ventas2@prov.mx"));
        assertThat(cartaCanje.historialContacto("P001")).hasSize(2).first().satisfies(h -> assertThat(h.correo()).isEqualTo("ventas2@prov.mx"));
        // Otros puestos solo consultan.
        String contador = usuarioCon("AUXILIAR_CONTABILIDAD");
        assertThatThrownBy(() -> cartaCanje.capturarContacto("P001", "x@y.mx", null, null, null, contador)).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void hu70_expedientePorEtapasSeCierraConElCanjeYLaFacturaDeAlmacen() {
        Map<String, Object> l = loteAlmacenConCartaCanje();
        String clave = (String) l.get("clave"), lote = (String) l.get("lote");
        String transp = usuarioCon("AUXILIAR_TRANSPARENCIA");
        var x = cartaCanje.abrir(clave, lote, "Se le escribió al proveedor", transp);
        assertThat(x.etapa()).isEqualTo("EN_GESTION");
        assertThatThrownBy(() -> cartaCanje.abrir(clave, lote, null, transp)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> cartaCanje.avanzar(x.id(), "RECEPCION_ACTIVADA", null, null, transp)).isInstanceOf(ResponseStatusException.class);
        cartaCanje.avanzar(x.id(), "FECHA_PACTADA", LocalDate.now(), "Por correo", transp);
        var activa = cartaCanje.avanzar(x.id(), "RECEPCION_ACTIVADA", null, null, transp);
        cartaCanje.subirDocumento(activa.etapas().get(0).id(), new MockMultipartFile("documento", "oficio.pdf", "application/pdf", PDF), transp);
        assertThat(cartaCanje.porRecibirEnAlmacen()).extracting(ServicioCartaCanje.Expediente::id).contains(x.id());

        // Sin el canje registrado no se puede cerrar; Almacén lo registra como siempre (HU18) y sube la factura en 0.
        assertThatThrownBy(() -> cartaCanje.facturaEnCero(x.id(), new MockMultipartFile("documento", "f.pdf", "application/pdf", PDF), transp))
                .isInstanceOf(ResponseStatusException.class);
        CanjeRequest canje = new CanjeRequest();
        canje.setLoteOrigenId(((Number) l.get("id")).longValue());
        canje.setNumeroLote(lote + "-CANJE");
        canje.setCaducidad(LocalDate.now().plusYears(2));
        UbicacionCantidad u = new UbicacionCantidad();
        u.setUbicacion("R1-A");
        u.setCajas(3);
        canje.setUbicaciones(List.of(u));
        especiales.registrarCanje(canje, transp);
        em.flush(); // en la vida real el canje y la factura son dos peticiones
        var cerrado = cartaCanje.facturaEnCero(x.id(), new MockMultipartFile("documento", "factura-0.pdf", "application/pdf", PDF), transp);
        assertThat(cerrado.etapa()).isEqualTo("CERRADO");
        assertThat(cerrado.canje().loteNuevo()).isEqualTo(lote + "-CANJE");
        assertThat(cerrado.canje().cajas()).isEqualTo(3);
        assertThat(cerrado.etapas()).extracting(ServicioCartaCanje.Etapa::etapa).containsExactly("EN_GESTION", "FECHA_PACTADA", "RECEPCION_ACTIVADA", "CERRADO");
        assertThat(cerrado.etapas().get(3).documentos()).extracting(ServicioCartaCanje.Documento::nombre).containsExactly("factura-0.pdf");
        assertThat(cartaCanje.porRecibirEnAlmacen()).extracting(ServicioCartaCanje.Expediente::id).doesNotContain(x.id());
    }
}
