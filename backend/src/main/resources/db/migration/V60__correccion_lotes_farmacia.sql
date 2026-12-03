-- Corrección de lotes de Farmacia (número de lote, caducidad y piezas) por los responsables, con motivo:
-- queda el antes y el después, quién y cuándo. El cambio de piezas también deja su movimiento (AJUSTE).
CREATE TABLE farmacia_correccion_lote (
    id BIGINT IDENTITY(1,1) NOT NULL CONSTRAINT PK_farmacia_correccion_lote PRIMARY KEY,
    farmacia_lote_id BIGINT NOT NULL REFERENCES farmacia_lote(id),
    lote_antes VARCHAR(50) NOT NULL,
    lote_despues VARCHAR(50) NOT NULL,
    caducidad_antes DATE NOT NULL,
    caducidad_despues DATE NOT NULL,
    piezas_antes INT NOT NULL,
    piezas_despues INT NOT NULL,
    motivo NVARCHAR(300) NOT NULL,
    usuario_id BIGINT NOT NULL REFERENCES usuario(id),
    fecha DATETIME2 NOT NULL
);
CREATE INDEX IX_farmacia_correccion_lote_lote ON farmacia_correccion_lote (farmacia_lote_id);
