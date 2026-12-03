package com.example.backend.farmacia.integracion;

import com.example.backend.farmacia.service.FoliosAnuales;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

/** Folio consecutivo por área contra la base real (se deshace al terminar). */
@SpringBootTest
@Transactional
class FoliosAnualesTest {

    @Autowired private FoliosAnuales folios;

    @Test
    void sigueDelUltimoYUnAreaNuevaEmpiezaEn1() {
        int primero = folios.siguiente("VENTANILLA");
        assertThat(folios.siguiente("VENTANILLA")).isEqualTo(primero + 1);
        assertThat(folios.siguiente("PRUEBA")).isEqualTo(1);
        assertThat(folios.siguiente("PRUEBA")).isEqualTo(2);
    }

    @Test
    void unFolioCanceladoLoTomaElSiguiente() {
        int anio = java.time.LocalDate.now().getYear();
        int a = folios.siguiente("PRUEBA2");
        int b = folios.siguiente("PRUEBA2");
        folios.liberar("PRUEBA2", anio, a);
        assertThat(folios.siguiente("PRUEBA2")).isEqualTo(a);
        assertThat(folios.siguiente("PRUEBA2")).isEqualTo(b + 1);
    }
}
