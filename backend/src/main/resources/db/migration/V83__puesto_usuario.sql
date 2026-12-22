-- HU56: además de su área (el rol de siempre: Farmacia, Almacén, Supervisión, Admin), cada usuario tiene un puesto,
-- que decide qué puede hacer. Los que ya existen quedan como Despachador: conservan exactamente lo que hoy pueden hacer.
ALTER TABLE usuario ADD puesto VARCHAR(30) NOT NULL CONSTRAINT DF_usuario_puesto DEFAULT 'DESPACHADOR';
GO
ALTER TABLE usuario ADD CONSTRAINT CK_usuario_puesto CHECK (puesto IN
    ('JEFE_GENERAL', 'JEFA_AREA', 'DESPACHADOR', 'AUXILIAR_AUDITORIA', 'AUXILIAR_TRANSPARENCIA', 'AUXILIAR_CONTABILIDAD'));
