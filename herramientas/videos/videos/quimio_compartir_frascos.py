"""Video 20 · Quimioterapia: compartir frascos entre dos pacientes (sobrante de uno = remanente del otro).

A = solicitud 118834 (nivolumab 480 mg: 5 frascos de 100, sobran 20 mg). B = 122935 (nivolumab 120 mg: 1 frasco + 20 mg).
No registra nada (no escanea ni confirma), para poder volver a grabarlo.
"""
from comun import Video

BUSCAR = "[placeholder='Folio de la hoja, expediente o nombre del paciente']"
NIVOLUMAB = "main button:has-text('010.000.6109.00')"


def abrir(v, folio):
    v.ir("/farmacia/quimioterapia")
    v.escribir(BUSCAR, folio, enter=True, pausa=1500)
    v.clic(v.page.locator("main button:text-is('Surtir')").first, pausa=2500)


with Video("20-quimio-compartir-frascos", titulo="Quimio: compartir frascos entre dos pacientes",
           modulo="Farmacia · Atención en piso") as v:
    v.ir("/farmacia/quimioterapia")
    v.decir("En este video vas a ver cómo se registra cuando dos pacientes con el mismo medicamento comparten un frasco.")
    v.decir("Ejemplo: el paciente A necesita 480 miligramos de nivolumab y el paciente B, 120. Cada frasco trae 100.")
    v.decir("Al paciente A le das 5 frascos, y le sobran 20 miligramos. Esos 20 completan la dosis del paciente B, "
            "que solo necesita 1 frasco nuevo. Así se usan 6 frascos en lugar de 7.")

    v.capitulo("Paciente A", "Le sobra un poco", "Primero, el paciente A.")
    abrir(v, "118834")
    v.decir("Elige la clave del nivolumab. SICOMED calcula 5 frascos para los 480 miligramos.", en=NIVOLUMAB)
    v.clic(NIVOLUMAB, pausa=1500)
    guarda = v.page.locator("main button:has-text('Se guarda (estabilidad)')").first
    v.decir("Abajo, en Surtir, SICOMED te dice que sobran 20 miligramos del último frasco. "
            "Como van para el paciente B, marca: Se guarda.", en=guarda)
    v.clic(guarda, pausa=1000)
    v.decir("Lo demás de su solicitud lo surtes como siempre: escaneas y registras la entrega.")

    v.capitulo("Paciente B", "Se completa con el sobrante", "Ahora, el paciente B.")
    abrir(v, "122935")
    v.decir("Elige la misma clave. SICOMED propone 2 frascos para los 120 miligramos.", en=NIVOLUMAB)
    v.clic(NIVOLUMAB, pausa=1500)
    piezas = v.page.locator("main input[aria-label='Corregir piezas']").first
    v.decir("Pero solo le vas a dar 1 frasco nuevo. Cambia las piezas a 1.", en=piezas)
    piezas.fill("1")
    piezas.press("Enter")
    v.pausa(1.2)
    remanente = v.page.locator("main label:has-text('sale de un remanente guardado')").first
    v.decir("SICOMED avisa que faltan 20 miligramos. Marca: El resto sale de un remanente guardado. "
            "Son los 20 que se guardaron del paciente A.", en=remanente)
    v.clic(remanente, pausa=1000)
    v.decir("Ya te deja registrar. Escaneas el frasco y registras la entrega como siempre.")

    v.decir("Resumen: al que le sobra, marca Se guarda. Al que se completa con ese sobrante, "
            "marca El resto sale de un remanente guardado. Y el inventario cuadra: salen solo los frascos que usaste.")
