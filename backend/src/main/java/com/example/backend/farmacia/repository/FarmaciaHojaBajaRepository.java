package com.example.backend.farmacia.repository;

import com.example.backend.farmacia.entity.FarmaciaHojaBaja;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FarmaciaHojaBajaRepository extends JpaRepository<FarmaciaHojaBaja, Integer> {

    /** Hospitalización: la hoja de un despacho (cierre de carrito). */
    java.util.Optional<FarmaciaHojaBaja> findByRecetaIdAndCierre(Long recetaId, java.time.LocalDateTime cierre);

    boolean existsByRecetaIdAndCierre(Long recetaId, java.time.LocalDateTime cierre);

    /** La hoja de toda la receta (Quimio, Quirófano y las de antes del cierre). */
    java.util.Optional<FarmaciaHojaBaja> findByRecetaIdAndCierreIsNull(Long recetaId);
}
