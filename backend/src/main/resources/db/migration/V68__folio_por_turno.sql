-- Folios internos: una serie por área Y por turno (00001-M, 00001-V, 00001-D), que sigue de un día al otro
-- y se reinicia cada 1 de enero. Se vuelve a numerar todo desde el lunes 30/11/2026 (inicio de las bajas en SICOMED).

-- Turnos dados por el usuario (04/12/2026): los químicos son de la mañana; TARDE1-4, de la tarde; diurno aún sin usuarios.
UPDATE usuario SET turno = 'MATUTINO' WHERE nombre_usuario IN ('Frida', 'Marko', 'Marisol', 'Isabel', 'Jorge', 'Blanca') AND turno IS NULL;
UPDATE usuario SET turno = 'VESPERTINO' WHERE nombre_usuario IN ('TARDE1', 'TARDE2', 'TARDE3', 'TARDE4') AND turno IS NULL;

ALTER TABLE farmacia_entrega ADD folio_turno CHAR(1) NULL;
ALTER TABLE farmacia_hoja_baja ADD folio_turno CHAR(1) NULL;

DROP TABLE farmacia_folio;
CREATE TABLE farmacia_folio (
    area VARCHAR(20) NOT NULL,
    anio INT NOT NULL,
    turno CHAR(1) NOT NULL,
    ultimo INT NOT NULL,
    CONSTRAINT PK_farmacia_folio PRIMARY KEY (area, anio, turno)
);
DROP TABLE farmacia_folio_libre;
CREATE TABLE farmacia_folio_libre (
    area VARCHAR(20) NOT NULL,
    anio INT NOT NULL,
    turno CHAR(1) NOT NULL,
    folio INT NOT NULL,
    liberado_en DATETIME2 NOT NULL CONSTRAINT DF_farmacia_folio_libre DEFAULT SYSDATETIME(),
    CONSTRAINT PK_farmacia_folio_libre PRIMARY KEY (area, anio, turno, folio)
);
GO

UPDATE farmacia_entrega SET folio_anual = NULL, folio_anio = NULL WHERE folio_anual IS NOT NULL;
UPDATE farmacia_hoja_baja SET folio_anual = NULL, folio_anio = NULL WHERE folio_anual IS NOT NULL;

-- Ventanilla y Quimioterapia: un folio por entrega que no se canceló (todo devuelto), en orden de fecha.
-- El turno es el del usuario que surtió; sin turno, por la hora (antes de las 14:00 mañana, después tarde).
WITH e AS (
    SELECT e.id, YEAR(e.fecha) AS anio,
           CASE WHEN r.folio LIKE 'QUIM-%' THEN 'QUIMIOTERAPIA' ELSE 'VENTANILLA' END AS area,
           COALESCE(LEFT(u.turno, 1), CASE WHEN DATEPART(HOUR, e.fecha) < 14 THEN 'M' ELSE 'V' END) AS turno,
           e.fecha
    FROM farmacia_entrega e JOIN farmacia_receta r ON r.id = e.receta_id JOIN usuario u ON u.id = e.usuario_id
    WHERE e.fecha >= '2026-11-30' AND r.folio NOT LIKE 'HOSP-%' AND r.folio NOT LIKE 'QX-%'
      AND (SELECT SUM(p.piezas - p.piezas_devueltas) FROM farmacia_entrega_partida p WHERE p.entrega_id = e.id) > 0
), n AS (
    SELECT id, anio, turno, ROW_NUMBER() OVER (PARTITION BY area, anio, turno ORDER BY fecha, id) AS folio FROM e
)
UPDATE x SET folio_anual = n.folio, folio_anio = n.anio, folio_turno = n.turno
FROM farmacia_entrega x JOIN n ON n.id = x.id;

-- Hospitalización: una por hoja de paciente y día que no se canceló; el turno, el de quien terminó el carrito.
WITH h AS (
    SELECT h.folio AS id, YEAR(h.dia) AS anio, h.fecha,
           COALESCE(LEFT(u.turno, 1), CASE WHEN DATEPART(HOUR, h.fecha) < 14 THEN 'M' ELSE 'V' END) AS turno
    FROM farmacia_hoja_baja h JOIN farmacia_receta r ON r.id = h.receta_id JOIN usuario u ON u.id = h.usuario_id
    WHERE h.dia >= '2026-11-30' AND r.folio LIKE 'HOSP-%'
      AND (SELECT SUM(p.piezas - p.piezas_devueltas) FROM farmacia_entrega e JOIN farmacia_entrega_partida p ON p.entrega_id = e.id
           WHERE e.receta_id = h.receta_id) > 0
), n AS (
    SELECT id, anio, turno, ROW_NUMBER() OVER (PARTITION BY anio, turno ORDER BY fecha, id) AS folio FROM h
)
UPDATE x SET folio_anual = n.folio, folio_anio = n.anio, folio_turno = n.turno
FROM farmacia_hoja_baja x JOIN n ON n.id = x.folio;

INSERT INTO farmacia_folio (area, anio, turno, ultimo)
SELECT CASE WHEN r.folio LIKE 'QUIM-%' THEN 'QUIMIOTERAPIA' ELSE 'VENTANILLA' END, e.folio_anio, e.folio_turno, MAX(e.folio_anual)
FROM farmacia_entrega e JOIN farmacia_receta r ON r.id = e.receta_id
WHERE e.folio_anual IS NOT NULL
GROUP BY CASE WHEN r.folio LIKE 'QUIM-%' THEN 'QUIMIOTERAPIA' ELSE 'VENTANILLA' END, e.folio_anio, e.folio_turno
UNION ALL
SELECT 'HOSPITALIZACION', folio_anio, folio_turno, MAX(folio_anual) FROM farmacia_hoja_baja
WHERE folio_anual IS NOT NULL GROUP BY folio_anio, folio_turno;
