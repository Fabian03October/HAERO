-- Almacén: qué día llegó de verdad el medicamento (fecha_alta es cuándo se capturó) y quién lo entregó por el proveedor.
-- En las entradas de antes queda vacío: no se inventa.
ALTER TABLE lote ADD fecha_llegada DATE NULL, entregado_por NVARCHAR(150) NULL;
