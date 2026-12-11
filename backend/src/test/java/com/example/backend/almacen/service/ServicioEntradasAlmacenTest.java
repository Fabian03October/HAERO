package com.example.backend.almacen.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ServicioEntradasAlmacenTest {

    @Test
    void redFriaPorDescripcionFamiliaOMonoclonal() {
        assertNotNull(ServicioEntradasAlmacen.motivoPorTexto("Consérvese en refrigeración entre 2 °C y 8 °C"));
        assertNotNull(ServicioEntradasAlmacen.motivoPorTexto("INSULINA HUMANA ACCIÓN INTERMEDIA NPH"));
        assertNotNull(ServicioEntradasAlmacen.motivoPorTexto("Solución inyectable de pertuzumab 420 mg"));
        assertNull(ServicioEntradasAlmacen.motivoPorTexto("Paracetamol tabletas 500 mg"));
        assertNull(ServicioEntradasAlmacen.motivoPorTexto(null));
    }
}
