"""Video 19 · Reportes: cuáles hay, dónde se descargan y para qué sirven. Solo señala los botones (no descarga)."""
from comun import Video

with Video("19-reportes", titulo="Reportes: cuáles hay y para qué sirven", modulo="Farmacia") as v:
    v.ir("/farmacia")
    v.decir("En este video vas a ver todos los reportes de Farmacia: dónde está cada uno y para qué sirve. "
            "Los de PDF se imprimen; los de Excel son para trabajar los datos en la computadora.")

    v.ir("/farmacia/inventario/existencias")
    v.decir("En Existencias hay dos.", en="text=Existencias de Farmacia")
    v.decir("Reporte de inventario, en PDF: todo lo que hay en Farmacia por clave, lote y caducidad. "
            "Sirve para un conteo o para entregar cuentas.", en="button:has-text('Reporte de inventario (PDF)')")
    v.decir("Reporte de próximos a caducar, en Excel: lo que caduca pronto. Sirve para sacarlo primero "
            "y para avisar a tiempo.", en="button:has-text('Reporte de próximos a caducar')")

    v.ir("/farmacia/inventario/bajas")
    v.decir("En Caducados y mermas, el Reporte PDF trae espacio para firmas y sello: es el que se entrega con el acta. "
            "También está en Excel.", en="button:has-text('Reporte PDF')")

    v.ir("/farmacia/hojas-baja")
    v.decir("En Hojas de baja está el censo: todo lo surtido en un periodo, por área y por usuario. "
            "En Excel o en PDF. Sirve para saber cuánto se entregó y a quién.", en="button:has-text('Censo (Excel)')")
    v.decir("Y en cada renglón puedes volver a imprimir su hoja de baja, por si se perdió o falta una firma.")

    v.ir("/farmacia/baja-intelisis")
    v.decir("En Baja en Intelisis, el resumen del día se imprime o se descarga en Excel. "
            "Es lo que se captura en Intelisis como Consumo Farmacia.", en="button:has-text('Descargar Excel')")

    v.ir("/farmacia/trazabilidad")
    v.decir("En Trazabilidad, cuando buscas un lote, puedes descargar su recorrido en PDF o Excel. "
            "Sirve ante una alerta sanitaria: a quién se le entregó ese lote.")

    v.ir("/farmacia/quirofano/catalogo")
    v.decir("En Quirófano, cada caja tiene su vale en PDF o Excel: el listado de lo que debe traer.",
            en=v.page.locator("main :text-is('Vale PDF')").first)

    v.ir("/farmacia/solicitudes")
    v.decir("En Solicitudes a Almacén, cada pedido tiene su vale para imprimir o en Excel: es el comprobante del pedido.",
            en="text=Pedidos de Farmacia")

    v.ir("/farmacia/quimioterapia")
    v.decir("En Quimioterapia, Imprimir las de hoy saca en papel todas las solicitudes del día, "
            "y Su hoja imprime una sola.", en="button:has-text('Imprimir las de hoy')")

    v.ir("/farmacia/hospitalizacion")
    v.decir("Y en Hospitalización, en el paso uno del carrito puedes imprimir las indicaciones de los pacientes, "
            "y al finalizar salen las hojas de baja.")
    v.decir("Regla fácil: si lo vas a firmar o archivar, PDF. Si lo vas a revisar o sumar, Excel.")
