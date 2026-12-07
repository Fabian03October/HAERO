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
    @Autowired private org.springframework.jdbc.core.JdbcTemplate haero;

    @Test
    void alPasarUnSurtidoAUnDiaAnteriorLosFoliosSeRecorrenEnOrden() {
        var lote = haero.queryForList("SELECT TOP 1 id, medicamento_clave FROM farmacia_lote ORDER BY id");
        org.junit.jupiter.api.Assumptions.assumeTrue(!lote.isEmpty(), "La base local no tiene lotes");
        Long usuario = haero.queryForObject("SELECT TOP 1 id FROM usuario ORDER BY id", Long.class);
        haero.update("INSERT INTO farmacia_receta (folio, paciente_nombre, estado, fecha, usuario_id) VALUES ('PRUEBA-REAC', 'PACIENTE PRUEBA', 'SURTIDA', SYSDATETIME(), ?)", usuario);
        Long receta = haero.queryForObject("SELECT id FROM farmacia_receta WHERE folio = 'PRUEBA-REAC'", Long.class);
        haero.update("INSERT INTO farmacia_receta_clave (receta_id, medicamento_clave, piezas_indicadas, piezas_entregadas, no_dispensada) VALUES (?, ?, 3, 3, 0)",
                receta, lote.get(0).get("medicamento_clave"));
        Long clave = haero.queryForObject("SELECT id FROM farmacia_receta_clave WHERE receta_id = ?", Long.class, receta);
        java.time.LocalDate hoy = java.time.LocalDate.now();
        long[] e = new long[3];
        for (int i = 0; i < 3; i++) {
            // Serie de prueba (año 2099, turno D) para no tocar la real.
            haero.update("INSERT INTO farmacia_entrega (receta_id, fecha, usuario_id, folio_anual, folio_anio, folio_turno) VALUES (?, ?, ?, ?, 2099, 'D')",
                    receta, java.sql.Timestamp.valueOf(hoy.minusDays(3 - i).atTime(9, 0)), usuario, i + 1);
            e[i] = haero.queryForObject("SELECT MAX(id) FROM farmacia_entrega WHERE receta_id = ?", Long.class, receta);
            haero.update("INSERT INTO farmacia_entrega_partida (entrega_id, receta_clave_id, farmacia_lote_id, piezas, piezas_devueltas) VALUES (?, ?, ?, 1, 0)",
                    e[i], clave, lote.get(0).get("id"));
        }
        // El tercero (00003-D, de ayer) en realidad fue hace 4 días: queda primero y los demás se recorren.
        haero.update("UPDATE farmacia_entrega SET fecha = ? WHERE id = ?", java.sql.Timestamp.valueOf(hoy.minusDays(4).atTime(9, 0)), e[2]);
        folios.reacomodar("VENTANILLA", "D", 2099, hoy.minusDays(4));

        String sql = "SELECT folio_anual FROM farmacia_entrega WHERE id = ?";
        assertThat(haero.queryForObject(sql, Integer.class, e[2])).isEqualTo(1);
        assertThat(haero.queryForObject(sql, Integer.class, e[0])).isEqualTo(2);
        assertThat(haero.queryForObject(sql, Integer.class, e[1])).isEqualTo(3);
        assertThat(haero.queryForObject("SELECT ultimo FROM farmacia_folio WHERE area = 'VENTANILLA' AND anio = 2099 AND turno = 'D'", Integer.class)).isEqualTo(3);
    }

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
