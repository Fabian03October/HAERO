-- Lo que Almacén confirma al recibir: fondo (SAEPGC, SAEAC, SADMI, SFAS), carta canje (CCC/SCC),
-- la orden de suministro de la partida y si llegó en red fría.
ALTER TABLE lote ADD fondo VARCHAR(12) NULL;
ALTER TABLE lote ADD carta_canje VARCHAR(3) NULL;
ALTER TABLE lote ADD orden_suministro VARCHAR(50) NULL;
ALTER TABLE lote ADD red_fria BIT NULL;

-- Citas con el proveedor para entregar un pedido (de Intelisis o de SICOMED, en cualquier estatus).
CREATE TABLE cita_proveedor (
    id BIGINT IDENTITY(1,1) NOT NULL CONSTRAINT PK_cita_proveedor PRIMARY KEY,
    pedido_id BIGINT NOT NULL CONSTRAINT FK_cita_proveedor_pedido REFERENCES pedido(id),
    fecha_hora DATETIME2 NOT NULL,
    notas VARCHAR(300) NULL,
    estado VARCHAR(12) NOT NULL CONSTRAINT DF_cita_proveedor_estado DEFAULT 'PENDIENTE', -- PENDIENTE, LLEGO, CANCELADA
    usuario_id BIGINT NOT NULL CONSTRAINT FK_cita_proveedor_usuario REFERENCES usuario(id),
    creada_en DATETIME2 NOT NULL CONSTRAINT DF_cita_proveedor_creada DEFAULT SYSDATETIME()
);
CREATE INDEX IX_cita_proveedor_fecha ON cita_proveedor (fecha_hora);
