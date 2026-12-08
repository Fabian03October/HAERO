package com.example.backend.hospitalizacion.dto;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.LocalDateTime;
import java.util.List;

/** Lo que se despliega al elegir una cama. */
@Getter
@AllArgsConstructor
public class DetalleCama {
    private CamaHospitalizacion cama;
    private List<DetallePaciente> pacientes;
    private List<EventoHospitalizacion> actualizaciones;
    private LocalDateTime sincronizadoEn;
    // Quienes estuvieron en la cama en los últimos días y ya salieron del hospital (para ver su historial o surtir lo que consumieron).
    private List<PacienteAnterior> anteriores;

    public record PacienteAnterior(int idIngreso, String paciente, String expediente, LocalDateTime ingreso, LocalDateTime egreso,
                                   String ahoraEn) {
    }
}
