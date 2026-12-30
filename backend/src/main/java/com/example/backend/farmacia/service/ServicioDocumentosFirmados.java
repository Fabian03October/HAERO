package com.example.backend.farmacia.service;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Documentos firmados (HU61): Almacén sube el acta de caducados firmada y Farmacia el vale firmado de cada despacho que
 * recibe. Mientras falte, el aviso le sale al químico responsable de esas claves (HU59) y a la jefa de área (ver pendientes).
 */
@Service
public class ServicioDocumentosFirmados {

    static final long TAMANO_MAXIMO = 10L * 1024 * 1024;

    public record Documento(long id, String tipo, long referenciaId, String nombre, String contentType, int tamano,
                            String subidoPor, LocalDateTime subidoEn) {
    }

    public record Archivo(String nombre, String contentType, byte[] contenido) {
    }

    /** Lo que le toca seguir a quien pregunta: baja sin acta, acta sin recibir o sin firmar, o despacho sin vale. */
    public record Pendiente(String tipo, long referenciaId, String folio, LocalDateTime fecha, String claves) {
    }

    private final JdbcTemplate haero;

    public ServicioDocumentosFirmados(JdbcTemplate haero) {
        this.haero = haero;
    }

    public Map<Long, Documento> deTipo(String tipo) {
        Map<Long, Documento> m = new LinkedHashMap<>();
        for (Documento d : lista(tipo)) m.putIfAbsent(d.referenciaId(), d);
        return m;
    }

    /** Todos los documentos (de un tipo o de los dos), el más reciente primero. */
    public List<Documento> lista(String tipo) {
        return haero.query("""
                SELECT d.id, d.tipo, d.referencia_id, d.nombre_archivo, d.content_type, d.tamano, u.nombre_completo, d.subido_en
                FROM documento_firmado d JOIN usuario u ON u.id = d.usuario_id
                WHERE (? IS NULL OR d.tipo = ?) ORDER BY d.subido_en DESC""",
                (rs, i) -> new Documento(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getString(4), rs.getString(5), rs.getInt(6),
                        rs.getString(7), rs.getTimestamp(8).toLocalDateTime()), tipo, tipo);
    }

    @Transactional
    public Documento subir(String tipo, long referenciaId, MultipartFile archivo, String nombreUsuario) {
        String tabla = switch (tipo) {
            case "ACTA" -> "farmacia_acta_caducos";
            case "DESPACHO" -> "farmacia_recepcion";
            case "CANJE" -> "carta_canje_etapa";
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Tipo de documento inválido");
        };
        if (haero.queryForObject("SELECT COUNT(*) FROM " + tabla + " WHERE id = ?", Integer.class, referenciaId) == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, switch (tipo) {
                case "ACTA" -> "No existe esa acta";
                case "CANJE" -> "No existe ese paso del expediente";
                default -> "No existe esa recepción";
            });
        }
        if (archivo == null || archivo.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Adjunta el documento firmado");
        if (archivo.getSize() > TAMANO_MAXIMO) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El archivo no puede pesar más de 10 MB");
        byte[] contenido;
        try {
            contenido = archivo.getBytes();
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No se pudo leer el archivo");
        }
        String contentType = tipoReal(contenido);
        String nombre = archivo.getOriginalFilename() == null || archivo.getOriginalFilename().isBlank() ? "documento" : archivo.getOriginalFilename();
        if (nombre.length() > 255) nombre = nombre.substring(nombre.length() - 255);
        long usuarioId = haero.queryForObject("SELECT id FROM usuario WHERE nombre_usuario = ?", Long.class, nombreUsuario);
        haero.update("""
                INSERT INTO documento_firmado (tipo, referencia_id, nombre_archivo, content_type, tamano, contenido, usuario_id, subido_en)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)""", tipo, referenciaId, nombre, contentType, contenido.length, contenido, usuarioId,
                Timestamp.valueOf(LocalDateTime.now()));
        return lista(tipo).stream().filter(d -> d.referenciaId() == referenciaId).findFirst().orElseThrow();
    }

    public Archivo archivo(long id) {
        return haero.query("SELECT nombre_archivo, content_type, contenido FROM documento_firmado WHERE id = ?",
                        (rs, i) -> new Archivo(rs.getString(1), rs.getString(2), rs.getBytes(3)), id).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No existe ese documento"));
    }

