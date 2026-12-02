-- Alta por devolución de stock: lo que regresa a Farmacia (de Ventanilla, Quimio u Hospitalización), con o sin paciente.
-- Con paciente se liga a la partida entregada (y se registra como devolución); sin paciente solo vuelve al lote.
CREATE TABLE farmacia_alta (
    folio INT IDENTITY(1,1) NOT NULL CONSTRAINT PK_farmacia_alta PRIMARY KEY,
    fecha DATETIME2 NOT NULL,
    usuario_id BIGINT NOT NULL REFERENCES usuario(id),
    motivo NVARCHAR(300) NOT NULL,
    paciente_nombre NVARCHAR(200) NULL,
    paciente_expediente VARCHAR(30) NULL
);

CREATE TABLE farmacia_alta_partida (
    id BIGINT IDENTITY(1,1) NOT NULL CONSTRAINT PK_farmacia_alta_partida PRIMARY KEY,
    alta_folio INT NOT NULL REFERENCES farmacia_alta(folio),
    farmacia_lote_id BIGINT NOT NULL REFERENCES farmacia_lote(id),
    piezas INT NOT NULL CONSTRAINT CK_farmacia_alta_partida_piezas CHECK (piezas > 0),
    partida_entrega_id BIGINT NULL REFERENCES farmacia_entrega_partida(id)
);
CREATE INDEX IX_farmacia_alta_fecha ON farmacia_alta (fecha);
