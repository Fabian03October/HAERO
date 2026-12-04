package com.example.backend.farmacia.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** Peticiones y respuestas de las cajas de anestesia de quirófano. */
public final class CajasQuirofanoDtos {

    private CajasQuirofanoDtos() {
    }

    // ---------- Peticiones ----------

    /**
     * aparte = está en el vale pero no se guarda en la caja (red fría): se entrega al momento.
     * descripcion = el nombre como lo escribe Farmacia en la caja y el vale; vacío = el del catálogo.
     */
    public record ContenidoRequest(String clave, Integer cantidad, Boolean aparte, String descripcion) {
    }

    /** Alta o cambio de una caja. El código es opcional al darla de alta (si no, SICOMED lo genera). */
    public record GuardarCajaRequest(String codigo, String nombre, String servicio, List<ContenidoRequest> contenido,
                                     String justificacion) {
    }

    /** Meter piezas a la caja. Sin lote se toman en orden FEFO; "codigo" es el código de barras escaneado. */
    public record ArmarRequest(String clave, String lote, Integer piezas, String codigo) {
    }

    /** Un renglón de la guía que Farmacia ya metió a la caja: esa clave, de ese lote, esas piezas. */
    public record PasoReponerRequest(String clave, String lote, Integer piezas) {
    }

    /** Reponer la caja con lo que dijo la guía (sin escanear medicamento por medicamento). */
    public record ReponerRequest(List<PasoReponerRequest> pasos) {
    }

    /** Regresar piezas de la caja al estante (por ejemplo, un lote por caducar). */
    public record SacarRequest(String clave, String lote, Integer piezas, String motivo) {
    }

    /** Medicamento temporal (fuera del listado de la caja) que se lleva a la sala con el vale abierto. */
    public record ExtraRequest(String clave, String lote, Integer piezas, String pedidoPor) {
    }

    /** Justificar el temporal: lo usado va al paciente (entrega QX) y lo que no se usó regresa al estante. */
    public record ResolverExtraRequest(Integer usadas, Integer devueltas, String expediente, String nombre, String justificacion) {
    }

    public record ExtraResponse(Long id, Long valeId, String caja, String sala, String medico, boolean valeAbierto,
                                String clave, String medicamento, String lote, java.time.LocalDate caducidad, int piezas,
                                String pedidoPor, LocalDateTime agregadoEn, String agregadoPor,
                                int usadas, int devueltas, boolean pendiente, String expediente, String paciente,
                                String justificacion, String folioEntrega, LocalDateTime resueltoEn, String resueltoPor) {
    }

    /** Dar de baja o reactivar una caja: siempre con motivo (queda en su historial). */
    public record MotivoCajaRequest(String motivo) {
    }

    /** Caja dada de baja: ya no se arma ni se entrega, pero su historial se conserva. */
    public record CajaDadaDeBaja(String codigo, String nombre, String servicio, LocalDateTime fecha, String usuario, String motivo) {
    }

    /**
     * medicoUsuario: el usuario de Intelisis del médico, si se eligió de la lista (si no, solo el nombre).
     * motivoIncompleta: obligatorio si la caja sale sin algo de su listado (por ejemplo, sin existencia en Farmacia).
     */
    public record EntregarRequest(String turno, String sala, String medico, String medicoUsuario, String motivoIncompleta) {
    }

    public record UsoRequest(String expediente, String nombre, String clave, Integer piezas) {
    }

    /**
     * Lo que regresó de un medicamento en la caja (checklist de devolución). Con lote, es lo que regresó de ese
     * lote (si la caja trae dos lotes de la clave, uno por lote); sin lote, de toda la clave.
     */
    public record DevueltoRequest(String clave, String lote, Integer piezas) {
    }

    /**
     * devueltos: el checklist (lo que regresó de cada medicamento); si falta algo, motivoFaltante es obligatorio.
     */
    public record RecibirRequest(List<UsoRequest> usos, String justificacion,
                                 List<DevueltoRequest> devueltos, String motivoFaltante) {
    }

    public record MedicoResponse(String usuario, String nombre, String especialidad, String cedula) {
    }

    // ---------- Respuestas ----------

    public record LoteEnCaja(String lote, LocalDate caducidad, int piezas) {
    }

    /** aparte = red fría: no se guarda en la caja (no cuenta como faltante); sale al entregar. */
    /** medicamento = el nombre que se muestra (el propio si Farmacia lo reescribió); descripcion = el propio o null. */
    public record RenglonCaja(String clave, String medicamento, int cantidad, int tiene, int falta, List<LoteEnCaja> lotes,
                              boolean aparte, String descripcion, String nombreCatalogo) {
    }

    public record UsoResponse(String expediente, String nombre, String clave, int piezas, String folioEntrega) {
    }

    /** Renglón del vale impreso: Surtido (al entregar), Utilizado (con pacientes) y Devolución = surtido - utilizado. */
    public record PartidaVale(String clave, String medicamento, int surtido, int utilizado) {
    }

    public record ValeResponse(Long id, String turno, String sala, String medico, LocalDateTime entregadoEn, String entregadoPor,
                               LocalDateTime recibidoEn, String recibidoPor, String justificacion, List<String> indicaciones,
                               List<UsoResponse> usos, List<PartidaVale> partidas, List<ExtraResponse> extras) {
    }

    public record EventoCaja(String accion, String detalle, LocalDateTime fecha, String usuario) {
    }

    /** estado: INCOMPLETA, COMPLETA o ENTREGADA. */
    public record CajaResponse(String codigo, String nombre, String servicio, String estado, int piezasFaltantes,
                               List<RenglonCaja> renglones, ValeResponse valeAbierto, List<ValeResponse> vales,
                               List<EventoCaja> historial) {
    }

    public record CodigoResponse(String clave, String medicamento) {
    }

    /** Qué tomar del estante para la caja: siempre el lote que caduca primero, con su estante. */
    public record PasoReposicion(String clave, String medicamento, int piezas, String lote, LocalDate caducidad, String ubicacion) {
    }

    /** Lo que no alcanza en Farmacia: la caja queda incompleta hasta que llegue. */
    public record SinExistencia(String clave, String medicamento, int faltan) {
    }

    public record GuiaReposicion(List<PasoReposicion> pasos, List<SinExistencia> sinExistencia) {
    }
}