    /**
     * Lo que le falta terminar a quien pregunta. Caducados y dañados: el aviso sigue desde la baja hasta que Almacén sube el
     * acta firmada (BAJA = sin mandar, ACTA_ENVIADA = Almacén no la ha recibido, ACTA = recibida sin documento firmado).
     * DESPACHO = despacho recibido sin su vale. Le sale al responsable de la clave; lo caducado, también a quien lo dio de
     * baja o lo entregó (aunque la clave no tenga responsable). La jefa de área y el jefe general ven todos.
     */
    public List<Pendiente> pendientes(String nombreUsuario) {
        String puesto = haero.queryForList("SELECT puesto FROM usuario WHERE nombre_usuario = ?", String.class, nombreUsuario).stream().findFirst().orElse("");
        boolean todos = ServicioResponsables.PUEDEN_ASIGNAR.contains(puesto);
        String mias = todos ? "1 = 1" : "c.medicamento_clave IN (SELECT r.medicamento_clave FROM clave_responsable r JOIN usuario u ON u.id = r.usuario_id WHERE u.nombre_usuario = ?)";
        String yo = "(SELECT id FROM usuario WHERE nombre_usuario = ?)";
        Object[] args = todos ? new Object[]{} : new Object[]{nombreUsuario};
        // Sin STRING_AGG: producción es SQL Server 2012. Un renglón por clave y se juntan aquí.
        Map<String, Pendiente> juntos = new LinkedHashMap<>();
        haero.query("""
                SELECT b.fecha, c.medicamento_clave, c.numero_lote, b.piezas
                FROM farmacia_baja b JOIN farmacia_lote c ON c.id = b.farmacia_lote_id
                WHERE b.motivo IN ('CADUCIDAD', 'DANO')
                  AND NOT EXISTS (SELECT 1 FROM farmacia_acta_caducos_partida p WHERE p.baja_id = b.id AND p.deshecha = 0)
                  AND (""" + mias + (todos ? "" : " OR b.usuario_id = " + yo) + ") ORDER BY b.fecha, c.medicamento_clave", rs -> {
            juntar(juntos, new Pendiente("BAJA", 0, null, rs.getTimestamp(1).toLocalDateTime(),
                    rs.getString(2) + " lote " + rs.getString(3) + " (" + rs.getInt(4) + " pz)"));
        }, todos ? args : new Object[]{nombreUsuario, nombreUsuario});
        haero.query("""
                SELECT DISTINCT a.id, COALESCE(a.fecha_recepcion, a.fecha) AS desde, c.medicamento_clave, a.estatus
                FROM farmacia_acta_caducos a
                JOIN farmacia_acta_caducos_partida p ON p.acta_id = a.id JOIN farmacia_baja b ON b.id = p.baja_id
                JOIN farmacia_lote c ON c.id = b.farmacia_lote_id
                WHERE (a.estatus = 'ENVIADA'
                       OR (a.estatus = 'RECIBIDA' AND a.fecha_recepcion >= (SELECT MIN(installed_on) FROM flyway_schema_history WHERE version = '87')
                           AND NOT EXISTS (SELECT 1 FROM documento_firmado d WHERE d.tipo = 'ACTA' AND d.referencia_id = a.id)))
                  AND (""" + mias + (todos ? "" : " OR b.usuario_id = " + yo + " OR a.entrego_id = " + yo) + ") ORDER BY desde, c.medicamento_clave", rs -> {
            juntar(juntos, new Pendiente("ENVIADA".equals(rs.getString(4)) ? "ACTA_ENVIADA" : "ACTA", rs.getLong(1),
                    ServicioActasCaducos.folio(rs.getLong(1)), rs.getTimestamp(2).toLocalDateTime(), rs.getString(3)));
        }, todos ? args : new Object[]{nombreUsuario, nombreUsuario, nombreUsuario});
        haero.query("""
                SELECT DISTINCT r.id, r.solicitud_id, r.fecha, c.medicamento_clave
                FROM farmacia_recepcion r JOIN farmacia_recepcion_partida p ON p.recepcion_id = r.id JOIN farmacia_lote c ON c.id = p.farmacia_lote_id
                WHERE r.fecha >= (SELECT MIN(installed_on) FROM flyway_schema_history WHERE version = '87')
                  AND NOT EXISTS (SELECT 1 FROM documento_firmado d WHERE d.tipo = 'DESPACHO' AND d.referencia_id = r.id)
                  AND\s""" + mias + " ORDER BY r.fecha, c.medicamento_clave", rs -> {
            juntar(juntos, new Pendiente("DESPACHO", rs.getLong(1), String.format("SOL-%04d", rs.getLong(2)), rs.getTimestamp(3).toLocalDateTime(), rs.getString(4)));
        }, args);
        List<Pendiente> lista = List.copyOf(juntos.values());
        return lista;
    }

    private static void juntar(Map<String, Pendiente> juntos, Pendiente p) {
        juntos.merge(p.tipo() + p.referenciaId(), p, (a, b) -> new Pendiente(a.tipo(), a.referenciaId(), a.folio(), a.fecha(), a.claves() + ", " + b.claves()));
    }

    /** PDF, JPG o PNG según sus primeros bytes (no según el nombre). */
    static String tipoReal(byte[] c) {
        if (c.length >= 4 && c[0] == '%' && c[1] == 'P' && c[2] == 'D' && c[3] == 'F') return "application/pdf";
        if (c.length >= 3 && (c[0] & 0xFF) == 0xFF && (c[1] & 0xFF) == 0xD8 && (c[2] & 0xFF) == 0xFF) return "image/jpeg";
        if (c.length >= 4 && (c[0] & 0xFF) == 0x89 && c[1] == 'P' && c[2] == 'N' && c[3] == 'G') return "image/png";
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El documento debe ser un PDF o una foto (JPG o PNG)");
    }
}
