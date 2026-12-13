"""Video 12 · Consultas y cierre: Hojas de baja (solo consulta)."""
from comun import Video

with Video("12-hojas-de-baja", titulo="Hojas de baja", modulo="Farmacia · Consultas y cierre") as v:
    v.ir("/farmacia")
    v.decir("En este video vas a buscar y reimprimir hojas de baja.")
    v.clic("nav >> text=Consultas y cierre")
    v.clic("nav >> text=Hojas de baja", pausa=1500)
    v.decir("Aquí está el historial de todo lo surtido: Ventanilla, Hospitalización, Quimioterapia y Quirófano.")
    v.decir("Elige el periodo con Desde y Hasta.", en="input[name=desde]")
    v.decir("Puedes filtrar por área y por usuario, es decir, quién surtió.", en="select[name=area]")
    v.decir("O busca por paciente, expediente o receta. Luego da clic en Buscar.", en="input[name=buscar]")
    v.clic("main button:text-is('Buscar')", pausa=1500)
    v.decir("En cada renglón está el botón para volver a imprimir su hoja de baja.",
            en=v.page.locator("main button:has-text('Hoja de baja')").first)
    v.decir("Si marcas varios, puedes imprimirlos juntos.", en="button:has-text('Imprimir seleccionadas')")
    v.decir("Y el censo del periodo lo descargas en Excel o en PDF.", en="button:has-text('Censo (Excel)')")
    v.decir("Así encuentras cualquier hoja, aunque sea de otro día.")
