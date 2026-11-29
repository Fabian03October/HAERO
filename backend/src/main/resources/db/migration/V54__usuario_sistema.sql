-- Usuario con el que el sistema registra lo automático (bajas por caducidad a las 00:00).
-- Inactivo y con una contraseña que no es un hash válido: nadie puede iniciar sesión con él.
INSERT INTO usuario (nombre_completo, nombre_usuario, correo, contrasena_hash, rol_id, activo, debe_cambiar_contrasena)
SELECT 'Sistema SICOMED (automático)', 'sistema', 'sistema@sicomed.local', '!sin-acceso', r.id, 0, 0
FROM rol r WHERE r.nombre = 'FARMACIA'
  AND NOT EXISTS (SELECT 1 FROM usuario WHERE nombre_usuario = 'sistema');
