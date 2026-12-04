-- Hospitalización: medicamentos que Intelisis manda sin clave del catálogo (FCB-18, o solo el nombre escrito por el médico).
-- Farmacia elige una vez la clave correcta y desde entonces el carrito la usa para surtir (con quién y cuándo).
CREATE TABLE hosp_clave_equivalente (
    origen NVARCHAR(300) NOT NULL CONSTRAINT PK_hosp_clave_equivalente PRIMARY KEY,
    clave_catalogo VARCHAR(30) NOT NULL REFERENCES medicamento(clave),
    usuario_id BIGINT NOT NULL REFERENCES usuario(id),
    fecha DATETIME2 NOT NULL
);
