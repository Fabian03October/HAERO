-- "Cambiar clave": el médico escribió una clave que no es (ej. paracetamol .00 en vez de .01) y Farmacia la cambia.
-- Cada cambio queda con quién, cuándo y por qué. para_todos = 1 también se guarda en hosp_clave_equivalente (aplica a
-- todos los pacientes y áreas); para_todos = 0 solo a esa referencia (ingreso en Hospitalización, folio en Ventanilla).
CREATE TABLE farmacia_cambio_clave (
    id BIGINT IDENTITY(1,1) NOT NULL CONSTRAINT PK_farmacia_cambio_clave PRIMARY KEY,
    area VARCHAR(20) NOT NULL,
    referencia NVARCHAR(60) NOT NULL,
    clave_original NVARCHAR(300) NOT NULL,
    clave_nueva VARCHAR(30) NOT NULL REFERENCES medicamento(clave),
    para_todos BIT NOT NULL,
    motivo NVARCHAR(300) NOT NULL,
    usuario_id BIGINT NOT NULL REFERENCES usuario(id),
    fecha DATETIME2 NOT NULL
);
CREATE INDEX IX_farmacia_cambio_clave_referencia ON farmacia_cambio_clave (area, referencia);
