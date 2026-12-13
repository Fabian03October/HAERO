"""Video 7 · Abasto e inventario: Solicitudes a Almacén. Arma un carrito sin enviarlo (se puede volver a grabar)."""
from comun import Video

with Video("07-solicitudes-a-almacen", titulo="Solicitudes a Almacén", modulo="Farmacia · Abasto e inventario") as v:
    v.ir("/farmacia")
    v.decir("En este video vas a pedir medicamento a Almacén.")
    v.clic("nav >> text=Abasto e inventario")
    v.clic("nav >> text=Solicitudes a Almacén", pausa=1500)
    v.decir("Tú haces el pedido; Almacén elige el lote y lo despacha.")
    buscador = "[placeholder='Busca por clave, parte de la clave o nombre, o escanea la caja']"
    v.decir("En el buscador escribe parte de la clave, por ejemplo cero ciento uno, o parte del nombre. También puedes escanear una caja.",
            en=buscador)
    v.escribir(buscador, "0101", pausa=1500)
    v.decir("Elige el medicamento de la lista. Con las flechas del teclado te mueves, y con Enter lo agregas.")
    v.page.keyboard.press("ArrowDown")
    v.pausa(0.5)
    v.page.keyboard.press("Enter")
    v.pausa(1.5)
    v.decir("Elige si pides por cajita o por caja grande, y con menos y más eliges cuántas. Agregar lo pasa al carrito.")
    v.decir("En el carrito ves lo que llevas pedido. Puedes cambiar cantidades o quitar con la equis.", en="text=Carrito")
    v.decir("Si alguien ya pidió esa clave y Almacén no la ha surtido, SICOMED te avisa para no pedirla dos veces.")
    v.decir("Cuando esté completo, da clic en Enviar pedido a Almacén.", en="button:has-text('Enviar pedido a Almacén')")
    v.decir("Abajo, en Pedidos de Farmacia, ves cómo va cada pedido: pendiente, parcial o atendido.", en="text=Pedidos de Farmacia")
    v.decir("Así de fácil se pide a Almacén.")
