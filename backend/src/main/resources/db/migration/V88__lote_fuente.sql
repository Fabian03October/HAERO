-- HU62: la fuente de financiamiento de cada lote, guardada en SICOMED (antes se recordaba solo en memoria y se
-- perdía al reiniciar). La llena en segundo plano el reporte de inventario desde Intelisis; los reportes de
-- Supervisión la leen de aquí, nunca de Intelisis en vivo. "Sin fuente identificada" también se guarda (se señala
-- en los reportes y se vuelve a intentar en el siguiente repaso).
CREATE TABLE lote_fuente (
    medicamento_clave VARCHAR(30) NOT NULL,
    numero_lote VARCHAR(60) NOT NULL,
    fuente VARCHAR(60) NOT NULL,
    refrescado_en DATETIME2 NOT NULL,
    CONSTRAINT PK_lote_fuente PRIMARY KEY (medicamento_clave, numero_lote)
);
