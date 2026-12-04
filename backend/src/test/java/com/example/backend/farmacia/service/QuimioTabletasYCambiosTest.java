package com.example.backend.farmacia.service;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class QuimioTabletasYCambiosTest {

    private static LectorNotaQuimio.Hallazgo h(String texto, String farmaco, String dosis, String unidad, String... claves) {
        return new LectorNotaQuimio.Hallazgo(texto, farmaco, dosis == null ? null : new BigDecimal(dosis), unidad, List.of(claves));
    }

    @Test
    void reconoceTabletasYCapsulas() {
        assertThat(ServicioQuimioterapia.esOral("CAPECITABINA", "tableta")).isTrue();
        assertThat(ServicioQuimioterapia.esOral("CAPECITABINA TABLETA 500 MG 120 TABLETAS", null)).isTrue();
        assertThat(ServicioQuimioterapia.esOral("Temozolomida. Cada cápsula contiene 100 mg", null)).isTrue();
        assertThat(ServicioQuimioterapia.esOral("PACLITAXEL", "Solución inyectable")).isFalse();
    }

    @Test
    void siLaNotaDiceIntravenosaNoSeSugierenCremas() {
        assertThat(ServicioQuimioterapia.esNoInyectable("HIDROCORTISONA", null,
                "HIDROCORTISONA CREMA CADA G CONTIENE: 17 BUTIRATO DE HIDROCORTISONA 1 MG ENVASECON 15 G.")).isTrue();
        assertThat(ServicioQuimioterapia.esNoInyectable("Hidrocortisona", "Solucion inyectable",
                "Hidrocortisona Solucion inyectable, 500 mg/2 ml, Solucion inyectable, frasco ampula")).isFalse();
        assertThat(ServicioQuimioterapia.esNoInyectable("DEXAMETASONA", "Solución inyectable", null)).isFalse();
        assertThat(ServicioQuimioterapia.esNoInyectable("TOBRAMICINA", "Solución oftálmica", null)).isTrue();

        // Lo que el lector deja como texto del hallazgo trae la vía.
        List<LectorNotaQuimio.Hallazgo> leidos = LectorNotaQuimio.leer("HIDROCORTISONA 100 MILIGRAMO Vía INTRAVENOSA  1 HORA ANTES",
                List.of(new LectorNotaQuimio.Farmaco("0813", LectorNotaQuimio.palabrasFarmaco("HIDROCORTISONA"))));
        assertThat(leidos).hasSize(1);
        assertThat(ServicioQuimioterapia.notaInyectable(leidos.get(0).texto())).isTrue();
        assertThat(ServicioQuimioterapia.notaInyectable("ONDANSETRON 8 MG IV")).isTrue();
        assertThat(ServicioQuimioterapia.notaInyectable("UREA CREMA APLICAR EN MANOS")).isFalse();
    }

    @Test
    void esTabletaSoloSiTodasSusClavesSonOralesOLaNotaDiceVO() {
        Set<String> orales = Set.of("CAPE-1", "ONDA-TAB");
        assertThat(ServicioQuimioterapia.esTableta(h("CAPECITABINA 1500 MG C/12 H", "CAPECITABINA", "1500", "mg", "CAPE-1"), orales)).isTrue();
        // Ondansetrón tiene tableta e inyectable: depende de lo que diga la nota.
        assertThat(ServicioQuimioterapia.esTableta(h("ONDANSETRON 8 MG VO C/8 H", "ONDANSETRON", "8", "mg", "ONDA-TAB", "ONDA-IV"), orales)).isTrue();
        assertThat(ServicioQuimioterapia.esTableta(h("ONDANSETRON 8 MG IV", "ONDANSETRON", "8", "mg", "ONDA-TAB", "ONDA-IV"), orales)).isFalse();
        assertThat(ServicioQuimioterapia.esTableta(h("PACLITAXEL 280 MG", "PACLITAXEL", "280", "mg", "PACLI"), orales)).isFalse();
    }

    @Test
    void aprepitantYNetupitantPalonosetronNoSeSurten() {
        Set<String> lista = Set.of("APREPITANT", "NETUPITANT");
        // Así los lee SICOMED con el catálogo real: los dos salen como PALONOSETRON con la clave inyectable y la cápsula.
        assertThat(ServicioQuimioterapia.motivoNoSurte(h("NETUPITANT/ PALONOSETRON 300/0.5 MG", "PALONOSETRON", "300", "mg", "4437", "6174"),
                Set.of("6174"), lista)).isEqualTo("Farmacia no lo surte en Quimioterapia");
        // Palonosetrón solo (inyectable): sí se surte.
        assertThat(ServicioQuimioterapia.motivoNoSurte(h("PALONOSETRON 0.25 MG IV 30 MIN ANTES", "PALONOSETRON", "0.25", "mg", "4437", "6174"),
                Set.of("6174"), lista)).isNull();
        // Una alternativa por desabasto de netupitant/palonosetrón (ondansetrón) sí se surte.
        assertThat(ServicioQuimioterapia.motivoNoSurte(h("EN CASO DE DESABASTO DE NETUPITANT/ PALONOSETRON DAR ONDANSETRON 8 MG",
                "ONDANSETRON", "8", "mg", "ONDA"), Set.of(), lista)).isNull();
        assertThat(ServicioQuimioterapia.motivoNoSurte(h("APREPITANT 125 MG VO", "APREPITANT", "125", "mg", "APRE"), Set.of("APRE"), lista))
                .isNotNull();
        // Fosaprepitant es otro fármaco (inyectable): sí se surte.
        assertThat(ServicioQuimioterapia.motivoNoSurte(h("FOSAPREPITANT 150 MG IV", "FOSAPREPITANT", "150", "mg", "FOSA"), Set.of(), lista)).isNull();
        assertThat(ServicioQuimioterapia.motivoNoSurte(h("PACLITAXEL 280 MG", "PACLITAXEL", "280", "mg", "PACLI"), Set.of(), lista)).isNull();
    }

    @Test
    void cambiosEntreNotas() {
        List<String> cambios = ServicioQuimioterapia.cambiosEntreNotas(
                List.of(h("", "PACLITAXEL", "280", "mg", "P"), h("", "ONDANSETRON", "8", "mg", "O"), h("", "CAPECITABINA", "1500", "mg", "CAPE")),
                List.of(h("", "PACLITAXEL", "250", "mg", "P"), h("", "DEXAMETASONA", "8", "mg", "D"), h("", "CAPECITABINA", "1000", "mg", "CAPE")),
                x -> ServicioQuimioterapia.esTableta(x, Set.of("CAPE")));
        assertThat(cambios).containsExactly(
                "Cambió PACLITAXEL: 280 mg → 250 mg",
                "Se quitó ONDANSETRON 8 mg",
                "Se agregó DEXAMETASONA 8 mg");
        // Un espacio de más o minúsculas no es un cambio.
        assertThat(ServicioQuimioterapia.huella("Paclitaxel  280 mg")).isEqualTo(ServicioQuimioterapia.huella("PACLITAXEL 280 MG"));
    }
}
