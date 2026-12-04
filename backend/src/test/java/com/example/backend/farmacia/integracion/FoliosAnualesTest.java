package com.example.backend.farmacia.integracion;

import com.example.backend.farmacia.service.FoliosAnuales;
import com.example.backend.usuarios.entity.Usuario;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/** Folio consecutivo por área y turno contra la base real (se deshace al terminar). */
@SpringBootTest
@Transactional
class FoliosAnualesTest {

    @Autowired private FoliosAnuales folios;

    @Test
    void cadaTurnoLlevaSuSerieYSigueDelUltimo() {
        assertThat(folios.siguiente("PRUEBA", "M")).isEqualTo(1);
        assertThat(folios.siguiente("PRUEBA", "M")).isEqualTo(2);
        // La tarde empieza en 1 aunque la mañana vaya en 2; la mañana sigue en 3.
        assertThat(folios.siguiente("PRUEBA", "V")).isEqualTo(1);
        assertThat(folios.siguiente("PRUEBA", "M")).isEqualTo(3);
    }

    @Test
    void unFolioCanceladoLoTomaElSiguienteDelMismoTurno() {
        int anio = java.time.LocalDate.now().getYear();
        int a = folios.siguiente("PRUEBA2", "M");
        int b = folios.siguiente("PRUEBA2", "M");
        folios.liberar("PRUEBA2", "M", anio, a);
        assertThat(folios.siguiente("PRUEBA2", "V")).isEqualTo(1);
        assertThat(folios.siguiente("PRUEBA2", "M")).isEqualTo(a);
        assertThat(folios.siguiente("PRUEBA2", "M")).isEqualTo(b + 1);
    }

    @Test
    void textoTurnoYLectura() {
        assertThat(FoliosAnuales.texto(12, "M")).isEqualTo("00012-M");
        Usuario tarde = new Usuario();
        tarde.setTurno("VESPERTINO");
        assertThat(FoliosAnuales.turnoDe(tarde, LocalDateTime.of(2026, 12, 4, 9, 0))).isEqualTo("V");
        // Sin turno, por la hora.
        assertThat(FoliosAnuales.turnoDe(new Usuario(), LocalDateTime.of(2026, 12, 4, 9, 0))).isEqualTo("M");
        assertThat(FoliosAnuales.turnoDe(new Usuario(), LocalDateTime.of(2026, 12, 4, 15, 0))).isEqualTo("V");
        assertThat(FoliosAnuales.leer("00012-v")).containsExactly(12, "V");
        assertThat(FoliosAnuales.leer("12")).containsExactly(12, null);
        assertThat(FoliosAnuales.leer("12-X")).isNull();
    }
}
