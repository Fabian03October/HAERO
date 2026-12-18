package com.example.backend.farmacia.repository;

import com.example.backend.farmacia.entity.ClaveQuitada;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ClaveQuitadaRepository extends JpaRepository<ClaveQuitada, Long> {

    List<ClaveQuitada> findByRecetaId(Long recetaId);
}
