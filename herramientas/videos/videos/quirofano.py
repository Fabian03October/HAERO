"""Video 6 · Atención en piso: Quirófano (cajas y catálogo).

Usa las cajas de prueba del local: CAJA-006 en Farmacia (incompleta) y la primera caja que está en quirófano.
No guarda nada (solo señala los botones que guardan), para que se pueda volver a grabar.
"""
from comun import Video

with Video("06-quirofano-cajas", titulo="Quirófano: cajas de anestesia", modulo="Farmacia · Atención en piso") as v:
    v.ir("/farmacia")
    v.decir("En este video vas a ver cómo se arman, entregan y reciben las cajas de quirófano.")
    v.clic("nav >> text=Atención en piso")
    v.clic("nav >> text=Quirófano: cajas", pausa=1500)
    v.decir("Cada caja tiene un código de barras y un listado fijo de medicamentos. "
            "Solo lo que se usó en la cirugía se da de baja al paciente.")
    v.decir("Abajo ves las cajas que están en quirófano y faltan por regresar, y los vales de las que ya volvieron.",
            en="text=Cajas en quirófano")

    v.decir("Para armar una caja, escanea el código pegado en ella.", en="#codigo-caja")
    v.escribir("#codigo-caja", "CAJA-006", enter=True, pausa=2000)
    v.decir("SICOMED muestra los pasos: escanear, reponer, entregar y recibir.", en="text=Contenido de la caja")
    v.decir("En el contenido ves cuánto debe traer cada medicamento, cuánto trae, sus lotes, y si está completo o le falta.")
    v.decir("Paso dos: reponer. SICOMED te dice exactamente qué tomar del estante, el lote que caduca primero y en qué estante está.",
            en="text=Reponer la caja")
    v.decir("Cuando lo metas a la caja, da clic en Ya lo metí: reponer caja. Si no hay existencia, la caja puede salir incompleta.",
            en="button:has-text('Ya lo metí: reponer caja')")

    v.decir("Paso tres: entregar con el vale del turno. Elige el turno, la sala y el anestesiólogo que la recibe.",
            en="text=Vale del turno")
    v.page.select_option("#turno", index=1)
    v.page.select_option("#medico-lista", index=1)
    v.pausa(0.8)
    v.decir("Si la caja sale incompleta, escribe por qué. Por ejemplo: sin existencia en Farmacia.",
            en="#motivo-incompleta")
    v.clic("button:has-text('Usar \"Sin existencia en Farmacia\"')")
    v.decir("Revisa con el médico el contenido, marca la casilla, y da clic en Entregar caja.",
            en="button:has-text('Entregar caja')")

    recibir = v.page.locator("main button:text-is('Recibir')").first
    v.decir("Cuando la caja regresa, búscala en Cajas en quirófano y da clic en Recibir. También puedes escanearla otra vez.",
            en=recibir)
    v.clic(recibir, pausa=2000)
    v.decir("Paso cuatro: marca qué regresó. Si no se usó nada, da clic en Todo regresó. "
            "Si no, escribe cuántas piezas regresaron de cada medicamento.", en="text=¿Qué regresó en la caja?")
    v.decir("Lo que se usó se asigna al paciente. Al terminar, da clic en Recibir caja.",
            en="button:has-text('Recibir caja')")
    v.decir("Al final del turno, da clic en Terminar el día. Junta lo usado para la baja del día en Intelisis.",
            en="button:has-text('Terminar el día')")

    v.clic("nav >> text=Quirófano: catálogo", pausa=1500)
    v.decir("En Quirófano: catálogo está el listado de cada caja. Se da de alta una sola vez "
            "y cambiarlo pide una justificación. Normalmente solo se consulta.")
    v.decir("Aquí también puedes descargar el vale de cada caja en PDF o Excel.")
    v.decir("Así funcionan las cajas de quirófano: escanear, reponer, entregar y recibir.")
