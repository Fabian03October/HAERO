package com.example.backend.almacen.dto;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class UbicacionCantidad {
    private String ubicacion;
    private Integer cajas;
    // Opcional, al recibir: de estas cajas, cuántas llegaron en red fría (el resto, a temperatura ambiente).
    // Si no se manda, vale lo de "redFria" de la entrada: todas o ninguna.
    private Integer cajasRedFria;
}
