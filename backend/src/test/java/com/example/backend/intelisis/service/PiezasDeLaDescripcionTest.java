package com.example.backend.intelisis.service;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class PiezasDeLaDescripcionTest {

    private static BigDecimal piezas(String descripcion) {
        return ServicioSincronizacionIntelisis.piezasDeLaDescripcion(descripcion);
    }

    @Test
    void tomaLasPiezasDelEnvase() {
        assertThat(piezas("LAPATINIB TABLETA ... 250 MG DE LAPATINIB. ENVASE CON 70 TABLETAS.")).isEqualTo(new BigDecimal("70"));
        assertThat(piezas("CABOZANTINIB 20MG. ENVASE CON 30TABLETAS")).isEqualTo(new BigDecimal("30"));
        assertThat(piezas("Metildopa 250 mg Envase con 30 Tabletas.")).isEqualTo(new BigDecimal("30"));
        assertThat(piezas("MIDOSTAURINA 25 MG. ENVASE CON 112 CAPSULAS (4 CAJAS CON 28 CAPSULAS)")).isEqualTo(new BigDecimal("112"));
        assertThat(piezas("ILOPROST ... ENVASE CON 30 AMPOLLETAS CON 2 ML CADA UNA.")).isEqualTo(new BigDecimal("30"));
    }

    @Test
    void sinPiezasNoAdivina() {
        assertThat(piezas("SOLUCION HARTMANN Envase con 1000 ml.")).isNull();
        assertThat(piezas("FLUOROURACILO Envase con 20 g.")).isNull();
        assertThat(piezas("Envase con un frasco ámpula.")).isNull();
        assertThat(piezas(null)).isNull();
    }
}
