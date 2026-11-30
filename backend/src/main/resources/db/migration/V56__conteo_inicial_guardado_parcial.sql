-- Farmacia guarda su conteo inicial por partes: lo ya contado pasa a Existencias y el conteo sigue abierto.
-- El renglón guardado queda fijo (quién y cuándo); el cierre definitivo sigue siendo la fila de conteo_inicial.
ALTER TABLE conteo_inicial_renglon ADD guardado_en DATETIME2 NULL, guardado_por BIGINT NULL REFERENCES usuario(id);
GO

-- Un lote una sola vez por ubicación, pero solo entre los pendientes: si aparecen más cajas de un lote
-- ya guardado se registran en un renglón nuevo y sus piezas se suman al lote.
DROP INDEX UX_conteo_inicial_renglon ON conteo_inicial_renglon;
CREATE UNIQUE INDEX UX_conteo_inicial_renglon ON conteo_inicial_renglon (area, medicamento_clave, lote, ubicacion)
    WHERE guardado_en IS NULL;
