-- Permisos especiales por usuario (subroles), además de su rol. Los asigna el Administrador.
-- Por ejemplo, la jefa de Almacén (química) ve el CPM y los reportes de jefatura; el resto de Almacén no.
CREATE TABLE usuario_permiso (
    usuario_id BIGINT NOT NULL CONSTRAINT FK_usuario_permiso_usuario REFERENCES usuario(id),
    permiso VARCHAR(40) NOT NULL,
    CONSTRAINT PK_usuario_permiso PRIMARY KEY (usuario_id, permiso)
);
