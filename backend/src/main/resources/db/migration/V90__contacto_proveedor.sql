-- HU71: correo y contacto del proveedor tomados del contrato, que captura Transparencia cuando Intelisis no los tiene.
-- Se guardan en SICOMED y la sincronización con Intelisis no los toca. Cada captura queda en el historial.
CREATE TABLE proveedor_contacto (
    proveedor VARCHAR(20) NOT NULL CONSTRAINT PK_proveedor_contacto PRIMARY KEY,
    correo NVARCHAR(200) NULL,
    contacto NVARCHAR(200) NULL,
    telefono VARCHAR(40) NULL,
    actualizado_por BIGINT NOT NULL CONSTRAINT FK_proveedor_contacto_usuario REFERENCES usuario(id),
    actualizado_en DATETIME2 NOT NULL
);

CREATE TABLE proveedor_contacto_historial (
    id BIGINT IDENTITY(1,1) NOT NULL CONSTRAINT PK_proveedor_contacto_historial PRIMARY KEY,
    proveedor VARCHAR(20) NOT NULL,
    correo NVARCHAR(200) NULL,
    contacto NVARCHAR(200) NULL,
    telefono VARCHAR(40) NULL,
    motivo NVARCHAR(300) NULL,
    usuario_id BIGINT NOT NULL CONSTRAINT FK_proveedor_contacto_historial_usuario REFERENCES usuario(id),
    fecha DATETIME2 NOT NULL
);
CREATE INDEX IX_proveedor_contacto_historial ON proveedor_contacto_historial (proveedor, fecha);

-- HU70: si el lote trae carta canje (CCC) o no (SCC), según su entrada en Intelisis; se refresca junto con la fuente.
ALTER TABLE lote_fuente ADD carta_canje VARCHAR(3) NULL;
