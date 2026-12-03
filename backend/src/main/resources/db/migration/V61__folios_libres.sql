-- Folios de surtidos cancelados (todo devuelto): quedan libres y el siguiente surtido del área toma el más bajo.
CREATE TABLE farmacia_folio_libre (
    area VARCHAR(20) NOT NULL,
    anio INT NOT NULL,
    folio INT NOT NULL,
    liberado_en DATETIME2 NOT NULL CONSTRAINT DF_farmacia_folio_libre DEFAULT SYSDATETIME(),
    CONSTRAINT PK_farmacia_folio_libre PRIMARY KEY (area, anio, folio)
);
GO
-- Los que ya estaban cancelados al instalar esta versión (Ventanilla/Quimio por entrega; Hospitalización por hoja).
INSERT INTO farmacia_folio_libre (area, anio, folio)
SELECT CASE WHEN r.folio LIKE 'QUIM-%' THEN 'QUIMIOTERAPIA' ELSE 'VENTANILLA' END, e.folio_anio, e.folio_anual
FROM farmacia_entrega e JOIN farmacia_receta r ON r.id = e.receta_id
WHERE e.folio_anual IS NOT NULL
  AND (SELECT SUM(p.piezas - p.piezas_devueltas) FROM farmacia_entrega_partida p WHERE p.entrega_id = e.id) = 0;
UPDATE e SET folio_anual = NULL, folio_anio = NULL FROM farmacia_entrega e
WHERE e.folio_anual IS NOT NULL
  AND (SELECT SUM(p.piezas - p.piezas_devueltas) FROM farmacia_entrega_partida p WHERE p.entrega_id = e.id) = 0;

INSERT INTO farmacia_folio_libre (area, anio, folio)
SELECT 'HOSPITALIZACION', h.folio_anio, h.folio_anual FROM farmacia_hoja_baja h
WHERE h.folio_anual IS NOT NULL
  AND (SELECT SUM(p.piezas - p.piezas_devueltas) FROM farmacia_entrega e JOIN farmacia_entrega_partida p ON p.entrega_id = e.id
       WHERE e.receta_id = h.receta_id) = 0;
UPDATE h SET folio_anual = NULL, folio_anio = NULL FROM farmacia_hoja_baja h
WHERE h.folio_anual IS NOT NULL
  AND (SELECT SUM(p.piezas - p.piezas_devueltas) FROM farmacia_entrega e JOIN farmacia_entrega_partida p ON p.entrega_id = e.id
       WHERE e.receta_id = h.receta_id) = 0;
