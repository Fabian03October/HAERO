"""Video 15 · ¿Cómo devuelvo o cancelo? Qué pantalla usar en cada caso (no guarda nada)."""
from comun import Video

AYER = "2026-12-12"  # día con surtidos de prueba en Hospitalización

with Video("15-como-devuelvo-cada-caso", titulo="¿Cómo devuelvo o cancelo? Cada caso", modulo="Farmacia") as v:
    v.ir("/farmacia")
    v.decir("En este video vas a ver qué pantalla usar para devolver o cancelar, según de dónde viene el medicamento.")

    v.decir("Caso uno: un paciente de Ventanilla regresa medicamento. Usa Ventanilla, Devoluciones.")
    v.clic("nav >> text=Ventanilla")
    v.clic("nav >> text=Devoluciones", pausa=1500)
    v.decir("Buscas la entrega, escaneas la caja, y eliges si la receta se puede volver a surtir o se cierra. "
            "Lo dañado no regresa al inventario: queda como merma.", en="text=Busca la entrega")

    v.decir("Caso dos: un paciente de Hospitalización se fue, o no se le aplicó el medicamento.")
    v.clic("nav >> text=Atención en piso")
    v.clic("nav >> text=Hospitalización", pausa=1500)
    v.clic("button:has-text('Surtidos del día')", pausa=1500)
    v.decir("Entra a Surtidos del día y elige el día en que se surtió.", en="input[aria-label='Día']")
    v.page.fill("input[aria-label='Día']", AYER)
    v.pausa(2)
    devolver = v.page.locator("button:has-text('Devolver medicamento')").first
    v.decir("En el renglón del paciente da clic en Devolver medicamento. Te lleva a Devolución de stock con ese paciente.",
            en=devolver)

    v.decir("Caso tres: regresa algo de Quimioterapia, o no sabes de qué paciente es. Usa Abasto e inventario, Devolución de stock.")
    v.clic("nav >> text=Abasto e inventario")
    v.clic("nav >> text=Devolución de stock", pausa=1500)
    v.decir("Con paciente lo buscas por lo que se le surtió; sin paciente lo agregas por clave. Al terminar sale la hoja de alta.",
            en="text=2. Sin paciente")

    v.decir("Caso cuatro: pediste algo a Almacén y ya no lo necesitas.")
    v.clic("nav >> text=Solicitudes a Almacén", pausa=1500)
    v.decir("En Pedidos de Farmacia, mientras Almacén no lo surta, puedes cancelarlo. "
            "Si ya surtió una parte, usa Cancelar lo pendiente del pedido.", en="text=Pedidos de Farmacia")

    v.decir("Caso cinco: llegó de Almacén algo distinto a lo despachado. En Recepción de despachos "
            "anota la diferencia con su motivo antes de confirmar. Almacén la ve.")
    v.clic("nav >> text=Recepción de despachos", pausa=1500)

    v.decir("Caso seis: algo caducó o se dañó. Eso se entrega físicamente a Almacén con un acta, en Caducados y mermas.")
    v.clic("nav >> text=Caducados y mermas", pausa=1500)
    v.decir("Marca lo que entregas y crea el acta.", en="button:has-text('Crear acta y entregar a Almacén')")
    v.decir("Recuerda: cada caso tiene su pantalla. Así el inventario y la baja en Intelisis siempre cuadran.")
