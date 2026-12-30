-- Qué contestó el químico cuando el Inicio le pregunta si quiere contar sus claves: "Después" (se le vuelve a preguntar)
-- o "Hoy no", con motivo opcional. Cada respuesta es un renglón; la última del día es la que vale. Lo ve Auditoría.
CREATE TABLE conteo_responsable_respuesta (
    id BIGINT IDENTITY(1,1) CONSTRAINT PK_conteo_responsable_respuesta PRIMARY KEY,
    usuario_id BIGINT NOT NULL CONSTRAINT FK_conteo_respuesta_usuario REFERENCES usuario(id),
    dia DATE NOT NULL,
    respuesta VARCHAR(10) NOT NULL CONSTRAINT CK_conteo_respuesta CHECK (respuesta IN ('DESPUES', 'HOY_NO')),
    motivo NVARCHAR(200) NULL,
    registrado_en DATETIME2 NOT NULL
);
CREATE INDEX IX_conteo_respuesta_usuario ON conteo_responsable_respuesta (usuario_id, dia);
