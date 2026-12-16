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

    /**
     * Un surtido quedó en un día anterior (se le cambió la fecha o se capturó con fecha atrasada): los folios de esa área y
     * turno se vuelven a numerar en orden de fecha desde ese día, siguiendo del último folio de antes. El surtido ya debe
     * tener su folio_turno y folio_anio. Lo cancelado (todo devuelto) no entra. El contador queda en el último.
     */
    public void reacomodar(String area, String turno, int anio, LocalDate desde) {
        if (!AREAS_CON_FOLIO.contains(area)) return;
        // Bloquea el contador de la serie hasta terminar la transacción: nadie toma un folio mientras se recorren.
        if (haero.update("UPDATE farmacia_folio SET ultimo = ultimo WHERE area = ? AND anio = ? AND turno = ?", area, anio, turno) == 0) {
            haero.update("INSERT INTO farmacia_folio (area, anio, turno, ultimo) VALUES (?, ?, ?, 0)", area, anio, turno);
        }
        boolean hosp = "HOSPITALIZACION".equals(area);
        // Serie: renglones (id, fecha de orden) de esa área, turno y año que no se cancelaron.
        String serie = hosp ? """
                SELECT h.folio AS id, h.folio_anual, CAST(h.dia AS DATETIME2) AS dia, h.fecha AS orden
                FROM farmacia_hoja_baja h JOIN farmacia_receta r ON r.id = h.receta_id
                WHERE r.folio LIKE 'HOSP-%' AND h.folio_anio = ? AND h.folio_turno = ?
                  AND (SELECT SUM(p.piezas - p.piezas_devueltas) FROM farmacia_entrega e JOIN farmacia_entrega_partida p ON p.entrega_id = e.id
                       WHERE e.receta_id = h.receta_id AND """ + ServicioHojasCarrito.ENTREGA_DE_HOJA + """) > 0
                """ : """
                SELECT e.id, e.folio_anual, CAST(CAST(e.fecha AS DATE) AS DATETIME2) AS dia, e.fecha AS orden
                FROM farmacia_entrega e JOIN farmacia_receta r ON r.id = e.receta_id
                WHERE e.folio_anio = ? AND e.folio_turno = ? AND """ + ("QUIMIOTERAPIA".equals(area) ? " r.folio LIKE 'QUIM-%'"
                : " r.folio NOT LIKE 'QUIM-%' AND r.folio NOT LIKE 'HOSP-%' AND r.folio NOT LIKE 'QX-%'") + """
                  AND (SELECT SUM(p.piezas - p.piezas_devueltas) FROM farmacia_entrega_partida p WHERE p.entrega_id = e.id) > 0
                """;
        java.sql.Timestamp inicio = java.sql.Timestamp.valueOf(desde.atStartOfDay());
        Integer base = haero.queryForObject("SELECT COALESCE(MAX(folio_anual), 0) FROM (" + serie + ") s WHERE s.dia < ?",
                Integer.class, anio, turno, inicio);
        String tabla = hosp ? "farmacia_hoja_baja" : "farmacia_entrega";
        String llave = hosp ? "folio" : "id";
        haero.update("WITH s AS (" + serie + "), n AS (SELECT id, ? + ROW_NUMBER() OVER (ORDER BY dia, orden, id) AS nuevo FROM s WHERE dia >= ?) "
                + "UPDATE x SET folio_anual = n.nuevo FROM " + tabla + " x JOIN n ON n.id = x." + llave, anio, turno, base, inicio);
        haero.update("UPDATE farmacia_folio SET ultimo = (SELECT COALESCE(MAX(folio_anual), 0) FROM (" + serie + ") s) WHERE area = ? AND anio = ? AND turno = ?",
                anio, turno, area, anio, turno);
        // Los libres de esa parte de la serie ya no existen: se volvió a numerar sin huecos.
        haero.update("DELETE FROM farmacia_folio_libre WHERE area = ? AND anio = ? AND turno = ? AND folio > ?", area, anio, turno, base);
    }

    private static final java.util.Set<String> AREAS_CON_FOLIO = java.util.Set.of("VENTANILLA", "QUIMIOTERAPIA", "HOSPITALIZACION");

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
