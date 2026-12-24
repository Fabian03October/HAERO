-- Cajas de anestesia por sala (Rubi, 2026-12-23): son 8 cajas.
--   Quirófano: 5 salas con el mismo listado que la caja de "Salas de quirófano" → QUIRO1 … QUIRO5.
--   Hemodinamia: una → HEMO.
--   Endoscopias e Imagen: se separan, con el mismo listado → ENDO e IMA.
-- La caja que ya existe se renombra (conserva sus piezas, vales e historial); las nuevas se crean vacías con el mismo
-- listado y se arman en "Cajas de anestesia". Si una caja no existe o el código nuevo ya está, ese paso no hace nada.

DECLARE @ahora DATETIME2 = SYSDATETIME();
DECLARE @origen BIGINT, @usuario BIGINT, @nueva BIGINT, @sala INT;

-- ---------- Quirófano: Sala 1 (la que ya existe) y Salas 2 a 5 (copias) ----------
SELECT TOP 1 @origen = id, @usuario = usuario_id FROM quirofano_caja
WHERE activa = 1 AND (servicio LIKE '%quir%' OR nombre LIKE '%quir%')
  AND servicio NOT LIKE '%hemodin%' AND servicio NOT LIKE '%endosc%' AND servicio NOT LIKE '%imagen%'
ORDER BY id;

IF @origen IS NOT NULL AND NOT EXISTS (SELECT 1 FROM quirofano_caja WHERE codigo LIKE 'QUIRO%')
BEGIN
    INSERT INTO quirofano_caja_evento (caja_id, accion, detalle, fecha, usuario_id)
    SELECT id, 'CAMBIO_CODIGO', codigo + ' -> QUIRO1 · Quirófano Sala 1 · Anestesiología', @ahora, @usuario FROM quirofano_caja WHERE id = @origen;
    UPDATE quirofano_caja SET codigo = 'QUIRO1', nombre = N'Quirófano Sala 1', servicio = N'Anestesiología' WHERE id = @origen;

    SET @sala = 2;
    WHILE @sala <= 5
    BEGIN
        INSERT INTO quirofano_caja (codigo, nombre, servicio, activa, creada_en, usuario_id)
        VALUES ('QUIRO' + CAST(@sala AS VARCHAR(2)), N'Quirófano Sala ' + CAST(@sala AS NVARCHAR(2)), N'Anestesiología', 1, @ahora, @usuario);
        SET @nueva = SCOPE_IDENTITY();
        INSERT INTO quirofano_caja_contenido (caja_id, medicamento_clave, cantidad, orden, aparte, descripcion)
        SELECT @nueva, medicamento_clave, cantidad, orden, aparte, descripcion FROM quirofano_caja_contenido WHERE caja_id = @origen;
        INSERT INTO quirofano_caja_evento (caja_id, accion, detalle, fecha, usuario_id)
        VALUES (@nueva, 'ALTA', 'Copia del listado de Quirófano Sala 1', @ahora, @usuario);
        SET @sala = @sala + 1;
    END
END

-- ---------- Hemodinamia ----------
SET @origen = NULL;
SELECT TOP 1 @origen = id, @usuario = usuario_id FROM quirofano_caja
WHERE activa = 1 AND (servicio LIKE '%hemodin%' OR nombre LIKE '%hemodin%') ORDER BY id;

IF @origen IS NOT NULL AND NOT EXISTS (SELECT 1 FROM quirofano_caja WHERE codigo = 'HEMO')
BEGIN
    INSERT INTO quirofano_caja_evento (caja_id, accion, detalle, fecha, usuario_id)
    SELECT id, 'CAMBIO_CODIGO', codigo + ' -> HEMO · Hemodinamia', @ahora, @usuario FROM quirofano_caja WHERE id = @origen;
    UPDATE quirofano_caja SET codigo = 'HEMO', nombre = N'Hemodinamia', servicio = N'Anestesiología / Hemodinamia' WHERE id = @origen;
END

-- ---------- Endoscopias (la que ya existe) e Imagen (copia con el mismo listado) ----------
SET @origen = NULL;
SELECT TOP 1 @origen = id, @usuario = usuario_id FROM quirofano_caja
WHERE activa = 1 AND (servicio LIKE '%endosc%' OR nombre LIKE '%endosc%') ORDER BY id;

IF @origen IS NOT NULL AND NOT EXISTS (SELECT 1 FROM quirofano_caja WHERE codigo IN ('ENDO', 'IMA'))
BEGIN
    INSERT INTO quirofano_caja_evento (caja_id, accion, detalle, fecha, usuario_id)
    SELECT id, 'CAMBIO_CODIGO', codigo + ' -> ENDO · Endoscopias', @ahora, @usuario FROM quirofano_caja WHERE id = @origen;
    UPDATE quirofano_caja SET codigo = 'ENDO', nombre = N'Endoscopias', servicio = N'Anestesiología / Endoscopias' WHERE id = @origen;

    INSERT INTO quirofano_caja (codigo, nombre, servicio, activa, creada_en, usuario_id)
    VALUES ('IMA', N'Imagen', N'Anestesiología / Imagen', 1, @ahora, @usuario);
    SET @nueva = SCOPE_IDENTITY();
    INSERT INTO quirofano_caja_contenido (caja_id, medicamento_clave, cantidad, orden, aparte, descripcion)
    SELECT @nueva, medicamento_clave, cantidad, orden, aparte, descripcion FROM quirofano_caja_contenido WHERE caja_id = @origen;
    INSERT INTO quirofano_caja_evento (caja_id, accion, detalle, fecha, usuario_id)
    VALUES (@nueva, 'ALTA', 'Copia del listado de Endoscopias', @ahora, @usuario);
END
