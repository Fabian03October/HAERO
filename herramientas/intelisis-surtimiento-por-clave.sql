-- Porcentaje de surtimiento POR CLAVE, con el nombre del medicamento (solo lectura, Intelisis, base HRAEO_2015)
--   solicitadas = renglones de recetas FIRMADAS del periodo con esa clave
--   surtidas    = de esos, los que tienen baja "Consumo Farmacia" del mismo paciente y clave
--                 dentro de los @DiasParaSurtir días siguientes a la receta
-- OJO: la baja no trae expediente; se liga por el NOMBRE del paciente escrito en Inv.Referencia.
SET NOCOUNT ON;

DECLARE @Desde date = '2026-11-01';   -- primer día del periodo
DECLARE @Hasta date = '2026-12-01';   -- día siguiente al último del periodo
DECLARE @DiasParaSurtir int = 7;

IF OBJECT_ID('tempdb..#sol') IS NOT NULL DROP TABLE #sol;
IF OBJECT_ID('tempdb..#baja') IS NOT NULL DROP TABLE #baja;

-- Renglones solicitados (clave sin la variante "-1", "-2"...)
SELECT r.ID_Receta, d.ID_RecetaD, r.Fecha, LTRIM(RTRIM(c.Nombre)) AS paciente,
       CASE WHEN CHARINDEX('-', LTRIM(RTRIM(d.Articulo))) > 0
            THEN LEFT(LTRIM(RTRIM(d.Articulo)), CHARINDEX('-', LTRIM(RTRIM(d.Articulo))) - 1)
            ELSE LTRIM(RTRIM(d.Articulo)) END AS clave,
       LTRIM(RTRIM(d.Farmaco)) AS farmaco
INTO #sol
FROM vsa_Receta r WITH (NOLOCK)
JOIN vsa_RecetaD d WITH (NOLOCK) ON d.ID_Receta = r.ID_Receta
JOIN Cte c WITH (NOLOCK) ON c.Cliente = r.ExpKey
WHERE r.Estatus = 'FIRMADO' AND r.Fecha >= @Desde AND r.Fecha < @Hasta AND d.Cantidad > 0;

-- Bajas de Consumo Farmacia del periodo (más los días de margen)
SELECT DISTINCT LTRIM(RTRIM(i.Referencia)) AS paciente, i.FechaEmision AS fecha,
       CASE WHEN CHARINDEX('-', LTRIM(RTRIM(m.Articulo))) > 0
            THEN LEFT(LTRIM(RTRIM(m.Articulo)), CHARINDEX('-', LTRIM(RTRIM(m.Articulo))) - 1)
            ELSE LTRIM(RTRIM(m.Articulo)) END AS clave
INTO #baja
FROM Inv i WITH (NOLOCK)
JOIN SerieLoteMov m WITH (NOLOCK) ON m.Modulo = 'INV' AND m.ID = i.ID
WHERE i.Mov = 'Consumo Farmacia' AND i.Estatus = 'CONCLUIDO'
  AND i.FechaEmision >= @Desde AND i.FechaEmision < DATEADD(day, @DiasParaSurtir, @Hasta);

CREATE INDEX IX_baja ON #baja (paciente, clave, fecha);

WITH marcada AS (
    SELECT s.clave, s.farmaco,
           CASE WHEN EXISTS (SELECT 1 FROM #baja b
                             WHERE b.paciente = s.paciente AND b.clave = s.clave
                               AND b.fecha >= CAST(s.Fecha AS date)
                               AND b.fecha < DATEADD(day, @DiasParaSurtir, s.Fecha))
                THEN 1 ELSE 0 END AS surtida
    FROM #sol s
)
SELECT m.clave,
       COALESCE(MAX(a.Descripcion1), MAX(m.farmaco)) AS medicamento,
       COUNT(*)                AS solicitadas,
       SUM(m.surtida)          AS surtidas,
       COUNT(*) - SUM(m.surtida) AS no_surtidas,
       CAST(100.0 * SUM(m.surtida) / COUNT(*) AS decimal(5,1)) AS porcentaje_surtimiento
FROM marcada m
LEFT JOIN Art a WITH (NOLOCK) ON a.Articulo = m.clave
GROUP BY m.clave
ORDER BY solicitadas DESC;
