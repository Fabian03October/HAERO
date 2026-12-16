-- Deshacer un acta de caducados que se armó mal (solo si Almacén no la ha recibido). El acta y sus partidas se
-- quedan para el historial, con quién la deshizo, cuándo y por qué; sus bajas vuelven a "pendientes de acta".
ALTER TABLE farmacia_acta_caducos DROP CONSTRAINT CK_acta_caducos_estatus;
ALTER TABLE farmacia_acta_caducos ADD CONSTRAINT CK_acta_caducos_estatus CHECK (estatus IN ('ENVIADA', 'RECIBIDA', 'DESHECHA'));
ALTER TABLE farmacia_acta_caducos ADD
    deshizo_id BIGINT NULL CONSTRAINT FK_acta_caducos_deshizo REFERENCES usuario(id),
    fecha_deshecha DATETIME2 NULL,
    motivo_deshacer NVARCHAR(300) NULL;

-- Una baja va en una sola acta vigente; las de actas deshechas se pueden volver a mandar.
ALTER TABLE farmacia_acta_caducos_partida ADD deshecha BIT NOT NULL CONSTRAINT DF_acta_partida_deshecha DEFAULT 0;
ALTER TABLE farmacia_acta_caducos_partida DROP CONSTRAINT UX_acta_partida_baja;
GO

CREATE UNIQUE INDEX UX_acta_partida_baja ON farmacia_acta_caducos_partida (baja_id) WHERE deshecha = 0;
