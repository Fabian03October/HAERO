package com.example.backend.farmacia.service;

import com.example.backend.farmacia.service.ServicioCambioClave.CambioClaveRequest;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** "Cambiar clave" (y "Elegir clave" de lo que llega sin clave del catálogo) contra la base real. Se deshace al terminar. */
@SpringBootTest
@Transactional
class ClaveEquivalenteTest {

    @Autowired private ServicioCarrito carrito;
    @Autowired private ServicioCambioClave cambios;
    @Autowired private JdbcTemplate haero;

    private String usuario() {
        return haero.queryForObject("SELECT TOP 1 nombre_usuario FROM usuario ORDER BY id", String.class);
    }

    @Test
    void laClaveElegidaParaTodosSeUsaEnElCarrito() {
        List<Map<String, Object>> sinClave = haero.queryForList("""
                SELECT TOP 1 m.id_ingreso, m.clave, m.medicamento FROM hosp_medicamento m JOIN hosp_estancia e ON e.id_ingreso = m.id_ingreso AND e.activa = 1
                WHERE m.activo = 1 AND m.clave IS NOT NULL AND NOT EXISTS (SELECT 1 FROM medicamento c WHERE c.clave = m.clave)""");
        Assumptions.assumeTrue(!sinClave.isEmpty(), "La base local no tiene medicamentos sin clave del catálogo");
        int ingreso = ((Number) sinClave.get(0).get("id_ingreso")).intValue();
        String claveIntelisis = (String) sinClave.get(0).get("clave");

        cambios.cambiar(new CambioClaveRequest("HOSPITALIZACION", "999999", claveIntelisis, (String) sinClave.get(0).get("medicamento"),
                "040.000.2106.00", true, "No viene en el catálogo"), usuario());

        assertThat(carrito.lineas(ingreso, LocalDate.now())).anySatisfy(l -> {
            assertThat(l.getClave()).isEqualTo("040.000.2106.00");
            assertThat(l.getClaveIndicada()).isEqualTo(claveIntelisis);
            assertThat(l.isEnCatalogo()).isTrue();
        });
    }

    @Test
    void soloParaEstePacienteNoCambiaALosDemas() {
        List<Map<String, Object>> conClave = haero.queryForList("""
                SELECT TOP 2 m.id_ingreso, m.clave, m.medicamento FROM hosp_medicamento m JOIN hosp_estancia e ON e.id_ingreso = m.id_ingreso AND e.activa = 1
                JOIN medicamento c ON c.clave = m.clave WHERE m.activo = 1 AND m.clave <> '040.000.2106.00'
                AND EXISTS (SELECT 1 FROM hosp_medicamento o JOIN hosp_estancia oe ON oe.id_ingreso = o.id_ingreso AND oe.activa = 1 WHERE o.clave = m.clave AND o.activo = 1 AND o.id_ingreso <> m.id_ingreso)""");
        Assumptions.assumeTrue(!conClave.isEmpty(), "La base local no tiene una clave indicada a dos pacientes");
        int ingreso = ((Number) conClave.get(0).get("id_ingreso")).intValue();
        String clave = (String) conClave.get(0).get("clave");
        Integer otro = haero.queryForObject("SELECT TOP 1 o.id_ingreso FROM hosp_medicamento o JOIN hosp_estancia e ON e.id_ingreso = o.id_ingreso AND e.activa = 1 "
                + "WHERE o.clave = ? AND o.activo = 1 AND o.id_ingreso <> ?", Integer.class, clave, ingreso);

        cambios.cambiar(new CambioClaveRequest("HOSPITALIZACION", String.valueOf(ingreso), clave, null, "040.000.2106.00", false,
                "El médico puso otra terminación"), usuario());

        assertThat(carrito.lineas(ingreso, LocalDate.now())).anySatisfy(l -> assertThat(l.getClave()).isEqualTo("040.000.2106.00"));
        assertThat(carrito.lineas(otro, LocalDate.now())).anySatisfy(l -> assertThat(l.getClave()).isEqualTo(clave));
    }

    @Test
    void paraTodosSoloEnHospitalizacionYSoloHoy() {
        String origen = "PRUEBA-PARA-TODOS";
        cambios.cambiar(new CambioClaveRequest("VENTANILLA", "F-1", origen, null, "040.000.2106.00", true, "x"), usuario());
        assertThat(ServicioCambioClave.equivalencias(haero, "HOSPITALIZACION", "1")).doesNotContainKey(origen);
        assertThat(ServicioCambioClave.equivalencias(haero, "VENTANILLA", "F-2")).doesNotContainKey(origen);

        cambios.cambiar(new CambioClaveRequest("HOSPITALIZACION", "1", origen, null, "040.000.2106.00", true, "x"), usuario());
        assertThat(ServicioCambioClave.equivalencias(haero, "HOSPITALIZACION", "2")).containsEntry(origen, "040.000.2106.00");
        assertThat(ServicioCambioClave.equivalencias(haero, "VENTANILLA", "F-2")).doesNotContainKey(origen);

        haero.update("UPDATE farmacia_cambio_clave SET fecha = DATEADD(DAY, -1, fecha) WHERE clave_original = ?", origen);
        assertThat(ServicioCambioClave.equivalencias(haero, "HOSPITALIZACION", "2")).doesNotContainKey(origen);
    }

    @Test
    void hermanasYValidaciones() {
        assertThat(ServicioCambioClave.base("010.000.5720.00")).isEqualTo("010.000.5720");
        assertThat(ServicioCambioClave.base("FCB-18")).isNull();
        assertThat(cambios.hermanas("010.000.5720.03")).allSatisfy(h -> assertThat(h.clave()).startsWith("010.000.5720."));
        // El motivo ya es opcional (opciones rápidas, no obligatorio): solo se valida que la clave nueva exista.
        assertThatThrownBy(() -> cambios.cambiar(new CambioClaveRequest("VENTANILLA", "123", "010.000.5720.00", null, "NO-EXISTE", false, "x"), usuario()))
                .isInstanceOf(ResponseStatusException.class);
    }
}
