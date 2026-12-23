-- HU67: copia en SICOMED de los contratos, pedidos y entradas de compra de Intelisis (desde 2025), con los datos del
-- contrato y del proveedor, para los reportes de Transparencia (HU68) y la carta canje (HU70–HU71). Las pantallas leen
-- esta copia, nunca Intelisis en vivo. La sincronización solo reescribe una compra si cambió (huella), para no
-- llenar el log de transacciones.
CREATE TABLE intelisis_compra (
    compra_id INT NOT NULL CONSTRAINT PK_intelisis_compra PRIMARY KEY,
    huella VARCHAR(64) NOT NULL,
    -- Contrato Abierto, Plurianual, Pedido Proveedor, Entrada Compra o Ent. Compra Farmacia.
    mov VARCHAR(30) NOT NULL,
    mov_id VARCHAR(20) NULL,
    estatus VARCHAR(15) NULL,
    fecha DATE NULL,
    almacen VARCHAR(10) NULL,
    proveedor VARCHAR(20) NULL,
    proveedor_nombre NVARCHAR(200) NULL,
    proveedor_correo NVARCHAR(200) NULL,
    factura VARCHAR(60) NULL,
    no_procedimiento VARCHAR(100) NULL,
    tipo_licitacion VARCHAR(60) NULL,
    -- Datos del contrato (tabla Contrato de Intelisis), ligados por Compra.ContratoMovID.
    contrato_mov_id VARCHAR(20) NULL,
    contrato VARCHAR(60) NULL,
    tipo_procedimiento VARCHAR(60) NULL,
    -- "Consolidadas" o "HRAEO" (compra del hospital).
    tipo_compra VARCHAR(30) NULL,
    monto_minimo DECIMAL(19, 2) NULL,
    monto_maximo DECIMAL(19, 2) NULL,
    contrato_desde DATE NULL,
    contrato_hasta DATE NULL,
    contrato_estatus VARCHAR(15) NULL,
    refrescado_en DATETIME2 NOT NULL
);
CREATE INDEX IX_intelisis_compra_mov ON intelisis_compra (mov, fecha);
CREATE INDEX IX_intelisis_compra_contrato ON intelisis_compra (contrato_mov_id);

CREATE TABLE intelisis_compra_partida (
    compra_id INT NOT NULL,
    renglon_id INT NOT NULL,
    articulo VARCHAR(20) NOT NULL,
    clave_base VARCHAR(20) NOT NULL,
    cantidad DECIMAL(19, 4) NULL,
    cantidad_minima DECIMAL(19, 4) NULL,
    cantidad_maxima DECIMAL(19, 4) NULL,
    costo DECIMAL(19, 4) NULL,
    clave_presupuestal VARCHAR(60) NULL,
    CONSTRAINT PK_intelisis_compra_partida PRIMARY KEY (compra_id, renglon_id)
);
CREATE INDEX IX_intelisis_compra_partida_clave ON intelisis_compra_partida (clave_base);

-- Lotes de cada entrada de compra (SerieLoteMov, módulo COMS).
CREATE TABLE intelisis_compra_lote (
    compra_id INT NOT NULL,
    articulo VARCHAR(20) NOT NULL,
    clave_base VARCHAR(20) NOT NULL,
    serie_lote VARCHAR(50) NOT NULL,
    cantidad DECIMAL(19, 4) NOT NULL,
    CONSTRAINT PK_intelisis_compra_lote PRIMARY KEY (compra_id, articulo, serie_lote)
);
CREATE INDEX IX_intelisis_compra_lote_clave ON intelisis_compra_lote (clave_base, serie_lote);
