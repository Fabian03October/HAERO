"""Video 2 · Ventanilla: Recetas parciales (solo consulta; usa las recetas PRUEBA-… del local)."""
from comun import Video

with Video("02-ventanilla-recetas-parciales", titulo="Recetas parciales", modulo="Farmacia · Ventanilla") as v:
    v.ir("/farmacia")
    v.decir("En este video vas a ver qué pasa con las recetas que no se pudieron surtir completas.")
    v.clic("nav >> text=Ventanilla")
    v.clic("text=Recetas parciales")
    v.decir("Aquí aparecen las recetas que se surtieron en parte, y las que no se pudieron surtir porque no había medicamento.")

    v.decir("Arriba están los filtros: todas, solo las parciales, o solo las no dispensadas. El número dice cuántas hay.",
            en="button:has-text('Parciales')")
    v.clic("button:has-text('Parciales')")
    v.decir("También puedes buscar por folio, expediente, nombre del paciente o clave.",
            en="[placeholder='Buscar por folio, expediente, paciente o clave']")

    v.decir("Da clic en una receta para ver su detalle.", en="tbody tr")
    v.clic("tbody tr", pausa=1200)
    v.decir("A la derecha ves lo que ya se entregó de cada clave y lo que todavía falta.", en="text=Detalle")

    v.decir("Abajo están las claves más pendientes: los medicamentos que más faltan en Farmacia. "
            "Te sirve para saber qué pedir a Almacén.", en="text=Claves más pendientes")

    v.decir("Cuando ya hay medicamento, da clic en Completar entrega. Te lleva a Entrega con receta con el mismo folio, "
            "ligada a la receta original, para surtir solo lo que falta.", en="text=Completar entrega")
    v.decir("También puedes entrar tú a Entrega con receta y escribir el mismo folio: SICOMED la liga sola.")
    v.decir("Así siempre sabes qué le quedó pendiente a cada paciente.")
