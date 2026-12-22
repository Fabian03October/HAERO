-- HU61: comprobante firmado de cada acta de caducados (lo sube Almacén al recibirla) y de cada despacho
-- que recibe Farmacia (el vale firmado). PDF o foto, máximo 10 MB, con quién lo subió y cuándo.
CREATE TABLE documento_firmado (
    id BIGINT IDENTITY(1,1) CONSTRAINT PK_documento_firmado PRIMARY KEY,
    tipo VARCHAR(10) NOT NULL CONSTRAINT CK_documento_firmado_tipo CHECK (tipo IN ('ACTA', 'DESPACHO')),
    referencia_id BIGINT NOT NULL,
    nombre_archivo NVARCHAR(255) NOT NULL,
    content_type VARCHAR(50) NOT NULL,
    tamano INT NOT NULL,
    contenido VARBINARY(MAX) NOT NULL,
    usuario_id BIGINT NOT NULL REFERENCES usuario(id),
    subido_en DATETIME2 NOT NULL
);
CREATE INDEX IX_documento_firmado_referencia ON documento_firmado (tipo, referencia_id);
