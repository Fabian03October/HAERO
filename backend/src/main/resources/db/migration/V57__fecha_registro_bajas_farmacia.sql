-- La baja (y su movimiento) guarda la fecha en que pasó, que puede ser un día anterior;
-- registrado_en es cuándo se capturó en SICOMED (quién: usuario_id).
ALTER TABLE farmacia_baja ADD registrado_en DATETIME2 NULL CONSTRAINT DF_farmacia_baja_registrado DEFAULT SYSDATETIME();
ALTER TABLE farmacia_movimiento ADD registrado_en DATETIME2 NULL CONSTRAINT DF_farmacia_movimiento_registrado DEFAULT SYSDATETIME();
GO
UPDATE farmacia_baja SET registrado_en = fecha WHERE registrado_en IS NULL;
UPDATE farmacia_movimiento SET registrado_en = fecha WHERE registrado_en IS NULL;
