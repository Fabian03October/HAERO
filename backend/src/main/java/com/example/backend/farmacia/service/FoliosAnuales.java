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

    /**
     * El siguiente folio del área en el año en curso: primero el libre más bajo de un surtido cancelado HOY (uno de otro día
     * rompería el orden del día, sobre todo en Hospitalización); si no, el consecutivo.
     */
    public int siguiente(String area) {
        int anio = LocalDate.now().getYear();
        // READPAST: si otra persona está tomando ese libre, se toma el siguiente (nunca dos con el mismo).
        List<Integer> libre = haero.queryForList("""
                WITH x AS (SELECT TOP 1 folio FROM farmacia_folio_libre WITH (UPDLOCK, READPAST, ROWLOCK)
                           WHERE area = ? AND anio = ? AND liberado_en >= CAST(GETDATE() AS DATE) ORDER BY folio)
                DELETE FROM x OUTPUT deleted.folio
                """, Integer.class, area, anio);
        if (!libre.isEmpty()) {
            return libre.get(0);
        }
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

    /** Un surtido se canceló (todo devuelto): su folio queda libre para el siguiente del área. */
    public void liberar(String area, int anio, int folio) {
        haero.update("INSERT INTO farmacia_folio_libre (area, anio, folio) SELECT ?, ?, ? WHERE NOT EXISTS "
                + "(SELECT 1 FROM farmacia_folio_libre WHERE area = ? AND anio = ? AND folio = ?)", area, anio, folio, area, anio, folio);
    }
}
