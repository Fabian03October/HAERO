-- HU59: químico responsable de cada clave (uno por clave). Lo asigna la jefa de área; cada cambio queda en la bitácora de usuarios.
CREATE TABLE clave_responsable (
    medicamento_clave VARCHAR(30) NOT NULL CONSTRAINT PK_clave_responsable PRIMARY KEY REFERENCES medicamento(clave),
    usuario_id BIGINT NOT NULL REFERENCES usuario(id),
    asignado_por NVARCHAR(50) NOT NULL,
    asignado_en DATETIME2 NOT NULL
);
CREATE INDEX IX_clave_responsable_usuario ON clave_responsable (usuario_id);
