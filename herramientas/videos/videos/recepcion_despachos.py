"""Video 8 · Abasto e inventario: Recepción de despachos (solo consulta)."""
from comun import Video

with Video("08-recepcion-de-despachos", titulo="Recepción de despachos", modulo="Farmacia · Abasto e inventario") as v:
    v.ir("/farmacia")
    v.decir("En este video vas a ver cómo se recibe lo que despacha Almacén.")
    v.clic("nav >> text=Abasto e inventario")
    v.clic("nav >> text=Recepción de despachos", pausa=1500)
    v.decir("Aquí confirmas lo que realmente llegó de Almacén. Hasta que lo confirmas, no suma a las existencias de Farmacia.")
    v.decir("A la izquierda está la lista de despachos por recibir. Elige el que llegó.", en="text=Despachado por Almacén")
    v.decir("Puedes buscar por folio, clave o medicamento.", en="[placeholder='Buscar por folio, clave o medicamento']")
    v.decir("Al elegirlo, revisa cada medicamento y escanea las cajas. Si algo no llegó o llegó de más, anota la diferencia con su motivo.",
            en="text=Elige un despacho")
    v.decir("Las cantidades vienen en cajas. Al recibir, SICOMED las pasa a piezas solo.")
    v.decir("Termina con Confirmar recepción. En ese momento se suma al inventario de Farmacia.")
    v.decir("Recuerda: lo que no confirmas, no existe en Farmacia.")
