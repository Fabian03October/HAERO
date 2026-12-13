"""Video 18 · Preguntas frecuentes (Ventanilla y Hospitalización). Una tarjeta por pregunta. No guarda nada.

Usa la cama Hclin-AIS5 (tiene pacientes que ya salieron en los últimos 15 días) y el día 12/12/2026 con surtidos de prueba.
"""
from comun import Video

CAMA_CON_EGRESADOS = "Hclin-AIS5"
DIA_CON_SURTIDOS = "2026-12-12"


def al_carrito(v):
    v.ir("/farmacia/hospitalizacion")
    v.clic("button:has-text('🛒 Surtir')", pausa=1500)
    v.clic("main button:has-text('Surtir a todos')", pausa=2500)


with Video("18-preguntas-frecuentes", titulo="Preguntas frecuentes", modulo="Farmacia") as v:
    v.ir("/farmacia")
    v.decir("En este video contestamos las preguntas que más nos hacen. Cada pregunta empieza con su tarjeta, "
            "para que la encuentres rápido.")

    # 1 ---------------------------------------------------------------------------------------------
    v.capitulo("Pregunta 1", "¿Cómo registro una entrega de días atrás?",
               "Pregunta uno. Un paciente de Ventanilla se llevó su medicamento el día cuatro, y hoy es doce. ¿Cómo lo registro?")
    v.ir("/farmacia/dispensacion/nueva")
    v.decir("Haz la entrega igual que siempre: paciente, receta y cajas.")
    v.decir("Antes de confirmar, cambia la fecha del surtido al día en que de verdad se entregó: el cuatro.",
            en="input[name='fechaSurtido']")
    v.page.fill("input[name='fechaSurtido']", "2026-12-04")
    v.pausa(1)
    v.decir("Si ese día ya se había dado de baja en Intelisis, revisa ese día otra vez en Baja en Intelisis, "
            "porque esta entrega es nueva.")

    # 2 ---------------------------------------------------------------------------------------------
    v.capitulo("Pregunta 2", "¿Cómo registro medicamento que me regresaron?",
               "Pregunta dos. Me regresaron medicamento que ya había entregado. ¿Cómo lo registro? Depende del área.")
    v.ir("/farmacia/dispensacion/devoluciones")
    v.decir("Si es de Ventanilla, aquí, en Devoluciones: buscas la entrega y escaneas la caja que regresa.",
            en="text=Busca la entrega")
    v.ir("/farmacia/hospitalizacion")
    v.clic("button:has-text('Surtidos del día')", pausa=1500)
    v.page.fill("input[aria-label='Día']", DIA_CON_SURTIDOS)
    v.pausa(2)
    v.decir("Si es de Hospitalización, entra a Surtidos del día, elige el día en que se surtió, "
            "y en el paciente da clic en Devolver medicamento.",
            en=v.page.locator("button:has-text('Devolver medicamento')").first)
    v.decir("Si todavía no finalizas el carrito, es más fácil: en el renglón, botón de tres puntos, Sacar.")
    v.ir("/farmacia/inventario/altas")
    v.decir("Si es de Quimioterapia, o no sabes de qué paciente es, usa Devolución de stock: con paciente, o por clave.",
            en="text=1. Con paciente")
    v.ir("/farmacia/quirofano/cajas")
    v.decir("Y si es de Quirófano, se registra al recibir la caja: escribes cuántas piezas regresaron de cada medicamento.",
            en=v.page.locator("main button:text-is('Recibir')").first)

    # 3 ---------------------------------------------------------------------------------------------
    v.capitulo("Pregunta 3", "Paciente internado que cambió de cama: ¿cómo surto días anteriores?",
               "Pregunta tres. Un paciente sigue internado pero cambió de cama, y le debo lo del día cuatro. ¿Cómo lo surto?")
    al_carrito(v)
    v.decir("SICOMED sigue al paciente, no a la cama. Búscalo en la cama donde está ahora. "
            "Si no sabes dónde está, usa Buscar paciente en todas las áreas.")
    historial = v.page.locator("button[title^='Historial: agrega a esta tarjeta']").first
    v.decir("En su tarjeta da clic en el reloj, el Historial.", en=historial)
    v.clic(historial, pausa=2000)
    v.decir("Aquí está todo lo que le indicaron, día por día. Elige lo del día que se le debe: "
            "se agrega a su tarjeta con esa fecha. Luego lo escaneas, y das Finalizar como siempre.")
    v.clic(".modal button:text-is('⊗')", pausa=800)

    # 4 ---------------------------------------------------------------------------------------------
    v.capitulo("Pregunta 4", "¿Cómo surto todo un servicio de Hospitalización?",
               "Pregunta cuatro. ¿Cómo surto todo un servicio de Hospitalización de una vez?")
    v.ir("/farmacia/hospitalizacion")
    v.decir("En el mapa elige el área, y da clic en Surtir.", en="button:has-text('🛒 Surtir')")
    v.clic("button:has-text('🛒 Surtir')", pausa=1500)
    v.decir("No marques a nadie, y da clic en Surtir a todos. Así salen todos los pacientes del área.",
            en="main button:has-text('Surtir a todos')")
    v.clic("main button:has-text('Surtir a todos')", pausa=2500)
    v.decir("Escanea, o usa S.S.E. si la caja no trae código. Al terminar, Finalizar, y Surtir e imprimir.",
            en="button:text-is('Finalizar')")
    v.decir("El folio de la baja por volumen, el que se captura en Intelisis, queda en Surtidos del día.")

    # 5 ---------------------------------------------------------------------------------------------
    v.capitulo("Pregunta 5", "Paciente que ya se dio de alta: ¿cómo registro lo que consumió?",
               "Pregunta cinco. El paciente ya se dio de alta y no registré lo que consumió. ¿Qué hago?")
    v.ir("/farmacia/hospitalizacion")
    v.decir("Da clic en la cama donde estuvo.", en=f"main button:has-text('{CAMA_CON_EGRESADOS}')")
    v.clic(f"main button:has-text('{CAMA_CON_EGRESADOS}')", pausa=2000)
    v.decir("Abajo dice: Estuvieron en esta cama. Ahí salen los pacientes que se fueron en los últimos quince días. "
            "Da clic en el paciente.", en="text=Estuvieron en esta cama")
    v.clic(v.page.locator("button.anterior").first, pausa=2500)
    v.decir("Se abre su historial. Marca Surtir en lo que consumió y escribe las piezas.",
            en=v.page.locator(".modal label.check").first)
    v.decir("Abajo eliges el día en que lo consumió, y das clic en Registrar. Todo sale junto en la hoja de ese día.")

    # 6 ---------------------------------------------------------------------------------------------
    v.capitulo("Pregunta 6", "El médico escribió mal la clave: ¿qué hago?",
               "Pregunta seis. El médico escribió mal la clave. ¿Qué hago?")
    v.ir("/farmacia/hospitalizacion")
    v.clic(f"main button:has-text('{CAMA_CON_EGRESADOS}')", pausa=2000)
    v.clic(v.page.locator("button.anterior").first, pausa=2500)
    menu = v.page.locator(".modal summary:text-is('⋯')").first
    v.decir("Para un paciente que ya se fue, o para días anteriores: en su historial, botón de tres puntos.", en=menu)
    v.clic(menu, pausa=800)
    v.decir("Ahí está Cambiar clave. SICOMED te pregunta si el cambio es solo para este paciente, o para todos.",
            en=".modal >> text=Cambiar clave")
    v.page.keyboard.press("Escape")
    v.clic(".modal button:text-is('⊗')", pausa=800)
    al_carrito(v)
    v.decir("Para un paciente internado, lo de hoy: en el carrito, botón de tres puntos del renglón, Cambiar clave.")

    # 7 ---------------------------------------------------------------------------------------------
    v.capitulo("Pregunta 7", "¿Cómo agrego un aditivo a una solución?",
               "Pregunta siete. ¿Cómo agrego un aditivo a una solución?")
    al_carrito(v)
    v.decir("Si el paciente está internado y es de hoy: en el carrito, en el renglón de la solución, "
            "botón de tres puntos, Surtir aditivo.")
    v.decir("Si es de días anteriores, aunque haya cambiado de cama: abre su Historial con el reloj, "
            "botón de tres puntos, y más Aditivo. Eliges el día en que se dio.",
            en=v.page.locator("button[title^='Historial: agrega a esta tarjeta']").first)
    v.decir("Y si el paciente ya se fue: en su historial, más Aditivo. Se guarda junto con Registrar, en la misma hoja.")
    v.decir("Esas son las preguntas frecuentes. Si tienes otra, pregúntale a tu jefe de turno.")
