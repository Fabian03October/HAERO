-- Seguimiento de las alertas de auditoría: la auditora (o el jefe general) marca una alerta como revisada y anota qué
-- pasó. Las alertas se calculan al momento, así que cada una se reconoce por su llave (huella de qué, quién, cuándo y
-- dónde). Nunca se borra: cada revisión es un renglón; la última es la que vale ("Reabrir" la vuelve a poner por revisar).
-- Se guarda también cómo se veía la alerta al revisarla, por si después cambia.
CREATE TABLE auditoria_alerta_revision (
    id BIGINT IDENTITY(1,1) PRIMARY KEY,
    llave CHAR(64) NOT NULL,
    tipo VARCHAR(30) NOT NULL,
    titulo NVARCHAR(300) NOT NULL,
    detalle NVARCHAR(600) NULL,
    quien NVARCHAR(200) NULL,
    resultado NVARCHAR(60) NOT NULL,
    nota NVARCHAR(500) NULL,
    usuario_id BIGINT NOT NULL REFERENCES usuario(id),
    fecha DATETIME2 NOT NULL
);
CREATE INDEX IX_auditoria_alerta_revision_llave ON auditoria_alerta_revision (llave, fecha);
