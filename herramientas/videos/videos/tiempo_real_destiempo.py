"""Video 16 · Surtir en tiempo real y a destiempo (otro día). No guarda nada."""
from comun import Video

with Video("16-tiempo-real-y-destiempo", titulo="Surtir en tiempo real y a destiempo", modulo="Farmacia") as v:
    v.ir("/farmacia")
    v.decir("En este video vas a ver la diferencia entre registrar en tiempo real y registrar a destiempo.")
    v.decir("Tiempo real es lo normal: registras en SICOMED en el momento en que entregas, escaneando las cajas. "
            "Así el inventario siempre es el que hay en el estante.")
    v.decir("A destiempo es cuando entregaste y no lo registraste ese día: por ejemplo, se fue la luz, no había red, "
            "o fue una urgencia. Se registra después, pero con la fecha real en que se entregó.")

    v.decir("En Ventanilla, al final de la entrega, está la fecha del surtido. Cámbiala solo si lo entregaste otro día.")
    v.clic("nav >> text=Ventanilla")
    v.clic("nav >> text=Entrega con receta", pausa=1500)
    v.decir("Es esta. No puede ser una fecha futura ni de otro año.", en="input[name='fechaSurtido']")

    v.decir("En Hospitalización, el carrito tiene su fecha.")
    v.clic("nav >> text=Atención en piso")
    v.clic("nav >> text=Hospitalización", pausa=1500)
    v.clic("button:has-text('🛒 Surtir')", pausa=1500)
    v.clic("main button:has-text('Surtir a todos')", pausa=2500)
    v.decir("Si todo el carrito se surtió otro día, cambia aquí la fecha. Aplica a todo lo que surtas en este carrito.",
            en="label.fecha-carrito")
    v.decir("Si solo una cama o un medicamento fue otro día, usa el botón de tres puntos: Cambiar fecha de la cama, "
            "o Cambiar fecha en el renglón.")
    v.decir("Y si el carrito del día ya se terminó, lo que surtas después sale como Carrito de urgencia: "
            "se suma a la misma baja del día.")

    v.decir("En Quimioterapia, la fecha del surtido aparece en la confirmación, antes de Sí, registrar.")

    v.decir("Si ya registraste algo con la fecha equivocada, corrígelo en Hojas de baja, con Cambiar fecha.")
    v.clic("nav >> text=Consultas y cierre")
    v.clic("nav >> text=Hojas de baja", pausa=1500)
    v.page.fill("input[name=desde]", "2026-12-12")  # día con surtidos de prueba
    v.page.fill("input[name=hasta]", "2026-12-12")
    v.clic("main button:text-is('Buscar')", pausa=1500)
    v.decir("Está en cada renglón.", en=v.page.locator("main button:has-text('Cambiar fecha')").first)

    v.decir("Por último, en Baja en Intelisis, el aviso de arriba te dice qué días todavía falta dar de baja. "
            "Si registraste algo a destiempo en un día que ya diste de baja, revisa ese día otra vez.")
    v.clic("nav >> text=Baja en Intelisis", pausa=2000)
    v.decir("Regla de oro: siempre que puedas, en tiempo real. Si no se pudo, a destiempo, pero con la fecha real.")
