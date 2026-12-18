"""Video 1 · Ventanilla: Entrega con receta (paciente capturado sin Intelisis, una clave, una caja escaneada)."""
import random

from comun import Video

FOLIO = f"R-2026-{random.randint(100000, 999999)}"  # folio y expediente nuevos cada vez, para que se pueda volver a grabar
EXPEDIENTE = str(random.randint(900000, 999999))

with Video("01-ventanilla-entrega-con-receta", titulo="Entrega con receta", modulo="Farmacia · Ventanilla") as v:
    v.page.on("dialog", lambda d: d.accept())
    v.ir("/farmacia")
    v.decir("Hola. En este video vas a aprender a registrar la entrega de una receta en Ventanilla.")
    v.decir("En el menú de la izquierda abre Ventanilla y entra a Entrega con receta.")
    v.clic("nav >> text=Ventanilla")
    v.clic("text=Entrega con receta")
    v.decir("Son tres pasos: el paciente y su receta, escanear las cajas, y confirmar.")

    v.decir("Primero busca al paciente. Puedes buscarlo por expediente, nombre, CURP o el folio de la receta.", en="text=Buscar al paciente por")
    v.escribir("#paciente", EXPEDIENTE)
    v.clic("button:has-text('Buscar')")
    v.decir("Normalmente aquí aparece el paciente con sus recetas de Intelisis. "
            "Si Intelisis no responde, como en este ejemplo, captura el nombre tal como viene en la receta y da clic en Usar.",
            en="#nombre-manual")
    v.escribir("#nombre-manual", "MARIA LOPEZ RUIZ")
    v.clic("button:has-text('Usar')")

    v.decir("Escribe el folio de la receta en papel.", en="#folio")
    v.escribir("#folio", FOLIO)
    v.decir("Ahora agrega las claves que indicó el médico. Basta con escribir unos números de la clave.")
    v.escribir("[placeholder='Busca por clave o nombre']", "0101")
    v.clic(v.page.locator("li, button", has_text="010.000.0101.00").first)
    v.decir("Escribe cuántas piezas indicó el médico y da clic en Agregar.", en="[placeholder='Piezas indicadas']")
    v.escribir("[placeholder='Piezas indicadas']", "60")  # más de una caja: queda parcial y se ve "Por periodos"
    v.clic("button:text-is('Agregar')")

    v.decir("Paso dos: pasa el lector por el código de barras de cada caja que entregas.",
            en="[placeholder='Escanea el código de la caja y presiona Enter']")
    v.escribir("[placeholder='Escanea el código de la caja y presiona Enter']", "7501008491012", enter=True, pausa=1200)
    v.decir("SICOMED toma solo el lote que caduca primero. Esa es la regla FEFO: si escaneas una caja de otro lote, el sistema no la deja salir.",
            en="text=Regla FEFO")

    v.decir("Paso tres: revisa el resumen. Dice cuánto pide la receta, cuánto diste y cuánto falta.", en="text=Resumen de la receta")
    periodos = v.page.locator("button:has-text('Por periodos')")
    if periodos.count():
        v.decir("Si das menos de lo que pide, elige el motivo. Si el médico indicó surtir por bloques, por ejemplo cada dos meses, "
                "da clic en Por periodos: no cuenta como faltante.", en=periodos.first)
        v.clic(periodos.first, pausa=900)
        v.decir("Elige el periodo: TX 2 meses, TX 1 mes o TX 3 meses. Si es otro caso, da clic en Otro y escríbelo.",
                en=v.page.locator("button:text-is('TX 2 meses')").first)
        v.clic(v.page.locator("button:text-is('TX 2 meses')").first, pausa=700)
    v.decir("Si el medicamento se entregó otro día, cambia aquí la fecha del surtido. Si no, déjala como está.", en="input[name='fechaSurtido']")
    v.decir("Cuando todo esté completo, da clic en Confirmar entrega.", en="button:has-text('Confirmar entrega')")
    v.clic("button:has-text('Confirmar entrega')", pausa=1500)
    v.decir("Listo. La entrega quedó guardada y se descontó del inventario de Farmacia. "
            "Desde aquí puedes imprimir la hoja de baja para que el paciente la firme.", en="button:has-text('Imprimir hoja de baja')")
    v.decir("Así de fácil. En el siguiente video veremos qué hacer cuando una receta no se puede surtir completa.")
