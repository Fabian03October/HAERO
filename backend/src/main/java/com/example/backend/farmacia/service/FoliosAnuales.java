package com.example.backend.farmacia.service;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;

/**
 * Folio consecutivo por área que se reinicia cada 1 de enero (VENTANILLA, QUIMIOTERAPIA, HOSPITALIZACION).
 * El UPDATE con OUTPUT toma y aumenta el número en un solo paso: dos personas a la vez nunca reciben el mismo.
 */
@Service
public class FoliosAnuales {

    private final JdbcTemplate haero;

    public FoliosAnuales(JdbcTemplate haero) {
        this.haero = haero;
    }

    /** El siguiente folio del área en el año en curso (el primero del año es 1). */
    public int siguiente(String area) {
        int anio = LocalDate.now().getYear();
        for (int intento = 0; intento < 2; intento++) {
            List<Integer> folio = haero.queryForList(
                    "UPDATE farmacia_folio SET ultimo = ultimo + 1 OUTPUT inserted.ultimo WHERE area = ? AND anio = ?", Integer.class, area, anio);
            if (!folio.isEmpty()) {
                return folio.get(0);
            }
            try {
                haero.update("INSERT INTO farmacia_folio (area, anio, ultimo) VALUES (?, ?, 1)", area, anio);
                return 1;
            } catch (DuplicateKeyException otraPersonaLoCreo) {
                // Otra persona empezó el año al mismo tiempo: se vuelve a pedir con el UPDATE.
            }
        }
        throw new IllegalStateException("No se pudo obtener el folio de " + area);
    }
}
