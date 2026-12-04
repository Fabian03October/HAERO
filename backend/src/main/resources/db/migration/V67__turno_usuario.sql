-- Turno de cada usuario. Los que ya existen quedan sin turno hasta que el administrador lo asigne.
ALTER TABLE usuario ADD turno VARCHAR(15) NULL
    CONSTRAINT CK_usuario_turno CHECK (turno IN ('MATUTINO', 'VESPERTINO', 'DIURNO'));
