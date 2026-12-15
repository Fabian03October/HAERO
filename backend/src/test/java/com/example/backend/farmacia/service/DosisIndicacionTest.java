package com.example.backend.farmacia.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DosisIndicacionTest {

    @Test
    void indicacionesRealesDeIntelisis() {
        assertThat(DosisIndicacion.piezasPorDia("TOMAR 1 TABLETA VÍA ORAL CADA 24 HORAS")).isEqualTo(1.0);
        assertThat(DosisIndicacion.piezasPorDia("1 TABLETA CADA 12 HORAS VÍA ORAL")).isEqualTo(2.0);
        assertThat(DosisIndicacion.piezasPorDia("Tomar 1 capsula cada 24 horas por la noche sin suspender")).isEqualTo(1.0);
        assertThat(DosisIndicacion.piezasPorDia("UNA EN LAS NOCHES")).isEqualTo(1.0);
        assertThat(DosisIndicacion.piezasPorDia("TOMAR  UNA  DIARIA  EN EL DESAYUNO")).isEqualTo(1.0);
        assertThat(DosisIndicacion.piezasPorDia("1 CAPSULA     CADA  NOCHE")).isEqualTo(1.0);
        assertThat(DosisIndicacion.piezasPorDia("1 TABLETA CADA 24 VÍA ORAL")).isEqualTo(1.0);
        assertThat(DosisIndicacion.piezasPorDia("2 tabletas cada 8 horas")).isEqualTo(6.0);
        assertThat(DosisIndicacion.piezasPorDia("media tableta cada 12 horas")).isEqualTo(1.0);
        assertThat(DosisIndicacion.piezasPorDia("tomar 500 mg cada 8 horas")).isEqualTo(3.0);
        assertThat(DosisIndicacion.piezasPorDia("TOMAR 1 C-12HRS SIN SUSPENDER.")).isEqualTo(2.0);
        assertThat(DosisIndicacion.piezasPorDia("TOMAR 1 TAB C  6 HRS POR  5 DIAS")).isEqualTo(4.0);
        assertThat(DosisIndicacion.piezasPorDia("TOMAR 1 TAB Y MEDIA CDA 24 HORAS SIN SUSPENDER")).isEqualTo(1.5);
        assertThat(DosisIndicacion.piezasPorDia("1 por dia  vía oral")).isEqualTo(1.0);
        assertThat(DosisIndicacion.piezasPorDia("TOMAR  1  TABLETA  CADA   DOMINGO.")).isEqualTo(1.0 / 7);
        assertThat(DosisIndicacion.piezasPorDia("1 tableta despues de la cena")).isEqualTo(1.0);
        assertThat(DosisIndicacion.piezasPorDia("aplicar en zona afectada")).isNull();
        assertThat(DosisIndicacion.piezasPorDia("USO HOSPITALARIO")).isNull();
        assertThat(DosisIndicacion.piezasPorDia("Tomar 1 tableta 2 veces al dia despues de alimentos")).isEqualTo(2.0);
        assertThat(DosisIndicacion.piezasPorDia("Tomar 3 tabletas cada sabado y tomar 3 tabletas cada domingo")).isEqualTo(6.0 / 7);
    }

    @Test
    void dosMesesEnCajasCompletasYDuracion() {
        // Pregabalina de 28: a 1 al día, 2 meses = 60 → 3 cajas = 84; pedir 4 cajas (112) se pasa.
        assertThat(DosisIndicacion.piezasDosMeses("TOMAR 1 TABLETA CADA 24 HORAS", 28)).isEqualTo(84);
        // Tratamiento corto: 1 cada 8 horas por 5 días = 15 piezas.
        assertThat(DosisIndicacion.piezasDosMeses("1  CADA  8 HORAS  X  5   DIAS", null)).isEqualTo(15);
        assertThat(DosisIndicacion.piezasDosMeses("sin indicación clara", 28)).isNull();
        // Folio 401191 (Rubi): apalutamida 010.000.6350.00, caja de 120: 4 al día × 60 = 240 → 2 cajas.
        assertThat(DosisIndicacion.piezasDosMeses("tomar 4 tab juntas 1 hora después del desayuno", 120)).isEqualTo(240);
    }
}
