-- Porcentaje de surtimiento de URGENCIAS (Atención Médica Continua, AMC) — solo lectura, Intelisis, base HRAEO_2015
--   solicitada = cada clave indicada (vsa_IndMedicaMedicamento) a un paciente durante su estancia en AMC
--                (una por paciente y clave, aunque se indique varios días). Sin externos.
--   surtida    = hubo baja "Consumo Farmacia" de esa clave a ese paciente desde que se indicó
--                hasta el día siguiente de que salió de AMC.
-- OJO: la baja no trae expediente; se liga por el NOMBRE del paciente (Inv.Referencia = Cte.Nombre,
-- sin importar acentos ni mayúsculas). Si el nombre se escribió distinto, cuenta como "no surtida".
SET NOCOUNT ON;

-- Fechas como AAAAMMDD: Intelisis está en español y lee '2026-11-01' como 11 de enero en un datetime.
DECLARE @Desde date = '20261101';   -- primer día del periodo
DECLARE @Hasta date = '20261201';   -- día siguiente al último del periodo
DECLARE @Servicio varchar(60) = 'ATENCION MEDICA CONTINUA';

IF OBJECT_ID('tempdb..#estancia') IS NOT NULL DROP TABLE #estancia;
IF OBJECT_ID('tempdb..#sol') IS NOT NULL DROP TABLE #sol;
IF OBJECT_ID('tempdb..#baja') IS NOT NULL DROP TABLE #baja;

-- Estancias en urgencias que tocan el periodo
SELECT a.ID_IngArea, a.ID_IngHosp, a.FechaIngreso,
       COALESCE(a.FechaEgreso, i.EgresoFecha, GETDATE()) AS FechaSalida,
       LTRIM(RTRIM(c.Nombre)) AS paciente
INTO #estancia
FROM vsa_IngArea a WITH (NOLOCK)
JOIN vsa_Ingreso i WITH (NOLOCK) ON i.ID = a.ID_IngHosp
JOIN Cte c WITH (NOLOCK) ON c.Cliente = i.ExpKey
WHERE a.Servicio = @Servicio AND i.FechaCancelado IS NULL
  AND a.FechaIngreso < @Hasta
  AND COALESCE(a.FechaEgreso, i.EgresoFecha, GETDATE()) >= @Desde;

-- Claves indicadas durante la estancia en urgencias (una por estancia y clave)
SELECT e.ID_IngArea, e.paciente, e.FechaSalida,
       CASE WHEN CHARINDEX('-', LTRIM(RTRIM(d.Articulo))) > 0
            THEN LEFT(LTRIM(RTRIM(d.Articulo)), CHARINDEX('-', LTRIM(RTRIM(d.Articulo))) - 1)
            ELSE LTRIM(RTRIM(d.Articulo)) END AS clave,
       MIN(d.Fecha) AS indicada,
       MAX(LTRIM(RTRIM(d.Medicamento))) AS medicamento
INTO #sol
FROM #estancia e
JOIN vsa_IndMedica m WITH (NOLOCK) ON m.ID_IngHosp = e.ID_IngHosp
JOIN vsa_IndMedicaMedicamento d WITH (NOLOCK) ON d.ID_IndMedica = m.ID_IndMedica
WHERE d.Fecha >= e.FechaIngreso AND d.Fecha < e.FechaSalida
  AND d.Fecha >= @Desde AND d.Fecha < @Hasta
  AND COALESCE(d.Externo, 0) = 0
  AND NULLIF(LTRIM(RTRIM(d.Articulo)), '') IS NOT NULL
GROUP BY e.ID_IngArea, e.paciente, e.FechaSalida,
         CASE WHEN CHARINDEX('-', LTRIM(RTRIM(d.Articulo))) > 0
              THEN LEFT(LTRIM(RTRIM(d.Articulo)), CHARINDEX('-', LTRIM(RTRIM(d.Articulo))) - 1)
              ELSE LTRIM(RTRIM(d.Articulo)) END;

