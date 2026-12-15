package com.example.backend.almacen.dto;

import lombok.Builder;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
@Builder
public class MedicamentoResponse {
    private String clave;
    private String nombreGenerico;
    private String presentacion;
    private Integer piezasPorCaja;
    private String descripcion;

    // Datos de Intelisis; vacíos en las claves capturadas a mano en SICOMED.
    private String formaFarmaceutica;
    private String concentracion;
    private String grupoTerapeutico;
    private Boolean cuadroBasico;
    private String estatus;
    private String claveCucop;
    private String unidadCompra;
    private String unidadMinima;
    private String riesgo;
    private String principalIndicacion;
    private String contraindicaciones;
    private String descripcionCompleta;
    private String origen;
    private LocalDateTime sincronizadoEn;

    // Dada de alta en SICOMED = ya tiene al menos un código de barras. Solo las claves
    // dadas de alta entran al inventario y se pueden despachar.
    private boolean dadoDeAlta;
    private int codigosBarras;
    // Tiene piezas en Farmacia (aunque no tenga código): Ventanilla debe poder encontrarla. Solo lo llena listar().
    private boolean conExistenciaFarmacia;

    // Seguridad del paciente. altoRiesgo es lo que se muestra: la marca de Almacén si la hay
    // (altoRiesgoMarcado) o, si no, lo que dice Intelisis (riesgo = ALTO).
    private boolean altoRiesgo;
    private boolean altoRiesgoIntelisis;
    private Boolean altoRiesgoMarcado;
    private boolean redFria;
}
