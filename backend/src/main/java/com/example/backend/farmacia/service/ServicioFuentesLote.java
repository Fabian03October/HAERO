package com.example.backend.farmacia.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Copia en SICOMED de la fuente de financiamiento de cada lote (HU62, tabla lote_fuente). */
@Service
public class ServicioFuentesLote {

    private final JdbcTemplate jdbc;

    public ServicioFuentesLote(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    static String llave(String clave, String lote) {
        return clave + "|" + lote;
    }

    /** Todas las fuentes guardadas, por "clave|lote". */
    public Map<String, String> todas() {
        Map<String, String> fuentes = new HashMap<>();
        jdbc.query("SELECT medicamento_clave, numero_lote, fuente FROM lote_fuente",
                rs -> { fuentes.put(llave(rs.getString(1), rs.getString(2)), rs.getString(3)); });
        return fuentes;
    }

    public void guardar(String clave, String lote, String fuente) {
        guardar(clave, lote, fuente, null);
    }

    /** cartaCanje: CCC o SCC según Intelisis (HU70); null = no se sabe. */
    public void guardar(String clave, String lote, String fuente, String cartaCanje) {
        Timestamp ahora = Timestamp.valueOf(LocalDateTime.now());
        int cambiadas = jdbc.update("UPDATE lote_fuente SET fuente = ?, carta_canje = ?, refrescado_en = ? WHERE medicamento_clave = ? AND numero_lote = ?",
                fuente, cartaCanje, ahora, clave, lote);
        if (cambiadas == 0) {
            jdbc.update("INSERT INTO lote_fuente (medicamento_clave, numero_lote, fuente, carta_canje, refrescado_en) VALUES (?, ?, ?, ?, ?)",
                    clave, lote, fuente, cartaCanje, ahora);
        }
    }

    /** Lotes de Almacén, de Farmacia y del conteo inicial (clave, lote), sin repetir. */
    public List<String[]> lotesConocidos() {
        return jdbc.query("""
                SELECT medicamento_clave, numero_lote FROM farmacia_lote WHERE numero_lote IS NOT NULL
                UNION SELECT medicamento_clave, numero_lote FROM lote WHERE numero_lote IS NOT NULL
                UNION SELECT medicamento_clave, lote FROM conteo_inicial_renglon WHERE lote IS NOT NULL AND cantidad > 0
                """, (rs, n) -> new String[]{rs.getString(1), rs.getString(2)});
    }
}
