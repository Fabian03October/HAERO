-- Corte del inventario al cierre del año (31 de diciembre, 8:00 p. m.): la existencia por lote y el costo de cada clave como
-- estaban, en JSON, para que el reporte no cambie con lo que se capture después. No se borra ni se modifica: si se vuelve a
-- hacer, es otro renglón. usuario_id vacío = lo guardó el sistema solo.
CREATE TABLE corte_inventario (
    id BIGINT IDENTITY(1,1) CONSTRAINT PK_corte_inventario PRIMARY KEY,
    corte DATETIME2 NOT NULL,
    guardado_en DATETIME2 NOT NULL,
    usuario_id BIGINT NULL CONSTRAINT FK_corte_inventario_usuario REFERENCES usuario(id),
    lotes NVARCHAR(MAX) NOT NULL,
    costos NVARCHAR(MAX) NOT NULL
);
