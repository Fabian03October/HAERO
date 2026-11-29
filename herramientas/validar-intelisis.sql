/*
  SICOMED · Validación contra Intelisis (HRAEO_2015). SOLO LECTURA: no cambia nada.
  Correr en el servidor 172.16.5.190 (DBeaver o sqlcmd) cuando haya conexión a Intelisis.
  Cada bloque responde una duda que desde fuera no se pudo ver y dice qué ajustar en SICOMED según el resultado.
  No copiar nombres ni CURP de pacientes a otro lado: basta con los conteos y los nombres de columna.
*/
SET NOCOUNT ON;

/* 1. EXPEDIENTE (ClaveECE). SICOMED busca por ClaveECE y, si el paciente no tiene, por Cliente.
      - sin_claveece = 0 o muy pocos  -> quitar el respaldo por Cliente en NombrePaciente.FILTRO_EXPEDIENTE (evita el caso 73499).
      - cruces > 0                    -> números que son Cliente de un paciente y ClaveECE de otro: ese respaldo puede traer a dos. */
SELECT COUNT(*) AS pacientes,
       SUM(CASE WHEN NULLIF(LTRIM(RTRIM(ClaveECE)), '') IS NULL THEN 1 ELSE 0 END) AS sin_claveece
FROM Cte WITH (NOLOCK);

SELECT COUNT(*) AS cruces_cliente_vs_claveece
FROM Cte a WITH (NOLOCK)
JOIN Cte b WITH (NOLOCK) ON LTRIM(RTRIM(b.ClaveECE)) = LTRIM(RTRIM(a.Cliente)) AND b.Cliente <> a.Cliente
WHERE NULLIF(LTRIM(RTRIM(a.ClaveECE)), '') IS NULL;

/* 2. HOJA DE QUIMIO ("Solicitud de procedimiento"). SICOMED busca estos datos entre varios nombres de columna posibles
      (ServicioQuimioterapia.formatoImpresion). Anotar el nombre REAL de cada uno y agregarlo a su lista:
      procedimiento, fecha sugerida, sesiones, prioridad (ordinario/urgente), portátil. */
SELECT COLUMN_NAME, DATA_TYPE
FROM INFORMATION_SCHEMA.COLUMNS
WHERE TABLE_NAME = 'vsa_AuxTxSol'
ORDER BY ORDINAL_POSITION;

-- Valores que toman las columnas candidatas (para saber cómo se escribe "urgente" o "portátil").
SELECT TOP 20 * FROM vsa_AuxTxSol WITH (NOLOCK)
WHERE Servicio = 'ONCOLOGIA MEDICA' AND CancelFecha IS NULL
ORDER BY ID_AuxTxSol DESC;

/* 3. CÉDULA Y ESPECIALIDAD DEL MÉDICO (para la hoja de Quimio). SICOMED las busca en la tabla Usuario.
      Si no salen columnas aquí, decir en qué tabla están (por ejemplo, Agente o Personal). */
SELECT TABLE_NAME, COLUMN_NAME
FROM INFORMATION_SCHEMA.COLUMNS
WHERE (COLUMN_NAME LIKE '%Cedula%' OR COLUMN_NAME LIKE '%Especialidad%')
ORDER BY TABLE_NAME, COLUMN_NAME;

/* 4. HISTORIAL DE QUIMIO. Cuántas solicitudes de Oncología hay por año (lo que se verá en "Historial (años pasados)"). */
SELECT YEAR(COALESCE(FechaRequerida, Fecha)) AS anio, COUNT(*) AS solicitudes
FROM vsa_AuxTxSol WITH (NOLOCK)
WHERE Servicio = 'ONCOLOGIA MEDICA' AND CancelFecha IS NULL
GROUP BY YEAR(COALESCE(FechaRequerida, Fecha))
ORDER BY anio;

/* 5. FUENTE DE FINANCIAMIENTO (lógica de Ada). Que existan las tablas y datos que usa ServicioFinanciamientoIntelisis.
      Si alguna sale en 0 o no existe, avisar: esa parte de la trazabilidad saldrá vacía. */
SELECT 'Donacion FONSABI / Entrada UNOPS' AS dato, COUNT(*) AS registros
FROM Inv WITH (NOLOCK) WHERE Mov IN ('Donacion FONSABI', 'Entrada UNOPS') AND Estatus = 'CONCLUIDO'
UNION ALL
SELECT 'Conversion con referencia a donación', COUNT(*)
FROM Inv WITH (NOLOCK) WHERE Mov = 'Conversion' AND Estatus = 'CONCLUIDO'
  AND (LTRIM(Referencia) LIKE 'DONACION FONSABI %' OR LTRIM(Referencia) LIKE 'ENTRADA UNOPS %')
UNION ALL
SELECT 'Cambio de lote (CambioSerieLoteHistorico)', COUNT(*) FROM CambioSerieLoteHistorico WITH (NOLOCK)
UNION ALL
SELECT 'Características UNOPS (FormaExtraValor)', COUNT(*) FROM FormaExtraValor WITH (NOLOCK)
WHERE FormaTipo = 'UNOPS' AND Aplica = 'Movimiento'
UNION ALL
SELECT 'Anexos PDF de movimientos INV', COUNT(*) FROM AnexoMov WITH (NOLOCK) WHERE Rama = 'INV' AND Direccion LIKE '%.pdf';

-- Nombres de los campos de Características (SICOMED los busca sin acentos: NUMERO DE REMISION, ORDEN DE REPOSICION, CONTRATO…).
SELECT DISTINCT Campo FROM FormaExtraValor WITH (NOLOCK) WHERE FormaTipo = 'UNOPS' AND Aplica = 'Movimiento' ORDER BY Campo;

/* 6. Comparar con Ada: elegir un lote que ella ya revisó en su hoja y escribirlo abajo. En SICOMED, buscar ese mismo
      lote en Trazabilidad: la tabla "Donaciones con las que llegó el lote" debe dar las mismas donaciones, fuente y orden. */
DECLARE @lote varchar(50) = 'ESCRIBE-AQUI-EL-LOTE';
SELECT e.Mov, e.MovID, CAST(e.FechaEmision AS date) AS llegada, se.Articulo, se.SerieLote, se.Cantidad, se.FechaCaducidad
FROM SerieLoteMov se WITH (NOLOCK) JOIN Inv e WITH (NOLOCK) ON e.ID = se.ID
WHERE se.Modulo = 'INV' AND e.Estatus = 'CONCLUIDO' AND e.Mov IN ('Donacion FONSABI', 'Entrada UNOPS', 'Conversion')
  AND (se.SerieLote = @lote OR se.SerieLote LIKE @lote + '[ /]%')
ORDER BY e.FechaEmision;
