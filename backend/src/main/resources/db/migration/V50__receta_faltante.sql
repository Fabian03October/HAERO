-- Historial de lo que no se le entregó al paciente en Ventanilla: cada vez que una clave se marca
-- como no dispensada queda un renglón con las piezas que faltaron, el motivo, quién y cuándo.
-- Nunca se borra (la marca de farmacia_receta_clave sí cambia al entregar o resurtir).
-- tipo: NO_DISPENSADA (no se entregó nada de la clave) o PARCIAL (se entregó una parte).
CREATE TABLE farmacia_receta_faltante (
    id BIGINT IDENTITY(1,1) PRIMARY KEY,
    receta_clave_id BIGINT NOT NULL REFERENCES farmacia_receta_clave(id),
    entrega_id BIGINT NULL REFERENCES farmacia_entrega(id),
    tipo VARCHAR(15) NOT NULL,
    piezas INT NOT NULL CONSTRAINT CK_farmacia_receta_faltante_piezas CHECK (piezas > 0),
    motivo NVARCHAR(300) NOT NULL,
    usuario_id BIGINT NOT NULL REFERENCES usuario(id),
    fecha DATETIME2 NOT NULL DEFAULT SYSDATETIME()
);
CREATE INDEX ix_farmacia_receta_faltante_clave ON farmacia_receta_faltante (receta_clave_id);
