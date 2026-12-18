"""Video 10 · Abasto e inventario: Existencias (solo consulta)."""
from comun import Video

with Video("10-existencias", titulo="Existencias", modulo="Farmacia · Abasto e inventario") as v:
    v.ir("/farmacia")
    v.decir("En este video vas a consultar lo que hay en Farmacia.")
    v.clic("nav >> text=Abasto e inventario")
    v.clic("nav >> text=Existencias", pausa=1500)
    v.decir("Aquí está lo que hay en Farmacia por clave, lote y caducidad. Es independiente del inventario de Almacén.")
    v.decir("Con este botón sacas el reporte de inventario en PDF para imprimir.", en="button:has-text('Reporte de inventario (PDF)')")
    v.decir("Y con este, el mismo reporte en Excel, con filtros.", en="button:has-text('Reporte de inventario (Excel)')")
    v.decir("Los filtros te dejan ver todo, lo que sale primero, lo que está por caducar, y lo vencido.",
            en="main button:has-text('Por caducar')")
    v.clic("main button:has-text('Por caducar')", pausa=1500)
    v.decir("Lo próximo a caducar también lo puedes descargar en Excel.", en="button:has-text('Reporte de próximos a caducar')")
    buscador = "[placeholder='Buscar por clave, medicamento, lote o código de barras, o escanear la caja']"
    v.clic("main button:has-text('Todos')", pausa=1000)
    v.decir("Busca por clave, medicamento, lote o código de barras. También puedes escanear la caja.", en=buscador)
    v.escribir(buscador, "0101", pausa=1500)
    v.decir("En cada lote ves el estante donde está. Si lo cambias de lugar, da clic en Cambiar.",
            en=v.page.locator("main button:text-is('Cambiar')").first)
    v.decir("Sale primero marca el lote que debes entregar antes, porque caduca primero.")
    v.decir("Si el lote, la caducidad o las piezas se capturaron mal, da clic en Corregir. Queda el antes y el después, quién, cuándo y por qué.",
            en=v.page.locator("main button:text-is('Corregir')").first)
    v.decir("Y Dar de baja es para daños y extravíos de ese lote.", en=v.page.locator("main button:text-is('Dar de baja')").first)
    v.decir("Así sabes siempre qué hay, dónde está, y qué debe salir primero.")
