"""Video 14 · Consultas y cierre: Trazabilidad (solo consulta; deja registro de la consulta)."""
from comun import Video

with Video("14-trazabilidad", titulo="Trazabilidad", modulo="Farmacia · Consultas y cierre") as v:
    v.ir("/farmacia")
    v.decir("En este video vas a seguir el recorrido de un medicamento.")
    v.clic("nav >> text=Consultas y cierre")
    v.clic("nav >> text=Trazabilidad", pausa=1500)
    v.decir("Sirve, por ejemplo, ante una alerta sanitaria o un retiro del proveedor: saber a quién se entregó un lote.")
    buscador = "[placeholder^='Medicamento, clave, lote']"
    v.decir("Busca por medicamento, clave, lote, expediente, nombre o CURP. También puedes escanear la caja.", en=buscador)
    v.escribir(buscador, "2601025")
    v.clic("main button:text-is('Buscar')", pausa=2500)
    v.decir("SICOMED muestra el recorrido del lote: cuándo entró y a dónde salió.")
    v.decir("En Entregas están los pacientes que recibieron ese lote. Puedes limitar las fechas si quieres.", en="text=Entregas")
    v.decir("Cada consulta queda registrada con tu usuario, la fecha y la hora.")
    v.decir("Con esto terminamos los videos de Farmacia. ¡Gracias!")
