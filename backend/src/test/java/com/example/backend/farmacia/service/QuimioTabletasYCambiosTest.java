package com.example.backend.farmacia.service;

import com.example.backend.farmacia.dto.QuimioterapiaDtos.*;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class QuimioTabletasYCambiosTest {

    private static LectorNotaQuimio.Hallazgo h(String texto, String farmaco, String dosis, String unidad, String... claves) {
        return new LectorNotaQuimio.Hallazgo(texto, farmaco, dosis == null ? null : new BigDecimal(dosis), unidad, List.of(claves));
    }

    private static RenglonQuimioResponse renglon(String clave, String nombre, boolean noSurtido) {
        return new RenglonQuimioResponse(null, clave, null, clave, nombre, "1 g", 1, null, null, null, null, null, null, nombre, null,
                noSurtido, noSurtido ? "Sin existencia" : null, null);
    }

    private static QuimioResponse sesion(int numero, RenglonQuimioResponse... renglones) {
        return new QuimioResponse((long) numero, "900001", numero, "123", "PACIENTE DE PRUEBA", "123", false, null, false,
                "Nota " + numero, "E-" + numero, LocalDateTime.of(2026, 12, 20 + numero, 10, 0), "Farmacia", null, List.of(renglones), List.of());
    }

    @Test
    void loCapturadoAManoSeArmaConLoQueSeSurtio() {
        var primera = sesion(1, renglon("RITU", "Rituximab", false), renglon("DIFE", "Difenhidramina", true), renglon("METI", "Metilprednisolona", true));
        var segunda = sesion(2, renglon("DIFE", "Difenhidramina", false));
        var detalle = ServicioQuimioterapia.deLoSurtido(new SesionesSolicitud("900001", "123", "PACIENTE DE PRUEBA", List.of(primera, segunda)));

        var s = detalle.solicitud();
        assertThat(s.folio()).isEqualTo(900001);
        assertThat(s.expediente()).isEqualTo("123");
        assertThat(s.sesionesSurtidas()).isEqualTo(2);
        assertThat(s.pendientes()).isEqualTo(1);
        // La difenhidramina faltó en la primera sesión y se dio en la segunda: ya no está pendiente.
        assertThat(s.medicamentos()).containsExactly(new MedicamentoLista("Rituximab", "ENTREGADO"),
                new MedicamentoLista("Difenhidramina", "ENTREGADO"), new MedicamentoLista("Metilprednisolona", "PENDIENTE"));
        assertThat(detalle.notas()).isEqualTo("Nota 2");
    }

    @Test
    void sinNotaSeTrabajaConLoYaSurtido() {
        var previas = new SesionesSolicitud("900001", "123", "PACIENTE DE PRUEBA", List.of(
                sesion(1, renglon("DIFE-25", "Difenidol Clorhidrato de; tableta 25 mg", false), renglon("DIFE-40", "Difenidol; ampolleta 40 mg", true)),
                sesion(2, renglon("DIFE-25", "Difenidol Clorhidrato de; tableta 25 mg", false))));
        var medicamentos = ServicioQuimioterapia.surtidosComoNota(previas,
                c -> new ClaveSugerida(c, c, null, null, null, null, 5, false, List.of(), List.of()));

        assertThat(medicamentos).extracting(MedicamentoEnNota::farmaco).containsExactly("DIFENIDOL", "DIFENIDOL (DIFE-40)");
        assertThat(medicamentos.get(0).claves()).extracting(ClaveSugerida::clave).containsExactly("DIFE-25");
        assertThat(medicamentos.get(0).tableta()).isFalse();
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
    void soloLaDexametasonaEnTabletaNoSeSurte() {
        Set<String> lista = Set.of("DEXAMETASONA");
        // Dexametasona en tableta: no se surte en Quimio.
        assertThat(ServicioQuimioterapia.motivoNoSurte(h("DEXAMETASONA 8 MG VO C/12 H", "DEXAMETASONA", "8", "mg", "DEXA-TAB", "DEXA-IV"),
                Set.of("DEXA-TAB"), lista)).isEqualTo("En tableta no se surte en Quimioterapia");
        // Dexametasona inyectable: sí se surte.
        assertThat(ServicioQuimioterapia.motivoNoSurte(h("DEXAMETASONA 8 MG IV", "DEXAMETASONA", "8", "mg", "DEXA-TAB", "DEXA-IV"),
                Set.of("DEXA-TAB"), lista)).isNull();
        // Netupitant/palonosetrón (cápsula) y aprepitant: sí se surten (Farmacia lo confirmó).
        assertThat(ServicioQuimioterapia.motivoNoSurte(h("NETUPITANT/ PALONOSETRON 300/0.5 MG 1 TABLETA VIA ORAL", "PALONOSETRON", "300", "mg", "4437", "6174"),
                Set.of("6174"), lista)).isNull();
        assertThat(ServicioQuimioterapia.motivoNoSurte(h("APREPITANT 125 MG VO", "APREPITANT", "125", "mg", "APRE"), Set.of("APRE"), lista)).isNull();
        // Las demás tabletas también se surten.
        assertThat(ServicioQuimioterapia.motivoNoSurte(h("CAPECITABINA 1500 MG C/12 H", "CAPECITABINA", "1500", "mg", "CAPE"), Set.of("CAPE"), lista)).isNull();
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
