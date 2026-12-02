-- Folio consecutivo por área que se reinicia cada 1 de enero (como lo llevan los químicos):
-- Ventanilla y Quimioterapia, uno por receta surtida (entrega); Hospitalización, uno por hoja de baja de paciente por día.
CREATE TABLE farmacia_folio (
    area VARCHAR(20) NOT NULL,
    anio INT NOT NULL,
    ultimo INT NOT NULL,
    CONSTRAINT PK_farmacia_folio PRIMARY KEY (area, anio)
);
-- Último folio usado en 2026 (dato del usuario, 02/12/2026): el siguiente es +1.
INSERT INTO farmacia_folio (area, anio, ultimo) VALUES ('HOSPITALIZACION', 2026, 46014), ('VENTANILLA', 2026, 41375), ('QUIMIOTERAPIA', 2026, 15297);

ALTER TABLE farmacia_entrega ADD folio_anual INT NULL, folio_anio INT NULL;
ALTER TABLE farmacia_hoja_baja ADD folio_anual INT NULL, folio_anio INT NULL;
GO
CREATE INDEX IX_farmacia_entrega_folio_anual ON farmacia_entrega (folio_anio, folio_anual) WHERE folio_anual IS NOT NULL;
