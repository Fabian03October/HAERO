package com.example.backend.farmacia.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.*;

/**
 * Claves de Farmacia por debajo de su mínimo: lo vigente no alcanza para los días de cobertura (7 por omisión).
 * El consumo es el de las entregas de SICOMED de los últimos 30 días cuando ya hay 30 días de entregas; antes,
 * el consumo de Intelisis de los últimos 6 meses (copia local, sin consultar Intelisis en el momento).
 */
@Service
public class ServicioStockMinimoFarmacia {

    static final int DIAS_CONSUMO_SICOMED = 30;
    static final int MESES_CONSUMO_INTELISIS = 6;

    private final JdbcTemplate haero;
    private final int diasCobertura;

    public ServicioStockMinimoFarmacia(JdbcTemplate haero, @Value("${farmacia.stock-minimo-dias:7}") int diasCobertura) {
        this.haero = haero;
        this.diasCobertura = diasCobertura;
    }

    /** consumoDiario en piezas; minimo = consumoDiario × diasCobertura; diasQueAlcanza = existencia / consumoDiario. */
    public record ClaveBajoMinimo(String clave, String medicamento, int existencia, double consumoDiario, int minimo,
                                  double diasQueAlcanza, String origenConsumo, boolean pedidoAbierto) {
    }

    public record StockMinimo(int diasCobertura, String origenConsumo, List<ClaveBajoMinimo> claves) {
    }

    public StockMinimo bajoMinimo() {
        LocalDate hoy = LocalDate.now();
        Timestamp primeraEntrega = haero.queryForObject("SELECT MIN(fecha) FROM farmacia_movimiento WHERE tipo = 'ENTREGA'", Timestamp.class);
        boolean conSicomed = primeraEntrega != null
                && !primeraEntrega.toLocalDateTime().isAfter(LocalDateTime.now().minusDays(DIAS_CONSUMO_SICOMED));
        Map<String, Double> consumoDiario = new HashMap<>();
        if (conSicomed) {
            haero.query("SELECT f.medicamento_clave, SUM(-m.piezas) FROM farmacia_movimiento m JOIN farmacia_lote f ON f.id = m.farmacia_lote_id "
                    + "WHERE m.tipo = 'ENTREGA' AND m.fecha >= ? GROUP BY f.medicamento_clave", rs -> {
                consumoDiario.put(rs.getString(1), rs.getDouble(2) / DIAS_CONSUMO_SICOMED);
            }, Timestamp.valueOf(LocalDateTime.now().minusDays(DIAS_CONSUMO_SICOMED)));
        } else {
            YearMonth actual = YearMonth.from(hoy);
            String desde = actual.minusMonths(MESES_CONSUMO_INTELISIS).toString();
            String hasta = actual.minusMonths(1).toString();
            double dias = MESES_CONSUMO_INTELISIS * 30.4;
            haero.query("SELECT clave_base, SUM(piezas) FROM intelisis_consumo_mes WHERE mes BETWEEN ? AND ? GROUP BY clave_base", rs -> {
                consumoDiario.put(rs.getString(1), rs.getDouble(2) / dias);
            }, desde, hasta);
        }
        String origen = conSicomed ? "SICOMED" : "INTELISIS";

        Map<String, Integer> existencia = new HashMap<>();
        haero.query("SELECT medicamento_clave, SUM(piezas) FROM farmacia_lote WHERE piezas > 0 AND caducidad >= ? GROUP BY medicamento_clave",
                rs -> {
                    existencia.put(rs.getString(1), rs.getInt(2));
                }, Date.valueOf(hoy));
        Set<String> conPedido = new HashSet<>(haero.queryForList(
                "SELECT DISTINCT medicamento_clave FROM solicitud WHERE estatus IN ('PENDIENTE', 'PARCIAL')", String.class));
        Map<String, String> nombres = new HashMap<>();
        haero.query("SELECT clave, nombre_generico FROM medicamento", rs -> {
            nombres.put(rs.getString(1), rs.getString(2));
        });

        List<ClaveBajoMinimo> claves = new ArrayList<>();
        consumoDiario.forEach((clave, diario) -> {
            if (diario <= 0 || !nombres.containsKey(clave)) return;
            int tiene = existencia.getOrDefault(clave, 0);
            int minimo = (int) Math.ceil(diario * diasCobertura);
            if (tiene < minimo) {
                claves.add(new ClaveBajoMinimo(clave, nombres.get(clave), tiene, Math.round(diario * 10) / 10.0, minimo,
                        Math.round(tiene / diario * 10) / 10.0, origen, conPedido.contains(clave)));
            }
        });
        // Primero lo que se acaba antes; lo ya pedido al final.
        claves.sort(Comparator.comparing(ClaveBajoMinimo::pedidoAbierto).thenComparingDouble(ClaveBajoMinimo::diasQueAlcanza));
        return new StockMinimo(diasCobertura, origen, claves);
    }
}
