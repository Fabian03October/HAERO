package com.example.backend.farmacia.repository;

import com.example.backend.farmacia.entity.BajaFarmacia;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public interface BajaFarmaciaRepository extends JpaRepository<BajaFarmacia, Long> {

    List<BajaFarmacia> findAllByOrderByFechaDesc();

    List<BajaFarmacia> findByFechaBetweenOrderByFechaAsc(LocalDateTime desde, LocalDateTime hasta);

    /** Bajas automáticas por caducidad del lote que nunca han ido en un acta a Almacén. */
    @Query(value = "SELECT b.* FROM farmacia_baja b WHERE b.farmacia_lote_id = ?1 AND b.motivo = 'CADUCIDAD' "
            + "AND NOT EXISTS (SELECT 1 FROM farmacia_acta_caducos_partida p WHERE p.baja_id = b.id) ORDER BY b.id", nativeQuery = true)
    List<BajaFarmacia> caducadasSinActa(Long loteId);

    /** Las mismas, de todos los lotes que caducaron entre ese día y hoy. */
    @Query(value = "SELECT b.* FROM farmacia_baja b JOIN farmacia_lote l ON l.id = b.farmacia_lote_id WHERE b.motivo = 'CADUCIDAD' "
            + "AND l.caducidad >= ?1 AND l.caducidad < ?2 "
            + "AND NOT EXISTS (SELECT 1 FROM farmacia_acta_caducos_partida p WHERE p.baja_id = b.id) ORDER BY l.caducidad, b.id", nativeQuery = true)
    List<BajaFarmacia> caducadasSinActaVigentesEl(LocalDate dia, LocalDate hoy);

    @Modifying
    @Query(value = "INSERT INTO farmacia_correccion_lote (farmacia_lote_id, lote_antes, lote_despues, caducidad_antes, caducidad_despues, "
            + "piezas_antes, piezas_despues, motivo, usuario_id, fecha) VALUES (?1, ?2, ?2, ?3, ?3, ?4, ?5, ?6, ?7, ?8)", nativeQuery = true)
    void anotarRecuperado(Long loteId, String lote, LocalDate caducidad, int antes, int despues, String motivo, Long usuarioId, LocalDateTime fecha);
}
