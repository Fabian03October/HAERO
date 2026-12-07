-- Quirófano: medicamento "temporal" que se lleva a la sala aparte de la caja (no está en su listado), por ejemplo
-- un Sugammadex que pide la anestesióloga por teléfono. Se pega al vale de esa salida, no a la caja: nunca se
-- repone en la caja. Sale del estante al agregarlo; luego se justifica con el paciente (se da de baja como una
-- entrega QX) o, si no se usó, regresa al estante. Puede quedar pendiente de justificar aunque la caja ya regresó.
CREATE TABLE quirofano_vale_extra (
    id BIGINT IDENTITY(1,1) NOT NULL CONSTRAINT PK_quirofano_vale_extra PRIMARY KEY,
    vale_id BIGINT NOT NULL CONSTRAINT FK_quirofano_vale_extra_vale REFERENCES quirofano_vale(id),
    medicamento_clave VARCHAR(30) NOT NULL CONSTRAINT FK_quirofano_vale_extra_medicamento REFERENCES medicamento(clave),
    lote_id BIGINT NOT NULL CONSTRAINT FK_quirofano_vale_extra_lote REFERENCES farmacia_lote(id),
    piezas INT NOT NULL CONSTRAINT CK_quirofano_vale_extra_piezas CHECK (piezas > 0),
    -- Quién lo pidió (anestesióloga, médico) y para qué, como se anota abajo del formato.
    pedido_por VARCHAR(200) NULL,
    agregado_en DATETIME2 NOT NULL,
    agregado_por BIGINT NOT NULL CONSTRAINT FK_quirofano_vale_extra_agregado REFERENCES usuario(id),
    -- Lo que ya se resolvió: usadas (con paciente y entrega) + devueltas al estante = piezas cuando está completo.
    piezas_usadas INT NOT NULL CONSTRAINT DF_quirofano_vale_extra_usadas DEFAULT 0,
    piezas_devueltas INT NOT NULL CONSTRAINT DF_quirofano_vale_extra_devueltas DEFAULT 0,
    paciente_expediente VARCHAR(30) NULL,
    paciente_nombre VARCHAR(250) NULL,
    justificacion VARCHAR(500) NULL,
    entrega_id BIGINT NULL CONSTRAINT FK_quirofano_vale_extra_entrega REFERENCES farmacia_entrega(id),
    resuelto_en DATETIME2 NULL,
    resuelto_por BIGINT NULL CONSTRAINT FK_quirofano_vale_extra_resuelto REFERENCES usuario(id)
);
CREATE INDEX IX_quirofano_vale_extra_vale ON quirofano_vale_extra (vale_id);
