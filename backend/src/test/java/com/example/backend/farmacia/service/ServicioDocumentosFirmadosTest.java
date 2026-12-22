package com.example.backend.farmacia.service;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ServicioDocumentosFirmadosTest {

    @Test
    void reconoceElTipoPorSuContenidoYRechazaLoDemas() {
        assertThat(ServicioDocumentosFirmados.tipoReal("%PDF-1.7".getBytes())).isEqualTo("application/pdf");
        assertThat(ServicioDocumentosFirmados.tipoReal(new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0})).isEqualTo("image/jpeg");
        assertThat(ServicioDocumentosFirmados.tipoReal(new byte[]{(byte) 0x89, 'P', 'N', 'G'})).isEqualTo("image/png");
        assertThatThrownBy(() -> ServicioDocumentosFirmados.tipoReal("MZ ejecutable".getBytes())).isInstanceOf(ResponseStatusException.class);
    }
}
