-- Médico de la receta como viene en Intelisis (quien la hizo y su médico adscrito, si es otro) y el
-- número interno de la receta (ID_Receta). Se guardan al registrar la receta en Ventanilla para la
-- trazabilidad; si la receta no está en Intelisis (capturada a mano), quedan vacíos.
ALTER TABLE farmacia_receta ADD
    medico NVARCHAR(150) NULL,
    medico_adscrito NVARCHAR(150) NULL,
    id_receta_intelisis VARCHAR(20) NULL;
