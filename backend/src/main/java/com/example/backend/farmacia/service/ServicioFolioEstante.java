package com.example.backend.farmacia.service;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Folio de inventario de cada estante (HU58): INV-001 es el primero (A1) y cada estante nuevo recibe el siguiente libre.
 * El folio queda guardado y no cambia aunque cambie lo que hay en el estante.
 */
@Service
public class ServicioFolioEstante {

    private static final Pattern TROZO = Pattern.compile("\\d+|\\D+");

    /**
     * Orden natural (A1, A2, A10, B1; los números se comparan como números). Los que empiezan con letra van primero,
     * para que A1 sea INV-001 aunque haya estantes sueltos como "6-F"; en Almacén R1-A va antes que 1-A.
     */
    static final Comparator<String> ORDEN_ESTANTE = (a, b) -> {
        int letra = Boolean.compare(empiezaConNumero(a), empiezaConNumero(b));
        if (letra != 0) return letra;
        Matcher x = TROZO.matcher(a.trim().toUpperCase()), y = TROZO.matcher(b.trim().toUpperCase());
        while (x.find() && y.find()) {
            String p = x.group(), q = y.group();
            boolean numeros = Character.isDigit(p.charAt(0)) && Character.isDigit(q.charAt(0));
            int c = numeros ? new java.math.BigInteger(p).compareTo(new java.math.BigInteger(q)) : p.compareTo(q);
            if (c != 0) return c;
        }
        int c = Integer.compare(a.trim().length(), b.trim().length());
        return c != 0 ? c : a.compareTo(b);
    };

    private final JdbcTemplate haero;

    public ServicioFolioEstante(JdbcTemplate haero) {
        this.haero = haero;
    }

    /** Estante → "INV-001" de un área (ALMACEN o FARMACIA); asigna folio a los estantes que aún no tienen. */
    public Map<String, String> folios(String area) {
        TreeSet<String> estantes = new TreeSet<>(ORDEN_ESTANTE);
        estantes.addAll(estantesEnUso(area));
        Map<String, Integer> guardados = guardados(area);
        int siguiente = guardados.values().stream().mapToInt(Integer::intValue).max().orElse(0) + 1;
        for (String e : estantes) {
            if (guardados.keySet().stream().anyMatch(g -> g.equalsIgnoreCase(e))) continue;
            try {
                haero.update("INSERT INTO folio_estante (area, estante, folio) VALUES (?, ?, ?)", area, e, siguiente++);
            } catch (DuplicateKeyException otraPeticionLoAsigno) {
                return formato(guardados(area));
            }
        }
        return formato(guardados(area));
    }

    private List<String> estantesEnUso(String area) {
        String sql = ServicioConteoInicial.FARMACIA.equals(area)
                ? "SELECT DISTINCT LTRIM(RTRIM(ubicacion)) FROM farmacia_lote WHERE ubicacion IS NOT NULL AND LTRIM(RTRIM(ubicacion)) <> ''"
                : "SELECT DISTINCT LTRIM(RTRIM(ubicacion)) FROM existencia WHERE ubicacion IS NOT NULL AND LTRIM(RTRIM(ubicacion)) <> ''";
        List<String> enUso = new java.util.ArrayList<>(haero.queryForList(sql, String.class));
        enUso.addAll(haero.queryForList("""
                SELECT DISTINCT LTRIM(RTRIM(ubicacion)) FROM conteo_inicial_renglon
                WHERE area = ? AND ubicacion IS NOT NULL AND LTRIM(RTRIM(ubicacion)) <> ''""", String.class, area));
        return enUso;
    }

    private Map<String, Integer> guardados(String area) {
        Map<String, Integer> m = new LinkedHashMap<>();
        haero.query("SELECT estante, folio FROM folio_estante WHERE area = ? ORDER BY folio", rs -> {
            m.put(rs.getString(1), rs.getInt(2));
        }, area);
        return m;
    }

    private static Map<String, String> formato(Map<String, Integer> guardados) {
        Map<String, String> m = new LinkedHashMap<>();
        guardados.forEach((e, f) -> m.put(e, folio(f)));
        return m;
    }

    private static boolean empiezaConNumero(String estante) {
        String e = estante.trim();
        return !e.isEmpty() && Character.isDigit(e.charAt(0));
    }

    static String folio(int numero) {
        return String.format("INV-%03d", numero);
    }

}
