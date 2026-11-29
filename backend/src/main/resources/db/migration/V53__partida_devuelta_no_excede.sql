-- Segunda protección (la primera es el bloqueo de la entrega al registrar una devolución):
-- lo devuelto de una partida nunca es negativo ni mayor que lo entregado.
-- WITH NOCHECK: no revisa los renglones que ya existen (para que la migración no falle por un dato viejo),
-- pero sí se cumple en todo lo que se guarde o cambie desde ahora.
ALTER TABLE farmacia_entrega_partida WITH NOCHECK ADD CONSTRAINT CK_farmacia_entrega_partida_devueltas
    CHECK (piezas_devueltas >= 0 AND piezas_devueltas <= piezas);
