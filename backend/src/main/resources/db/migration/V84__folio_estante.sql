-- HU58: cada estante de cada área tiene un folio de inventario (INV-001, INV-002…) que no cambia.
-- El primero en orden (A1) es el 1; los estantes nuevos reciben el siguiente libre. Los asigna el sistema al consultarlos.
CREATE TABLE folio_estante (
    area VARCHAR(10) NOT NULL,
    estante NVARCHAR(40) NOT NULL,
    folio INT NOT NULL,
    asignado_en DATETIME2 NOT NULL CONSTRAINT DF_folio_estante_asignado DEFAULT SYSDATETIME(),
    CONSTRAINT PK_folio_estante PRIMARY KEY (area, estante),
    CONSTRAINT UX_folio_estante_folio UNIQUE (area, folio)
);
