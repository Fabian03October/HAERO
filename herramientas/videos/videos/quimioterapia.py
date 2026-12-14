"""Video 5 · Atención en piso: Quimioterapia.

Usa la solicitud 118834 del espejo local de Intelisis (Nivolumab + Difenhidramina + 2 soluciones sin existencia).
Llega hasta la confirmación y la cancela, para que se pueda volver a grabar. Los nombres se ven ficticios (comun.py).
"""
from comun import Video

SOLICITUD = "118834"

with Video("05-quimioterapia", titulo="Quimioterapia", modulo="Farmacia · Atención en piso") as v:
    v.ir("/farmacia")
    v.decir("En este video vas a surtir una solicitud de quimioterapia.")
    v.clic("nav >> text=Atención en piso")
    v.clic("nav >> text=Quimioterapia", pausa=1500)
    v.decir("Las solicitudes de Oncología Médica llegan solas desde Intelisis, con el paciente, el diagnóstico, el médico y la nota.")
    v.decir("Arriba están los contadores: las que se requieren hoy, las que están a medias, las que tienen pendientes "
            "y las surtidas hoy.", en="main button:has-text('Para hoy')")
    v.decir("Con estos filtros ves las que faltan por surtir, las de hoy, las que tienen pendientes, las ya surtidas, o el historial.",
            en="main button:has-text('Por surtir')")
    v.decir("Con Imprimir las de hoy sacas en papel todas las solicitudes del día.", en="button:has-text('Imprimir las de hoy')")
    v.decir("Cada solicitud tiene tres botones: Surtir; Su hoja, para imprimirla; y Reprogramar, si el paciente viene otro día.",
            en=v.page.locator("main button:text-is('Reprogramar')").first)

    buscador = "[placeholder='Folio de la hoja, expediente o nombre del paciente']"
    v.decir("Para encontrar una, escribe el folio de la hoja impresa, el expediente o el nombre.", en=buscador)
    v.escribir(buscador, SOLICITUD, enter=True, pausa=1500)
    v.clic(v.page.locator("main button:text-is('Surtir')").first, pausa=2500)

    v.decir("Arriba ves al paciente, el diagnóstico y la fecha en que se requiere.")
    if v.page.locator("#sin-intelisis").count():  # el espejo local corre sin Intelisis: se llena sin narrarlo
        v.page.fill("#sin-intelisis", "Revisé el expediente con Oncología")
    v.decir("A la izquierda están los medicamentos de la nota del médico. SICOMED sugiere las claves de cada uno, "
            "con lo que hay en Farmacia. Tú eliges la clave.", en="text=Medicamentos de la nota")
    v.decir("Para el nivolumab da clic en la clave. SICOMED calcula cuántos frascos se necesitan para la dosis.",
            en="main button:has-text('010.000.6109.00')")
    v.clic("main button:has-text('010.000.6109.00')", pausa=1500)
    v.decir("Al completar la dosis se abre solo el siguiente medicamento. Elige la clave de la difenhidramina.",
            en="main button:has-text('010.000.0406.00')")
    v.clic("main button:has-text('010.000.0406.00')", pausa=1500)
    v.decir("Si de un medicamento no hay existencia, márcalo como No se surte. Queda pendiente en la solicitud.",
            en="main button:has-text('No se surte (sin existencia)')")
    for _ in range(2):
        v.clic("main button:has-text('No se surte (sin existencia)')", pausa=1000)

    # Remanente: una pieza menos de nivolumab, y lo que falta sale de un frasco guardado.
    piezas = v.page.locator("main input[aria-label='Corregir piezas']").first
    nivolumab = int(piezas.input_value()) - 1
    v.decir("A veces la dosis no se completa con frascos nuevos, porque una parte sale de un frasco que ya tenían guardado. "
            "Entonces pon las piezas que sí se entregan.", en=piezas)
    piezas.fill(str(nivolumab))
    piezas.press("Enter")
    v.pausa(1.2)
    remanente = v.page.locator("main label:has-text('sale de un remanente guardado')").first
    v.decir("SICOMED te avisa cuánto falta para la dosis. Marca: El resto sale de un remanente guardado. "
            "Así ya te deja registrar, y queda anotado que esa parte salió del remanente.", en=remanente)
    v.clic(remanente, pausa=1000)

    v.decir("Paso tres: pasa las cajas por el lector, en cualquier orden. SICOMED las acomoda en su medicamento.",
            en="#escaner-surtido")
    v.escribir("#escaner-surtido", "PRUEBA-010.000.6109.00", enter=True, pausa=800)
    for codigo, veces in (("PRUEBA-010.000.6109.00", nivolumab - 1), ("PRUEBA-010.000.0406.00", 1)):
        for _ in range(veces):  # las demás cajas, como si pasaran por el lector
            v.page.fill("#escaner-surtido", codigo)
            v.page.press("#escaner-surtido", "Enter")
            v.pausa(0.6)
    v.decir("Cuando todo está escaneado, cada renglón dice Listo.", en="text=Todo escaneado")

    desecha = v.page.locator("main button:has-text('Se desecha (merma)')")
    v.decir("Si sobra parte del último frasco, elige qué se hace: se desecha como merma, o se guarda por estabilidad.",
            en=desecha.first)
    for i in range(desecha.count()):
        v.clic(desecha.nth(i), pausa=600)

    v.decir("Ahora da clic en Registrar entrega.", en="main button:has-text('Registrar entrega')")
    v.clic("main button:has-text('Registrar entrega')", pausa=1500)
    v.decir("SICOMED te muestra el resumen: lo que se entrega, el sobrante, lo que sale del remanente, y lo que no se surte con su motivo. "
            "Si está bien, da clic en Sí, registrar. Se descuenta del inventario de Farmacia.",
            en="text=¿Registrar la entrega?")
    v.decir("Si quieres corregir algo antes, da clic en Revisar.", en="main button:text-is('Revisar')")
    v.clic("main button:text-is('Revisar')", pausa=800)  # en el video no se registra, para poder volver a grabarlo
    v.decir("Después puedes imprimir la hoja de baja desde Quimioterapias surtidas, abajo en esta misma pantalla.")
    v.decir("Así se surte una quimioterapia: elegir claves, escanear y registrar.")
