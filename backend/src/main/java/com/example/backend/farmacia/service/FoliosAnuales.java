package com.example.backend.farmacia.service;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import com.example.backend.usuarios.entity.Usuario;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Folio consecutivo por área y turno (00012-M, 00001-V, 00001-D) que sigue de un día al otro y se reinicia cada
 * 1 de enero (VENTANILLA, QUIMIOTERAPIA, HOSPITALIZACION).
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
    public int siguiente(String area, String turno) {
        int anio = LocalDate.now().getYear();
        // READPAST: si otra persona está tomando ese libre, se toma el siguiente (nunca dos con el mismo).
        List<Integer> libre = haero.queryForList("""
                WITH x AS (SELECT TOP 1 folio FROM farmacia_folio_libre WITH (UPDLOCK, READPAST, ROWLOCK)
                           WHERE area = ? AND anio = ? AND turno = ? AND liberado_en >= CAST(GETDATE() AS DATE) ORDER BY folio)
                DELETE FROM x OUTPUT deleted.folio
                """, Integer.class, area, anio, turno);
        if (!libre.isEmpty()) {
            return libre.get(0);
        }
        for (int intento = 0; intento < 2; intento++) {
            List<Integer> folio = haero.queryForList(
                    "UPDATE farmacia_folio SET ultimo = ultimo + 1 OUTPUT inserted.ultimo WHERE area = ? AND anio = ? AND turno = ?", Integer.class, area, anio, turno);
            if (!folio.isEmpty()) {
                return folio.get(0);
            }
            try {
                haero.update("INSERT INTO farmacia_folio (area, anio, turno, ultimo) VALUES (?, ?, ?, 1)", area, anio, turno);
                return 1;
            } catch (DuplicateKeyException otraPersonaLoCreo) {
                // Otra persona empezó el año al mismo tiempo: se vuelve a pedir con el UPDATE.
            }
        }
        throw new IllegalStateException("No se pudo obtener el folio de " + area);
    }

    /** Un surtido se canceló (todo devuelto): su folio queda libre para el siguiente del área. */
    public void liberar(String area, String turno, int anio, int folio) {
        haero.update("INSERT INTO farmacia_folio_libre (area, anio, turno, folio) SELECT ?, ?, ?, ? WHERE NOT EXISTS "
                + "(SELECT 1 FROM farmacia_folio_libre WHERE area = ? AND anio = ? AND turno = ? AND folio = ?)",
                area, anio, turno, folio, area, anio, turno, folio);
    }

    /** M, V o D: el turno del usuario; sin turno, por la hora (antes de las 14:00 mañana, después tarde), como en V68. */
    public static String turnoDe(Usuario usuario, LocalDateTime cuando) {
        String turno = usuario == null ? null : usuario.getTurno();
        return turno != null && !turno.isEmpty() ? turno.substring(0, 1) : (cuando.getHour() < 14 ? "M" : "V");
    }

    /** Como se imprime y se escribe en Intelisis: 00012-M. Sin turno (no debería pasar), solo el número. */
    public static String texto(int folio, String turno) {
        return turno == null ? String.valueOf(folio) : String.format("%05d-%s", folio, turno);
    }

    /** "12", "00012" o "00012-M" → {número, turno o null}; null si no es un folio. */
    public static Object[] leer(String texto) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("0*(\\d{1,9})(?:-([MVDmvd]))?").matcher(texto == null ? "" : texto.trim());
        return m.matches() ? new Object[]{Integer.parseInt(m.group(1)), m.group(2) == null ? null : m.group(2).toUpperCase()} : null;
    }
}
