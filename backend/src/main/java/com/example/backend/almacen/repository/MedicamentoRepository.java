package com.example.backend.almacen.repository;

import com.example.backend.almacen.entity.Medicamento;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface MedicamentoRepository extends JpaRepository<Medicamento, String> {

    @Query(value = "SELECT DISTINCT medicamento_clave FROM farmacia_lote WHERE piezas > 0 AND caducidad >= CAST(GETDATE() AS DATE)", nativeQuery = true)
    List<String> clavesConExistenciaFarmacia();
}
