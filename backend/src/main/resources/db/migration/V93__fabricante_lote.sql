-- HU68 CA7: marca o fabricante de cada lote. Intelisis no lo trae (Art.Fabricante vacío), así que lo captura
-- Transparencia en SICOMED. La sincronización no lo toca. Cada captura queda en el historial con quién, cuándo y por qué.
CREATE TABLE lote_fabricante (
    medicamento_clave VARCHAR(20) NOT NULL,
    numero_lote VARCHAR(50) NOT NULL,
    fabricante NVARCHAR(150) NOT NULL,
    actualizado_por BIGINT NOT NULL REFERENCES usuario(id),
    actualizado_en DATETIME2 NOT NULL,
    CONSTRAINT PK_lote_fabricante PRIMARY KEY (medicamento_clave, numero_lote)
);
GO

CREATE TABLE lote_fabricante_historial (
    id BIGINT IDENTITY(1,1) PRIMARY KEY,
    medicamento_clave VARCHAR(20) NOT NULL,
    numero_lote VARCHAR(50) NOT NULL,
    -- NULL = se quitó.
    fabricante NVARCHAR(150) NULL,
    anterior NVARCHAR(150) NULL,
    motivo NVARCHAR(300) NULL,
    usuario_id BIGINT NOT NULL REFERENCES usuario(id),
    fecha DATETIME2 NOT NULL
);
CREATE INDEX IX_lote_fabricante_historial ON lote_fabricante_historial (medicamento_clave, numero_lote);
