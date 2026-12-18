-- Ventanilla: claves de la receta de Intelisis que Farmacia quitó a propósito (el médico se equivocó, no
-- corresponde a la receta…), con el motivo, quién y cuándo. Así, al volver por lo que falta, no se vuelven a
-- proponer; las que se quitaron sin motivo (antes de esto) sí se proponen para que el despachador decida.
CREATE TABLE farmacia_receta_clave_quitada (
    id BIGINT IDENTITY(1,1) PRIMARY KEY,
    receta_id BIGINT NOT NULL CONSTRAINT FK_receta_quitada_receta REFERENCES farmacia_receta(id),
    clave VARCHAR(30) NOT NULL,
    motivo NVARCHAR(300) NOT NULL,
    usuario_id BIGINT NOT NULL CONSTRAINT FK_receta_quitada_usuario REFERENCES usuario(id),
    fecha DATETIME2 NOT NULL CONSTRAINT DF_receta_quitada_fecha DEFAULT SYSDATETIME(),
    CONSTRAINT UX_receta_quitada UNIQUE (receta_id, clave)
);
