-- HU70: expediente de cada canje por carta canje. Transparencia lo abre y lo avanza (en gestión, fecha pactada,
-- recepción activada); Almacén registra el canje del lote (HU18, como hoy) y sube la factura en 0, con lo que se cierra.
CREATE TABLE carta_canje_expediente (
    id BIGINT IDENTITY(1,1) NOT NULL CONSTRAINT PK_carta_canje_expediente PRIMARY KEY,
    medicamento_clave VARCHAR(20) NOT NULL,
    numero_lote VARCHAR(50) NOT NULL,
    proveedor VARCHAR(20) NULL,
    -- Correo del proveedor del contrato con el que se gestionó (de Intelisis o capturado, HU71).
    correo NVARCHAR(200) NULL,
    contrato VARCHAR(60) NULL,
    etapa VARCHAR(20) NOT NULL CONSTRAINT CK_carta_canje_expediente_etapa
        CHECK (etapa IN ('EN_GESTION', 'FECHA_PACTADA', 'RECEPCION_ACTIVADA', 'CERRADO', 'CANCELADO')),
    fecha_pactada DATE NULL,
    creado_por BIGINT NOT NULL CONSTRAINT FK_carta_canje_expediente_usuario REFERENCES usuario(id),
    creado_en DATETIME2 NOT NULL
);
CREATE INDEX IX_carta_canje_expediente_lote ON carta_canje_expediente (medicamento_clave, numero_lote);
GO

-- Cada paso del expediente: quién, cuándo, la nota y sus documentos (documento_firmado tipo CANJE, referencia = etapa).
CREATE TABLE carta_canje_etapa (
    id BIGINT IDENTITY(1,1) NOT NULL CONSTRAINT PK_carta_canje_etapa PRIMARY KEY,
    expediente_id BIGINT NOT NULL CONSTRAINT FK_carta_canje_etapa_expediente REFERENCES carta_canje_expediente(id),
    etapa VARCHAR(20) NOT NULL,
    fecha_pactada DATE NULL,
    nota NVARCHAR(500) NULL,
    usuario_id BIGINT NOT NULL CONSTRAINT FK_carta_canje_etapa_usuario REFERENCES usuario(id),
    fecha DATETIME2 NOT NULL
);
CREATE INDEX IX_carta_canje_etapa_expediente ON carta_canje_etapa (expediente_id, fecha);
GO

ALTER TABLE documento_firmado DROP CONSTRAINT CK_documento_firmado_tipo;
GO
ALTER TABLE documento_firmado ADD CONSTRAINT CK_documento_firmado_tipo CHECK (tipo IN ('ACTA', 'DESPACHO', 'CANJE'));
