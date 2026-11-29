-- Cómo se comprobó que la caja que regresa es del lote al que vuelven las piezas:
-- ESCANEO (el código GS1 traía ese lote) o MANUAL (se revisó el lote impreso en la caja).
-- Las devoluciones anteriores a este cambio quedan sin dato.
ALTER TABLE farmacia_devolucion_partida ADD verificacion_lote VARCHAR(10) NULL;
