package com.example.backend.farmacia.service;

import com.example.backend.usuarios.entity.Usuario;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * Cambiar la fecha de un surtido que se capturó con otra fecha (Ventanilla, Quimio u Hospitalización). Se conserva la hora;
 * se mueven también sus movimientos de inventario (ENTREGA) y, en Hospitalización, la hoja del paciente (mismo folio).
 * shortcut: la baja por volumen del área se queda en el día en que se terminó el carrito; si ya se capturó en Intelisis, se ajusta a mano.
 */
@Service
public class ServicioCambioFecha {

    private final JdbcTemplate haero;
    private final ServicioInventarioFarmacia inventario;
    private final FoliosAnuales folios;

    public ServicioCambioFecha(JdbcTemplate haero, ServicioInventarioFarmacia inventario, FoliosAnuales folios) {
        this.folios = folios;
        this.haero = haero;
        this.inventario = inventario;
    }

    @Transactional
    public int cambiar(List<Long> entregas, LocalDate dia, String motivo, String nombreUsuario) {
        String razon = ServicioInventarioFarmacia.texto(motivo);
        if (entregas == null || entregas.isEmpty()) throw malo("Elige el surtido");
        if (razon == null) throw malo("Escribe por qué se cambia la fecha");
        if (dia == null || dia.isAfter(LocalDate.now()) || dia.isBefore(LocalDate.now().withDayOfYear(1))) {
            throw malo("La fecha puede ser de hoy o de días anteriores desde el 1 de enero");
        }
        Usuario usuario = inventario.usuario(nombreUsuario);
        int cambiadas = 0;
        for (Long id : entregas) {
            Map<String, Object> e = haero.queryForList("SELECT e.fecha, r.folio FROM farmacia_entrega e JOIN farmacia_receta r ON r.id = e.receta_id WHERE e.id = ?", id)
                    .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No existe la entrega " + id));
            LocalDateTime antes = ((Timestamp) e.get("fecha")).toLocalDateTime();
            LocalDateTime nueva = dia.atTime(antes.toLocalTime());
            if (nueva.equals(antes)) continue;
            haero.update("INSERT INTO farmacia_cambio_fecha (entrega_id, fecha_antes, fecha_despues, motivo, usuario_id, fecha) VALUES (?, ?, ?, ?, ?, ?)",
                    id, Timestamp.valueOf(antes), Timestamp.valueOf(nueva), razon.length() > 300 ? razon.substring(0, 300) : razon,
                    usuario.getId(), Timestamp.valueOf(LocalDateTime.now()));
            haero.update("UPDATE farmacia_entrega SET fecha = ? WHERE id = ?", Timestamp.valueOf(nueva), id);
            haero.update("UPDATE farmacia_movimiento SET fecha = ? WHERE tipo = 'ENTREGA' AND referencia_id IN (SELECT id FROM farmacia_entrega_partida WHERE entrega_id = ?)",
                    Timestamp.valueOf(nueva), id);
            // Si la hoja ya era de ese día (surtido de un día anterior en su propia receta), conserva su folio.
            boolean hojaYaEraDeEseDia = haero.queryForList("SELECT dia FROM farmacia_hoja_baja WHERE receta_id = (SELECT receta_id FROM farmacia_entrega WHERE id = ?)",
                    java.sql.Date.class, id).stream().anyMatch(d -> d.toLocalDate().equals(dia));
            // Hospitalización: la hoja del paciente (mismo folio) pasa al día real, para que salga en los surtidos y el censo de ese día.
            haero.update("UPDATE farmacia_hoja_baja SET dia = ? WHERE receta_id = (SELECT receta_id FROM farmacia_entrega WHERE id = ?)",
                    java.sql.Date.valueOf(dia), id);
            if (dia.isBefore(LocalDate.now())) {
                quitarFolio(id, (String) e.get("folio"), !hojaYaEraDeEseDia);
            }
            cambiadas++;
        }
        return cambiadas;
    }

    /**
     * Lo de días anteriores no lleva folio automático (Farmacia lo asigna después): se le quita y el número queda libre
     * para el siguiente surtido del día. Hospitalización: el folio es el de la hoja del paciente.
     */
    private void quitarFolio(long entregaId, String folioReceta, boolean tambienHoja) {
        haero.queryForList("SELECT folio_anual, folio_anio, folio_turno FROM farmacia_entrega WHERE id = ? AND folio_anual IS NOT NULL", entregaId).forEach(f -> {
            folios.liberar(ServicioHojasCarrito.areaDeReceta(folioReceta), (String) f.get("folio_turno"), ((Number) f.get("folio_anio")).intValue(), ((Number) f.get("folio_anual")).intValue());
            haero.update("UPDATE farmacia_entrega SET folio_anual = NULL, folio_anio = NULL, folio_turno = NULL WHERE id = ?", entregaId);
        });
        if (!tambienHoja) return;
        haero.queryForList("SELECT folio, folio_anual, folio_anio, folio_turno FROM farmacia_hoja_baja WHERE receta_id = (SELECT receta_id FROM farmacia_entrega WHERE id = ?) "
                + "AND folio_anual IS NOT NULL", entregaId).forEach(h -> {
            folios.liberar("HOSPITALIZACION", (String) h.get("folio_turno"), ((Number) h.get("folio_anio")).intValue(), ((Number) h.get("folio_anual")).intValue());
            haero.update("UPDATE farmacia_hoja_baja SET folio_anual = NULL, folio_anio = NULL, folio_turno = NULL WHERE folio = ?", h.get("folio"));
        });
    }

    private static ResponseStatusException malo(String mensaje) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, mensaje);
    }
}
