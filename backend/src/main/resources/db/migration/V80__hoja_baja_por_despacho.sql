-- Hospitalización: una hoja de baja (y su folio) por despacho, no por paciente y día. Antes, lo que se surtía después
-- (urgencia, tarde) se sumaba a la hoja de la mañana y salía con el mismo folio: Intelisis lo rechazaba como consumo idéntico.
-- Todo va en un solo lote (sin GO): lo que usa la columna nueva va con EXEC.
ALTER TABLE farmacia_hoja_baja ADD cierre DATETIME2 NULL;
ALTER TABLE farmacia_hoja_baja DROP CONSTRAINT UX_farmacia_hoja_baja_receta;

-- 1) La hoja que ya existe se queda con su primer despacho (y su folio, que ya se capturó en Intelisis). Las de antes de
--    que existiera el cierre (entregas con baja y sin cierre) se quedan como estaban: toda la receta.
EXEC('
UPDATE h SET cierre = x.primero
FROM farmacia_hoja_baja h JOIN farmacia_receta r ON r.id = h.receta_id
CROSS APPLY (SELECT MIN(e.cierre_carrito) AS primero FROM farmacia_entrega e WHERE e.receta_id = h.receta_id) x
WHERE r.folio LIKE ''HOSP-%'' AND x.primero IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM farmacia_entrega e WHERE e.receta_id = h.receta_id AND e.cierre_carrito IS NULL AND e.baja_volumen_folio IS NOT NULL);
');

-- 2) Cada despacho posterior del mismo paciente y día: su propia hoja, a nombre de quien lo surtió y en su turno.
EXEC('
INSERT INTO farmacia_hoja_baja (receta_id, dia, central, espacio, fecha, usuario_id, cierre, folio_anio, folio_turno)
SELECT h.receta_id, h.dia, h.central, h.espacio, d.cierre, d.usuario_id, d.cierre, YEAR(h.dia),
       COALESCE(NULLIF(LEFT(u.turno, 1), ''''), CASE WHEN DATEPART(HOUR, d.cierre) < 14 THEN ''M'' ELSE ''V'' END)
FROM farmacia_hoja_baja h
CROSS APPLY (SELECT e.cierre_carrito AS cierre, MAX(e.usuario_id) AS usuario_id FROM farmacia_entrega e
             WHERE e.receta_id = h.receta_id AND e.cierre_carrito > h.cierre GROUP BY e.cierre_carrito) d
JOIN usuario u ON u.id = d.usuario_id
WHERE h.cierre IS NOT NULL;
');

-- 3) Lo que se devolvió completo es un cancelado: sin folio.
EXEC('
UPDATE h SET folio_turno = NULL, folio_anio = NULL
FROM farmacia_hoja_baja h
WHERE h.folio_anual IS NULL AND h.folio_turno IS NOT NULL AND h.cierre IS NOT NULL
  AND COALESCE((SELECT SUM(p.piezas - p.piezas_devueltas) FROM farmacia_entrega e JOIN farmacia_entrega_partida p ON p.entrega_id = e.id
                WHERE e.receta_id = h.receta_id AND e.cierre_carrito = h.cierre), 0) <= 0;
');

-- 4) Folio nuevo para cada hoja nueva: sigue después del último de su serie (los ya capturados no se mueven).
EXEC('
INSERT INTO farmacia_folio (area, anio, turno, ultimo)
SELECT DISTINCT ''HOSPITALIZACION'', h.folio_anio, h.folio_turno, 0 FROM farmacia_hoja_baja h
WHERE h.folio_anual IS NULL AND h.folio_turno IS NOT NULL AND h.cierre IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM farmacia_folio f WHERE f.area = ''HOSPITALIZACION'' AND f.anio = h.folio_anio AND f.turno = h.folio_turno);
WITH n AS (SELECT h.folio, ROW_NUMBER() OVER (PARTITION BY h.folio_anio, h.folio_turno ORDER BY h.cierre, h.folio) AS k, h.folio_anio, h.folio_turno
           FROM farmacia_hoja_baja h WHERE h.folio_anual IS NULL AND h.folio_turno IS NOT NULL AND h.cierre IS NOT NULL)
UPDATE h SET folio_anual = f.ultimo + n.k
FROM farmacia_hoja_baja h JOIN n ON n.folio = h.folio
JOIN farmacia_folio f ON f.area = ''HOSPITALIZACION'' AND f.anio = n.folio_anio AND f.turno = n.folio_turno;
UPDATE f SET ultimo = m.maximo
FROM farmacia_folio f
JOIN (SELECT h.folio_anio, h.folio_turno, MAX(h.folio_anual) AS maximo FROM farmacia_hoja_baja h JOIN farmacia_receta r ON r.id = h.receta_id
      WHERE r.folio LIKE ''HOSP-%'' AND h.folio_anual IS NOT NULL GROUP BY h.folio_anio, h.folio_turno) m
  ON f.area = ''HOSPITALIZACION'' AND f.anio = m.folio_anio AND f.turno = m.folio_turno
WHERE m.maximo > f.ultimo;
');

-- Una hoja por despacho; las de toda la receta (sin cierre), una por receta como antes.
EXEC('CREATE UNIQUE INDEX UX_hoja_baja_receta_cierre ON farmacia_hoja_baja (receta_id, cierre) WHERE cierre IS NOT NULL');
EXEC('CREATE UNIQUE INDEX UX_hoja_baja_receta_sin_cierre ON farmacia_hoja_baja (receta_id) WHERE cierre IS NULL');
