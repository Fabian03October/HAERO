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
}
