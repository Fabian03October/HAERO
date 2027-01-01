package com.example.backend.farmacia.integracion;

import com.example.backend.farmacia.dto.CajaEntregaRequest;
import com.example.backend.farmacia.dto.ClaveRecetaRequest;
import com.example.backend.farmacia.dto.PacienteRequest;
import com.example.backend.farmacia.dto.RegistrarEntregaRequest;
import com.example.backend.farmacia.service.ServicioEntregas;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Un surtido que toma piezas de dos lotes: vale si se acaba el que caduca antes, sin importar en qué orden vengan. */
@SpringBootTest
@Transactional
class VariosLotesTest {

    @Autowired private ServicioEntregas entregas;
    @Autowired private JdbcTemplate haero;
    @Autowired private jakarta.persistence.EntityManager em;

    private String clave;
    private long antes, despues;
    private String loteAntes, loteDespues;

    @BeforeEach
    void dosLotesDeUnaClave() {
        var claves = haero.queryForList("SELECT TOP 1 medicamento_clave FROM farmacia_lote GROUP BY medicamento_clave HAVING COUNT(*) >= 2 ORDER BY medicamento_clave", String.class);
        Assumptions.assumeTrue(!claves.isEmpty(), "La base local no tiene una clave con dos lotes");
        clave = claves.get(0);
        var l = haero.queryForList("SELECT TOP 2 id, numero_lote FROM farmacia_lote WHERE medicamento_clave = ? ORDER BY id", clave);
        antes = ((Number) l.get(0).get("id")).longValue();
        despues = ((Number) l.get(1).get("id")).longValue();
        loteAntes = (String) l.get(0).get("numero_lote");
        loteDespues = (String) l.get(1).get("numero_lote");
        haero.update("UPDATE farmacia_lote SET piezas = 0 WHERE medicamento_clave = ?", clave);
        poner(antes, 1, LocalDate.now().plusMonths(10));
        poner(despues, 40, LocalDate.now().plusMonths(19));
    }

    private void poner(long id, int piezas, LocalDate caducidad) {
        haero.update("UPDATE farmacia_lote SET piezas = ?, caducidad = ? WHERE id = ?", piezas, Date.valueOf(caducidad), id);
        em.clear();
    }

    private CajaEntregaRequest caja(String lote, int piezas) {
        CajaEntregaRequest c = new CajaEntregaRequest();
        c.setClave(clave);
        c.setLote(lote);
        c.setPiezas(piezas);
        return c;
    }

    private void surtir(CajaEntregaRequest... cajas) {
        ClaveRecetaRequest c = new ClaveRecetaRequest();
        c.setClave(clave);
        c.setPiezasIndicadas(Arrays.stream(cajas).mapToInt(CajaEntregaRequest::getPiezas).sum());
        PacienteRequest p = new PacienteRequest();
        p.setNombre("Paciente De Prueba");
        p.setExpediente("PRUEBA-LOTES");
        RegistrarEntregaRequest r = new RegistrarEntregaRequest();
        r.setFolioReceta("PRUEBA-LOTES-1");
        r.setPaciente(p);
        r.setClaves(List.of(c));
        r.setCajas(List.of(cajas));
        entregas.registrar(r, "farmacia");
        em.flush();
    }

    private List<Integer> quedan() {
        return List.of(haero.queryForObject("SELECT piezas FROM farmacia_lote WHERE id = ?", Integer.class, antes),
                haero.queryForObject("SELECT piezas FROM farmacia_lote WHERE id = ?", Integer.class, despues));
    }

    @Test
    void unaDeCadaLote_aunqueVengaPrimeroElQueCaducaDespues() {
        surtir(caja(loteDespues, 1), caja(loteAntes, 1));
        assertThat(quedan()).containsExactly(0, 39);
    }

    @Test
    void laCajaSinLoteTomaElQueCaducaAntes_yLaOtraElSuyo() {
        surtir(caja(null, 1), caja(loteDespues, 1));
        assertThat(quedan()).containsExactly(0, 39);
    }

    @Test
    void automaticoCompletaConElLoteQueSigue() {
        surtir(caja(null, 2));
        assertThat(quedan()).containsExactly(0, 39);
    }

    @Test
    void siQuedaDelQueCaducaAntes_sigueBloqueado() {
        poner(antes, 5, LocalDate.now().plusMonths(10));
        assertThatThrownBy(() -> surtir(caja(loteAntes, 1), caja(loteDespues, 1))).hasMessageContaining("Debe salir primero el lote " + loteAntes);
    }

    @Test
    void niPasarseDeLoQueHayEnElLote() {
        assertThatThrownBy(() -> surtir(caja(loteAntes, 2))).hasMessageContaining("solo tiene 1 piezas");
    }
}
