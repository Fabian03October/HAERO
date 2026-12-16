-- La descripcion completa ahora viene de Art.Descripcion3 (texto completo de Intelisis);
-- la Descripcion1 llegaba cortada a 255 letras. La mas larga hoy tiene ~4100.
ALTER TABLE medicamento ALTER COLUMN descripcion_completa VARCHAR(MAX) NULL;
ALTER TABLE intelisis_medicamento ALTER COLUMN descripcion_completa VARCHAR(MAX) NULL;
