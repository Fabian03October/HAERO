-- HU60: conteo opcional que hace el químico de sus claves (conteo 1, 2 y 3 por lote y día). No mueve la existencia:
-- solo registra lo contado contra lo que dice el sistema; un ajuste sigue pasando por el ajuste por conteo (HU36).
CREATE TABLE conteo_responsable (
    id BIGINT IDENTITY(1,1) CONSTRAINT PK_conteo_responsable PRIMARY KEY,
    farmacia_lote_id BIGINT NOT NULL REFERENCES farmacia_lote(id),
    usuario_id BIGINT NOT NULL REFERENCES usuario(id),
    dia DATE NOT NULL,
    numero TINYINT NOT NULL CONSTRAINT CK_conteo_responsable_numero CHECK (numero BETWEEN 1 AND 3),
    cantidad INT NOT NULL CONSTRAINT CK_conteo_responsable_cantidad CHECK (cantidad >= 0),
    sistema INT NOT NULL,
    registrado_en DATETIME2 NOT NULL,
    CONSTRAINT UX_conteo_responsable UNIQUE (farmacia_lote_id, usuario_id, dia, numero)
);
