-- Medicamento que llega a Farmacia sin despacho de Almacén en SICOMED (mientras Almacén no use el sistema).
-- Cada entrada guarda quién, cuándo y por qué; sus movimientos (tipo ENTRADA_DIRECTA) la apuntan en referencia_id.
CREATE TABLE farmacia_entrada_directa (
    id BIGINT IDENTITY(1,1) NOT NULL CONSTRAINT PK_farmacia_entrada_directa PRIMARY KEY,
    usuario_id BIGINT NOT NULL CONSTRAINT FK_farmacia_entrada_directa_usuario REFERENCES usuario(id),
    fecha DATETIME2 NOT NULL CONSTRAINT DF_farmacia_entrada_directa_fecha DEFAULT SYSDATETIME(),
    motivo VARCHAR(300) NULL
);
