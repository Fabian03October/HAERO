package com.example.backend.farmacia.repository;

import com.example.backend.farmacia.entity.Entrega;
import com.example.backend.farmacia.entity.Receta;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDateTime;
import java.util.List;

public interface EntregaRepository extends JpaRepository<Entrega, Long> {

    List<Entrega> findByRecetaIdOrderByFechaAsc(Long recetaId);

    /**
     * Por el folio consecutivo del año: el de la entrega (Ventanilla, Quimio) o el de la hoja de Hospitalización, solo con
     * lo de ese despacho (como ServicioHojasCarrito.ENTREGA_DE_HOJA).
     */
    @org.springframework.data.jpa.repository.Query("""
            SELECT e FROM Entrega e WHERE (e.folioAnio = :anio AND e.folioAnual = :folio AND (:turno IS NULL OR e.folioTurno = :turno))
               OR EXISTS (SELECT 1 FROM FarmaciaHojaBaja h WHERE h.receta = e.receta AND h.folioAnio = :anio AND h.folioAnual = :folio
                          AND (:turno IS NULL OR h.folioTurno = :turno)
                          AND (h.cierre = e.cierreCarrito OR (h.cierre IS NULL AND NOT EXISTS
                               (SELECT 1 FROM FarmaciaHojaBaja hd WHERE hd.receta = e.receta AND hd.cierre = e.cierreCarrito))))
            """)
    List<Entrega> conFolioAnual(int anio, int folio, String turno);

    @org.springframework.data.jpa.repository.Query(value = "SELECT folio_anual FROM farmacia_entrega WHERE id = :id", nativeQuery = true)
    Integer folioAnualDe(Long id);

    /**
     * La entrega bloqueada hasta que termine la transacción: dos devoluciones de la misma entrega se
     * registran una después de la otra y la segunda ve lo que ya se devolvió.
     */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT e FROM Entrega e WHERE e.id = :id")
    java.util.Optional<Entrega> bloquear(Long id);

    List<Entrega> findByFechaBetweenOrderByFechaAsc(LocalDateTime desde, LocalDateTime hasta);

    /** Entregas cuyas recetas empiezan con ese folio (ej. "QX-V12-": lo utilizado de un vale de quirófano). */
    List<Entrega> findByRecetaFolioStartingWithOrderByFechaAsc(String prefijo);

    List<Entrega> findTop20ByRecetaPacienteExpedienteOrderByFechaDesc(String expediente);

    List<Entrega> findTop20ByRecetaPacienteCurpIgnoreCaseOrderByFechaDesc(String curp);

    /** Entregas cuyo paciente trae esa palabra, sin distinguir mayúsculas ni acentos. */
    @org.springframework.data.jpa.repository.Query(value = "SELECT TOP 20 e.* FROM farmacia_entrega e JOIN farmacia_receta r ON r.id = e.receta_id "
            + "WHERE r.paciente_nombre COLLATE Latin1_General_CI_AI LIKE CONCAT('%', :a, '%') "
            + "AND r.paciente_nombre COLLATE Latin1_General_CI_AI LIKE CONCAT('%', :b, '%') ORDER BY e.fecha DESC", nativeQuery = true)
    List<Entrega> conPalabrasEnElNombre(@org.springframework.data.repository.query.Param("a") String a,
                                        @org.springframework.data.repository.query.Param("b") String b);

    // ---------- Baja por volumen de un área (Quimioterapia, Quirófano) ----------

    /** Pacientes (recetas) y entregas de un área que aún no están en una baja por volumen, hasta el día indicado. */
    interface Pendientes {
        long getPacientes();
        long getEntregas();
    }

    @Query("""
            SELECT COUNT(DISTINCT e.receta.id) AS pacientes, COUNT(e) AS entregas FROM Entrega e
            WHERE e.receta.folio LIKE :prefijo AND e.fecha < :antesDe AND e.bajaVolumenFolio IS NULL
            """)
    Pendientes pendientesDeBaja(String prefijo, LocalDateTime antesDe);

    /** Recetas del área con entregas sin baja que todavía no tienen hoja de baja. */
    @Query("""
            SELECT DISTINCT e.receta FROM Entrega e
            WHERE e.receta.folio LIKE :prefijo AND e.fecha < :antesDe AND e.bajaVolumenFolio IS NULL
              AND NOT EXISTS (SELECT 1 FROM FarmaciaHojaBaja h WHERE h.receta = e.receta)
            """)
    List<Receta> recetasSinHoja(String prefijo, LocalDateTime antesDe);

    @Query("""
            SELECT COUNT(e) FROM Entrega e WHERE e.bajaVolumenFolio IS NULL
              AND EXISTS (SELECT 1 FROM FarmaciaHojaBaja h WHERE h.receta = e.receta AND h.central = :central)
            """)
    long sinBajaConHoja(String central);

    /** Pasa a la baja por volumen todas las entregas sin baja cuyas recetas ya tienen hoja de esa área. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE Entrega e SET e.bajaVolumenFolio = :folio WHERE e.bajaVolumenFolio IS NULL
              AND EXISTS (SELECT 1 FROM FarmaciaHojaBaja h WHERE h.receta = e.receta AND h.central = :central)
            """)
    int asignarBajaVolumen(Integer folio, String central);

    // ---------- Baja por volumen del carrito de Hospitalización (hojas del día y del área) ----------

    @Query("""
            SELECT COUNT(e) FROM Entrega e WHERE e.bajaVolumenFolio IS NULL
              AND (EXISTS (SELECT 1 FROM FarmaciaHojaBaja h WHERE h.receta = e.receta AND h.dia = :dia AND h.central = :central)
                   OR e.receta.id IN :recetas)
            """)
    long sinBajaConHojaDelDia(java.time.LocalDate dia, String central, java.util.Collection<Long> recetas);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE Entrega e SET e.bajaVolumenFolio = :folio, e.cierreCarrito = :cierre WHERE e.bajaVolumenFolio IS NULL
              AND (EXISTS (SELECT 1 FROM FarmaciaHojaBaja h WHERE h.receta = e.receta AND h.dia = :dia AND h.central = :central)
                   OR e.receta.id IN :recetas)
            """)
    int asignarBajaVolumenDelDia(Integer folio, java.time.LocalDate dia, String central, java.time.LocalDateTime cierre,
                                 java.util.Collection<Long> recetas);
}
