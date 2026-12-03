-- Cambio de fecha de un surtido capturado con la fecha que no era (ej. se surtió ayer y se guardó hoy):
-- queda la fecha anterior y la nueva, el motivo, quién y cuándo.
CREATE TABLE farmacia_cambio_fecha (
    id BIGINT IDENTITY(1,1) NOT NULL CONSTRAINT PK_farmacia_cambio_fecha PRIMARY KEY,
    entrega_id BIGINT NOT NULL REFERENCES farmacia_entrega(id),
    fecha_antes DATETIME2 NOT NULL,
    fecha_despues DATETIME2 NOT NULL,
    motivo NVARCHAR(300) NOT NULL,
    usuario_id BIGINT NOT NULL REFERENCES usuario(id),
    fecha DATETIME2 NOT NULL
);