-- Bajas de Consumo Farmacia del periodo (con un día de margen)
SELECT DISTINCT LTRIM(RTRIM(i.Referencia)) COLLATE Latin1_General_CI_AI AS paciente, i.FechaEmision AS fecha,
       CASE WHEN CHARINDEX('-', LTRIM(RTRIM(m.Articulo))) > 0
            THEN LEFT(LTRIM(RTRIM(m.Articulo)), CHARINDEX('-', LTRIM(RTRIM(m.Articulo))) - 1)
            ELSE LTRIM(RTRIM(m.Articulo)) END AS clave
INTO #baja
FROM Inv i WITH (NOLOCK)
JOIN SerieLoteMov m WITH (NOLOCK) ON m.Modulo = 'INV' AND m.ID = i.ID
WHERE i.Mov = 'Consumo Farmacia' AND i.Estatus = 'CONCLUIDO'
  AND i.FechaEmision >= DATEADD(day, -1, @Desde) AND i.FechaEmision < DATEADD(day, 2, @Hasta);

CREATE INDEX IX_baja ON #baja (paciente, clave, fecha);

-- Surtida al paciente (baja a su nombre) o al stock del área (las soluciones de urgencias se dan a "STOCK AMC")
IF OBJECT_ID('tempdb..#res') IS NOT NULL DROP TABLE #res;
SELECT s.*,
       CASE WHEN EXISTS (SELECT 1 FROM #baja b
                         WHERE b.paciente = s.paciente COLLATE Latin1_General_CI_AI AND b.clave = s.clave
                           AND b.fecha >= CAST(s.indicada AS date)
                           AND b.fecha < DATEADD(day, 2, CAST(s.FechaSalida AS date)))
            THEN 1 ELSE 0 END AS al_paciente,
       CASE WHEN EXISTS (SELECT 1 FROM #baja b
                         WHERE b.paciente LIKE 'STOCK%AMC%' AND b.clave = s.clave
                           AND b.fecha >= DATEADD(day, -1, CAST(s.indicada AS date))
                           AND b.fecha < DATEADD(day, 2, CAST(s.FechaSalida AS date)))
            THEN 1 ELSE 0 END AS al_stock
INTO #res
FROM #sol s;
ALTER TABLE #res ADD surtida int;
UPDATE #res SET surtida = CASE WHEN al_paciente = 1 OR al_stock = 1 THEN 1 ELSE 0 END;

-- 1) Total del periodo
SELECT COUNT(DISTINCT ID_IngArea) AS estancias_con_indicaciones,
       COUNT(*)                   AS claves_solicitadas,
       SUM(surtida)               AS claves_surtidas,
       SUM(al_paciente)           AS surtidas_al_paciente,
       SUM(CASE WHEN al_paciente = 0 AND al_stock = 1 THEN 1 ELSE 0 END) AS surtidas_por_stock_amc,
       COUNT(*) - SUM(surtida)    AS claves_no_surtidas,
       CAST(100.0 * SUM(surtida) / NULLIF(COUNT(*), 0) AS decimal(5,1)) AS porcentaje_surtimiento
FROM #res;

-- 2) Por clave, con el nombre del medicamento
SELECT r.clave,
       COALESCE(MAX(a.Descripcion1), MAX(r.medicamento)) AS medicamento,
       COUNT(*)                AS solicitadas,
       SUM(r.surtida)          AS surtidas,
       SUM(r.al_paciente)      AS al_paciente,
       SUM(CASE WHEN r.al_paciente = 0 AND r.al_stock = 1 THEN 1 ELSE 0 END) AS por_stock_amc,
       COUNT(*) - SUM(r.surtida) AS no_surtidas,
       CAST(100.0 * SUM(r.surtida) / COUNT(*) AS decimal(5,1)) AS porcentaje_surtimiento,
       CASE WHEN SUM(r.surtida) = COUNT(*) THEN 'SURTIDA'
            WHEN SUM(r.surtida) = 0 THEN 'NO SURTIDA'
            ELSE 'SURTIDA EN PARTE' END AS estado
FROM #res r
LEFT JOIN Art a WITH (NOLOCK) ON a.Articulo = r.clave
GROUP BY r.clave
ORDER BY solicitadas DESC;
