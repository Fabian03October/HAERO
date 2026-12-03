-- Hospitalización: en qué cierre de carrito entró cada entrega, para imprimir al finalizar solo lo de ese carrito
-- (la hoja del paciente junta todo el día; una urgencia no debe volver a imprimir lo de la mañana).
ALTER TABLE farmacia_entrega ADD cierre_carrito DATETIME2 NULL;
