-- Almacén: la red fría la dice el proveedor en cada entrega, y de un mismo lote unas cajas pueden llegar en red
-- fría y otras a temperatura ambiente. Cada montón de cajas (lote + estante) lleva su marca, así que un lote puede
-- tener en el mismo estante un renglón en red fría y otro sin ella; al reubicar, las cajas se llevan su marca.
ALTER TABLE existencia ADD red_fria BIT NOT NULL CONSTRAINT DF_existencia_red_fria DEFAULT 0;
GO
-- Lo que el proveedor entregó: cuántas cajas llegaron en red fría y, si una clave de red fría llegó sin ella, por qué.
ALTER TABLE lote ADD cajas_red_fria INT NULL;
ALTER TABLE lote ADD motivo_red_fria NVARCHAR(200) NULL;
GO
-- Lo recibido antes de esto: el lote completo, como se marcó al recibir.
UPDATE existencia SET red_fria = 1 WHERE lote_id IN (SELECT id FROM lote WHERE red_fria = 1);
UPDATE lote SET cajas_red_fria = cajas_confirmadas WHERE red_fria = 1;
