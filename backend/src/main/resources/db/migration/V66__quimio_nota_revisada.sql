-- Quimioterapia: el médico cambió la nota en Intelisis después de que Farmacia ya surtió. SICOMED avisa
-- (compara la nota guardada al surtir con la actual) hasta que Farmacia lo revisa. nota_hash = la nota que
-- se revisó: si el médico la vuelve a cambiar, el aviso sale otra vez.
-- Si la tabla ya existe (bases donde se creó antes con otro número de versión), no se vuelve a crear.
IF OBJECT_ID('quimio_nota_revisada', 'U') IS NULL
BEGIN
    CREATE TABLE quimio_nota_revisada (
        id BIGINT IDENTITY(1,1) NOT NULL CONSTRAINT PK_quimio_nota_revisada PRIMARY KEY,
        folio_solicitud VARCHAR(30) NOT NULL,
        nota_hash INT NOT NULL,
        cambios VARCHAR(2000) NULL,
        decision VARCHAR(300) NOT NULL,
        usuario_id BIGINT NOT NULL CONSTRAINT FK_quimio_nota_revisada_usuario REFERENCES usuario(id),
        fecha DATETIME2 NOT NULL
    );
    CREATE INDEX IX_quimio_nota_revisada_folio ON quimio_nota_revisada (folio_solicitud);
END
