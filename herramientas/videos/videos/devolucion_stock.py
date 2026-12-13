"""Video 9 · Abasto e inventario: Devolución de stock (alta). No termina el alta (se puede volver a grabar)."""
from comun import Video

with Video("09-devolucion-de-stock", titulo="Devolución de stock (alta)", modulo="Farmacia · Abasto e inventario") as v:
    v.ir("/farmacia")
    v.decir("En este video vas a regresar medicamento al inventario de Farmacia: lo que vuelve de Ventanilla, Quimioterapia u Hospitalización.")
    v.clic("nav >> text=Abasto e inventario")
    v.clic("nav >> text=Devolución de stock", pausa=1500)
    v.decir("Hay dos formas. Uno: con paciente. Busca lo que se le surtió por fechas, paciente, expediente o receta.",
            en="text=1. Con paciente")
    v.clic("main button:text-is('Buscar')", pausa=2000)  # sin filtro: los surtidos de hoy
    v.decir("Aparece lo que se le entregó. Con Elegir lo que regresó marcas las piezas que vuelven.",
            en=v.page.locator("main button:has-text('Elegir lo que regresó')").first)
    v.decir("Dos: sin paciente. Si no sabes de qué paciente es, agrégalo por clave.", en="text=2. Sin paciente")
    v.decir("En Lo que regresa ves la lista completa de lo que vas a regresar.", en="text=3. Lo que regresa")
    v.decir("Escribe por qué regresa, por ejemplo: alta del paciente, o cambio de tratamiento.",
            en="[placeholder='Ej. alta del paciente, cambio de tratamiento, sobró del stock']")
    v.decir("Da clic en Verificar, revisa, y termina. Sale la hoja de alta para firmar.", en="button:has-text('Verificar')")
    v.decir("A la derecha, en Altas de hoy, queda todo lo regresado en el día.", en="text=Altas de hoy")
    v.decir("Así regresa el medicamento al inventario.")
