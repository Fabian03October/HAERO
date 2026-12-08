-- Orden de suministro de cada partida del pedido (en Intelisis: CompraD.ImportacionReferencia, p. ej. AEO-20-02-2026-20002616-R56).
ALTER TABLE intelisis_pedido_partida ADD orden_suministro VARCHAR(50) NULL;
ALTER TABLE pedido_detalle ADD orden_suministro VARCHAR(50) NULL;
