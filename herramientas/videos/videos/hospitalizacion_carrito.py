"""Video 4 · Atención en piso: Hospitalización (mapa de camas y carrito).

Surte 1 pieza (S.S.E.) al primer paciente de Hospitalización Clínicos que tenga algo con existencia.
Los nombres que se ven son ficticios: comun.py los cambia en el navegador (la base local trae pacientes reales).
"""
from comun import Video

FILA_CON_EXISTENCIA = ".renglon[role=row]:not(:has-text('Sin existencia')):has(button:text-is('S.S.E.'))"

with Video("04-hospitalizacion-carrito", titulo="Hospitalización: mapa de camas y carrito", modulo="Farmacia · Atención en piso") as v:
    v.ir("/farmacia")
    v.decir("En este video vas a surtir medicamento a los pacientes internados con el carrito de Hospitalización.")
    v.clic("nav >> text=Atención en piso")
    v.clic("nav >> text=Hospitalización")
    v.decir("Este es el mapa de camas. Muestra quién está en cada cama y lo que cambió en Intelisis: "
            "ingresos, altas, cambios de cama, y medicamentos nuevos o suspendidos.")
    v.decir("Aquí ves hace cuánto se leyeron los datos de Intelisis. Se revisan solos cada cinco minutos.", en="text=Intelisis hace")
    v.decir("Con este buscador encuentras a un paciente en todas las áreas, por nombre, expediente o cama.",
            en="[placeholder='Buscar paciente en todas las áreas: nombre, expediente o cama']")
    v.decir("Abajo eliges el piso o servicio. El número dorado son los avisos nuevos de esa área.",
            en="main button:has-text('Hospitalización Clínicos')")
    v.decir("Los colores te dicen cómo va cada cama: pendiente, surtido, aviso nuevo, cancelado por sacar, o vacía.",
            en="text=Cancelado por sacar")

    cama = "main button:has-text('pendientes')"
    v.decir("Da clic en una cama para ver las indicaciones y los cambios de ese paciente.", en=cama)
    v.clic(cama, pausa=2500)
    v.decir("A la derecha salen sus actualizaciones. Cierra el panel con la equis.", en="text=Actualizaciones")
    v.clic("main button:text-is('⊗')")

    v.decir("Para surtir, da clic en Surtir.", en="button:has-text('🛒 Surtir')")
    v.clic("button:has-text('🛒 Surtir')", pausa=1500)
    v.decir("Paso uno: marca a qué pacientes vas a surtir. Si no marcas a nadie, salen todos. "
            "La misma selección sirve para imprimir sus indicaciones.", en="text=Paso 1")
    v.clic(v.page.locator("main input[type=checkbox]").nth(1))
    v.decir("Ahora da clic en Surtir para pasar al carrito.", en="main button:has-text('→')")
    v.clic("main button:has-text('→')", pausa=2000)

    v.decir("Este es el carrito. Por cada medicamento ves la cantidad indicada y el lote que debe salir primero.")
    v.decir("Lo normal es escanear la caja aquí: el lote se toma de la caja.",
            en="[placeholder='Escanea la caja del medicamento y presiona Enter']")
    fila = v.page.locator(FILA_CON_EXISTENCIA).first
    v.decir("Si la caja no trae código, usa S.S.E., que quiere decir surtir sin escanear. Toma el lote que caduca primero.",
            en=fila.locator("button:text-is('S.S.E.')"))
    v.clic(fila.locator("button:text-is('S.S.E.')"), pausa=1200)
    v.decir("Confirma cuántas piezas entregas. SICOMED sugiere la cantidad según la indicación.", en="text=¿Cuántas piezas?")
    v.clic("button:has-text('Meter al carrito')", pausa=1500)
    v.decir("Al meterlo al carrito se descuenta del inventario de Farmacia. Lo ves a la derecha.", en="text=🛒 Carrito")
    v.decir("En el botón de tres puntos de cada renglón tienes más opciones: sacar, surtir más, surtir aditivo, "
            "cambiar clave y cambiar fecha.", en=fila.locator("button:text-is('⋯'), summary:text-is('⋯')"))

    v.decir("Cuando termines, da clic en Finalizar.", en="button:text-is('Finalizar')")
    v.clic("button:text-is('Finalizar')", pausa=1500)
    v.decir("Revisa el resumen del carrito: cada medicamento, cuántos pacientes y cuántas piezas.", en="text=Resumen del carrito")
    v.decir("Si todo está bien, da clic en Surtir e imprimir. Si te falta algo, da clic en Seguir surtiendo.",
            en="button:has-text('Surtir y imprimir')")
    v.clic("button:has-text('Surtir y imprimir')", pausa=2500)

    v.decir("Listo. Las hojas de baja quedan guardadas y puedes reimprimirlas cuando quieras.")
    v.ir("/farmacia/hospitalizacion")
    v.decir("Si un paciente se fue o no se le aplicó el medicamento, entra a Surtidos del día "
            "y usa Devolver medicamento.", en="button:has-text('Surtidos del día')")
    v.decir("Así se surte Hospitalización: mapa, carrito, y finalizar.")
