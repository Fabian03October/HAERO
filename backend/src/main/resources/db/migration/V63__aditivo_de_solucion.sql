-- Hospitalización: lo que se surte como aditivo de una solución indicada (ej. cloruro de potasio para la Hartmann).
-- Se da de baja la clave surtida; aquí queda de qué solución salió.
ALTER TABLE farmacia_receta_clave ADD aditivo_de VARCHAR(30) NULL;
