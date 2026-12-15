package com.example.backend.farmacia.service;

import com.example.backend.farmacia.dto.AltaInicialRequest;
import com.example.backend.farmacia.dto.AltaInicialResponse;
import com.example.backend.farmacia.entity.MovimientoFarmacia;
import com.example.backend.usuarios.entity.Usuario;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

/**
 * Entrada directa a Farmacia: medicamento que llegó sin despacho de Almacén en SICOMED (Almacén todavía no usa el
 * sistema). Se escanea la caja, se escribe lote, caducidad y piezas, y se suma a las existencias de Farmacia.
 */
@Service
public class ServicioEntradaDirectaFarmacia {

    private final JdbcTemplate haero;
    private final ServicioInventarioFarmacia inventario;

    public ServicioEntradaDirectaFarmacia(JdbcTemplate haero, ServicioInventarioFarmacia inventario) {
        this.haero = haero;
        this.inventario = inventario;
    }

    @Transactional
    public AltaInicialResponse registrar(AltaInicialRequest request, String motivo, String nombreUsuario) {
        if (request.getPartidas() == null || request.getPartidas().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Agrega al menos un lote a la lista");
        }
        Usuario usuario = inventario.usuario(nombreUsuario);
        String nota = motivo == null || motivo.isBlank() ? null : motivo.strip();
        Long id = haero.queryForObject("INSERT INTO farmacia_entrada_directa (usuario_id, fecha, motivo) OUTPUT INSERTED.id VALUES (?, ?, ?)",
                Long.class, usuario.getId(), java.sql.Timestamp.valueOf(java.time.LocalDateTime.now()), nota == null || nota.length() <= 300 ? nota : nota.substring(0, 300));
        return inventario.entrar(request, MovimientoFarmacia.ENTRADA_DIRECTA, id, ServicioInventarioFarmacia.CAMBIO_RECEPCION, usuario);
    }

    /** Las entradas directas recientes, con lo que se sumó en cada una. */
    public List<Map<String, Object>> recientes() {
        return entradas(null, null);
    }

    /**
     * Las entradas directas de un periodo (para descargarlas). Sin fechas, las 300 más recientes; con fechas, todas las
     * del periodo (cualquiera de las dos puede faltar: desde el principio o hasta hoy).
     */
    public List<Map<String, Object>> entradas(java.time.LocalDate desde, java.time.LocalDate hasta) {
        boolean periodo = desde != null || hasta != null;
        List<Object> valores = new java.util.ArrayList<>();
        StringBuilder filtro = new StringBuilder("1 = 1");
        if (desde != null) {
            filtro.append(" AND e.fecha >= ?");
            valores.add(java.sql.Date.valueOf(desde));
        }
        if (hasta != null) {
            filtro.append(" AND e.fecha < ?");
            valores.add(java.sql.Date.valueOf(hasta.plusDays(1)));
        }
        return haero.queryForList("""
                SELECT %s e.id AS entrada, CONVERT(VARCHAR(16), e.fecha, 126) AS fecha, e.motivo, u.nombre_completo AS usuario,
                       l.medicamento_clave AS clave, med.nombre_generico AS nombre, l.numero_lote AS lote,
                       CONVERT(VARCHAR(10), l.caducidad, 23) AS caducidad, m.piezas, med.piezas_por_caja AS piezasPorCaja
                FROM farmacia_entrada_directa e
                JOIN usuario u ON u.id = e.usuario_id
                JOIN farmacia_movimiento m ON m.tipo = 'ENTRADA_DIRECTA' AND m.referencia_id = e.id
                JOIN farmacia_lote l ON l.id = m.farmacia_lote_id
                JOIN medicamento med ON med.clave = l.medicamento_clave
                WHERE %s
                ORDER BY e.id DESC, m.id""".formatted(periodo ? "" : "TOP 300", filtro),
                valores.toArray());
    }
}
