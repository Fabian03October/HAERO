package com.example.backend.farmacia.service;

import com.example.backend.almacen.service.ServicioMovimientosEspeciales;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * El lote se entrega hasta el final de su último día; a las 00:00 del siguiente pasa solo a Caducados y mermas (Farmacia) y al
 * apartado de caducados (Almacén). También al arrancar, por si el servidor estaba apagado a medianoche.
 */
@Component
public class CaducosAutomaticos {

    private static final Logger log = LoggerFactory.getLogger(CaducosAutomaticos.class);

    private final ServicioInventarioFarmacia farmacia;
    private final ServicioMovimientosEspeciales almacen;

    public CaducosAutomaticos(ServicioInventarioFarmacia farmacia, ServicioMovimientosEspeciales almacen) {
        this.farmacia = farmacia;
        this.almacen = almacen;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Scheduled(cron = "0 0 0 * * *")
    public void darDeBaja() {
        try {
            int lotes = farmacia.bajasAutomaticasPorCaducidad();
            almacen.apartarVencidos();
            if (lotes > 0) log.info("Caducados: {} lotes de Farmacia dados de baja automáticamente.", lotes);
        } catch (RuntimeException e) {
            // Se vuelve a intentar al abrir la pantalla o a la siguiente medianoche.
            log.warn("No se pudieron dar de baja los caducados: {}", e.getMessage());
        }
    }
}
