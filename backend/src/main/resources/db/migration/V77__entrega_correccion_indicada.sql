-- Ventanilla: si el despachador corrige las piezas que pide la receta (Intelisis no dice si son cajas o piezas), qué decía y por qué.
ALTER TABLE farmacia_entrega ADD correccion_indicada NVARCHAR(500) NULL;
