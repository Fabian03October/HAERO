"""Video 3 · Ventanilla: Devoluciones.

Devuelve 1 pieza de la entrega 00001-V (paciente de prueba exp. 900100, lote 2601025 de 010.000.1206.00).
Esa entrega tiene 2 piezas: se puede grabar dos veces; después cambia EXPEDIENTE/LOTE por otra entrega de prueba.
"""
from comun import Video

EXPEDIENTE = "900100"
LOTE = "2601025"
CAJA_GS1 = f"(01)07501000012060(10){LOTE}"  # código GS1 de la caja: SICOMED lee el lote de aquí

with Video("03-ventanilla-devoluciones", titulo="Devoluciones", modulo="Farmacia · Ventanilla") as v:
    v.ir("/farmacia")
    v.decir("En este video vas a registrar una devolución: el medicamento que regresa un paciente o un servicio.")
    v.clic("nav >> text=Ventanilla")
    v.clic("text=Devoluciones")
    v.decir("Lo que regresa vuelve al mismo lote de Farmacia. Lo dañado no vuelve al inventario: se registra como merma.")

    v.decir("Primero busca la entrega. Puedes usar el folio de la entrega o de la receta, el expediente, el nombre o la CURP. "
            "También puedes escanear la caja.", en="main input")
    v.escribir("main input", EXPEDIENTE)
    v.clic("button:text-is('Buscar')", pausa=1500)
    v.decir("Aparece el paciente, la entrega, la fecha y quién la entregó. Abajo están las claves que se le dieron.",
            en="text=Paciente que devuelve")

    v.decir("Ahora escanea cada caja que regresa. SICOMED revisa que el lote sea de esta entrega.",
            en="#caja-devuelta")
    v.escribir("#caja-devuelta", CAJA_GS1, enter=True, pausa=1200)
    v.decir("Listo, el lote quedó comprobado. Si la caja no trae el lote en el código, "
            "revisa el lote impreso en la caja y marca la casilla de su renglón.")

    fila = f"tr:has-text('{LOTE}')"
    v.decir("Escribe cuántas piezas regresan. Si vienen dañadas, marca la casilla de dañado.", en=f"{fila} input[type=number]")
    v.escribir(f"{fila} input[type=number]", "1")

    v.decir("Luego elige qué pasa con la receta. Si fue un error al despachar, queda pendiente para volver a surtirla. "
            "Si la receta se canceló, se cierra.", en="text=¿Qué pasa con la receta?")
    v.clic("button:has-text('Se puede volver a surtir')")
    v.decir("El motivo es opcional. Toca el que aplique, por ejemplo: cambio de tratamiento.", en="button:has-text('Cambio de tratamiento')")
    v.clic("button:has-text('Cambio de tratamiento')")

    v.decir("Da clic en Registrar devolución.", en="button:has-text('Registrar devolución')")
    v.clic("button:has-text('Registrar devolución')", pausa=1800)
    v.decir("La devolución aparece a la derecha, en Devoluciones de hoy. "
            "Se resta sola del resumen del día para la baja en Intelisis.", en="text=Devoluciones de hoy")
    v.decir("Así de fácil. Recuerda: lo dañado no regresa al inventario.")
