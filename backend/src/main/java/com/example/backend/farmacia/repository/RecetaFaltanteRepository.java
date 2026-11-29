package com.example.backend.farmacia.repository;

import com.example.backend.farmacia.entity.RecetaFaltante;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface RecetaFaltanteRepository extends JpaRepository<RecetaFaltante, Long> {

    @EntityGraph(attributePaths = {"claveReceta", "claveReceta.medicamento", "usuario"})
    List<RecetaFaltante> findByClaveRecetaRecetaIdOrderByFechaAsc(Long recetaId);
}
