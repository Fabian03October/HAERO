-- Hojas de baja de Hospitalización hechas antes del 11/dic: las firmaba quien creó la hoja en la mañana, no quien finalizó.
-- Se corrigen solo las que se pueden saber con certeza: su último cierre es el último del día de su área
-- (farmacia_baja_volumen guarda quién finalizó y a qué hora). Las de un cierre anterior del mismo día se quedan como estaban.
UPDATE h SET usuario_id = b.usuario_id
FROM farmacia_hoja_baja h
CROSS APPLY (SELECT TOP 1 e.baja_volumen_folio, e.cierre_carrito FROM farmacia_entrega e
             WHERE e.receta_id = h.receta_id AND e.cierre_carrito IS NOT NULL AND e.baja_volumen_folio IS NOT NULL
             ORDER BY e.cierre_carrito DESC) ultimo
JOIN farmacia_baja_volumen b ON b.folio = ultimo.baja_volumen_folio
WHERE ABS(DATEDIFF(SECOND, b.fecha, ultimo.cierre_carrito)) <= 1
  AND h.usuario_id <> b.usuario_id;
