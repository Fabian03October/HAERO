-- Auditoría: quién fue responsable de cada clave y desde/hasta cuándo. clave_responsable solo guarda al de hoy;
-- aquí queda cada periodo (quién lo asignó, quién lo quitó y el motivo), para saber quién respondía por la clave en una fecha.
CREATE TABLE clave_responsable_historial (
    id BIGINT IDENTITY(1,1) NOT NULL CONSTRAINT PK_clave_responsable_historial PRIMARY KEY,
    medicamento_clave VARCHAR(30) NOT NULL,
    usuario_id BIGINT NOT NULL CONSTRAINT FK_clave_responsable_historial_usuario REFERENCES usuario(id),
    desde DATETIME2 NOT NULL,
    asignado_por NVARCHAR(50) NOT NULL,
    motivo NVARCHAR(300) NULL,
    hasta DATETIME2 NULL,
    quitado_por NVARCHAR(50) NULL,
    motivo_quitado NVARCHAR(300) NULL
);
CREATE INDEX IX_clave_responsable_historial_clave ON clave_responsable_historial (medicamento_clave, desde);
GO

-- Los responsables de hoy empiezan su historial desde que se les asignó.
INSERT INTO clave_responsable_historial (medicamento_clave, usuario_id, desde, asignado_por)
SELECT medicamento_clave, usuario_id, asignado_en, asignado_por FROM clave_responsable;
