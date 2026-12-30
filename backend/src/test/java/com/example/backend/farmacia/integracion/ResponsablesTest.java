package com.example.backend.farmacia.integracion;

import com.example.backend.farmacia.service.ServicioResponsables;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** HU59: solo la jefa asigna; una clave tiene un solo responsable y el cambio queda en la bitácora de los dos químicos. */
@SpringBootTest
@Transactional
class ResponsablesTest {

    @Autowired private ServicioResponsables servicio;
    @Autowired private JdbcTemplate haero;
    @Autowired private tools.jackson.databind.ObjectMapper json;

    @Test
    void laJefaAsignaYReasignaYQuedaEnLaBitacora() {
        List<ServicioResponsables.Quimico> quimicos = servicio.quimicos();
        String clave = haero.queryForList("SELECT TOP 1 medicamento_clave FROM farmacia_lote WHERE piezas > 0", String.class).stream().findFirst().orElse(null);
        Assumptions.assumeTrue(quimicos.size() >= 3 && clave != null, "La base local no tiene químicos o existencias");
        long jefa = quimicos.get(0).id(), uno = quimicos.get(1).id(), otro = quimicos.get(2).id();
        haero.update("UPDATE usuario SET puesto = 'JEFA_AREA' WHERE id = ?", jefa);
        haero.update("UPDATE usuario SET puesto = 'DESPACHADOR' WHERE id = ?", uno);
        String nombreJefa = haero.queryForObject("SELECT nombre_usuario FROM usuario WHERE id = ?", String.class, jefa);
        String nombreUno = haero.queryForObject("SELECT nombre_usuario FROM usuario WHERE id = ?", String.class, uno);

        assertThatThrownBy(() -> servicio.asignar(uno, List.of(clave), nombreUno, null)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> servicio.asignar(uno, List.of("999.999"), nombreJefa, null)).isInstanceOf(ResponseStatusException.class);

        assertThat(servicio.asignar(uno, List.of(clave), nombreJefa, "Prueba")).isEqualTo(1);
        assertThat(servicio.sinResponsable()).noneMatch(c -> c.clave().equals(clave));
        assertThat(servicio.asignar(otro, List.of(clave), nombreJefa, null)).isEqualTo(1);
        assertThat(servicio.asignaciones()).filteredOn(a -> a.clave().equals(clave)).singleElement()
                .satisfies(a -> assertThat(a.usuarioId()).isEqualTo(otro));
        assertThat(haero.queryForList("SELECT detalle FROM bitacora_usuario WHERE usuario_id = ? AND accion = 'CLAVES'", String.class, uno))
                .contains("Claves a su cargo: + " + clave + " · Motivo: Prueba", "Claves a su cargo: − " + clave);

        assertThat(servicio.asignar(null, List.of(clave), nombreJefa, null)).isEqualTo(1);
        assertThat(servicio.sinResponsable()).anyMatch(c -> c.clave().equals(clave));
    }

    @Test
    void elQuimicoCuentaSusClavesSinMoverLaExistencia() {
        List<ServicioResponsables.Quimico> quimicos = servicio.quimicos();
        var lote = haero.queryForList("SELECT TOP 1 id, medicamento_clave, piezas FROM farmacia_lote WHERE piezas > 0");
        Assumptions.assumeTrue(quimicos.size() >= 2 && !lote.isEmpty(), "La base local no tiene químicos o existencias");
        long loteId = ((Number) lote.get(0).get("id")).longValue();
        String clave = (String) lote.get(0).get("medicamento_clave");
        int piezas = ((Number) lote.get(0).get("piezas")).intValue();
        haero.update("UPDATE usuario SET puesto = 'JEFA_AREA' WHERE id = ?", quimicos.get(0).id());
        String jefa = haero.queryForObject("SELECT nombre_usuario FROM usuario WHERE id = ?", String.class, quimicos.get(0).id());
        String quimico = haero.queryForObject("SELECT nombre_usuario FROM usuario WHERE id = ?", String.class, quimicos.get(1).id());

        assertThatThrownBy(() -> servicio.contar(quimico, loteId, 1, 5)).isInstanceOf(ResponseStatusException.class);
        servicio.asignar(quimicos.get(1).id(), List.of(clave), jefa, null);
        servicio.contar(quimico, loteId, 1, piezas + 2);
        var contado = servicio.contar(quimico, loteId, 1, piezas - 1);

        assertThat(contado.conteo1()).isEqualTo(piezas - 1);
        assertThat(contado.conteo2()).isNull();
        // Conteo a ciegas: al químico no le llega lo que dice el sistema.
        assertThat(json.valueToTree(contado).has("sistema")).isFalse();
        assertThat(haero.queryForObject("SELECT piezas FROM farmacia_lote WHERE id = ?", Integer.class, loteId)).isEqualTo(piezas);
        assertThat(servicio.conteos(java.time.LocalDate.now(), java.time.LocalDate.now()))
                .filteredOn(c -> c.clave().equals(clave)).singleElement()
                .satisfies(c -> assertThat(c.cantidad() - c.sistema()).isEqualTo(-1));
        assertThatThrownBy(() -> servicio.contar(quimico, loteId, 4, 1)).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void quedaQuienNoContoYPorQue() {
        List<ServicioResponsables.Quimico> quimicos = servicio.quimicos();
        String clave = haero.queryForList("SELECT TOP 1 medicamento_clave FROM farmacia_lote WHERE piezas > 0", String.class).stream().findFirst().orElse(null);
        Assumptions.assumeTrue(quimicos.size() >= 2 && clave != null, "La base local no tiene químicos o existencias");
        haero.update("UPDATE usuario SET puesto = 'JEFA_AREA' WHERE id = ?", quimicos.get(0).id());
        String jefa = haero.queryForObject("SELECT nombre_usuario FROM usuario WHERE id = ?", String.class, quimicos.get(0).id());
        String quimico = haero.queryForObject("SELECT nombre_usuario FROM usuario WHERE id = ?", String.class, quimicos.get(1).id());
        haero.update("DELETE FROM clave_responsable WHERE usuario_id = ?", quimicos.get(1).id());
        assertThatThrownBy(() -> servicio.responder(quimico, "HOY_NO", null)).isInstanceOf(ResponseStatusException.class);
        servicio.asignar(quimicos.get(1).id(), List.of(clave), jefa, null);
        assertThatThrownBy(() -> servicio.responder(quimico, "NUNCA", null)).isInstanceOf(ResponseStatusException.class);

        servicio.responder(quimico, "DESPUES", null);
        assertThat(servicio.respuestaDeHoy(quimico)).isEqualTo("DESPUES");
        servicio.responder(quimico, "HOY_NO", " Mucho trabajo ");
        assertThat(servicio.respuestaDeHoy(quimico)).isEqualTo("HOY_NO");
        var hoy = java.time.LocalDate.now();
        assertThat(servicio.conteoPorDia(hoy, hoy)).filteredOn(c -> c.quimico().equals(quimicos.get(1).nombre())).singleElement()
                .satisfies(c -> {
                    assertThat(c.lotesContados()).isZero();
                    assertThat(c.respuesta()).isEqualTo("HOY_NO");
                    assertThat(c.motivo()).isEqualTo("Mucho trabajo");
                });
    }
}
