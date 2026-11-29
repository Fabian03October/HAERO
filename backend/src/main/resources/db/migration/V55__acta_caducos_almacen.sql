-- Acta de entrega de caducados y dañados de Farmacia a Almacén (folio CAD-0001). Almacén la marca como recibida;
-- si llega distinto, cada partida guarda lo recibido y el motivo. Cada baja va en una sola acta.
CREATE TABLE farmacia_acta_caducos (
    id BIGINT IDENTITY(1,1) PRIMARY KEY,
    fecha DATETIME2 NOT NULL DEFAULT SYSDATETIME(),
    entrego_id BIGINT NOT NULL CONSTRAINT FK_acta_caducos_entrego REFERENCES usuario(id),
    observaciones NVARCHAR(300) NULL,
    estatus VARCHAR(12) NOT NULL CONSTRAINT DF_acta_caducos_estatus DEFAULT 'ENVIADA',
    recibio_id BIGINT NULL CONSTRAINT FK_acta_caducos_recibio REFERENCES usuario(id),
    fecha_recepcion DATETIME2 NULL,
    CONSTRAINT CK_acta_caducos_estatus CHECK (estatus IN ('ENVIADA', 'RECIBIDA'))
);

CREATE TABLE farmacia_acta_caducos_partida (
    id BIGINT IDENTITY(1,1) PRIMARY KEY,
    acta_id BIGINT NOT NULL CONSTRAINT FK_acta_partida_acta REFERENCES farmacia_acta_caducos(id),
    baja_id BIGINT NOT NULL CONSTRAINT FK_acta_partida_baja REFERENCES farmacia_baja(id),
    piezas_enviadas INT NOT NULL CONSTRAINT CK_acta_partida_enviadas CHECK (piezas_enviadas > 0),
    piezas_recibidas INT NULL,
    motivo_diferencia NVARCHAR(200) NULL,
    CONSTRAINT UX_acta_partida_baja UNIQUE (baja_id)
);
CREATE INDEX IX_acta_partida_acta ON farmacia_acta_caducos_partida (acta_id);
