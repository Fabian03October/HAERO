-- Porcentaje de surtimiento por mes (solo lectura, Intelisis)
--   claves solicitadas = renglones de recetas FIRMADAS (vsa_Receta + vsa_RecetaD)
--   claves surtidas    = de esas, las que tienen baja "Consumo Farmacia" del mismo paciente y clave
--                        dentro de los @DiasParaSurtir días siguientes a la receta
--   % surtimiento      = surtidas / solicitadas * 100
-- OJO: la baja no trae expediente; se liga por el NOMBRE del paciente escrito en Inv.Referencia.
-- Si el nombre se escribió distinto, esa clave cuenta como "no surtida".
SET NOCOUNT ON;

DECLARE @Desde date = '2026-11-01';   -- primer día del periodo
DECLARE @Hasta date = '2026-12-01';   -- día siguiente al último del periodo
DECLARE @DiasParaSurtir int = 7;

WITH solicitada AS (
    SELECT DISTINCT r.ID_Receta, r.Fecha, LTRIM(RTRIM(c.Nombre)) AS paciente, LTRIM(RTRIM(d.Articulo)) AS clave
    FROM vsa_Receta r WITH (NOLOCK)
    JOIN vsa_RecetaD d WITH (NOLOCK) ON d.ID_Receta = r.ID_Receta
    JOIN Cte c WITH (NOLOCK) ON c.Cliente = r.ExpKey
    WHERE r.Estatus = 'FIRMADO' AND r.Fecha >= @Desde AND r.Fecha < @Hasta AND d.Cantidad > 0
),
marcada AS (
    SELECT s.*,
           CASE WHEN EXISTS (
               SELECT 1
               FROM Inv i WITH (NOLOCK)
               JOIN SerieLoteMov m WITH (NOLOCK) ON m.Modulo = 'INV' AND m.ID = i.ID
               WHERE i.Mov = 'Consumo Farmacia' AND i.Estatus = 'CONCLUIDO'
                 AND LTRIM(RTRIM(i.Referencia)) = s.paciente
                 AND i.FechaEmision >= s.Fecha AND i.FechaEmision < DATEADD(day, @DiasParaSurtir, s.Fecha)
                 AND (m.Articulo = s.clave OR m.Articulo LIKE s.clave + '-%')
           ) THEN 1 ELSE 0 END AS surtida
    FROM solicitada s
)
SELECT FORMAT(Fecha, 'yyyy-MM') AS mes,
       COUNT(*)                 AS claves_solicitadas,
       SUM(surtida)             AS claves_surtidas,
       COUNT(*) - SUM(surtida)  AS claves_no_surtidas,
       CAST(100.0 * SUM(surtida) / COUNT(*) AS decimal(5,1)) AS porcentaje_surtimiento
FROM marcada
GROUP BY FORMAT(Fecha, 'yyyy-MM')
ORDER BY mes;
